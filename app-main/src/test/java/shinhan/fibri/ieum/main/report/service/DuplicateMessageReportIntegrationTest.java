package shinhan.fibri.ieum.main.report.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import shinhan.fibri.ieum.common.auth.domain.UserRole;
import shinhan.fibri.ieum.common.auth.domain.UserStatus;
import shinhan.fibri.ieum.common.auth.principal.AuthenticatedUser;
import shinhan.fibri.ieum.common.chat.domain.Message;
import shinhan.fibri.ieum.main.report.domain.ReportContextSnapshot;
import shinhan.fibri.ieum.main.report.domain.ReportReason;
import shinhan.fibri.ieum.main.report.dto.CreateReportRequest;
import shinhan.fibri.ieum.testsupport.CanonicalPostgresContainer;
import shinhan.fibri.ieum.testsupport.CanonicalPostgresDataSource;

@DataJpaTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import(ReportService.class)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
@DirtiesContext
class DuplicateMessageReportIntegrationTest {

	private static final String DATABASE = "ieum_duplicate_message_report";
	private static final int PARALLELISM = 4;

	@DynamicPropertySource
	static void registerDataSourceProperties(DynamicPropertyRegistry registry) {
		CanonicalPostgresDataSource.recreateAndRegister(registry, DATABASE);
		registry.add("spring.jpa.hibernate.ddl-auto", () -> "none");
		registry.add("spring.datasource.hikari.maximum-pool-size", () -> String.valueOf(PARALLELISM));
		registry.add("spring.datasource.hikari.minimum-idle", () -> "0");
	}

	@Autowired
	private ReportService service;

	@Autowired
	private JdbcTemplate jdbc;

	@MockitoBean
	private ReportContextSnapshotFactory snapshotFactory;

	@MockitoBean
	private ReportRateLimiter reportRateLimiter;

	private long firstReporterId;
	private long secondReporterId;
	private long messageId;

	@AfterAll
	static void cleanUpDatabase() {
		JdbcTemplate admin = new JdbcTemplate(CanonicalPostgresContainer.dataSource("postgres"));
		admin.execute("DROP DATABASE IF EXISTS " + DATABASE + " WITH (FORCE)");
	}

	@BeforeEach
	void setUp() {
		jdbc.execute("TRUNCATE TABLE users RESTART IDENTITY CASCADE");
		firstReporterId = insertUser("first-reporter");
		secondReporterId = insertUser("second-reporter");
		long hostId = insertUser("host");
		long pinId = jdbc.queryForObject("""
			INSERT INTO pins (author_id, pin_type, location, address)
			VALUES (?, 'meeting', ST_SetSRID(ST_MakePoint(127.0, 37.5), 4326)::geography, '서울')
			RETURNING pin_id
			""", Long.class, hostId);
		long meetingId = jdbc.queryForObject("""
			INSERT INTO meetings (pin_id, host_id, title, content, meeting_at)
			VALUES (?, ?, 'meeting', 'content', now() + interval '1 day')
			RETURNING meeting_id
			""", Long.class, pinId, hostId);
		long roomId = jdbc.queryForObject(
			"INSERT INTO chat_rooms (room_type, meeting_id) VALUES ('group', ?) RETURNING room_id", Long.class, meetingId
		);
		for (long memberId : List.of(firstReporterId, secondReporterId, hostId)) {
			jdbc.update("INSERT INTO chat_members (room_id, user_id) VALUES (?, ?)", roomId, memberId);
		}
		messageId = jdbc.queryForObject(
			"INSERT INTO messages (room_id, sender_id, content) VALUES (?, ?, 'bad') RETURNING message_id",
			Long.class, roomId, hostId
		);
		when(reportRateLimiter.tryAcquire(any())).thenReturn(true);
		when(snapshotFactory.create(anyLong(), anyList(), any(Message.class), anyList()))
			.thenReturn(new ReportContextSnapshot("{\"schemaVersion\":1}", "c".repeat(64)));
	}

	@Test
	void concurrentDuplicatesConvergeOnOneReportWhileAnotherReporterStillCounts() throws Exception {
		ExecutorService executor = Executors.newFixedThreadPool(PARALLELISM);
		CountDownLatch start = new CountDownLatch(1);
		try {
			Callable<Long> report = () -> {
				start.await();
				return report(firstReporterId);
			};
			List<Future<Long>> futures = java.util.stream.IntStream.range(0, 12)
				.mapToObj(index -> executor.submit(report))
				.toList();
			start.countDown();
			for (Future<Long> future : futures) {
				assertThat(future.get(20, TimeUnit.SECONDS)).isEqualTo(futures.getFirst().get());
			}
		} finally {
			executor.shutdownNow();
		}
		assertThat(reportCount()).isEqualTo(1);

		report(secondReporterId);
		assertThat(reportCount()).isEqualTo(2);
	}

	@Test
	void reporterLockDoesNotConflictWithForeignKeyLocks() {
		assertThat(report(firstReporterId)).isEqualTo(report(firstReporterId));
		// 신고자 잠금은 FK 검사(KEY SHARE)와 충돌하지 않는 NO KEY UPDATE여야 한다.
		jdbc.execute((java.sql.Connection connection) -> {
			connection.setAutoCommit(false);
			try (var statement = connection.createStatement()) {
				statement.execute("SELECT 1 FROM users WHERE user_id = " + secondReporterId + " FOR KEY SHARE");
				ExecutorService executor = Executors.newSingleThreadExecutor();
				try {
					assertThat(executor.submit(() -> report(secondReporterId)).get(10, TimeUnit.SECONDS)).isNotNull();
				} catch (Exception exception) {
					throw new AssertionError("reporter lock blocked on a foreign-key lock", exception);
				} finally {
					executor.shutdownNow();
				}
			} finally {
				connection.rollback();
				connection.setAutoCommit(true);
			}
			return null;
		});
	}

	private Long report(long reporterId) {
		return service.create(
			new AuthenticatedUser(reporterId, "reporter@example.com", UserRole.user, UserStatus.active),
			new CreateReportRequest(messageId, ReportReason.abuse, null)
		).reportId();
	}

	private int reportCount() {
		return jdbc.queryForObject("SELECT count(*) FROM reports", Integer.class);
	}

	private long insertUser(String nickname) {
		return jdbc.queryForObject("""
			INSERT INTO users (email, password_hash, nickname, email_verified)
			VALUES (?, 'hash', ?, TRUE)
			RETURNING user_id
			""", Long.class, nickname + "@example.com", nickname);
	}
}

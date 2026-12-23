package shinhan.fibri.ieum.main.admin.content.repository;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.OffsetDateTime;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import shinhan.fibri.ieum.testsupport.CanonicalPostgresContainer;
import shinhan.fibri.ieum.testsupport.SqlScriptRunner;

class JdbcContentPurgeRepositoryIntegrationTest {

	private static final String DATABASE = "ieum_admin_content_purge";

	private NamedParameterJdbcTemplate jdbc;
	private JdbcContentPurgeRepository repository;

	@AfterAll
	static void cleanUpDatabase() {
		new NamedParameterJdbcTemplate(CanonicalPostgresContainer.dataSource("postgres"))
			.update("DROP DATABASE IF EXISTS " + DATABASE + " WITH (FORCE)", new MapSqlParameterSource());
	}

	@BeforeEach
	void setUp() {
		CanonicalPostgresContainer.recreateDatabase(DATABASE);
		SqlScriptRunner.run(DATABASE, "schema.sql");
		jdbc = new NamedParameterJdbcTemplate(CanonicalPostgresContainer.dataSource(DATABASE));
		repository = new JdbcContentPurgeRepository(jdbc);
	}

	@Test
	void purgesOnlyQuestionRowsOlderThanCutoffAndDeletesFilesLast() {
		long userId = insertUser("owner");
		UUID questionFile = UUID.fromString("11111111-1111-1111-1111-111111111111");
		UUID answerFile = UUID.fromString("22222222-2222-2222-2222-222222222222");
		UUID messageFile = UUID.fromString("44444444-4444-4444-4444-444444444444");
		long oldQuestionId = insertQuestion(userId, "old", OffsetDateTime.parse("2026-03-01T00:00:00Z"));
		long oldAnswerId = insertAnswer(oldQuestionId, userId);
		insertFile(questionFile, userId, "final/42/question/" + questionFile + "/original.jpg");
		insertFile(answerFile, userId, "final/42/answer/" + answerFile + "/original.jpg");
		insertFile(messageFile, userId, "final/42/chat/" + messageFile + "/original.jpg");
		linkQuestionImage(oldQuestionId, questionFile);
		linkAnswerImage(oldAnswerId, answerFile);
		insertQuestionChatImageMessage(oldQuestionId, userId, messageFile);
		insertAiQuestionTask(oldQuestionId);
		insertKnowledgeSource(oldQuestionId, oldAnswerId);

		long recentQuestionId = insertQuestion(userId, "recent", OffsetDateTime.parse("2026-06-01T00:00:00Z"));
		UUID recentFile = UUID.fromString("33333333-3333-3333-3333-333333333333");
		insertFile(recentFile, userId, "final/42/question/" + recentFile + "/original.jpg");
		linkQuestionImage(recentQuestionId, recentFile);

		long meetingPinId = insertMeeting(userId);

		ContentPurgeChunk result = repository.purgeChunk(OffsetDateTime.parse("2026-05-01T00:00:00Z"), 500);

		assertThat(result.purgedCount()).isEqualTo(1);
		assertThat(result.s3Keys()).containsExactlyInAnyOrder(
			"final/42/question/" + questionFile + "/original.jpg",
			"final/42/answer/" + answerFile + "/original.jpg",
			"final/42/chat/" + messageFile + "/original.jpg"
		);
		assertThat(count("questions", "question_id", oldQuestionId)).isZero();
		assertThat(count("answers", "answer_id", oldAnswerId)).isZero();
		assertThat(count("ai_question_tasks", "question_id", oldQuestionId)).isZero();
		assertThat(count("knowledge_sources", "question_id", oldQuestionId)).isZero();
		assertThat(count("files", "file_id", questionFile)).isZero();
		assertThat(count("files", "file_id", answerFile)).isZero();
		assertThat(count("files", "file_id", messageFile)).isZero();
		assertThat(count("questions", "question_id", recentQuestionId)).isEqualTo(1);
		assertThat(count("files", "file_id", recentFile)).isEqualTo(1);
		assertThat(count("meetings", "pin_id", meetingPinId)).isEqualTo(1);
		assertThat(count("pins", "pin_id", meetingPinId)).isEqualTo(1);
	}

	@Test
	void keepsFilesStillReferencedElsewhereAndDoesNotAbortTheChunk() {
		long attackerId = insertUser("attacker");
		long victimId = insertUser("victim");
		UUID victimProfile = UUID.fromString("55555555-5555-5555-5555-555555555555");
		UUID victimChatImage = UUID.fromString("66666666-6666-6666-6666-666666666666");
		UUID ownImage = UUID.fromString("77777777-7777-7777-7777-777777777777");
		insertFile(victimProfile, victimId, "final/victim/profile/original.jpg");
		insertFile(victimChatImage, victimId, "final/victim/chat/original.jpg");
		insertFile(ownImage, attackerId, "final/attacker/question/original.jpg");
		jdbc.update(
			"UPDATE users SET profile_file_id = :fileId WHERE user_id = :userId",
			new MapSqlParameterSource("fileId", victimProfile).addValue("userId", victimId)
		);
		long liveQuestionId = insertQuestion(victimId, "live", null);
		insertQuestionChatImageMessage(liveQuestionId, victimId, victimChatImage);
		long purgedQuestionId = insertQuestion(attackerId, "purged", OffsetDateTime.parse("2026-03-01T00:00:00Z"));
		linkQuestionImage(purgedQuestionId, ownImage);
		jdbc.update(
			"INSERT INTO question_images (question_id, file_id, sort_order) VALUES (:questionId, :fileId, 1)",
			new MapSqlParameterSource("questionId", purgedQuestionId).addValue("fileId", victimProfile)
		);
		insertQuestionChatImageMessage(purgedQuestionId, attackerId, victimChatImage);

		ContentPurgeChunk result = repository.purgeChunk(OffsetDateTime.parse("2026-05-01T00:00:00Z"), 500);

		assertThat(result.purgedCount()).isEqualTo(1);
		assertThat(result.s3Keys()).containsExactly("final/attacker/question/original.jpg");
		assertThat(count("questions", "question_id", purgedQuestionId)).isZero();
		assertThat(count("files", "file_id", ownImage)).isZero();
		assertThat(count("files", "file_id", victimProfile)).isEqualTo(1);
		assertThat(count("files", "file_id", victimChatImage)).isEqualTo(1);
		assertThat(count("messages", "image_file_id", victimChatImage)).isEqualTo(1);
	}

	@Test
	void messageCommittedWhileTheFileIsBeingPurgedDoesNotBreakTheCheckConstraint() throws Exception {
		long userId = insertUser("race");
		UUID image = UUID.fromString("88888888-8888-8888-8888-888888888888");
		insertFile(image, userId, "final/race/chat/original.jpg");
		long liveQuestionId = insertQuestion(userId, "live", null);
		long purgedQuestionId = insertQuestion(userId, "purged", OffsetDateTime.parse("2026-03-01T00:00:00Z"));
		linkQuestionImage(purgedQuestionId, image);
		TransactionTemplate transaction = new TransactionTemplate(
			new DataSourceTransactionManager(jdbc.getJdbcTemplate().getDataSource())
		);

		CompletableFuture<ContentPurgeChunk> purge = transaction.execute(status -> {
			insertQuestionChatImageMessage(liveQuestionId, userId, image);
			CompletableFuture<ContentPurgeChunk> running = CompletableFuture.supplyAsync(() -> transaction.execute(
				purgeStatus -> repository.purgeChunk(OffsetDateTime.parse("2026-05-01T00:00:00Z"), 500)
			));
			awaitBlockedBackend();
			return running;
		});

		assertThat(purge.get(10, TimeUnit.SECONDS).s3Keys()).isEmpty();
		assertThat(count("questions", "question_id", purgedQuestionId)).isZero();
		assertThat(count("messages", "image_file_id", image)).isEqualTo(1);
	}

	private void awaitBlockedBackend() {
		NamedParameterJdbcTemplate observer = new NamedParameterJdbcTemplate(
			CanonicalPostgresContainer.dataSource("postgres")
		);
		long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
		while (System.nanoTime() < deadline) {
			Long waiting = observer.queryForObject(
				"SELECT count(*) FROM pg_stat_activity WHERE datname = :database AND wait_event_type = 'Lock'",
				new MapSqlParameterSource("database", DATABASE),
				Long.class
			);
			if (waiting != null && waiting > 0) {
				return;
			}
			Thread.onSpinWait();
		}
		throw new AssertionError("purge never waited for the file row lock");
	}

	@Test
	void emptyWhenNoDeletedQuestionsArePastCutoff() {
		long userId = insertUser("none");
		insertQuestion(userId, "recent", OffsetDateTime.parse("2026-06-01T00:00:00Z"));

		ContentPurgeChunk result = repository.purgeChunk(OffsetDateTime.parse("2026-05-01T00:00:00Z"), 500);

		assertThat(result.isEmpty()).isTrue();
	}

	@Test
	void purgesOnlyQuestionsStrictlyOlderThanCutoff() {
		long userId = insertUser("boundary");
		OffsetDateTime cutoff = OffsetDateTime.parse("2026-04-16T01:00:00Z");
		long beforeCutoffQuestionId = insertQuestion(userId, "before cutoff", cutoff.minusSeconds(1));
		long atCutoffQuestionId = insertQuestion(userId, "at cutoff", cutoff);

		ContentPurgeChunk result = repository.purgeChunk(cutoff, 500);

		assertThat(result.purgedCount()).isEqualTo(1);
		assertThat(count("questions", "question_id", beforeCutoffQuestionId)).isZero();
		assertThat(count("questions", "question_id", atCutoffQuestionId)).isEqualTo(1);
	}

	private long insertUser(String suffix) {
		return jdbc.queryForObject(
			"""
				INSERT INTO users (email, password_hash, nickname, email_verified)
				VALUES (:email, 'hash', :nickname, true)
				RETURNING user_id
				""",
			new MapSqlParameterSource()
				.addValue("email", "content-purge-" + suffix + "@example.com")
				.addValue("nickname", "purge-" + suffix),
			Long.class
		);
	}

	private long insertQuestion(long userId, String title, OffsetDateTime deletedAt) {
		long pinId = insertPin(userId, "question");
		return jdbc.queryForObject(
			"""
				INSERT INTO questions (pin_id, author_id, title, content, deleted_at)
				VALUES (:pinId, :userId, :title, 'content', :deletedAt)
				RETURNING question_id
				""",
			new MapSqlParameterSource()
				.addValue("pinId", pinId)
				.addValue("userId", userId)
				.addValue("title", title)
				.addValue("deletedAt", deletedAt),
			Long.class
		);
	}

	private long insertAnswer(long questionId, long userId) {
		return jdbc.queryForObject(
			"""
				INSERT INTO answers (question_id, author_id, is_ai, content)
				VALUES (:questionId, :userId, false, 'answer')
				RETURNING answer_id
				""",
			new MapSqlParameterSource("questionId", questionId).addValue("userId", userId),
			Long.class
		);
	}

	private void insertFile(UUID fileId, long userId, String s3Key) {
		jdbc.update(
			"""
				INSERT INTO files (file_id, uploader_id, s3_key, content_type, size_bytes, uploaded_at)
				VALUES (:fileId, :userId, :s3Key, 'image/jpeg', 1024, now())
				""",
			new MapSqlParameterSource()
				.addValue("fileId", fileId)
				.addValue("userId", userId)
				.addValue("s3Key", s3Key)
		);
	}

	private void linkQuestionImage(long questionId, UUID fileId) {
		jdbc.update(
			"INSERT INTO question_images (question_id, file_id) VALUES (:questionId, :fileId)",
			new MapSqlParameterSource("questionId", questionId).addValue("fileId", fileId)
		);
	}

	private void linkAnswerImage(long answerId, UUID fileId) {
		jdbc.update(
			"INSERT INTO answer_images (answer_id, file_id) VALUES (:answerId, :fileId)",
			new MapSqlParameterSource("answerId", answerId).addValue("fileId", fileId)
		);
	}

	private void insertAiQuestionTask(long questionId) {
		jdbc.update(
			"INSERT INTO ai_question_tasks (question_id) VALUES (:questionId)",
			new MapSqlParameterSource("questionId", questionId)
		);
	}

	private void insertKnowledgeSource(long questionId, long answerId) {
		jdbc.update(
			"""
				INSERT INTO knowledge_sources (
					source_type, question_id, answer_id, content_hash, display_name, status
				)
				VALUES (
					'accepted_human_answer', :questionId, :answerId,
					'aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa',
					'answer', 'ready'
				)
				""",
			new MapSqlParameterSource("questionId", questionId).addValue("answerId", answerId)
		);
	}

	private void insertQuestionChatImageMessage(long questionId, long userId, UUID fileId) {
		long roomId = jdbc.queryForObject(
			"""
				INSERT INTO chat_rooms (room_type, question_id, room_key)
				VALUES ('question', :questionId, :roomKey)
				RETURNING room_id
				""",
			new MapSqlParameterSource("questionId", questionId)
				.addValue("roomKey", "q:" + questionId + ":1:2"),
			Long.class
		);
		jdbc.update(
			"""
				INSERT INTO messages (room_id, sender_id, image_file_id)
				VALUES (:roomId, :userId, :fileId)
				""",
			new MapSqlParameterSource("roomId", roomId)
				.addValue("userId", userId)
				.addValue("fileId", fileId)
		);
	}

	private long insertMeeting(long userId) {
		long pinId = insertPin(userId, "meeting");
		jdbc.update(
			"""
				INSERT INTO meetings (pin_id, host_id, title, content, meeting_at, deleted_at)
				VALUES (:pinId, :userId, 'meeting', 'content', now(), :deletedAt)
				""",
			new MapSqlParameterSource()
				.addValue("pinId", pinId)
				.addValue("userId", userId)
				.addValue("deletedAt", OffsetDateTime.parse("2026-03-01T00:00:00Z"))
		);
		return pinId;
	}

	private long insertPin(long userId, String pinType) {
		return jdbc.queryForObject(
			"""
				INSERT INTO pins (author_id, pin_type, location, address)
				VALUES (:userId, CAST(:pinType AS pin_type), ST_SetSRID(ST_MakePoint(127.0, 37.5), 4326)::geography, 'Seoul')
				RETURNING pin_id
				""",
			new MapSqlParameterSource("userId", userId).addValue("pinType", pinType),
			Long.class
		);
	}

	private long count(String table, String column, Object value) {
		return jdbc.queryForObject(
			"SELECT count(*) FROM " + table + " WHERE " + column + " = :value",
			new MapSqlParameterSource("value", value),
			Long.class
		);
	}
}

package shinhan.fibri.ieum.main.auth.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

@Testcontainers(disabledWithoutDocker = true)
class RedisLoginAttemptLimiterIntegrationTest {

	private static final int REDIS_PORT = 6379;
	private static final String VICTIM = "victim@example.com";
	private static final String ATTACKER_IP = "198.51.100.1";
	private static final String VICTIM_IP = "203.0.113.10";

	@Container
	private static final GenericContainer<?> REDIS = new GenericContainer<>(
		DockerImageName.parse("redis:7.4-alpine")
	).withExposedPorts(REDIS_PORT);

	private LettuceConnectionFactory connectionFactory;
	private StringRedisTemplate redisTemplate;
	private RedisLoginAttemptLimiter limiter;

	@BeforeEach
	void setUp() {
		connectionFactory = new LettuceConnectionFactory(
			new RedisStandaloneConfiguration(REDIS.getHost(), REDIS.getMappedPort(REDIS_PORT))
		);
		connectionFactory.afterPropertiesSet();
		redisTemplate = new StringRedisTemplate(connectionFactory);
		redisTemplate.afterPropertiesSet();
		Set<String> keys = redisTemplate.keys("*");
		if (keys != null && !keys.isEmpty()) {
			redisTemplate.delete(keys);
		}
		limiter = new RedisLoginAttemptLimiter(redisTemplate);
	}

	@AfterEach
	void tearDown() {
		connectionFactory.destroy();
	}

	@Test
	void singleIpGuessingIsStoppedWithoutLockingTheVictimOut() {
		assertThat(attempts(VICTIM, ATTACKER_IP, 100)).isEqualTo(RedisLoginAttemptLimiter.EMAIL_AND_IP_LIMIT);

		assertThat(limiter.tryAcquire(VICTIM, VICTIM_IP)).isTrue();
	}

	@Test
	void distributedGuessingAgainstOneEmailIsCappedForAtMostOneShortWindow() {
		int allowed = 0;
		for (int host = 1; host <= 50; host++) {
			allowed += attempts(VICTIM, "198.51.100." + host, 5);
		}

		assertThat(allowed).isEqualTo(RedisLoginAttemptLimiter.EMAIL_LIMIT);
		assertThat(limiter.tryAcquire(VICTIM, VICTIM_IP)).isFalse();
		assertThat(redisTemplate.getExpire("auth:login:fail:email:" + VICTIM))
			.isBetween(1L, RedisLoginAttemptLimiter.WINDOW_TTL.toSeconds());
	}

	@Test
	void credentialStuffingAcrossManyEmailsIsCappedPerIp() {
		int allowed = 0;
		for (int index = 0; index < 100; index++) {
			allowed += attempts("user" + index + "@example.com", ATTACKER_IP, 1);
		}

		assertThat(allowed).isEqualTo(RedisLoginAttemptLimiter.IP_LIMIT);
	}

	@Test
	void successfulLoginsNeverExhaustTheLimit() {
		for (int index = 0; index < 200; index++) {
			assertThat(limiter.tryAcquire(VICTIM, VICTIM_IP)).isTrue();
			limiter.releaseSuccessful(VICTIM, VICTIM_IP);
		}
	}

	@Test
	void loggingInToOwnAccountDoesNotResetTheAttackersIpCounter() {
		for (int index = 0; index < RedisLoginAttemptLimiter.IP_LIMIT; index++) {
			attempts("user" + index + "@example.com", ATTACKER_IP, 1);
			if (index % 10 == 0 && limiter.tryAcquire("attacker@example.com", ATTACKER_IP)) {
				limiter.releaseSuccessful("attacker@example.com", ATTACKER_IP);
			}
		}

		assertThat(limiter.tryAcquire("next@example.com", ATTACKER_IP)).isFalse();
	}

	@Test
	void releaseAfterTheWindowExpiredDoesNotLeaveAPermanentCounter() {
		limiter.releaseSuccessful(VICTIM, VICTIM_IP);

		assertThat(redisTemplate.keys("*")).isEmpty();
	}

	private int attempts(String email, String ip, int count) {
		int allowed = 0;
		for (int index = 0; index < count; index++) {
			if (limiter.tryAcquire(email, ip)) {
				allowed++;
			}
		}
		return allowed;
	}
}

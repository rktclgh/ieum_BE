package shinhan.fibri.ieum.main.question.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;

@SuppressWarnings({"unchecked", "rawtypes"})
class RedisQuestionRateLimiterTest {

	@Test
	void tryAcquireCreationAllowsTwentyRequestsPerWindowAndRejectsTheNext() {
		StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
		when(redisTemplate.execute(any(RedisScript.class), eq(List.of("question:create:rate:42")), eq("3600")))
			.thenReturn(20L)
			.thenReturn(21L);
		RedisQuestionRateLimiter limiter = new RedisQuestionRateLimiter(redisTemplate);

		assertThat(limiter.tryAcquireCreation(42L)).isTrue();
		assertThat(limiter.tryAcquireCreation(42L)).isFalse();
	}

	@Test
	void tryAcquireRegenerationAllowsTwentyRequestsPerWindowAndRejectsTheNext() {
		StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
		when(redisTemplate.execute(any(RedisScript.class), eq(List.of("question:regenerate:rate:42")), eq("3600")))
			.thenReturn(20L)
			.thenReturn(21L);
		RedisQuestionRateLimiter limiter = new RedisQuestionRateLimiter(redisTemplate);

		assertThat(limiter.tryAcquireRegeneration(42L)).isTrue();
		assertThat(limiter.tryAcquireRegeneration(42L)).isFalse();
	}

	@Test
	void allowsRequestsWhenRedisIsUnavailable() {
		StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
		when(redisTemplate.execute(any(RedisScript.class), any(), any()))
			.thenThrow(new RedisConnectionFailureException("down"));

		assertThat(new RedisQuestionRateLimiter(redisTemplate).tryAcquireCreation(42L)).isTrue();
	}
}

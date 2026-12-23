package shinhan.fibri.ieum.main.report.service;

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
class RedisReportRateLimiterTest {

	@Test
	void tryAcquireAllowsTwentyRequestsPerWindowAndRejectsTheNext() {
		StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
		when(redisTemplate.execute(any(RedisScript.class), eq(List.of("report:rate:42")), eq("600")))
			.thenReturn(20L)
			.thenReturn(21L);
		RedisReportRateLimiter limiter = new RedisReportRateLimiter(redisTemplate);

		assertThat(limiter.tryAcquire(42L)).isTrue();
		assertThat(limiter.tryAcquire(42L)).isFalse();
	}

	@Test
	void allowsRequestsWhenRedisIsUnavailable() {
		StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
		when(redisTemplate.execute(any(RedisScript.class), any(), any()))
			.thenThrow(new RedisConnectionFailureException("down"));

		assertThat(new RedisReportRateLimiter(redisTemplate).tryAcquire(42L)).isTrue();
	}
}

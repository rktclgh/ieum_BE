package shinhan.fibri.ieum.main.report.service;

import java.time.Duration;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

/** 신고는 건마다 LLM 심사·운영자 검토 비용이 든다. 정상 사용은 막지 않으면서 폭주만 끊는다. */
@Component
@RequiredArgsConstructor
public class RedisReportRateLimiter implements ReportRateLimiter {

	private static final Logger log = LoggerFactory.getLogger(RedisReportRateLimiter.class);
	private static final RedisScript<Long> INCREMENT_WITH_TTL_SCRIPT = RedisScript.of("""
		local current = redis.call('INCR', KEYS[1])
		local ttl = redis.call('TTL', KEYS[1])
		if ttl < 0 then
			redis.call('EXPIRE', KEYS[1], ARGV[1])
		end
		return current
		""", Long.class);
	private static final int REQUEST_LIMIT = 20;
	private static final Duration WINDOW_TTL = Duration.ofMinutes(10);

	private final StringRedisTemplate redisTemplate;

	@Override
	public boolean tryAcquire(Long userId) {
		return tryAcquire("report:rate:" + userId, REQUEST_LIMIT);
	}

	private boolean tryAcquire(String key, int limit) {
		try {
			Long count = redisTemplate.execute(
				INCREMENT_WITH_TTL_SCRIPT,
				List.of(key),
				String.valueOf(WINDOW_TTL.toSeconds())
			);
			return count == null || count <= limit;
		} catch (RuntimeException exception) {
			log.warn("ReportRateLimiter unavailable; allowing request: cause={}", exception.getClass().getSimpleName());
			return true;
		}
	}
}

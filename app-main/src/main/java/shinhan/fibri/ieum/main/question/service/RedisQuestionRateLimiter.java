package shinhan.fibri.ieum.main.question.service;

import java.time.Duration;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

/** 질문 등록과 AI 답변 재생성은 매번 LLM 작업을 만든다. 둘을 따로 세어 정상 사용은 막지 않는다. */
@Component
@RequiredArgsConstructor
public class RedisQuestionRateLimiter implements QuestionRateLimiter {

	private static final Logger log = LoggerFactory.getLogger(RedisQuestionRateLimiter.class);
	private static final RedisScript<Long> INCREMENT_WITH_TTL_SCRIPT = RedisScript.of("""
		local current = redis.call('INCR', KEYS[1])
		local ttl = redis.call('TTL', KEYS[1])
		if ttl < 0 then
			redis.call('EXPIRE', KEYS[1], ARGV[1])
		end
		return current
		""", Long.class);
	private static final int CREATION_LIMIT = 20;
	private static final int REGENERATION_LIMIT = 20;
	private static final Duration WINDOW_TTL = Duration.ofHours(1);

	private final StringRedisTemplate redisTemplate;

	@Override
	public boolean tryAcquireCreation(Long userId) {
		return tryAcquire("question:create:rate:" + userId, CREATION_LIMIT);
	}

	@Override
	public boolean tryAcquireRegeneration(Long userId) {
		return tryAcquire("question:regenerate:rate:" + userId, REGENERATION_LIMIT);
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
			log.warn("QuestionRateLimiter unavailable; allowing request: cause={}", exception.getClass().getSimpleName());
			return true;
		}
	}
}

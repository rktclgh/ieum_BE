package shinhan.fibri.ieum.main.auth.service;

import java.time.Duration;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

/**
 * 로그인 실패 제한. (이메일+IP) → 이메일 → IP 순으로 한도가 커진다.
 *
 * <p>공격자가 남의 이메일로 계속 실패해도 자기 (이메일+IP) 한도에서 먼저 막히고, 막힌 시도는 이메일 카운터를
 * 늘리지 않는다. 따라서 IP 하나로는 피해자 계정을 잠글 수 없고, 여러 IP를 동원해도 창(5분)이 지나면 풀린다.
 */
@Component
@RequiredArgsConstructor
public class RedisLoginAttemptLimiter implements LoginAttemptLimiter {

	private static final Logger log = LoggerFactory.getLogger(RedisLoginAttemptLimiter.class);

	static final int EMAIL_AND_IP_LIMIT = 5;
	static final int EMAIL_LIMIT = 20;
	static final int IP_LIMIT = 60;
	static final Duration WINDOW_TTL = Duration.ofMinutes(5);

	// 세 카운터를 원자적으로 확인·증가한다. 하나라도 한도에 닿았으면 어느 것도 늘리지 않는다.
	private static final RedisScript<Long> ACQUIRE = RedisScript.of("""
		for i = 1, #KEYS do
			local current = tonumber(redis.call('GET', KEYS[i]) or '0')
			if current >= tonumber(ARGV[i + 1]) then
				return 0
			end
		end
		for i = 1, #KEYS do
			redis.call('INCR', KEYS[i])
			if redis.call('TTL', KEYS[i]) < 0 then
				redis.call('EXPIRE', KEYS[i], ARGV[1])
			end
		end
		return 1
		""", Long.class);

	// 이메일+IP는 초기화하고, 나머지는 이번 시도 1회만 되돌린다(자기 계정 로그인으로 IP 한도를 지우지 못하게).
	private static final RedisScript<Long> RELEASE = RedisScript.of("""
		redis.call('DEL', KEYS[1])
		for i = 2, #KEYS do
			if tonumber(redis.call('GET', KEYS[i]) or '0') > 0 then
				redis.call('DECR', KEYS[i])
			end
		end
		return 1
		""", Long.class);

	private final StringRedisTemplate redisTemplate;

	@Override
	public boolean tryAcquire(String email, String clientIp) {
		try {
			Long acquired = redisTemplate.execute(
				ACQUIRE,
				keys(email, clientIp),
				String.valueOf(WINDOW_TTL.toSeconds()),
				String.valueOf(EMAIL_AND_IP_LIMIT),
				String.valueOf(EMAIL_LIMIT),
				String.valueOf(IP_LIMIT)
			);
			return !Long.valueOf(0L).equals(acquired);
		} catch (RuntimeException exception) {
			// 세션 발급도 Redis를 쓰므로 장애 중에는 어차피 로그인이 완료되지 않는다.
			log.warn("Login attempt limiter unavailable; allowing request: cause={}", exception.getClass().getSimpleName());
			return true;
		}
	}

	@Override
	public void releaseSuccessful(String email, String clientIp) {
		try {
			redisTemplate.execute(RELEASE, keys(email, clientIp));
		} catch (RuntimeException exception) {
			log.warn("Login attempt release failed: cause={}", exception.getClass().getSimpleName());
		}
	}

	private List<String> keys(String email, String clientIp) {
		return List.of(
			"auth:login:fail:email-ip:" + clientIp + ":" + email,
			"auth:login:fail:email:" + email,
			"auth:login:fail:ip:" + clientIp
		);
	}
}

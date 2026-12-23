package shinhan.fibri.ieum.main.auth.service;

public interface LoginAttemptLimiter {

	/** 비밀번호를 확인하기 전에 시도 1회를 예약한다. 한도를 넘었으면 아무것도 늘리지 않고 false를 반환한다. */
	boolean tryAcquire(String email, String clientIp);

	/** 비밀번호가 맞았을 때 예약한 시도를 되돌린다. 결과적으로 실패한 시도만 한도에 남는다. */
	void releaseSuccessful(String email, String clientIp);
}

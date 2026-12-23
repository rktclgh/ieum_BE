package shinhan.fibri.ieum.main.question.service;

public interface QuestionRateLimiter {

	boolean tryAcquireCreation(Long userId);

	boolean tryAcquireRegeneration(Long userId);
}

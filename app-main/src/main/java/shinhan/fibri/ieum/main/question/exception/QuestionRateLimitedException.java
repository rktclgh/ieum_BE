package shinhan.fibri.ieum.main.question.exception;

public class QuestionRateLimitedException extends RuntimeException {

	public QuestionRateLimitedException() {
		super("Too many question requests. Please try again later");
	}
}

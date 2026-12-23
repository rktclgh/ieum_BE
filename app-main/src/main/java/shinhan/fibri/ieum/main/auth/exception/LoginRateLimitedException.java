package shinhan.fibri.ieum.main.auth.exception;

public class LoginRateLimitedException extends RuntimeException {

	public LoginRateLimitedException() {
		super("Too many login attempts. Please try again later");
	}
}

package shinhan.fibri.ieum.main.report.exception;

public class ReportRateLimitedException extends RuntimeException {

	public ReportRateLimitedException() {
		super("Too many reports. Please try again later");
	}
}

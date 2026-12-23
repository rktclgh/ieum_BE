package shinhan.fibri.ieum.main.report.service;

public interface ReportRateLimiter {

	boolean tryAcquire(Long userId);
}

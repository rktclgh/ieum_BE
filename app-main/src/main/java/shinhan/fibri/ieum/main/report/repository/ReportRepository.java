package shinhan.fibri.ieum.main.report.repository;

import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import shinhan.fibri.ieum.main.report.domain.Report;

public interface ReportRepository extends JpaRepository<Report, Long> {

	Optional<Report> findFirstByReporter_IdAndMessage_IdOrderByIdAsc(Long reporterId, Long messageId);
}

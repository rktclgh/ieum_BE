package shinhan.fibri.ieum.main.file.repository;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

/**
 * 콘텐츠·유저 정리 작업이 수집한 후보 파일 중 더 이상 어디서도 참조되지 않는 것만 지운다.
 *
 * <p>참조가 남은 파일을 지우면 다른 사람의 이미지가 사라지고, 이미지 전용 메시지는
 * {@code image_file_id}가 NULL로 바뀌며 messages CHECK 제약을 위반해 정리 트랜잭션 전체가 롤백된다.
 * 호출자는 자신의 트랜잭션 안에서 참조 row를 먼저 지운 뒤 호출하고, 반환된 키만 S3에서 삭제해야 한다.
 */
public final class UnreferencedFileDeleter {

	private static final int BATCH_SIZE = 1_000;

	private final NamedParameterJdbcTemplate jdbc;

	public UnreferencedFileDeleter(NamedParameterJdbcTemplate jdbc) {
		this.jdbc = jdbc;
	}

	/** 실제로 삭제한 파일의 S3 키만 반환한다. */
	public List<String> delete(List<UUID> fileIds) {
		List<String> deletedS3Keys = new ArrayList<>();
		for (int from = 0; from < fileIds.size(); from += BATCH_SIZE) {
			int to = Math.min(from + BATCH_SIZE, fileIds.size());
			MapSqlParameterSource params = new MapSqlParameterSource("fileIds", fileIds.subList(from, to));
			lock(params);
			deletedS3Keys.addAll(deleteBatch(params));
		}
		return deletedS3Keys;
	}

	// 파일 row를 먼저 잠가 새 참조(FK KEY SHARE)를 막는다. 참조 검사는 잠금 이후의 새 스냅샷으로 실행되므로,
	// 검사와 삭제 사이에 커밋된 메시지 때문에 CHECK 제약이 깨지는 일이 없다.
	private void lock(MapSqlParameterSource params) {
		jdbc.query(
			"SELECT file_id FROM files WHERE file_id IN (:fileIds) ORDER BY file_id FOR UPDATE",
			params,
			(rs, rowNum) -> rs.getObject("file_id")
		);
	}

	private List<String> deleteBatch(MapSqlParameterSource params) {
		return jdbc.query(
			"""
				DELETE FROM files f
				 WHERE f.file_id IN (:fileIds)
				   AND NOT EXISTS (SELECT 1 FROM question_images qi WHERE qi.file_id = f.file_id)
				   AND NOT EXISTS (SELECT 1 FROM answer_images ai WHERE ai.file_id = f.file_id)
				   AND NOT EXISTS (
				    SELECT 1
				      FROM meetings m
				     WHERE m.image_file_id = f.file_id
				        OR m.thumbnail_file_id = f.file_id
				   )
				   AND NOT EXISTS (SELECT 1 FROM messages msg WHERE msg.image_file_id = f.file_id)
				   AND NOT EXISTS (SELECT 1 FROM users u WHERE u.profile_file_id = f.file_id)
				 RETURNING f.s3_key
				""",
			params,
			(rs, rowNum) -> rs.getString("s3_key")
		);
	}
}

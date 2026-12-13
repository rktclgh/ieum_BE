// 루트는 애그리게이터 역할만 한다. 실제 코드/의존성은 각 하위 모듈에 있다.
//   common    : 엔티티·Repository·DTO 등 공용 코드 (라이브러리, 실행 불가)
//   app-main  : EC2-1 배포용 — 핵심 REST API + WebSocket + SSE
//   app-ai    : EC2-2 배포용 — AI 전용
plugins {
	id("org.springframework.boot") version "4.1.3" apply false
	id("io.spring.dependency-management") version "1.1.7" apply false
}

allprojects {
	group = "shinhan.fibri"
	version = "0.0.1-SNAPSHOT"

	// 보안 패치: Spring Boot BOM 이 아직 취약 버전을 관리하는 라이브러리만 버전 프로퍼티로 덮어쓴다.
	// Spring Boot 를 올릴 때 BOM 기본값이 이 값 이상이 되면 해당 줄을 지운다.
	extra["tomcat.version"] = "11.0.30" // 2026-11-19 공개 Tomcat CVE 묶음 (>= 11.0.29), Boot 4.1.3 BOM 은 11.0.27

	// 동작 보존: Hibernate 7.4.8+ (HHH-20806) 는 `x.user.id` 같은 to-one id 비교에도 User 의
	// @SQLRestriction("deleted_at IS NULL") 를 적용해 users 를 inner join 한다. 그러면 채팅·친구·알림 쿼리가
	// 탈퇴 회원 행을 조용히 빼기 시작한다. 그 쿼리들을 검토하기 전까지 그 직전 패치로 고정한다.
	// 지우려면 FriendshipRepositoryIntegrationTest 등 users 테이블 없이 도는 테스트도 같이 손봐야 한다.
	extra["hibernate.version"] = "7.4.7.Final" // Boot 4.1.3 BOM 은 7.4.15.Final

	repositories {
		mavenCentral()
	}
}

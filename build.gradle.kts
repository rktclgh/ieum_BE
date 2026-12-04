// 루트는 애그리게이터 역할만 한다. 실제 코드/의존성은 각 하위 모듈에 있다.
//   common    : 엔티티·Repository·DTO 등 공용 코드 (라이브러리, 실행 불가)
//   app-main  : EC2-1 배포용 — 핵심 REST API + WebSocket + SSE
//   app-ai    : EC2-2 배포용 — AI 전용
plugins {
	id("org.springframework.boot") version "4.0.10" apply false
	id("io.spring.dependency-management") version "1.1.7" apply false
}

allprojects {
	group = "shinhan.fibri"
	version = "0.0.1-SNAPSHOT"

	// 보안 패치: Spring Boot 4.0.x BOM 이 아직 취약 버전을 관리하는 라이브러리만 버전 프로퍼티로 덮어쓴다.
	// Spring Boot 를 올릴 때 BOM 기본값이 이 값 이상이 되면 해당 줄을 지운다.
	extra["rabbit-amqp-client.version"] = "5.37.1" // GHSA-68mj-5wr7-6fgg 외 (>= 5.36.1)
	extra["httpclient5.version"] = "5.6.5" // GHSA-hjcp-jmpx-g3qm
	extra["httpcore5.version"] = "5.4.4" // GHSA-hf6x-8p5f-cgmf, GHSA-v3jc-474w-2wm6

	repositories {
		mavenCentral()
	}
}

plugins {
	java
	id("org.springframework.boot")
	id("io.spring.dependency-management")
}

java {
	toolchain {
		languageVersion = JavaLanguageVersion.of(21)
	}
}

// 실행 가능한 bootJar 만 남기고 plain jar 는 끈다 → 도커 COPY 시 jar 하나로 명확해진다.
tasks.jar { enabled = false }
tasks.bootJar { archiveFileName.set("app-ai.jar") }

dependencies {
	implementation(project(":common"))

	implementation("org.springframework.boot:spring-boot-starter-webmvc")
	implementation("org.springframework.boot:spring-boot-starter-actuator")
	implementation("org.springframework.boot:spring-boot-starter-jdbc")
	implementation("org.springframework.boot:spring-boot-starter-validation")
	implementation(platform("org.springframework.ai:spring-ai-bom:2.0.0"))
	implementation("org.springframework.ai:spring-ai-starter-model-bedrock-converse")
	implementation("com.google.genai:google-genai:1.56.0")
	implementation("org.springdoc:springdoc-openapi-starter-webmvc-ui:3.0.2")
	runtimeOnly("org.postgresql:postgresql")
	// RabbitMQ AI job dispatch (spec.md §4.1) — app-main 과 동일 토폴로지 선언 + 컨슈머
	implementation("org.springframework.boot:spring-boot-starter-amqp")

	compileOnly("org.projectlombok:lombok")
	developmentOnly("org.springframework.boot:spring-boot-devtools")
	annotationProcessor("org.projectlombok:lombok")

	testImplementation("org.springframework.boot:spring-boot-starter-test")
	testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
	testImplementation(testFixtures(project(":common")))
	testImplementation("org.testcontainers:testcontainers-junit-jupiter:2.0.5")
	testImplementation("org.testcontainers:testcontainers-postgresql:2.0.5")
	testImplementation("org.testcontainers:testcontainers-rabbitmq:2.0.5")
	testImplementation("org.springframework.boot:spring-boot-starter-amqp-test")
	testImplementation("org.postgresql:postgresql")
	testRuntimeOnly("org.junit.platform:junit-platform-launcher")
	testCompileOnly("org.projectlombok:lombok")
	testAnnotationProcessor("org.projectlombok:lombok")

	constraints {
		// google-genai 등이 전이로 끌어오는 guava 33.4.0-jre 보안 패치 (GHSA-xxph-c9ww-hj94)
		implementation("com.google.guava:guava:33.7.2-jre")
	}
}

tasks.withType<Test> {
	useJUnitPlatform()
}

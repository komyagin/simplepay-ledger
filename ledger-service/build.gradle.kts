plugins {
    java
    id("org.springframework.boot")
    id("io.spring.dependency-management")
}

dependencies {
    implementation(project(":common-events"))
    implementation(project(":common-security"))

    implementation("org.springframework.boot:spring-boot-starter-web")
    implementation("org.springframework.boot:spring-boot-starter-security")
    implementation("org.springframework.boot:spring-boot-starter-data-jpa")
    implementation("org.springframework.boot:spring-boot-starter-validation")
    implementation("org.springframework.boot:spring-boot-starter-actuator")
    implementation("org.springframework.boot:spring-boot-starter-data-redis")
    implementation("org.springframework.boot:spring-boot-starter-kafka")
    implementation("io.micrometer:micrometer-registry-prometheus")

    implementation("io.jsonwebtoken:jjwt-api:0.12.6")
    runtimeOnly("io.jsonwebtoken:jjwt-impl:0.12.6")
    runtimeOnly("io.jsonwebtoken:jjwt-gson:0.12.6")

    // Spring Boot 4 no longer pulls jackson-databind in through the web starter,
    // so the outbox serializer declares it explicitly. jsr310 is needed for
    // Instant: without it Jackson silently refuses the payload at runtime, which
    // is a considerably worse failure than a compile error here.
    implementation("com.fasterxml.jackson.core:jackson-databind")
    implementation("com.fasterxml.jackson.datatype:jackson-datatype-jsr310")

    runtimeOnly("org.postgresql:postgresql")

    testImplementation("org.springframework.boot:spring-boot-starter-test")
    // Boot 4 moved MockMvc's autoconfiguration out of spring-boot-test-autoconfigure
    // into its own module. Without this, @AutoConfigureMockMvc simply does not
    // resolve, and the error ("package ... does not exist") points at a package
    // name that no longer exists anywhere.
    testImplementation("org.springframework.boot:spring-boot-webmvc-test")
    // Testcontainers drives a real PostgreSQL: the two guarantees worth testing
    // are a JPA @Version conflict and a database UNIQUE index, and neither can
    // be shown against a mock or an in-memory database that does not reproduce
    // Postgres' constraint behaviour under concurrency.
    // Spring Boot 4 no longer manages the Testcontainers version, so the BOM is
    // explicit; without it Gradle fails with "Could not find
    // org.testcontainers:postgresql:" - an empty version, which reads like a
    // missing artifact and sends you looking in the wrong place.
    testImplementation(platform("org.testcontainers:testcontainers-bom:1.21.3"))
    testImplementation("org.springframework.boot:spring-boot-testcontainers")
    testImplementation("org.testcontainers:testcontainers")
    testImplementation("org.testcontainers:postgresql")
    testImplementation("org.testcontainers:junit-jupiter")
}

plugins {
    java
    id("io.spring.dependency-management")
}

// No application is built here: this module exists to run both services against
// real infrastructure in one JVM. The Spring Boot plugin is deliberately absent,
// so the BOM has to be imported by hand - the other modules get it implicitly from
// the Boot plugin, and here there is nothing to imply it.
dependencyManagement {
    imports {
        mavenBom("org.springframework.boot:spring-boot-dependencies:4.0.0")
    }
}

dependencies {
    // The plain jars, not the boot jars: the test starts the applications
    // in-process, so it needs their classes on the classpath, not their fat jars.
    testImplementation(project(":ledger-service"))
    testImplementation(project(":analytics-service"))
    testImplementation(project(":common-events"))
    testImplementation(project(":common-security"))

    testImplementation(platform("org.testcontainers:testcontainers-bom:1.21.3"))
    testImplementation("org.testcontainers:testcontainers")
    testImplementation("org.testcontainers:postgresql")
    testImplementation("org.testcontainers:kafka")
    testImplementation("org.testcontainers:junit-jupiter")

    testImplementation("org.springframework.boot:spring-boot-starter-test")
    // SpringApplicationBuilder lives in spring-boot itself, which starter-test does
    // not bring in. Without this the test compiles against nothing it needs.
    testImplementation("org.springframework.boot:spring-boot-starter")
    testImplementation("org.yaml:snakeyaml")

    testImplementation("com.fasterxml.jackson.core:jackson-databind")
    testImplementation("com.fasterxml.jackson.datatype:jackson-datatype-jsr310")

    // The test mints its own token: it talks to the ledger over HTTP, and the only
    // thing the ledger requires is a token signed by a key it trusts. auth-service
    // is not part of this path and is not started.
    testImplementation("io.jsonwebtoken:jjwt-api:0.12.6")
    testRuntimeOnly("io.jsonwebtoken:jjwt-impl:0.12.6")
    testRuntimeOnly("io.jsonwebtoken:jjwt-gson:0.12.6")

    testRuntimeOnly("org.postgresql:postgresql")
    // Gradle 9 does not supply the JUnit Platform launcher; without it the test
    // process dies before any test runs, with an error about dependencies rather
    // than anything about the test itself. The version comes from the Boot BOM.
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.withType<Test> {
    // Gradle's default summary prints exception class names and no messages, which
    // turns "the address was unreachable" into "IOException at line 420". Failures
    // here are almost always about the environment, so the message is the whole
    // diagnosis and it has to reach the CI log rather than a local HTML report.
    testLogging {
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
        showExceptions = true
        showStandardStreams = true
    }
}

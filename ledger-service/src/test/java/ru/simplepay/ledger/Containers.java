package ru.simplepay.ledger;

import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;

/**
 * One PostgreSQL and one Redis for the whole test JVM.
 *
 * Declared here rather than as {@code @Container} fields on the test base class
 * on purpose. A static {@code @Container} field belongs to the class that
 * declares it, and the Testcontainers JUnit extension stops it when that first
 * test class finishes - every later class then fails to connect and reports a
 * confusing "Connection refused" long after the real problem. Starting them once
 * here and never stopping them is the documented singleton pattern, and it lets
 * all test classes share one Spring context instead of paying startup three
 * times.
 */
final class Containers {

    static final PostgreSQLContainer<?> POSTGRES =
            new PostgreSQLContainer<>("postgres:16-alpine");

    static final GenericContainer<?> REDIS =
            new GenericContainer<>("redis:7-alpine").withExposedPorts(6379);

    static {
        POSTGRES.start();
        REDIS.start();
    }

    private Containers() {
    }
}

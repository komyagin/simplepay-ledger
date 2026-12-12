package ru.simplepay.ledger;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * {@code @EnableScheduling} drives the outbox relay. Without it the poll method
 * is a perfectly ordinary public method that nothing ever calls, and events sit
 * in the outbox forever with no error anywhere to show for it.
 */
@SpringBootApplication
@EnableScheduling
public class LedgerServiceApplication {

    public static void main(String[] args) {
        SpringApplication.run(LedgerServiceApplication.class, args);
    }
}

package ru.simplepay.ledger.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Explicit ObjectMapper.
 *
 * Spring Boot 4 no longer contributes one by default, so injecting the "obvious"
 * bean fails at context startup with a message that points at whichever service
 * happened to ask first, not at the missing configuration. Declaring it here is
 * the same call KafkaConfig already makes for KafkaTemplate.
 *
 * JavaTimeModule is what lets Instant round-trip; without it the outbox payload
 * for a transaction would fail to serialize at runtime rather than at compile
 * time. Dates are written ISO-8601 rather than as epoch numbers so the payload
 * stays readable when someone inspects the table by hand.
 */
@Configuration
public class JsonConfig {

    @Bean
    public ObjectMapper objectMapper() {
        return new ObjectMapper()
                .registerModule(new JavaTimeModule())
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    }
}

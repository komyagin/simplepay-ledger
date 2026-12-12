package ru.simplepay.analytics.clickhouse;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

/**
 * Минималистичный клиент ClickHouse через HTTP-интерфейс (порт 8123).
 * Для учебного проекта драйвер не нужен: INSERT ... FORMAT JSONEachRow и SELECT ... FORMAT JSON.
 */
@Component
public class ClickHouseClient {

    private static final Logger log = LoggerFactory.getLogger(ClickHouseClient.class);

    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(5))
            .build();

    private final String baseUrl;
    private final String user;
    private final String password;

    public ClickHouseClient(
            @Value("${simplepay.clickhouse.url}") String url,
            @Value("${simplepay.clickhouse.database}") String database,
            @Value("${simplepay.clickhouse.user}") String user,
            @Value("${simplepay.clickhouse.password}") String password) {
        this.baseUrl = url + "/?database=" + database;
        this.user = user;
        this.password = password;
    }

    public void execute(String sql) {
        String response = request(sql);
        log.debug("ClickHouse execute: {} -> {}", sql, response);
    }

    public String query(String sql) {
        return request(sql);
    }

    private String request(String sql) {
        HttpRequest.Builder builder = HttpRequest.newBuilder()
                .uri(URI.create(baseUrl))
                .timeout(Duration.ofSeconds(10))
                .header("X-ClickHouse-User", user)
                .POST(HttpRequest.BodyPublishers.ofString(sql, StandardCharsets.UTF_8));
        if (password != null && !password.isBlank()) {
            builder.header("X-ClickHouse-Key", password);
        }
        try {
            HttpResponse<String> response = http.send(builder.build(), HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200) {
                throw new IllegalStateException("ClickHouse HTTP " + response.statusCode() + ": " + response.body());
            }
            return response.body();
        } catch (IOException e) {
            throw new IllegalStateException("Ошибка запроса к ClickHouse", e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Запрос к ClickHouse прерван", e);
        }
    }
}

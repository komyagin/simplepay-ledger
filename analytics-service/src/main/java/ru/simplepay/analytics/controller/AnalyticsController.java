package ru.simplepay.analytics.controller;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import ru.simplepay.analytics.clickhouse.ClickHouseClient;

/**
 * Аналитические выборки по транзакциям из ClickHouse.
 * Эндпоинты открыты — сервис считается внутренним (учебный проект).
 */
@RestController
@RequestMapping("/api/analytics")
public class AnalyticsController {

    private final ClickHouseClient clickHouse;

    public AnalyticsController(ClickHouseClient clickHouse) {
        this.clickHouse = clickHouse;
    }

    /**
     * Оборот и количество транзакций по дням.
     */
    @GetMapping("/daily")
    public String daily(@RequestParam(defaultValue = "7") int days) {
        return clickHouse.query("""
                SELECT toDate(created_at) AS day,
                       count() AS tx_count,
                       sum(amount) AS turnover
                FROM transactions FINAL
                WHERE created_at >= now() - INTERVAL %d DAY
                GROUP BY day
                ORDER BY day
                FORMAT JSON
                """.formatted(days));
    }

    /**
     * Топ счетов по обороту (исходящие переводы).
     */
    @GetMapping("/top-accounts")
    public String topAccounts(@RequestParam(defaultValue = "10") int limit) {
        return clickHouse.query("""
                SELECT from_account_id,
                       count() AS tx_count,
                       sum(amount) AS total_sent
                FROM transactions FINAL
                GROUP BY from_account_id
                ORDER BY total_sent DESC
                LIMIT %d
                FORMAT JSON
                """.formatted(limit));
    }

    /**
     * Общая сводка.
     */
    @GetMapping("/summary")
    public String summary() {
        return clickHouse.query("""
                SELECT count() AS total_tx,
                       sum(amount) AS total_turnover,
                       avg(amount) AS avg_amount,
                       max(amount) AS max_amount
                FROM transactions FINAL
                FORMAT JSON
                """);
    }
}

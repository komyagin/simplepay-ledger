package ru.simplepay.ledger.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;

/**
 * Balance cache where Redis is an optimisation, not a dependency.
 *
 * Every method swallows failures and logs instead. That is a deliberate trade,
 * and the write side is the reason it matters: eviction runs inside the transfer
 * transaction, so a Redis outage that was allowed to throw would roll back money
 * movement. Refusing to move money because a cache is unreachable is a much worse
 * failure than reporting a balance that is up to {@code ttl} stale, and the short
 * TTL is what bounds the staleness the other way.
 *
 * The read side gets the same treatment for a different reason: a corrupt or
 * unparseable cached value should cost a database read, not the request.
 *
 * What this does NOT do is keep working silently. Each failure is logged at warn
 * with the cause, because a cache that has been broken for a week turns into a
 * mystery load on Postgres, and the only clue would have been in the logs.
 */
@Component
public class BalanceCache {

    private static final Logger log = LoggerFactory.getLogger(BalanceCache.class);
    private static final String PREFIX = "balance:";

    private final StringRedisTemplate redis;
    private final Duration ttl;

    public BalanceCache(StringRedisTemplate redis,
                        @Value("${simplepay.redis.balance-cache-ttl-seconds:30}") long ttlSeconds) {
        this.redis = redis;
        this.ttl = Duration.ofSeconds(ttlSeconds);
    }

    /** Empty when absent, unreadable, or unparseable - the caller reads the database. */
    public Optional<BigDecimal> find(UUID accountId) {
        try {
            String value = redis.opsForValue().get(PREFIX + accountId);
            if (value == null) {
                return Optional.empty();
            }
            return Optional.of(new BigDecimal(value));
        } catch (RuntimeException e) {
            log.warn("Balance cache read failed for {}, reading from the database: {}",
                    accountId, e.toString());
            return Optional.empty();
        }
    }

    public void put(UUID accountId, BigDecimal balance) {
        try {
            redis.opsForValue().set(PREFIX + accountId, balance.toPlainString(), ttl);
        } catch (RuntimeException e) {
            log.warn("Balance cache write failed for {}: {}", accountId, e.toString());
        }
    }

    public void evict(UUID accountId) {
        try {
            redis.delete(PREFIX + accountId);
        } catch (RuntimeException e) {
            // The entry survives until the TTL expires. Bounded staleness is the
            // accepted cost; a rolled-back transfer is not.
            log.warn("Balance cache eviction failed for {}, the value may be stale for up to {}s: {}",
                    accountId, ttl.toSeconds(), e.toString());
        }
    }
}

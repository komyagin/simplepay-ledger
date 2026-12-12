package ru.simplepay.ledger;

import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import ru.simplepay.ledger.service.BalanceCache;

import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * The cache's failure behaviour, tested without Spring because none of it depends
 * on a container: the whole point is what happens when Redis is not reachable,
 * and a real Redis that is up cannot show that.
 *
 * The assertions are "does not throw", which looks weak until you remember where
 * eviction is called from - inside the transfer transaction. A throw here is a
 * rolled-back payment.
 */
class BalanceCacheTest {

    @SuppressWarnings("unchecked")
    private StringRedisTemplate failingRedis() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        when(redis.opsForValue()).thenThrow(new RuntimeException("Unable to connect to Redis"));
        when(redis.delete(anyString())).thenThrow(new RuntimeException("Unable to connect to Redis"));
        return redis;
    }

    @Test
    void aFailedReadLooksLikeACacheMiss() {
        BalanceCache cache = new BalanceCache(failingRedis(), 30);

        assertThat(cache.find(UUID.randomUUID())).isEqualTo(Optional.empty());
    }

    @Test
    void aFailedWriteIsNotPropagated() {
        BalanceCache cache = new BalanceCache(failingRedis(), 30);

        assertThatCode(() -> cache.put(UUID.randomUUID(), new BigDecimal("10.00")))
                .doesNotThrowAnyException();
    }

    @Test
    void aFailedEvictionIsNotPropagated() {
        // The case that matters: this runs inside the transfer transaction, so a
        // propagated exception would roll back money movement over a cache outage.
        BalanceCache cache = new BalanceCache(failingRedis(), 30);

        assertThatCode(() -> cache.evict(UUID.randomUUID()))
                .doesNotThrowAnyException();
    }

    @Test
    void anUnparseableCachedValueFallsBackInsteadOfCorruptingTheResponse() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> values = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(values);
        when(values.get(anyString())).thenReturn("not-a-number");

        BalanceCache cache = new BalanceCache(redis, 30);

        assertThat(cache.find(UUID.randomUUID()))
                .as("a corrupt entry must cost a database read, not the request")
                .isEmpty();
    }

    @Test
    void aCachedValueIsReturned() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        @SuppressWarnings("unchecked")
        ValueOperations<String, String> values = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(values);
        when(values.get(anyString())).thenReturn("42.50");

        BalanceCache cache = new BalanceCache(redis, 30);

        assertThat(cache.find(UUID.randomUUID()))
                .contains(new BigDecimal("42.50"));
    }
}

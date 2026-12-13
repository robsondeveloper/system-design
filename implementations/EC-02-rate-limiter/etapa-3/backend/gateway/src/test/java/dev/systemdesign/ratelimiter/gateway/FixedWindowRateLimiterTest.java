package dev.systemdesign.ratelimiter.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Duration;
import org.junit.jupiter.api.Test;

/** O algoritmo em memória (Etapa 2): o contrato de {@link FixedWindowAlgorithmTest} e a limpeza do mapa. */
class FixedWindowRateLimiterTest extends FixedWindowAlgorithmTest {

    @Override
    RateLimiter create(int limit, Duration window, Clock clock) {
        return new FixedWindowRateLimiter(limit, window, clock);
    }

    @Test
    void expiredWindowsAreEvicted() {
        limiter.tryAcquire("user:a");
        limiter.tryAcquire("user:b");
        clock.set(MINUTE.plusSeconds(61));
        limiter.tryAcquire("user:c");

        assertThat(limiter.evictExpired()).isEqualTo(2);
        assertThat(limiter.trackedClients()).isEqualTo(1);
    }
}

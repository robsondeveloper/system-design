package dev.systemdesign.ratelimiter.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Duration;
import org.junit.jupiter.api.Test;

/** O algoritmo em memória (Etapa 2): o contrato de {@link SlidingWindowLogAlgorithmTest} e a limpeza do mapa. */
class SlidingWindowLogRateLimiterTest extends SlidingWindowLogAlgorithmTest {

    @Override
    RateLimiter create(int limit, Duration window, Clock clock) {
        return new SlidingWindowLogRateLimiter(limit, window, clock);
    }

    @Test
    void logsWhoseNewestEntryLeftTheWindowAreEvicted() {
        limiter.tryAcquire("user:a");                  // :00
        clock.set(MINUTE.plusSeconds(30));
        limiter.tryAcquire("user:b");                  // :30
        clock.set(MINUTE.plusSeconds(60));

        assertThat(limiter.evictExpired()).isEqualTo(1);
        assertThat(limiter.trackedClients()).isEqualTo(1);
    }

    @Test
    void timestampLogKeepsOrderWhenItWrapsAndGrows() {
        var log = new SlidingWindowLogRateLimiter.TimestampLog();
        for (long t = 1; t <= 3; t++) log.add(t);
        log.dropUpTo(2);                               // sobra 3, com head no meio do array
        for (long t = 4; t <= 20; t++) log.add(t);     // dá a volta no array e cresce duas vezes

        assertThat(log.size()).isEqualTo(18);
        assertThat(log.oldest()).isEqualTo(3);
        assertThat(log.newest()).isEqualTo(20);
        log.dropUpTo(19);
        assertThat(log.size()).isEqualTo(1);
        assertThat(log.oldest()).isEqualTo(20);
    }
}

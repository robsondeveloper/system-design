package dev.systemdesign.ratelimiter.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/** O algoritmo sozinho, com relógio controlado. */
class FixedWindowRateLimiterTest {

    // 12:34:00 em ponto: início de uma janela de 60 s.
    static final Instant MINUTE = Instant.parse("2026-12-12T12:34:00Z");

    final MutableClock clock = new MutableClock(MINUTE);
    final FixedWindowRateLimiter limiter = new FixedWindowRateLimiter(10, Duration.ofSeconds(60), clock);

    @Test
    void allowsUpToTheLimitThenRejects() {
        for (int i = 1; i <= 10; i++) {
            var decision = limiter.tryAcquire("user:a");
            assertThat(decision.allowed()).as("requisição %d", i).isTrue();
            assertThat(decision.remaining()).isEqualTo(10 - i);
        }
        var eleventh = limiter.tryAcquire("user:a");
        assertThat(eleventh.allowed()).isFalse();
        assertThat(eleventh.remaining()).isZero();
    }

    @Test
    void resetIsTheEndOfTheClockMinuteAndRetryAfterCountsTheSecondsUntilThen() {
        clock.set(MINUTE.plusMillis(15_400)); // 12:34:15.4
        for (int i = 0; i < 10; i++) {
            limiter.tryAcquire("user:a");
        }
        var rejected = limiter.tryAcquire("user:a");

        assertThat(rejected.resetEpochSeconds()).isEqualTo(MINUTE.plusSeconds(60).getEpochSecond());
        // faltam 44,6 s; arredonda para cima, senão o cliente volta cedo demais
        assertThat(rejected.retryAfterSeconds()).isEqualTo(45);
    }

    @Test
    void retryAfterIsNeverZero() {
        clock.set(MINUTE.plusMillis(59_999));
        for (int i = 0; i < 10; i++) {
            limiter.tryAcquire("user:a");
        }
        assertThat(limiter.tryAcquire("user:a").retryAfterSeconds()).isEqualTo(1);
    }

    @Test
    void counterResetsWhenTheClockEntersTheNextMinute() {
        for (int i = 0; i < 11; i++) {
            limiter.tryAcquire("user:a");
        }
        assertThat(limiter.tryAcquire("user:a").allowed()).isFalse();

        clock.set(MINUTE.plusSeconds(60));
        var decision = limiter.tryAcquire("user:a");
        assertThat(decision.allowed()).isTrue();
        assertThat(decision.remaining()).isEqualTo(9);
    }

    /**
     * O defeito do fixed window (Experimento 2): 10 no segundo 59 e 10 no segundo 00 passam
     * todas. São 20 requisições em 1 segundo com limite de 10 por minuto. A Etapa 2 resolve.
     */
    @Test
    void windowEdgeLetsTwiceTheLimitThroughInOneSecond() {
        int allowed = 0;
        clock.set(MINUTE.plusMillis(59_500)); // 12:34:59.5
        for (int i = 0; i < 10; i++) {
            if (limiter.tryAcquire("user:a").allowed()) allowed++;
        }
        clock.set(MINUTE.plusMillis(60_200)); // 12:35:00.2
        for (int i = 0; i < 10; i++) {
            if (limiter.tryAcquire("user:a").allowed()) allowed++;
        }
        assertThat(allowed).isEqualTo(20);
    }

    @Test
    void clientsHaveIndependentCounters() {
        for (int i = 0; i < 10; i++) {
            limiter.tryAcquire("user:a");
        }
        assertThat(limiter.tryAcquire("user:a").allowed()).isFalse();
        assertThat(limiter.tryAcquire("user:b").allowed()).isTrue();
        assertThat(limiter.tryAcquire("ip:10.0.0.1").allowed()).isTrue();
    }

    /** Numa JVM, o compute() torna o check-and-increment atômico: nem uma a mais passa. */
    @Test
    void concurrentRequestsFromOneClientNeverExceedTheLimit() throws Exception {
        var big = new FixedWindowRateLimiter(100, Duration.ofSeconds(60), clock);
        var allowed = new AtomicInteger();
        var start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(32)) {
            for (int i = 0; i < 5_000; i++) {
                pool.submit(() -> {
                    start.await();
                    if (big.tryAcquire("user:a").allowed()) allowed.incrementAndGet();
                    return null;
                });
            }
            start.countDown();
        }
        assertThat(allowed).hasValue(100);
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

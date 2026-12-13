package dev.systemdesign.ratelimiter.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Sliding window log com relógio controlado. Limite 10 em 60 s. */
// Contrato do algoritmo: roda contra a memória (SlidingWindowLogRateLimiterTest) e contra o Redis (RedisSlidingWindowLogTest).
abstract class SlidingWindowLogAlgorithmTest {

    static final Instant MINUTE = Instant.parse("2026-12-12T12:34:00Z");

    final MutableClock clock = new MutableClock(MINUTE);
    RateLimiter limiter;

    /** A implementação sob teste: em memória ou no Redis. */
    abstract RateLimiter create(int limit, Duration window, Clock clock);

    @BeforeEach
    void createLimiter() {
        limiter = create(10, Duration.ofSeconds(60), clock);
    }

    @Test
    void allowsUpToTheLimitThenRejects() {
        for (int i = 1; i <= 10; i++) {
            var decision = limiter.tryAcquire("user:a");
            assertThat(decision.allowed()).as("requisição %d", i).isTrue();
            assertThat(decision.remaining()).isEqualTo(10 - i);
        }
        assertThat(limiter.tryAcquire("user:a").allowed()).isFalse();
    }

    /** A borda do fixed window não existe: a janela anda com o tempo. */
    @Test
    void windowEdgeLetsOnlyTheLimitThrough() {
        int allowed = 0;
        clock.set(MINUTE.plusMillis(59_500));
        for (int i = 0; i < 10; i++) {
            if (limiter.tryAcquire("user:a").allowed()) allowed++;
        }
        clock.set(MINUTE.plusMillis(60_200));
        for (int i = 0; i < 10; i++) {
            if (limiter.tryAcquire("user:a").allowed()) allowed++;
        }
        assertThat(allowed).isEqualTo(10);
    }

    /** Cada requisição sai da janela exatamente 60 s depois de entrar, e libera um lugar. */
    @Test
    void slotsComeBackOneByOneSixtySecondsAfterEachRequest() {
        for (int i = 0; i < 10; i++) {
            clock.set(MINUTE.plusSeconds(i));          // uma por segundo: :00, :01, ..., :09
            limiter.tryAcquire("user:a");
        }
        clock.set(MINUTE.plusSeconds(59));
        assertThat(limiter.tryAcquire("user:a").allowed()).isFalse();

        clock.set(MINUTE.plusMillis(60_000));        // a de :00 completou 60 s: está fora (t > now − 60 s)
        assertThat(limiter.tryAcquire("user:a").allowed()).isTrue();
        assertThat(limiter.tryAcquire("user:a").allowed()).isFalse(); // a de :01 ainda está dentro

        clock.set(MINUTE.plusSeconds(61));
        assertThat(limiter.tryAcquire("user:a").allowed()).isTrue();
    }

    /** Retry-After: até o mais antigo sair. Reset: até o mais novo sair. */
    @Test
    void retryAfterAndResetComeFromTheLog() {
        clock.set(MINUTE.plusSeconds(10));
        limiter.tryAcquire("user:a");                  // o mais antigo, às :10
        clock.set(MINUTE.plusSeconds(30));
        for (int i = 0; i < 9; i++) {
            limiter.tryAcquire("user:a");              // nove às :30
        }
        clock.set(MINUTE.plusMillis(45_300));
        var rejected = limiter.tryAcquire("user:a");

        assertThat(rejected.allowed()).isFalse();
        assertThat(rejected.retryAfterSeconds()).isEqualTo(25); // :10 + 60 = 1:10; faltam 24,7 s
        assertThat(rejected.resetEpochSeconds()).isEqualTo(MINUTE.plusSeconds(90).getEpochSecond());
    }

    @Test
    void rejectedRequestsAreNotLogged() {
        for (int i = 0; i < 10; i++) {
            limiter.tryAcquire("user:a");             // :00
        }
        clock.set(MINUTE.plusSeconds(30));
        for (int i = 0; i < 1_000; i++) {
            limiter.tryAcquire("user:a");             // insistência às :30, toda rejeitada
        }
        clock.set(MINUTE.plusSeconds(60));
        // Se as rejeitadas entrassem no log, o cliente só voltaria a passar às 1:30.
        assertThat(limiter.tryAcquire("user:a").allowed()).isTrue();
    }

    @Test
    void concurrentRequestsFromOneClientNeverExceedTheLimit() throws Exception {
        var big = create(100, Duration.ofSeconds(60), clock);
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

}

package dev.systemdesign.ratelimiter.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/** Sliding window log com relógio controlado. Limite 10 em 60 s. */
class SlidingWindowLogRateLimiterTest {

    static final Instant MINUTE = Instant.parse("2026-12-12T12:34:00Z");

    final MutableClock clock = new MutableClock(MINUTE);
    final SlidingWindowLogRateLimiter limiter = new SlidingWindowLogRateLimiter(10, Duration.ofSeconds(60), clock);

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
        var big = new SlidingWindowLogRateLimiter(100, Duration.ofSeconds(60), clock);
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

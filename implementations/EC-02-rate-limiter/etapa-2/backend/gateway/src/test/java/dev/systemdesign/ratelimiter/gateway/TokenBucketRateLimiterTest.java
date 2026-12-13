package dev.systemdesign.ratelimiter.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/** Token bucket com relógio controlado. Capacidade 10, uma ficha a cada 6 s (10/min). */
class TokenBucketRateLimiterTest {

    static final Instant MINUTE = Instant.parse("2026-12-12T12:34:00Z");
    static final double TEN_PER_MINUTE = 10 / 60.0;

    final MutableClock clock = new MutableClock(MINUTE);
    final TokenBucketRateLimiter limiter = new TokenBucketRateLimiter(10, TEN_PER_MINUTE, clock);

    @Test
    void newClientStartsWithAFullBucketAndCanSpendItAtOnce() {
        for (int i = 1; i <= 10; i++) {
            var decision = limiter.tryAcquire("user:a");
            assertThat(decision.allowed()).as("requisição %d", i).isTrue();
            assertThat(decision.remaining()).isEqualTo(10 - i);
        }
        assertThat(limiter.tryAcquire("user:a").allowed()).isFalse();
    }

    @Test
    void refillIsContinuousOneTokenEverySixSeconds() {
        drain("user:a");

        clock.advance(Duration.ofMillis(5_999));
        assertThat(limiter.tryAcquire("user:a").allowed()).isFalse();
        clock.advance(Duration.ofMillis(1));           // 6 s desde o esvaziamento: uma ficha
        assertThat(limiter.tryAcquire("user:a").allowed()).isTrue();
        assertThat(limiter.tryAcquire("user:a").allowed()).isFalse();
    }

    /** Taxa sustentada: quem não para fica em ~10 por minuto, depois da rajada inicial. */
    @Test
    void sustainedRateIsTheRefillRate() {
        drain("user:a");
        int allowed = 0;
        for (int ms = 0; ms < 60_000; ms += 100) {     // 600 tentativas em 1 minuto
            clock.advance(Duration.ofMillis(100));
            if (limiter.tryAcquire("user:a").allowed()) allowed++;
        }
        assertThat(allowed).isEqualTo(10);
    }

    @Test
    void bucketNeverHoldsMoreThanItsCapacity() {
        clock.advance(Duration.ofHours(5));            // parado muito tempo
        assertThat(limiter.tryAcquire("user:a").remaining()).isEqualTo(9);
    }

    /**
     * Na borda, com capacidade = limite, passam 10: a rajada é a do balde, não 2 × o limite.
     * Quanto passa depende da capacidade, não de onde caiu a virada do minuto.
     */
    @Test
    void windowEdgeIsLimitedByTheCapacity() {
        assertThat(edge(limiter)).isEqualTo(10);
        var bigBurst = new TokenBucketRateLimiter(20, TEN_PER_MINUTE, clock);
        assertThat(edge(bigBurst)).isEqualTo(20);
    }

    /** Retry-After: até a próxima ficha. Reset: até o balde encher. */
    @Test
    void retryAfterAndResetComeFromTheTokenCount() {
        drain("user:a");
        clock.advance(Duration.ofMillis(2_500));       // 0,4167 ficha
        var rejected = limiter.tryAcquire("user:a");

        assertThat(rejected.allowed()).isFalse();
        assertThat(rejected.retryAfterSeconds()).isEqualTo(4); // faltam 3,5 s para 1 ficha
        // faltam 9,5833 fichas × 6 s = 57,5 s para encher
        long now = clock.instant().toEpochMilli();
        assertThat(rejected.resetEpochSeconds()).isEqualTo(Math.ceilDiv(now + 57_500, 1000));
    }

    @Test
    void capacityAndRateAreIndependent() {
        // Rajada grande, taxa baixa: 50 de uma vez, depois 1 por minuto.
        var limiter = new TokenBucketRateLimiter(50, 1 / 60.0, clock);
        for (int i = 0; i < 50; i++) {
            assertThat(limiter.tryAcquire("user:a").allowed()).isTrue();
        }
        clock.advance(Duration.ofSeconds(59));
        assertThat(limiter.tryAcquire("user:a").allowed()).isFalse();
        clock.advance(Duration.ofSeconds(1));
        assertThat(limiter.tryAcquire("user:a").allowed()).isTrue();
    }

    @Test
    void concurrentRequestsFromOneClientNeverExceedTheCapacity() throws Exception {
        var big = new TokenBucketRateLimiter(100, 100 / 60.0, clock);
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

    /** Balde que já teria enchido é igual a balde nenhum: pode sair do mapa. */
    @Test
    void bucketsThatWouldBeFullAreEvicted() {
        limiter.tryAcquire("user:a");                  // gasta 1: enche de novo em 6 s
        drain("user:b");                               // gasta 10: enche em 60 s
        clock.advance(Duration.ofSeconds(6));

        assertThat(limiter.evictExpired()).isEqualTo(1);
        assertThat(limiter.trackedClients()).isEqualTo(1);
    }

    private void drain(String client) {
        for (int i = 0; i < 10; i++) {
            limiter.tryAcquire(client);
        }
    }

    private int edge(TokenBucketRateLimiter limiter) {
        String client = "edge-" + System.nanoTime();
        int allowed = 0;
        clock.set(MINUTE.plusMillis(59_500));
        for (int i = 0; i < 10; i++) {
            if (limiter.tryAcquire(client).allowed()) allowed++;
        }
        clock.set(MINUTE.plusMillis(60_200));
        for (int i = 0; i < 10; i++) {
            if (limiter.tryAcquire(client).allowed()) allowed++;
        }
        return allowed;
    }
}

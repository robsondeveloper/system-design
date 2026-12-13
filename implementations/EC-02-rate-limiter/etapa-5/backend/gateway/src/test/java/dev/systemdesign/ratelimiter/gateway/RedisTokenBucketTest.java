package dev.systemdesign.ratelimiter.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import dev.systemdesign.ratelimiter.gateway.RedisTokenBucket.Decision;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * O token bucket no Redis (script Lua), com relógio controlado: o instante vai do gateway para o
 * script, e o teste o move à mão. Capacidade 10, uma ficha a cada 6 s (10/min).
 *
 * <p>É o contrato que a Etapa 3 rodava contra a memória e contra o Redis. As regras
 * {@code every-request} usam este script; as {@code periodic} cumprem o mesmo contrato com um
 * gateway só ({@link LocalSyncedBucketsTest}).
 */
class RedisTokenBucketTest {

    /** Um balde com capacidade e taxa fixas, como uma regra os fixa. */
    interface Limiter {
        Decision tryAcquire(String client);
    }

    static final Instant MINUTE = Instant.parse("2026-12-12T12:34:00Z");
    static final double TEN_PER_MINUTE = 10 / 60.0;

    final MutableClock clock = new MutableClock(MINUTE);
    Limiter limiter;

    static final RedisShards SHARDS = RedisSupport.shards(new SimpleMeterRegistry());

    Limiter create(int capacity, double refillPerSecond, Clock clock) {
        var bucket = new RedisTokenBucket(SHARDS, clock);
        return client -> bucket.tryAcquire("test", client, capacity, refillPerSecond);
    }

    @BeforeEach
    void createLimiter() {
        RedisSupport.flush(SHARDS);
        limiter = create(10, TEN_PER_MINUTE, clock);
    }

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
        var bigBurst = create(20, TEN_PER_MINUTE, clock);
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

    /**
     * Com vários gateways (ou threads), cada um lê o relógio e só depois chega ao estado: a
     * requisição de 6 s pode ser gravada antes da de 0 s. A atrasada não pode levar o "último
     * refill" de volta a 0, senão os 6 s seriam creditados duas vezes. Achado no Experimento 5 da Etapa 3.
     */
    @Test
    void outOfOrderTimestampsDoNotCreditTheSameRefillTwice() {
        drain("user:a");                               // t = 0: balde vazio
        clock.advance(Duration.ofSeconds(6));
        assertThat(limiter.tryAcquire("user:a").allowed()).isTrue();   // t = 6 s: a ficha que entrou

        clock.advance(Duration.ofSeconds(-6));         // uma requisição lida em t = 0 chega agora
        assertThat(limiter.tryAcquire("user:a").allowed()).isFalse();
        clock.advance(Duration.ofSeconds(6));          // de volta a t = 6 s: nenhuma ficha nova
        assertThat(limiter.tryAcquire("user:a").allowed()).isFalse();
    }

    @Test
    void capacityAndRateAreIndependent() {
        // Rajada grande, taxa baixa: 50 de uma vez, depois 1 por minuto.
        var limiter = create(50, 1 / 60.0, clock);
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
        var big = create(100, 100 / 60.0, clock);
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

    void drain(String client) {
        for (int i = 0; i < 10; i++) {
            limiter.tryAcquire(client);
        }
    }

    private int edge(Limiter limiter) {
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

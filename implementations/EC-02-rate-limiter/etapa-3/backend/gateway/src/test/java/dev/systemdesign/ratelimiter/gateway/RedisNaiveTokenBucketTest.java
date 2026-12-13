package dev.systemdesign.ratelimiter.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Experimento 5, determinístico: a race condition do GET → calcula → SET, e o script Lua que a
 * corrige. Sem o teste forçar a intercalação, a race existe mas aparece ou não conforme o
 * escalonamento das threads; com a barreira, ela acontece sempre.
 */
class RedisNaiveTokenBucketTest {

    final MutableClock clock = new MutableClock(Instant.parse("2026-12-12T12:34:00Z"));

    @BeforeEach
    void emptyRedis() {
        RedisSupport.flush();
    }

    /** Uma requisição por vez, o modo ingênuo acerta: a conta é a mesma da memória. */
    @Test
    void sequentialRequestsAreCountedCorrectly() {
        var limiter = new RedisNaiveTokenBucketRateLimiter(RedisSupport.redis(), 10, 10 / 60.0, clock);
        for (int i = 1; i <= 10; i++) {
            var decision = limiter.tryAcquire("user:a");
            assertThat(decision.allowed()).isTrue();
            assertThat(decision.remaining()).isEqualTo(10 - i);
        }
        var rejected = limiter.tryAcquire("user:a");
        assertThat(rejected.allowed()).isFalse();
        assertThat(rejected.retryAfterSeconds()).isEqualTo(6);

        clock.advance(Duration.ofSeconds(6));
        assertThat(limiter.tryAcquire("user:a").allowed()).isTrue();
        assertThat(limiter.roundTrips()).isEqualTo(12 * 3); // HMGET, HSET, PEXPIRE por decisão
    }

    /**
     * Balde com 1 ficha, duas requisições ao mesmo tempo. A barreira segura cada uma entre o
     * HMGET e o HSET até a outra também ter lido: as duas leem "1 ficha", as duas passam, e as
     * duas gravam "0". Capacidade 1, duas permitidas. Com N gateways (ou N threads de um), é o
     * que acontece sozinho sob rajada.
     */
    @Test
    void readThenWriteLetsTwoRequestsSpendTheSameToken() throws Exception {
        var limiter = new RedisNaiveTokenBucketRateLimiter(RedisSupport.redis(), 1, 1 / 60.0, clock);
        var bothRead = new CyclicBarrier(2);
        limiter.betweenReadAndWrite = () -> {
            try {
                bothRead.await(5, TimeUnit.SECONDS);
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        };

        assertThat(concurrently(2, limiter)).isEqualTo(2);
        // E o estado final diz que só uma ficha foi gasta: um dos gastos se perdeu (lost update).
        limiter.betweenReadAndWrite = () -> {};
        assertThat(limiter.tryAcquire("user:a").allowed()).isFalse();
    }

    /** O mesmo cenário com o script: não há "entre" para a outra requisição entrar. */
    @Test
    void luaScriptLetsOnlyOneThrough() throws Exception {
        var limiter = RedisLuaRateLimiter.tokenBucket(RedisSupport.redis(), 1, 1 / 60.0, clock);
        assertThat(concurrently(2, limiter)).isEqualTo(1);
        assertThat(limiter.roundTrips()).isEqualTo(2);
    }

    /** Quantas das {@code n} requisições simultâneas do mesmo cliente passaram. */
    private static int concurrently(int n, RateLimiter limiter) throws Exception {
        var allowed = new AtomicInteger();
        try (var pool = Executors.newFixedThreadPool(n)) {
            for (int i = 0; i < n; i++) {
                pool.submit(() -> {
                    if (limiter.tryAcquire("user:a").allowed()) allowed.incrementAndGet();
                    return null;
                });
            }
        }
        return allowed.get();
    }
}

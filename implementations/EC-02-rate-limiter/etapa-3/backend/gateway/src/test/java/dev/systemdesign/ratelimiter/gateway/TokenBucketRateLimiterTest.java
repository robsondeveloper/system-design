package dev.systemdesign.ratelimiter.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Duration;
import org.junit.jupiter.api.Test;

/** O algoritmo em memória (Etapa 2): o contrato de {@link TokenBucketAlgorithmTest} e a limpeza do mapa. */
class TokenBucketRateLimiterTest extends TokenBucketAlgorithmTest {

    @Override
    RateLimiter create(int capacity, double refillPerSecond, Clock clock) {
        return new TokenBucketRateLimiter(capacity, refillPerSecond, clock);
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
}

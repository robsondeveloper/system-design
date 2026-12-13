package dev.systemdesign.ratelimiter.gateway;

import java.time.Clock;
import java.time.Duration;
import org.junit.jupiter.api.BeforeEach;

/**
 * O mesmo contrato de {@link TokenBucketAlgorithmTest}, com o estado no Redis e a decisão no script Lua.
 * O relógio controlado continua valendo: o instante vai do gateway para o script.
 */
class RedisTokenBucketTest extends TokenBucketAlgorithmTest {

    @BeforeEach
    void emptyRedis() {
        RedisSupport.flush();
    }

    @Override
    RateLimiter create(int capacity, double refillPerSecond, Clock clock) {
        return RedisLuaRateLimiter.tokenBucket(RedisSupport.redis(), capacity, refillPerSecond, clock);
    }
}

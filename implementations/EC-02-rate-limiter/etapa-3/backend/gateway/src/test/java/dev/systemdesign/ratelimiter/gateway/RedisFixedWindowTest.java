package dev.systemdesign.ratelimiter.gateway;

import java.time.Clock;
import java.time.Duration;
import org.junit.jupiter.api.BeforeEach;

/**
 * O mesmo contrato de {@link FixedWindowAlgorithmTest}, com o estado no Redis e a decisão no script Lua.
 * O relógio controlado continua valendo: o instante vai do gateway para o script.
 */
class RedisFixedWindowTest extends FixedWindowAlgorithmTest {

    @BeforeEach
    void emptyRedis() {
        RedisSupport.flush();
    }

    @Override
    RateLimiter create(int limit, Duration window, Clock clock) {
        return RedisLuaRateLimiter.fixedWindow(RedisSupport.redis(), limit, window, clock);
    }
}

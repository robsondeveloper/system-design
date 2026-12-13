package dev.systemdesign.ratelimiter.gateway;

import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;

/** Os mesmos testes de API de {@link TokenBucketApiTest}, com o estado no Redis, no script Lua. */
@TestPropertySource(properties = "gateway.rate-limit.store=redis-lua")
class RedisLuaTokenBucketApiTest extends TokenBucketApiTest {

    @DynamicPropertySource
    static void redis(DynamicPropertyRegistry registry) {
        registry.add("spring.data.redis.host", RedisSupport::host);
        registry.add("spring.data.redis.port", RedisSupport::port);
    }

    @Override
    String store() {
        return "redis-lua";
    }
}

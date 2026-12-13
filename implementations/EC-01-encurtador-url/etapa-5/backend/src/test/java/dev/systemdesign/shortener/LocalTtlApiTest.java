package dev.systemdesign.shortener;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.TestPropertySource;

/**
 * Sem o aviso do pub/sub (perdido, ou {@code broadcast-invalidation=false}), quem tira o link
 * desativado do LRU local de uma instância é o {@code local-ttl}. Ele é o limite do pior caso.
 */
@TestPropertySource(properties = {
        "shortener.cache.broadcast-invalidation=false",
        "shortener.cache.local-ttl=1s",
})
class LocalTtlApiTest extends ApiTestSupport {

    @Autowired
    StringRedisTemplate redis;

    @Autowired
    JdbcClient jdbc;

    @Test
    void withoutTheBroadcastADisabledLinkStopsRedirectingAfterTheLocalTtl() throws InterruptedException {
        String longUrl = "https://example.com/" + UUID.randomUUID();
        String code = createLink(longUrl).code();
        client.get().uri("/" + code).exchange().expectStatus().isFound();

        // Outra instância desativa: banco e Redis certos, mas o aviso não chega a esta.
        jdbc.sql("UPDATE links SET disabled = true WHERE code = :c").param("c", code).update();
        redis.opsForValue().set("link:" + code, "D - " + longUrl);
        redis.convertAndSend(RedisLinkCache.INVALIDATION_CHANNEL, code); // ninguém escuta

        long start = System.nanoTime();
        int status;
        while ((status = redirectStatus(code)) == 302) {
            Thread.sleep(50);
        }
        long staleMs = (System.nanoTime() - start) / 1_000_000;

        assertThat(status).isEqualTo(410);
        // A cópia velha durou até o local-ttl (1 s, contado desde que foi guardada).
        assertThat(staleMs).isBetween(500L, 1_500L);
        System.out.printf("sem pub/sub: o link desativado redirecionou por mais %d ms (local-ttl = 1 s)%n", staleMs);
    }
}

package dev.systemdesign.shortener;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.test.context.TestPropertySource;

/** Sem o LRU local: cada clique consulta o Redis. Isola a camada Redis do cache-aside. */
@TestPropertySource(properties = "shortener.cache.local-size=0")
class RedisOnlyCacheApiTest extends ApiTestSupport {

    @Autowired
    StringRedisTemplate redis;

    @Test
    void twoHundredRedirectsAreOneDatabaseReadAndRedisHits() {
        String code = createLink("https://example.com/" + UUID.randomUUID()).code();
        double reads = metric("db_reads_total", "query=redirect");
        double hits = metric("cache_requests_total", "layer=redis", "result=hit");
        double misses = metric("cache_requests_total", "layer=redis", "result=miss");

        for (int i = 0; i < 200; i++) {
            client.get().uri("/" + code).exchange().expectStatus().isFound();
        }

        assertThat(metric("db_reads_total", "query=redirect") - reads).isEqualTo(1);
        assertThat(metric("cache_requests_total", "layer=redis", "result=miss") - misses).isEqualTo(1);
        assertThat(metric("cache_requests_total", "layer=redis", "result=hit") - hits).isEqualTo(199);
        assertThat(metric("cache_requests_total", "layer=local")).isZero();
    }

    // Sem LRU para segurar os retardatários, quem chega depois do líder terminar acha o código
    // no Redis, que o líder gravou antes de liberar os outros.
    @Test
    void concurrentRedirectsToAColdCodeReadTheDatabaseOnce() {
        String code = createLink("https://example.com/" + UUID.randomUUID()).code();
        double reads = metric("db_reads_total", "query=redirect");

        List<Integer> statuses = Concurrently.run(200, 50, i -> redirectStatus(code));

        assertThat(statuses).containsOnly(302);
        assertThat(metric("db_reads_total", "query=redirect") - reads).isEqualTo(1);
    }

    // O Redis é consultado antes do banco: um valor posto lá (como faria outra instância) é
    // servido sem tocar no Postgres, mesmo sem linha nenhuma na tabela. Por isso só a aplicação
    // escreve no cache, e sempre com o que acabou de ler do banco.
    @Test
    void redisIsConsultedBeforeTheDatabase() {
        redis.opsForValue().set("link:only1nR", "A - https://example.com/from-redis");
        double reads = metric("db_reads_total", "query=redirect");

        client.get().uri("/only1nR").exchange()
                .expectStatus().isFound()
                .expectHeader().location("https://example.com/from-redis");

        assertThat(metric("db_reads_total", "query=redirect") - reads).isZero();
    }
}

package dev.systemdesign.shortener;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;

/**
 * Critério de aceite com o Redis desligado: nada escuta na porta, e a conexão é recusada.
 * O app sobe, cria e redireciona pelo banco, e o /health continua UP.
 */
@Import(PostgresContainerConfiguration.class)
@TestPropertySource(properties = {
        "spring.data.redis.host=localhost",
        "spring.data.redis.port=1", // porta privilegiada, sem ninguém escutando: conexão recusada
})
class RedisUnreachableApiTest extends ApiClientSupport {

    @Test
    void createsAndRedirectsThroughTheDatabase() {
        String longUrl = "https://example.com/" + UUID.randomUUID();
        String code = createLink(longUrl).code();
        double errorsBefore = metric("cache_requests_total", "layer=redis", "result=error");
        double readsBefore = metric("db_reads_total", "query=redirect");

        long start = System.nanoTime();
        for (int i = 0; i < 50; i++) {
            client.get().uri("/" + code).exchange()
                    .expectStatus().isFound()
                    .expectHeader().location(longUrl);
        }
        long elapsedMs = Duration.ofNanos(System.nanoTime() - start).toMillis();

        // O LRU local (padrão: ligado) serve 49 dos 50 cliques; só o primeiro tenta o Redis.
        assertThat(metric("db_reads_total", "query=redirect") - readsBefore).isEqualTo(1);
        assertThat(metric("cache_requests_total", "layer=redis", "result=error") - errorsBefore).isEqualTo(1);
        System.out.printf("Redis inacessível: 50 redirects em %d ms%n", elapsedMs);
    }

    @Test
    void codesTheCacheNeverSawStillRedirect() {
        double errorsBefore = metric("cache_requests_total", "layer=redis", "result=error");
        for (int i = 0; i < 20; i++) {
            String longUrl = "https://example.com/" + UUID.randomUUID();
            String code = createLink(longUrl).code();
            client.get().uri("/" + code).exchange().expectStatus().isFound().expectHeader().location(longUrl);
        }
        assertThat(metric("cache_requests_total", "layer=redis", "result=error") - errorsBefore).isEqualTo(20);
    }

    // Com o Redis no /health, este 200 seria um 503, e um load balancer tiraria do ar uma
    // instância que serve todos os redirects.
    @Test
    void healthStaysUp() {
        client.get().uri("/health").exchange().expectStatus().isOk();
    }
}

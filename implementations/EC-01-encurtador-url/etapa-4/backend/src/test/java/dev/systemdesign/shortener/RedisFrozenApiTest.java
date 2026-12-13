package dev.systemdesign.shortener;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import org.testcontainers.DockerClientFactory;
import org.testcontainers.containers.GenericContainer;

/**
 * Critério de aceite: com o Redis parado, o redirect continua funcionando (RNF-04).
 *
 * <p>Este é o caso difícil: o Redis travado, não desligado. O container é pausado com
 * {@code docker pause}: a conexão TCP continua aberta e os comandos são aceitos, mas nenhuma
 * resposta volta. Sem timeout, cada redirect esperaria para sempre. O Redis desligado, que recusa
 * a conexão na hora, está em {@link RedisUnreachableApiTest}.
 *
 * <p>Redis próprio, para pausar sem afetar as outras classes, e sem o LRU local, para todo clique
 * passar pelo Redis.
 */
@Import(PostgresContainerConfiguration.class)
@TestPropertySource(properties = "shortener.cache.local-size=0")
class RedisFrozenApiTest extends ApiClientSupport {

    @TestConfiguration(proxyBeanMethods = false)
    static class OwnRedis {
        @Bean
        @ServiceConnection(name = "redis")
        GenericContainer<?> redisContainer() {
            return RedisContainers.create("64mb", "allkeys-lru");
        }
    }

    @Autowired
    @Qualifier("redisContainer") // o PostgreSQLContainer também é um GenericContainer
    GenericContainer<?> redis;

    @Test
    void redirectsKeepWorkingWhileRedisIsFrozenAndTheCacheComesBackAfterwards() throws Exception {
        String cachedUrl = "https://example.com/" + UUID.randomUUID();
        String cached = createLink(cachedUrl).code();
        client.get().uri("/" + cached).exchange().expectStatus().isFound(); // agora está no Redis
        double errorsBefore = metric("cache_requests_total", "layer=redis", "result=error");
        double readsBefore = metric("db_reads_total", "query=redirect");
        double writeErrorsBefore = metric("cache_writes_total", "result=error");

        var docker = DockerClientFactory.instance().client();
        docker.pauseContainerCmd(redis.getContainerId()).exec();
        long slowest;
        try {
            // Um link que estava no Redis e um criado com o Redis travado: os dois funcionam.
            String freshUrl = "https://example.com/" + UUID.randomUUID();
            String fresh = createLink(freshUrl).code();
            slowest = 0;
            for (int i = 0; i < 20; i++) {
                for (var link : new String[][] {{cached, cachedUrl}, {fresh, freshUrl}}) {
                    long start = System.nanoTime();
                    client.get().uri("/" + link[0]).exchange()
                            .expectStatus().isFound()
                            .expectHeader().location(link[1]);
                    slowest = Math.max(slowest, Duration.ofNanos(System.nanoTime() - start).toMillis());
                }
            }
        } finally {
            docker.unpauseContainerCmd(redis.getContainerId()).exec();
        }

        // Cada clique esperou o timeout do GET e foi ao banco.
        assertThat(metric("cache_requests_total", "layer=redis", "result=error") - errorsBefore).isEqualTo(40);
        assertThat(metric("db_reads_total", "query=redirect") - readsBefore).isEqualTo(40);
        // O SET não foi tentado depois de um GET que falhou: um timeout por requisição, não dois.
        assertThat(metric("cache_writes_total", "result=error") - writeErrorsBefore).isZero();
        // O timeout é de 20 ms; a margem cobre o resto do redirect e um teste em máquina carregada.
        System.out.printf("Redis travado: redirect mais lento levou %d ms%n", slowest);
        assertThat(slowest).isLessThan(1_000);

        // Despausado, o Redis volta a servir sem reiniciar nada no app.
        assertThat(eventuallyHitsRedis(cached)).isTrue();
    }

    private boolean eventuallyHitsRedis(String code) throws InterruptedException {
        for (int i = 0; i < 50; i++) {
            double hits = metric("cache_requests_total", "layer=redis", "result=hit");
            client.get().uri("/" + code).exchange().expectStatus().isFound();
            if (metric("cache_requests_total", "layer=redis", "result=hit") > hits) {
                return true;
            }
            Thread.sleep(100);
        }
        return false;
    }
}

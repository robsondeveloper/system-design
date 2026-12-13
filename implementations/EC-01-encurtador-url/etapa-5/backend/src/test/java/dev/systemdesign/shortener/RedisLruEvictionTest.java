package dev.systemdesign.shortener;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.testcontainers.containers.GenericContainer;

/** {@code allkeys-lru}, a política do compose: links populares ficam, links mortos saem. */
class RedisLruEvictionTest extends RedisMemoryLimitTestSupport {

    @TestConfiguration(proxyBeanMethods = false)
    static class LruRedis {
        @Bean
        @ServiceConnection(name = "redis")
        GenericContainer<?> redisContainer() {
            return RedisContainers.create(MAXMEMORY, "allkeys-lru");
        }
    }

    @Test
    void theViralLinkStaysAndColdLinksAreEvicted() throws Exception {
        double readsBefore = dbReads();

        for (int i = 1; i <= COLD_LINKS; i++) {
            assertThat(resolver.resolve(coldCode(i)).map(Link::longUrl)).contains(coldUrl(i));
            assertThat(resolver.resolve(HOT).map(Link::longUrl)).contains(HOT_URL);
        }

        long evicted = Long.parseLong(redisInfo().get("evicted_keys"));
        assertThat(evicted).as("o Redis precisou despejar chaves").isPositive();
        // Cada frio foi ao banco uma vez (ninguém o clicou de novo). O resto das leituras é do
        // link quente: 1 no primeiro clique e mais 1 a cada vez que o Redis o despejou.
        double hotReads = dbReads() - readsBefore - COLD_LINKS;
        // O LRU do Redis é aproximado: a cada despejo ele sorteia 5 chaves (maxmemory-samples),
        // guarda as mais ociosas num pool de candidatos e despeja a mais ociosa do pool. E o
        // relógio do LRU tem resolução de 1 s. Aqui os 3.000 links passam
        // em ~2 s, e o quente empata com os frios gravados no mesmo segundo: às vezes sai. Com
        // tráfego de verdade, os links mortos estão parados há horas, e o empate não acontece.
        // Com noeviction (RedisNoEvictionTest), o quente iria ao banco em todo clique.
        assertThat(hotReads).isBetween(1.0, 10.0);
        assertThat(inRedis(HOT)).isTrue();
        // Os primeiros frios, os menos recentes, foram os despejados; os últimos ainda estão lá.
        assertThat(inRedis(coldCode(1))).isFalse();
        assertThat(inRedis(coldCode(COLD_LINKS))).isTrue();
        // Despejar não é falhar: toda gravação foi aceita.
        assertThat(cacheWrites("error")).isZero();
        System.out.printf("allkeys-lru: %d chaves despejadas, %.0f leitura(s) do link quente no banco em %d cliques, "
                + "%s chaves no Redis, used_memory=%s%n",
                evicted, hotReads, COLD_LINKS, redis.execInContainer("redis-cli", "DBSIZE").getStdout().strip(),
                redisInfo().get("used_memory_human"));
    }
}

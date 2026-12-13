package dev.systemdesign.shortener;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.testcontainers.containers.GenericContainer;

/**
 * {@code noeviction}, o padrão do Redis: com a memória cheia, ele recusa as escritas ("OOM command
 * not allowed"). O cache congela com os primeiros links que entraram, vivos ou mortos, e um link
 * que viraliza depois nunca entra. Os redirects continuam certos, porque o cache não é a fonte da
 * verdade: só ficam mais lentos.
 */
class RedisNoEvictionTest extends RedisMemoryLimitTestSupport {

    @TestConfiguration(proxyBeanMethods = false)
    static class NoEvictionRedis {
        @Bean
        @ServiceConnection(name = "redis")
        GenericContainer<?> redisContainer() {
            return RedisContainers.create(MAXMEMORY, "noeviction");
        }
    }

    @Test
    void aFullCacheRefusesWritesButRedirectsStayCorrect() throws Exception {
        // Primeiro os frios enchem o cache; o link viral aparece depois.
        for (int i = 1; i <= COLD_LINKS; i++) {
            assertThat(resolver.resolve(coldCode(i)).map(Link::longUrl)).contains(coldUrl(i));
        }
        // O Redis recusa uma escrita quando o uso já passou do limite, não quando ela não cabe.
        // Logo depois de encher, o uso fica oscilando em volta do limite, e uma chave pequena às
        // vezes entra. Baixar o limite para menos que o uso atual simula o cache cheio há tempo.
        long used = Long.parseLong(redisInfo().get("used_memory"));
        redis.execInContainer("redis-cli", "CONFIG", "SET", "maxmemory", String.valueOf(used - 100_000));
        double readsBefore = dbReads();
        for (int i = 0; i < 100; i++) {
            assertThat(resolver.resolve(HOT).map(Link::longUrl)).contains(HOT_URL);
        }

        assertThat(cacheWrites("error")).as("o Redis recusou gravações").isPositive();
        assertThat(redisInfo().get("evicted_keys")).isEqualTo("0");
        // O link viral não coube: os 100 cliques foram ao banco. Com allkeys-lru seria 1.
        assertThat(inRedis(HOT)).isFalse();
        assertThat(dbReads() - readsBefore).isEqualTo(100);
        // E os primeiros frios, que ninguém mais clica, continuam ocupando a memória.
        assertThat(inRedis(coldCode(1))).isTrue();
    }
}

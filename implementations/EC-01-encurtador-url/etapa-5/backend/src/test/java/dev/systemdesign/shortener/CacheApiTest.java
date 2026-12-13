package dev.systemdesign.shortener;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * Configuração padrão da Etapa 3: LRU local → Redis → Postgres, com single flight.
 * Divide o contexto (Postgres e Redis) com {@link LinkApiTest}.
 */
class CacheApiTest extends ApiTestSupport {

    @Autowired
    StringRedisTemplate redis;

    // Critério de aceite e lab do curso: 200 requisições ao mesmo código geram 1 leitura no banco.
    // Na Etapa 2 eram 200.
    @Test
    void twoHundredRedirectsToTheSameCodeReadTheDatabaseOnce() {
        String longUrl = "https://example.com/lab/" + UUID.randomUUID();
        String code = createLink(longUrl).code();
        Snapshot before = snapshot();

        for (int i = 0; i < 200; i++) {
            client.get().uri("/" + code).exchange().expectStatus().isFound().expectHeader().location(longUrl);
        }

        Snapshot delta = snapshot().minus(before);
        assertThat(delta.dbReads).isEqualTo(1);
        // O primeiro clique erra as duas camadas; os 199 seguintes saem da memória do app,
        // e o Redis é consultado uma vez só.
        assertThat(delta.redisMisses).isEqualTo(1);
        assertThat(delta.redisHits).isZero();
        assertThat(delta.localHits).isEqualTo(199);
    }

    // O mesmo critério com os 200 cliques ao mesmo tempo, num link que acabou de ser criado: o
    // pior caso do cache-aside. Sem o single flight, cada requisição que errasse o cache antes de a
    // primeira terminar iria ao banco (cache stampede).
    @Test
    void twoHundredConcurrentRedirectsToAColdCodeReadTheDatabaseOnce() {
        String code = createLink("https://example.com/viral/" + UUID.randomUUID()).code();
        Snapshot before = snapshot();

        List<Integer> statuses = Concurrently.run(200, 50, i -> redirectStatus(code));

        assertThat(statuses).containsOnly(302);
        Snapshot delta = snapshot().minus(before);
        assertThat(delta.dbReads).isEqualTo(1);
        assertThat(delta.redisMisses).isEqualTo(1);
        System.out.printf("200 cliques simultâneos: %d leitura no banco, %d esperaram a carga de outra, %d do LRU%n",
                (long) delta.dbReads, (long) delta.coalesced, (long) delta.localHits);
    }

    // Cache-aside: o miss lê o banco e grava no Redis, para a próxima instância (Etapa 4) ou para
    // depois de o LRU local esquecer o código. Até a Etapa 4 a chave não tinha TTL; na Etapa 5 o
    // mapeamento pode mudar (desativação), e toda chave ganha o TTL máximo como limite do pior caso.
    @Test
    void aMissIsWrittenToRedisWithTheMaximumTtl() {
        String longUrl = "https://example.com/" + UUID.randomUUID();
        String code = createLink(longUrl).code();
        assertThat(redis.hasKey("link:" + code)).as("criar não escreve no cache").isFalse();

        client.get().uri("/" + code).exchange().expectStatus().isFound();

        assertThat(redis.opsForValue().get("link:" + code)).isEqualTo("A - " + longUrl);
        assertThat(redis.getExpire("link:" + code)).isBetween(3500L, 3600L); // redis-ttl: 1h
    }

    // "Não existe" não fica em cache: o código pode ser criado depois (os códigos saem embaralhados).
    @Test
    void notFoundIsNotCached() {
        Snapshot before = snapshot();

        client.get().uri("/ZZZZZZY").exchange().expectStatus().isNotFound();
        client.get().uri("/ZZZZZZY").exchange().expectStatus().isNotFound();

        assertThat(snapshot().minus(before).dbReads).isEqualTo(2);
        assertThat(redis.hasKey("link:ZZZZZZY")).isFalse();
    }

    @Test
    void metricsDescribeTheActiveCacheConfiguration() {
        assertThat(metric("shortener_config", "local_cache_size=1000", "redis_cache=true", "coalesce=true")).isEqualTo(1);
    }

    record Snapshot(double dbReads, double redisHits, double redisMisses, double localHits, double coalesced) {
        Snapshot minus(Snapshot o) {
            return new Snapshot(dbReads - o.dbReads, redisHits - o.redisHits, redisMisses - o.redisMisses,
                    localHits - o.localHits, coalesced - o.coalesced);
        }
    }

    Snapshot snapshot() {
        return new Snapshot(
                metric("db_reads_total", "query=redirect"),
                metric("cache_requests_total", "layer=redis", "result=hit"),
                metric("cache_requests_total", "layer=redis", "result=miss"),
                metric("cache_requests_total", "layer=local", "result=hit"),
                metric("cache_coalesced_total"));
    }
}

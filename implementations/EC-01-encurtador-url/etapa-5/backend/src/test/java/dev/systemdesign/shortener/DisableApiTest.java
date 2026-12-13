package dev.systemdesign.shortener;

import static org.assertj.core.api.Assertions.assertThat;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * RF-07: desativar um link. Marca no banco e invalida as três camadas: o LRU desta instância, o
 * Redis e o LRU das outras instâncias (pub/sub). Divide o contexto com {@link LinkApiTest}.
 *
 * <p>"Outra instância" é simulada fazendo à mão o que o {@link LinkService#disable} dela faria:
 * o UPDATE no banco, a marca no Redis e a publicação no canal.
 */
class DisableApiTest extends ApiTestSupport {

    @Autowired
    StringRedisTemplate redis;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    RedisMessageListenerContainer invalidations;

    @Test
    void aDisabledLinkReturns410EvenIfItWasCached() {
        String longUrl = "https://example.com/scam/" + UUID.randomUUID();
        String code = createLink(longUrl).code();
        client.get().uri("/" + code).exchange().expectStatus().isFound(); // no LRU local e no Redis

        client.delete().uri("/api/links/" + code).exchange().expectStatus().isNoContent();

        client.get().uri("/" + code).exchange().expectStatus().isEqualTo(410);
        // O Redis guarda a marca de desativado, não um buraco (ver RedisLinkCache.markDisabled).
        assertThat(redis.opsForValue().get("link:" + code)).isEqualTo("D - " + longUrl);
        assertThat(jdbc.sql("SELECT disabled FROM links WHERE code = :c").param("c", code).query(Boolean.class).single())
                .isTrue();
    }

    @Test
    void disablingIsIdempotentAndUnknownCodesReturn404() {
        String code = createLink("https://example.com/" + UUID.randomUUID()).code();

        client.delete().uri("/api/links/" + code).exchange().expectStatus().isNoContent();
        client.delete().uri("/api/links/" + code).exchange().expectStatus().isNoContent();
        client.delete().uri("/api/links/ZZZZZZX").exchange().expectStatus().isNotFound();
    }

    // Um link desativado que continua recebendo cliques (o golpe já espalhado) é servido do cache:
    // nem o 410 vai ao banco.
    @Test
    void clicksOnADisabledLinkDoNotReachTheDatabase() {
        String code = createLink("https://example.com/" + UUID.randomUUID()).code();
        client.delete().uri("/api/links/" + code).exchange().expectStatus().isNoContent();
        double readsBefore = metric("db_reads_total", "query=redirect");
        double recordedBefore = metric("clicks_recorded_total");

        for (int i = 0; i < 100; i++) {
            client.get().uri("/" + code).exchange().expectStatus().isEqualTo(410);
        }

        assertThat(metric("db_reads_total", "query=redirect") - readsBefore).isLessThanOrEqualTo(1);
        assertThat(metric("clicks_recorded_total")).as("410 não é clique").isEqualTo(recordedBefore);
    }

    // O problema que a invalidação resolve: mudar só o banco não basta. A cópia no LRU local
    // continua redirecionando para o golpe.
    @Test
    void changingOnlyTheDatabaseLeavesTheCachedCopyRedirecting() {
        String code = createLink("https://example.com/" + UUID.randomUUID()).code();
        client.get().uri("/" + code).exchange().expectStatus().isFound();

        jdbc.sql("UPDATE links SET disabled = true WHERE code = :c").param("c", code).update();

        client.get().uri("/" + code).exchange().expectStatus().isFound(); // ainda redireciona!
    }

    // A desativação feita por outra instância chega pelo pub/sub e apaga a cópia local desta.
    @Test
    void aDisableFromAnotherInstanceEvictsTheLocalCopy() throws InterruptedException {
        // A inscrição no canal é feita em segundo plano e pode levar uma nova tentativa (5 s) se a
        // primeira falhar com a JVM fria. O pub/sub não guarda mensagens: publicar antes seria
        // perder o aviso, e só o local-ttl tiraria a cópia (é o que LocalTtlApiTest mostra).
        for (int i = 0; i < 200 && !invalidations.isListening(); i++) {
            Thread.sleep(50);
        }
        assertThat(invalidations.isListening()).as("inscrito no canal de invalidação").isTrue();
        String longUrl = "https://example.com/" + UUID.randomUUID();
        String code = createLink(longUrl).code();
        client.get().uri("/" + code).exchange().expectStatus().isFound();
        double invalidationsBefore = metric("cache_invalidations_total", "layer=local");

        // A outra instância: banco, marca no Redis e aviso.
        jdbc.sql("UPDATE links SET disabled = true WHERE code = :c").param("c", code).update();
        redis.opsForValue().set("link:" + code, "D - " + longUrl);
        redis.convertAndSend(RedisLinkCache.INVALIDATION_CHANNEL, code);

        assertThat(eventuallyStatus(code, 410)).isTrue();
        assertThat(metric("cache_invalidations_total", "layer=local") - invalidationsBefore).isEqualTo(1);
    }

    // A corrida do cache-aside: um leitor leu o link ativo no banco antes da desativação e só grava
    // no Redis depois da marca. O SET NX do preenchimento encontra a marca e não sobrescreve.
    @Test
    void aLateFillDoesNotOverwriteTheDisabledMark() {
        var cache = new RedisLinkCache(redis, true, Duration.ofHours(1), new SimpleMeterRegistry());
        String longUrl = "https://example.com/" + UUID.randomUUID();
        Link active = new Link(longUrl, null, false);

        assertThat(cache.markDisabled("race001", active.asDisabled())).isTrue();
        cache.fill("race001", active, Instant.now()); // o leitor atrasado

        assertThat(redis.opsForValue().get("link:race001")).isEqualTo("D - " + longUrl);
    }

    @Test
    void statsShowTheDisabledState() {
        String code = createLink("https://example.com/" + UUID.randomUUID()).code();
        client.delete().uri("/api/links/" + code).exchange().expectStatus().isNoContent();

        client.get().uri("/api/links/" + code + "/stats").exchange()
                .expectStatus().isOk()
                .expectBody().jsonPath("$.state").isEqualTo("disabled");
    }

    private boolean eventuallyStatus(String code, int status) throws InterruptedException {
        for (int i = 0; i < 50; i++) {
            if (redirectStatus(code) == status) {
                return true;
            }
            Thread.sleep(50);
        }
        return false;
    }
}

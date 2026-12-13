package dev.systemdesign.shortener;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;

/** RF-05: expiração opcional por link. Divide o contexto com {@link LinkApiTest}. */
class ExpirationApiTest extends ApiTestSupport {

    @Autowired
    StringRedisTemplate redis;

    @Autowired
    JdbcClient jdbc;

    @Test
    void createsALinkWithAnExpirationAndReturnsIt() {
        Instant expiresAt = Instant.now().plus(Duration.ofDays(7)).truncatedTo(ChronoUnit.SECONDS);

        String body = createRaw("https://example.com/" + UUID.randomUUID(), expiresAt.toString());

        assertThat(body).contains("\"expires_at\":\"" + expiresAt + "\"");
    }

    @Test
    void aLinkWithoutExpirationOmitsTheField() {
        String body = createRaw("https://example.com/" + UUID.randomUUID(), null);
        assertThat(body).doesNotContain("expires_at");
    }

    @Test
    void rejectsAnExpirationInThePastOrMalformed() {
        for (String expiresAt : new String[] {Instant.now().minusSeconds(1).toString(), "amanhã", "2026-13-40"}) {
            client.post().uri("/api/links")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("url", "https://example.com/x", "expires_at", expiresAt))
                    .exchange()
                    .expectStatus().isBadRequest();
        }
    }

    @Test
    void anExpiredLinkReturns410() {
        String code = createLink("https://example.com/" + UUID.randomUUID()).code();
        jdbc.sql("UPDATE links SET expires_at = now() - interval '1 second' WHERE code = :code").param("code", code).update();

        client.get().uri("/" + code).exchange().expectStatus().isEqualTo(410);
    }

    // O caso que o EC pede cuidado: o link está em cache (LRU local e Redis) quando vence. A cópia
    // leva o expires_at, e a leitura confere o relógio: o 410 vem do cache, sem ir ao banco, e a
    // chave do Redis não vive além da expiração.
    @Test
    void aCachedLinkStopsRedirectingTheMomentItExpires() throws InterruptedException {
        Instant expiresAt = Instant.now().plusMillis(1500);
        String longUrl = "https://example.com/" + UUID.randomUUID();
        String code = codeOf(createRaw(longUrl, expiresAt.toString()));
        double readsBefore = metric("db_reads_total", "query=redirect");

        client.get().uri("/" + code).exchange().expectStatus().isFound().expectHeader().location(longUrl);
        long redisTtlMs = redis.getExpire("link:" + code, java.util.concurrent.TimeUnit.MILLISECONDS);
        assertThat(redisTtlMs).as("o TTL do Redis não passa da expiração").isBetween(1L, 1500L);

        Thread.sleep(Duration.between(Instant.now(), expiresAt).plusMillis(50));

        double expiredBefore = metric("redirects_total", "result=expired");
        for (int i = 0; i < 10; i++) {
            client.get().uri("/" + code).exchange().expectStatus().isEqualTo(410);
        }
        assertThat(metric("redirects_total", "result=expired") - expiredBefore).isEqualTo(10);
        // Uma leitura no banco no primeiro clique; os 410 saíram do LRU local.
        assertThat(metric("db_reads_total", "query=redirect") - readsBefore).isEqualTo(1);
    }

    @Test
    void clicksOnAnExpiredLinkAreNotCounted() {
        String code = createLink("https://example.com/" + UUID.randomUUID()).code();
        jdbc.sql("UPDATE links SET expires_at = now() - interval '1 second' WHERE code = :code").param("code", code).update();
        double recordedBefore = metric("clicks_recorded_total");

        client.get().uri("/" + code).exchange().expectStatus().isEqualTo(410);

        assertThat(metric("clicks_recorded_total")).isEqualTo(recordedBefore);
    }

    @Test
    void statsShowTheExpiration() {
        Instant expiresAt = Instant.now().plus(Duration.ofHours(1)).truncatedTo(ChronoUnit.SECONDS);
        String code = codeOf(createRaw("https://example.com/" + UUID.randomUUID(), expiresAt.toString()));

        client.get().uri("/api/links/" + code + "/stats").exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.expires_at").isEqualTo(expiresAt.toString())
                .jsonPath("$.state").isEqualTo("active");
    }

    private String createRaw(String url, String expiresAt) {
        Map<String, String> body = expiresAt == null ? Map.of("url", url) : Map.of("url", url, "expires_at", expiresAt);
        String response = client.post().uri("/api/links")
                .contentType(MediaType.APPLICATION_JSON)
                .body(body)
                .exchange()
                .expectStatus().isCreated()
                .expectBody(String.class)
                .returnResult()
                .getResponseBody();
        assertThat(response).isNotNull();
        return response;
    }

    private static String codeOf(String json) {
        var matcher = java.util.regex.Pattern.compile("\"code\":\"([0-9a-zA-Z]+)\"").matcher(json);
        assertThat(matcher.find()).isTrue();
        return matcher.group(1);
    }
}

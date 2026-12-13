package dev.systemdesign.ratelimiter.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.micrometer.metrics.test.autoconfigure.AutoConfigureMetrics;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.web.servlet.client.RestTestClient;

/**
 * Gateway inteiro numa porta aleatória, na frente de um upstream de mentira ({@link StubUpstream}),
 * com o Redis do Testcontainers. Regras de teste, menores que as do {@code rules.yml}:
 *
 * <ul>
 *   <li>{@code login} ({@code POST /api/login}): 5/min, every-request, fail-closed;</li>
 *   <li>{@code read-link} ({@code GET /api/links/{code}}): 10/min, como no lab do curso, e
 *       {@code periodic} (Etapa 5): com um gateway só, a cópia local dá as mesmas respostas que o
 *       Redis daria, e os testes de RF-03 a RF-05 valem sem mudança;</li>
 *   <li>{@code default} (o resto): 10/min, every-request.</li>
 * </ul>
 *
 * <p>O relógio é um {@link MutableClock}. Cada teste começa uma hora depois do anterior: os
 * baldes de um teste já estão cheios de novo no seguinte.
 */
@AutoConfigureMetrics
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "gateway.rate-limit.rules[0].name=login",
        "gateway.rate-limit.rules[0].method=POST",
        "gateway.rate-limit.rules[0].path=/api/login",
        "gateway.rate-limit.rules[0].capacity=5",
        "gateway.rate-limit.rules[0].sync=every-request",
        "gateway.rate-limit.rules[0].failure-mode=closed",
        "gateway.rate-limit.rules[1].name=read-link",
        "gateway.rate-limit.rules[1].method=GET",
        "gateway.rate-limit.rules[1].path=/api/links/{code}",
        "gateway.rate-limit.rules[1].capacity=10",
        "gateway.rate-limit.rules[1].sync=periodic",
        "gateway.rate-limit.rules[1].failure-mode=local",
        "gateway.rate-limit.default-rule.capacity=10",
        "gateway.rate-limit.default-rule.failure-mode=open",
        // O teste roda gateway, upstream, cliente e rajadas de 200 na mesma JVM: aqui os 50 ms
        // mediriam a máquina de teste, não o Redis. O timeout curto é testado no RedisOutageTest.
        "gateway.redis.timeout=2s",
        // Sem acertos em segundo plano: o relógio do teste fica parado e salta, e um acerto feito
        // no meio de um salto mudaria a conta. Os acertos são testados no LocalSyncedBucketsTest
        // (relógio e acertos à mão) e no ThreeGatewaysTest (de verdade).
        "gateway.rate-limit.sync-interval=1h"})
class GatewayApiTest {

    static final int LIMIT = 10;
    static final int LOGIN_LIMIT = 5;
    static final Instant START = Instant.parse("2026-12-12T12:00:00Z");

    static final MutableClock testClock = new MutableClock(START);
    static final AtomicInteger upstreamHits = StubUpstream.hits;

    @TestBean
    Clock clock;

    static Clock clock() {
        return testClock;
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("gateway.upstream-url", StubUpstream::url);
        registry.add("gateway.redis.shards", RedisSupport::shard);
    }

    @LocalServerPort
    int port;

    RestTestClient client;

    @BeforeEach
    void setUp() {
        client = RestTestClient.bindToServer().baseUrl("http://localhost:" + port).build();
        testClock.set(testClock.instant().plus(Duration.ofHours(1)));
    }

    // RF-01
    @Test
    void forwardsMethodPathQueryHeadersAndBodyToTheUpstream() {
        // URI pronta: com uri(String) o cliente de teste codificaria o % de novo (%2520).
        String echo = client.post().uri(URI.create("http://localhost:" + port + "/api/links?source=test&x=a%20b"))
                .header("X-User-Id", "forward-test")
                .contentType(MediaType.APPLICATION_JSON)
                .body("{\"url\":\"https://example.com\"}")
                .exchange()
                .expectStatus().isCreated()
                .expectHeader().valueEquals("X-Upstream", "stub")
                .expectBody(String.class).returnResult().getResponseBody();

        assertThat(echo).contains(
                "method=POST",
                "uri=/api/links?source=test&x=a%20b",
                "body={\"url\":\"https://example.com\"}",
                "user=forward-test",
                "forwarded-for=127.0.0.1");
    }

    // RF-01: o erro do upstream é repassado como veio
    @Test
    void upstreamErrorStatusIsPassedThrough() {
        client.get().uri("/status/404").header("X-User-Id", "error-test")
                .exchange()
                .expectStatus().isNotFound();
    }

    // RF-03 e RF-05
    @Test
    void allowsUpToTheLimitWithRateLimitHeadersOnEveryResponse() {
        for (int i = 1; i <= LIMIT; i++) {
            get("/api/links/abc", "headers-test")
                    .expectStatus().isOk()
                    .expectHeader().valueEquals("X-RateLimit-Limit", "10")
                    .expectHeader().valueEquals("X-RateLimit-Remaining", Integer.toString(LIMIT - i))
                    .expectHeader().valueEquals("X-RateLimit-Reset", Long.toString(expectedReset(i).getEpochSecond()));
        }
    }

    // RF-04: a 11ª recebe 429 com Retry-After e não chega ao upstream
    @Test
    void eleventhRequestGets429WithRetryAfterAndNeverReachesTheUpstream() {
        int hitsBefore = upstreamHits.get();
        for (int i = 0; i < LIMIT; i++) {
            get("/api/links/abc", "lab-test").expectStatus().isOk();
        }

        get("/api/links/abc", "lab-test")
                .expectStatus().isEqualTo(429)
                .expectHeader().valueEquals("Retry-After", Long.toString(expectedRetryAfter().toSeconds()))
                .expectHeader().valueEquals("X-RateLimit-Remaining", "0")
                .expectBody().jsonPath("$.error").isEqualTo("too_many_requests");

        assertThat(upstreamHits.get() - hitsBefore).isEqualTo(LIMIT);
    }

    @Test
    void clientPassesAgainWhenRetryAfterSaysSo() {
        for (int i = 0; i < LIMIT; i++) {
            get("/api/links/abc", "reset-test").expectStatus().isOk();
        }
        get("/api/links/abc", "reset-test").expectStatus().isEqualTo(429);

        // Volta a passar exatamente quando o Retry-After disse, nem um ms antes.
        testClock.set(now().plus(expectedRetryAfter()).minusMillis(1));
        get("/api/links/abc", "reset-test").expectStatus().isEqualTo(429);
        testClock.set(now().plusMillis(1));
        get("/api/links/abc", "reset-test").expectStatus().isOk();
    }

    // RF-02: por conta
    @Test
    void loggedUsersAreLimitedByAccount() {
        for (int i = 0; i < LIMIT; i++) {
            get("/api/links/abc", "alice").expectStatus().isOk();
        }
        get("/api/links/abc", "alice").expectStatus().isEqualTo(429);

        // mesmo IP (127.0.0.1), outra conta: contador próprio
        get("/api/links/abc", "bob").expectStatus().isOk();
        // mesmo IP, anônimo: também não foi afetado pela alice
        get("/api/links/abc", null).expectStatus().isOk();
    }

    // RF-02: por IP
    @Test
    void anonymousClientsAreLimitedByIp() {
        for (int i = 0; i < LIMIT; i++) {
            get("/api/links/abc", null).expectStatus().isOk();
        }
        get("/api/links/abc", null).expectStatus().isEqualTo(429);

        // forjar o X-Forwarded-For não muda o IP que o gateway enxerga
        client.get().uri("/api/links/abc").header("X-Forwarded-For", "203.0.113.7")
                .exchange()
                .expectStatus().isEqualTo(429);

        // o mesmo IP com conta tem outro contador
        get("/api/links/abc", "carol").expectStatus().isOk();
    }

    // Atômico no Redis (script Lua) também com rajada concorrente.
    @Test
    void concurrentBurstFromOneClientLetsExactlyTheLimitThrough() {
        int hitsBefore = upstreamHits.get();
        var http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/links/abc"))
                .header("X-User-Id", "burst-test").build();

        var responses = new ArrayList<CompletableFuture<HttpResponse<Void>>>();
        for (int i = 0; i < 200; i++) {
            responses.add(http.sendAsync(request, HttpResponse.BodyHandlers.discarding()));
        }
        long ok = responses.stream().map(CompletableFuture::join).filter(r -> r.statusCode() == 200).count();
        long tooMany = responses.stream().map(CompletableFuture::join).filter(r -> r.statusCode() == 429).count();

        assertThat(ok).isEqualTo(LIMIT);
        assertThat(tooMany).isEqualTo(200 - LIMIT);
        assertThat(upstreamHits.get() - hitsBefore).isEqualTo(LIMIT);
    }

    // RF-06: o login tem regra própria, mais restrita, e balde próprio
    @Test
    void loginHasItsOwnStricterLimitAndItsOwnBucket() {
        for (int i = 1; i <= LOGIN_LIMIT; i++) {
            login("brute-force")
                    .expectStatus().isCreated()
                    .expectHeader().valueEquals("X-RateLimit-Rule", "login")
                    .expectHeader().valueEquals("X-RateLimit-Limit", "5")
                    .expectHeader().valueEquals("X-RateLimit-Remaining", Integer.toString(LOGIN_LIMIT - i));
        }
        // 5/min: uma ficha a cada 12 s
        login("brute-force")
                .expectStatus().isEqualTo(429)
                .expectHeader().valueEquals("Retry-After", "12")
                .expectBody().jsonPath("$.rule").isEqualTo("login");

        // O mesmo cliente continua lendo: o balde de leitura não foi tocado pelos logins.
        get("/api/links/abc", "brute-force")
                .expectStatus().isOk()
                .expectHeader().valueEquals("X-RateLimit-Rule", "read-link")
                .expectHeader().valueEquals("X-RateLimit-Remaining", "9");
    }

    // RF-06: e o contrário, ler muito não gasta as tentativas de login
    @Test
    void exhaustingReadsDoesNotBlockLogin() {
        for (int i = 0; i < LIMIT; i++) {
            get("/api/links/abc", "reader").expectStatus().isOk();
        }
        get("/api/links/abc", "reader").expectStatus().isEqualTo(429);
        login("reader").expectStatus().isCreated()
                .expectHeader().valueEquals("X-RateLimit-Remaining", "4");
    }

    // RF-06: a regra casa por método e caminho; o resto cai na regra padrão
    @Test
    void routesWithoutARuleUseTheDefaultRule() {
        get("/api/login", "method-test").expectHeader().valueEquals("X-RateLimit-Rule", "default");
        get("/status/404", "method-test").expectHeader().valueEquals("X-RateLimit-Rule", "default")
                .expectHeader().valueEquals("X-RateLimit-Remaining", "8"); // o mesmo balde padrão
        client.post().uri("/api/links").header("X-User-Id", "method-test")
                .contentType(MediaType.APPLICATION_JSON).body("{}")
                .exchange()
                .expectHeader().valueEquals("X-RateLimit-Rule", "default")
                .expectHeader().valueEquals("X-RateLimit-Remaining", "7");
    }

    @Test
    void gatewayMetricsAreNotRateLimitedAndCountDecisionsPerRule() {
        for (int i = 0; i < LOGIN_LIMIT + 1; i++) {
            login("metrics-test");
        }
        for (int i = 0; i < 2 * LIMIT; i++) {
            String body = client.get().uri("/metrics").exchange()
                    .expectStatus().isOk()
                    .expectHeader().doesNotExist("X-RateLimit-Limit")
                    .expectBody(String.class).returnResult().getResponseBody();
            assertThat(body)
                    .contains("ratelimit_decisions_total{decision=\"allowed\",rule=\"login\",where=\"redis\"}")
                    .contains("ratelimit_decisions_total{decision=\"rejected\",rule=\"login\",where=\"redis\"}")
                    .contains("ratelimit_decisions_total{decision=\"rejected\",rule=\"login\",where=\"local\"}")
                    .contains("ratelimit_decisions_total{decision=\"fail-closed\",rule=\"login\",where=\"none\"} 0.0")
                    .contains("ratelimit_decisions_total{decision=\"allowed\",rule=\"read-link\",where=\"local\"}")
                    .doesNotContain("decision=\"fail-open\",rule=\"read-link\"")
                    .contains("ratelimit_decisions_total{decision=\"allowed\",rule=\"default\",where=\"redis\"}")
                    .contains("ratelimit_buckets_tracked{shard=")
                    .contains("ratelimit_redis_calls_total{op=\"acquire\",rule=\"login\"")
                    .contains("ratelimit_local_buckets")
                    .contains("ratelimit_blocked_clients")
                    .contains("ratelimit_sync_duration_seconds_count")
                    .contains("ratelimit_decision_duration_seconds_count{result=\"ok\",source=\"redis\"}")
                    .contains("ratelimit_decision_duration_seconds_count{result=\"ok\",source=\"local\"}");
        }
    }

    // Etapa 5: cliente bloqueado é recusado sem ir ao Redis, com o mesmo Retry-After que o Redis daria
    @Test
    void aBlockedClientIsRejectedLocallyUntilItsNextTokenArrives() {
        for (int i = 0; i < LOGIN_LIMIT; i++) {
            login("blocked-test").expectStatus().isCreated().expectHeader().valueEquals("X-RateLimit-Decided-By", "redis");
        }
        login("blocked-test").expectStatus().isEqualTo(429)
                .expectHeader().valueEquals("X-RateLimit-Decided-By", "redis")
                .expectHeader().valueEquals("Retry-After", "12");

        double callsBefore = redisCalls("acquire", "login");
        for (int i = 0; i < 20; i++) {
            login("blocked-test").expectStatus().isEqualTo(429)
                    .expectHeader().valueEquals("X-RateLimit-Decided-By", "local")
                    .expectHeader().valueEquals("X-RateLimit-Remaining", "0")
                    .expectHeader().valueEquals("Retry-After", "12");
        }
        testClock.advance(Duration.ofSeconds(5));
        login("blocked-test").expectStatus().isEqualTo(429).expectHeader().valueEquals("Retry-After", "7");
        assertThat(redisCalls("acquire", "login") - callsBefore).as("21 recusas, nenhuma ida ao Redis").isZero();

        // Exatamente quando a ficha entra, volta a perguntar ao Redis, e passa.
        testClock.advance(Duration.ofMillis(6_999));
        login("blocked-test").expectStatus().isEqualTo(429).expectHeader().valueEquals("X-RateLimit-Decided-By", "local");
        testClock.advance(Duration.ofMillis(1));
        login("blocked-test").expectStatus().isCreated().expectHeader().valueEquals("X-RateLimit-Decided-By", "redis");
    }

    // Etapa 5: a regra periodic decide no gateway; o Redis só é lido no primeiro contato
    @Test
    void aPeriodicRuleIsDecidedInTheGateway() {
        double firstContacts = redisCalls("first-contact", "read-link");
        for (int i = 0; i < LIMIT; i++) {
            get("/api/links/abc", "periodic-test").expectStatus().isOk()
                    .expectHeader().valueEquals("X-RateLimit-Decided-By", "local")
                    .expectHeader().doesNotExist("X-RateLimit-Degraded");
        }
        get("/api/links/abc", "periodic-test").expectStatus().isEqualTo(429)
                .expectHeader().valueEquals("X-RateLimit-Decided-By", "local");
        assertThat(redisCalls("first-contact", "read-link") - firstContacts).isEqualTo(1);
        assertThat(redisCalls("acquire", "read-link")).isZero();
    }

    /** Health continua UP com o Redis: e, mais importante, não depende dele (ver RedisOutageTest). */
    @Test
    void healthIsUp() {
        client.get().uri("/health").exchange().expectStatus().isOk()
                .expectBody().jsonPath("$.status").isEqualTo("UP");
    }

    /** X-RateLimit-Reset esperado depois de {@code requests} leituras no mesmo instante. */
    Instant expectedReset(int requests) {
        return now().plusSeconds(6L * requests); // cada ficha gasta leva 6 s para voltar
    }

    /** Retry-After esperado na 11ª leitura, feita no mesmo instante das 10 primeiras. */
    Duration expectedRetryAfter() {
        return Duration.ofSeconds(6); // a próxima ficha
    }

    @Autowired
    MeterRegistry registry;

    double redisCalls(String op, String rule) {
        return registry.find("ratelimit.redis.calls").tag("op", op).tag("rule", rule).counters().stream()
                .mapToDouble(Counter::count).sum();
    }

    static Instant now() {
        return testClock.instant();
    }

    private RestTestClient.ResponseSpec login(String userId) {
        return client.post().uri("/api/login").header("X-User-Id", userId)
                .contentType(MediaType.APPLICATION_JSON).body("{\"username\":\"u\",\"password\":\"p\"}")
                .exchange();
    }

    private RestTestClient.ResponseSpec get(String path, String userId) {
        var spec = client.get().uri(path);
        if (userId != null) {
            spec = spec.header("X-User-Id", userId);
        }
        return spec.exchange();
    }
}

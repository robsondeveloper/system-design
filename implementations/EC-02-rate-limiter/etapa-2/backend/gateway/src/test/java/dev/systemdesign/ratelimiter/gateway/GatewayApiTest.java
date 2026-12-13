package dev.systemdesign.ratelimiter.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.micrometer.metrics.test.autoconfigure.AutoConfigureMetrics;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.convention.TestBean;
import org.springframework.test.web.servlet.client.RestTestClient;

/**
 * Gateway inteiro numa porta aleatória, na frente de um upstream de mentira (o HttpServer do
 * JDK), com limite de 10/min como no lab do curso. Uma subclasse por algoritmo: os mesmos RFs
 * valem para os três, e só o que cada um calcula diferente (Reset, Retry-After, quando volta a
 * passar) fica nas subclasses.
 *
 * <p>O stub conta as requisições que recebe: é o que mostra que o excesso é barrado no gateway
 * e nunca chega ao upstream.
 *
 * <p>O relógio é um {@link MutableClock}. Cada teste começa num minuto novo, 15 s depois da
 * virada, então os contadores de um teste não vazam para o outro.
 */
@AutoConfigureMetrics
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "gateway.rate-limit.limit=10")
abstract class GatewayApiTest {

    static final int LIMIT = 10;
    static final Instant START = Instant.parse("2026-12-12T12:00:00Z");

    static final MutableClock testClock = new MutableClock(START);
    static final AtomicInteger upstreamHits = new AtomicInteger();
    static final HttpServer upstream = startUpstream();

    @TestBean
    Clock clock;

    static Clock clock() {
        return testClock;
    }

    @DynamicPropertySource
    static void upstreamUrl(DynamicPropertyRegistry registry) {
        registry.add("gateway.upstream-url", () -> "http://localhost:" + upstream.getAddress().getPort());
    }

    // O upstream não é parado num @AfterAll: as três subclasses dividem o mesmo servidor, e a
    // primeira a terminar o derrubaria para as outras. Ele morre com a JVM dos testes.

    @LocalServerPort
    int port;

    RestTestClient client;
    Instant windowStart;

    @BeforeEach
    void setUp() {
        client = RestTestClient.bindToServer().baseUrl("http://localhost:" + port).build();
        windowStart = testClock.instant().plus(Duration.ofHours(1));
        windowStart = windowStart.minusMillis(windowStart.toEpochMilli() % 60_000); // minuto cheio
        testClock.set(windowStart.plusSeconds(15));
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

    // A contagem em memória é exata num gateway só, mesmo com rajada concorrente.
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

    @Test
    void gatewayMetricsAreNotRateLimitedAndCountDecisions() {
        for (int i = 0; i < LIMIT + 1; i++) {
            get("/api/links/abc", "metrics-test");
        }
        for (int i = 0; i < 2 * LIMIT; i++) {
            String body = client.get().uri("/metrics").exchange()
                    .expectStatus().isOk()
                    .expectHeader().doesNotExist("X-RateLimit-Limit")
                    .expectBody(String.class).returnResult().getResponseBody();
            assertThat(body)
                    .contains("ratelimit_decisions_total{algorithm=\"" + algorithm() + "\",decision=\"allowed\"}")
                    .contains("ratelimit_decisions_total{algorithm=\"" + algorithm() + "\",decision=\"rejected\"}")
                    .contains("ratelimit_clients_tracked");
        }
    }

    /**
     * X-RateLimit-Reset esperado depois de {@code requests} requisições, todas no mesmo instante,
     * 15 s depois do início do minuto ({@link #windowStart} + 15 s).
     */
    abstract Instant expectedReset(int requests);

    /** Retry-After esperado na 11ª requisição, feita no mesmo instante das 10 primeiras. */
    abstract Duration expectedRetryAfter();

    /** O nome do algoritmo na config e no rótulo das métricas. */
    abstract String algorithm();

    static Instant now() {
        return testClock.instant();
    }

    private RestTestClient.ResponseSpec get(String path, String userId) {
        var spec = client.get().uri(path);
        if (userId != null) {
            spec = spec.header("X-User-Id", userId);
        }
        return spec.exchange();
    }

    /** Upstream de mentira: devolve um eco do que recebeu, e /status/{n} responde com n. */
    private static HttpServer startUpstream() {
        try {
            var server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
            server.createContext("/", exchange -> {
                upstreamHits.incrementAndGet();
                String path = exchange.getRequestURI().getRawPath();
                String query = exchange.getRequestURI().getRawQuery();
                int status = path.startsWith("/status/")
                        ? Integer.parseInt(path.substring("/status/".length()))
                        : "POST".equals(exchange.getRequestMethod()) ? 201 : 200;
                String echo = String.join("\n",
                        "method=" + exchange.getRequestMethod(),
                        "uri=" + path + (query == null ? "" : "?" + query),
                        "body=" + new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8),
                        "user=" + exchange.getRequestHeaders().getFirst("X-User-Id"),
                        "forwarded-for=" + exchange.getRequestHeaders().getFirst("X-Forwarded-For"));
                byte[] bytes = echo.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("X-Upstream", "stub");
                exchange.getResponseHeaders().add("Content-Type", "text/plain");
                exchange.sendResponseHeaders(status, bytes.length);
                exchange.getResponseBody().write(bytes);
                exchange.close();
            });
            server.start();
            return server;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}

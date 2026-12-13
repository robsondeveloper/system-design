package dev.systemdesign.ratelimiter.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import java.time.Duration;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.micrometer.metrics.test.autoconfigure.AutoConfigureMetrics;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.client.RestTestClient;
import io.micrometer.core.instrument.MeterRegistry;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * Critério de aceite da Etapa 4: com o Redis parado, a rota fail-open responde normalmente e a
 * fail-closed responde {@code 503}.
 *
 * <p>Com as regras do {@code rules.yml} de verdade (login fail-closed, leitura fail-open) e o
 * timeout de 50 ms do {@code application.yml}. O Redis é só deste teste, porque ele o trava e o
 * derruba: os dois jeitos de cair, na ordem.
 * <ol>
 *   <li>{@code docker pause}: o Redis trava com a conexão aberta. Só o timeout percebe.</li>
 *   <li>{@code docker unpause}: o gateway volta a limitar sozinho.</li>
 *   <li>{@code docker stop}: a conexão cai. O Lettuce recusa os comandos na hora (REJECT_COMMANDS).</li>
 * </ol>
 */
@AutoConfigureMetrics
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class RedisOutageTest {

    static final GenericContainer<?> REDIS = new GenericContainer<>(DockerImageName.parse("redis:8"))
            .withExposedPorts(6379)
            .withCommand("redis-server", "--save", "", "--appendonly", "no");

    static {
        REDIS.start();
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("gateway.upstream-url", StubUpstream::url);
        registry.add("spring.data.redis.host", REDIS::getHost);
        registry.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
    }

    @AfterAll
    static void stopRedis() {
        REDIS.stop();
    }

    @LocalServerPort
    int port;

    @Autowired
    MeterRegistry registry;

    RestTestClient client;

    @BeforeEach
    void setUp() {
        client = RestTestClient.bindToServer().baseUrl("http://localhost:" + port).build();
    }

    @Test
    @Order(1)
    void withRedisUpBothRoutesAreLimitedNormally() {
        login().expectStatus().isCreated()
                .expectHeader().valueEquals("X-RateLimit-Limit", "5")
                .expectHeader().doesNotExist("X-RateLimit-Degraded");
        read().expectStatus().isOk()
                .expectHeader().valueEquals("X-RateLimit-Limit", "10000");
    }

    @Test
    @Order(2)
    void redisFrozenFailOpenPassesFailClosedGets503AfterTheTimeout() {
        REDIS.getDockerClient().pauseContainerCmd(REDIS.getContainerId()).exec();
        try {
            int hitsBefore = StubUpstream.hits.get();

            // fail-open: o upstream responde, sem os headers que o limiter não sabe calcular
            long start = System.nanoTime();
            read().expectStatus().isOk()
                    .expectHeader().valueEquals("X-Upstream", "stub")
                    .expectHeader().valueEquals("X-RateLimit-Degraded", "fail-open")
                    .expectHeader().valueEquals("X-RateLimit-Rule", "read-link")
                    .expectHeader().doesNotExist("X-RateLimit-Remaining");
            Duration openTook = Duration.ofNanos(System.nanoTime() - start);

            // fail-closed: 503 com Retry-After, e o login nunca chega ao upstream
            start = System.nanoTime();
            login().expectStatus().isEqualTo(503)
                    .expectHeader().valueEquals("Retry-After", "5")
                    .expectHeader().doesNotExist("X-Upstream")
                    .expectBody().jsonPath("$.error").isEqualTo("rate_limiter_unavailable");
            Duration closedTook = Duration.ofNanos(System.nanoTime() - start);

            assertThat(StubUpstream.hits.get() - hitsBefore).as("só a leitura chegou ao upstream").isEqualTo(1);
            // Cada uma esperou o timeout (50 ms), e não os 2 s da Etapa 3. A folga de cima
            // cobre a máquina de teste ocupada.
            assertThat(openTook).isBetween(Duration.ofMillis(45), Duration.ofMillis(1_000));
            assertThat(closedTook).isBetween(Duration.ofMillis(45), Duration.ofMillis(1_000));
            assertThat(storeErrors("timeout")).isGreaterThanOrEqualTo(2);
            assertThat(decisions("login", "fail-closed")).isEqualTo(1);
            assertThat(decisions("read-link", "fail-open")).isEqualTo(1);
            // O gateway continua saudável: o health não depende do Redis.
            client.get().uri("/health").exchange().expectStatus().isOk();
        } finally {
            REDIS.getDockerClient().unpauseContainerCmd(REDIS.getContainerId()).exec();
        }
    }

    @Test
    @Order(3)
    void whenRedisComesBackTheLimitIsEnforcedAgain() {
        await().atMost(Duration.ofSeconds(5)).untilAsserted(() ->
                login().expectStatus().isCreated().expectHeader().exists("X-RateLimit-Remaining"));
    }

    @Test
    @Order(4)
    void redisStoppedConnectionLostFailsWithoutWaitingForTheTimeout() {
        REDIS.getDockerClient().stopContainerCmd(REDIS.getContainerId()).exec();

        // Logo depois do stop, o Lettuce ainda pode estar notando que a conexão caiu.
        await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> login().expectStatus().isEqualTo(503));
        read().expectStatus().isOk().expectHeader().valueEquals("X-RateLimit-Degraded", "fail-open");

        // Com a conexão caída, o comando é recusado na hora, sem esperar os 50 ms.
        double unavailableBefore = storeErrors("unavailable");
        long start = System.nanoTime();
        for (int i = 0; i < 20; i++) {
            login().expectStatus().isEqualTo(503);
        }
        Duration each = Duration.ofNanos(System.nanoTime() - start).dividedBy(20);
        assertThat(storeErrors("unavailable") - unavailableBefore).isEqualTo(20);
        assertThat(each).isLessThan(Duration.ofMillis(45));
    }

    private RestTestClient.ResponseSpec login() {
        return client.post().uri("/api/login").header("X-User-Id", "outage-test")
                .contentType(MediaType.APPLICATION_JSON).body("{\"username\":\"u\",\"password\":\"p\"}")
                .exchange();
    }

    private RestTestClient.ResponseSpec read() {
        return client.get().uri("/api/links/abc").header("X-User-Id", "outage-test").exchange();
    }

    private double storeErrors(String reason) {
        var counter = registry.find("ratelimit.store.errors").tag("reason", reason).counter();
        return counter == null ? 0 : counter.count();
    }

    private double decisions(String rule, String decision) {
        return registry.get("ratelimit.decisions").tag("rule", rule).tag("decision", decision).counter().count();
    }
}

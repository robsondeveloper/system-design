package dev.systemdesign.ratelimiter.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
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
import org.testcontainers.containers.GenericContainer;

/**
 * Critério de aceite da Etapa 4, agora com dois shards: com o Redis parado, a rota fail-open
 * responde normalmente e a fail-closed responde {@code 503}. E o que a Etapa 5 acrescenta:
 * <ul>
 *   <li>só os clientes do shard que caiu são afetados; os do outro shard nem percebem;</li>
 *   <li>a leitura ({@code periodic}, {@code failure-mode: local}) continua limitada pelo balde
 *       local, em vez de passar sem limite.</li>
 * </ul>
 *
 * <p>Com as regras do {@code rules.yml} de verdade e o timeout de 50 ms do {@code application.yml}.
 * Os dois Redis são só deste teste, porque ele trava e derruba um deles, na ordem:
 * {@code docker pause} (só o timeout percebe), {@code unpause} (volta sozinho), {@code docker stop}
 * (a conexão cai, e o Lettuce recusa os comandos na hora).
 */
@AutoConfigureMetrics
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class RedisOutageTest {

    // O shard 0 é o que cai; o 1 fica de pé o tempo todo.
    static final GenericContainer<?> FAILING = RedisSupport.start();
    static final GenericContainer<?> HEALTHY = RedisSupport.start();

    // Um cliente que mora em cada shard (hash do cliente % 2), achado por tentativa.
    static final String VICTIM = clientOnShard(0, "victim");
    static final String BYSTANDER = clientOnShard(1, "bystander");

    static String clientOnShard(int shard, String prefix) {
        for (int i = 0; ; i++) {
            if (RedisShards.index("user:" + prefix + "-" + i, 2) == shard) {
                return prefix + "-" + i;
            }
        }
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("gateway.upstream-url", StubUpstream::url);
        registry.add("gateway.redis.shards", () -> RedisSupport.address(FAILING) + "," + RedisSupport.address(HEALTHY));
    }

    @AfterAll
    static void stopRedis() {
        FAILING.stop();
        HEALTHY.stop();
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
        login(VICTIM).expectStatus().isCreated()
                .expectHeader().valueEquals("X-RateLimit-Limit", "5")
                .expectHeader().doesNotExist("X-RateLimit-Degraded");
        read(VICTIM).expectStatus().isOk()
                .expectHeader().valueEquals("X-RateLimit-Limit", "10000")
                .expectHeader().doesNotExist("X-RateLimit-Degraded");
    }

    @Test
    @Order(2)
    void redisFrozenOnlyTheClientsOfThatShardDegrade() {
        FAILING.getDockerClient().pauseContainerCmd(FAILING.getContainerId()).exec();
        try {
            int hitsBefore = StubUpstream.hits.get();

            // fail-closed: 503 com Retry-After depois do timeout, e o login nunca chega ao upstream
            long start = System.nanoTime();
            login(VICTIM).expectStatus().isEqualTo(503)
                    .expectHeader().valueEquals("Retry-After", "5")
                    .expectHeader().doesNotExist("X-Upstream")
                    .expectBody().jsonPath("$.error").isEqualTo("rate_limiter_unavailable");
            Duration closedTook = Duration.ofNanos(System.nanoTime() - start);
            // Cada uma esperou o timeout (50 ms), e não os 2 s da Etapa 3. A folga de cima
            // cobre a máquina de teste ocupada.
            assertThat(closedTook).isBetween(Duration.ofMillis(45), Duration.ofMillis(1_000));

            // local: a leitura passa, decidida pelo balde deste gateway, marcada como degradada
            read(VICTIM).expectStatus().isOk()
                    .expectHeader().valueEquals("X-Upstream", "stub")
                    .expectHeader().valueEquals("X-RateLimit-Degraded", "local")
                    .expectHeader().valueEquals("X-RateLimit-Decided-By", "local")
                    .expectHeader().exists("X-RateLimit-Remaining");

            // O cliente do outro shard não percebe nada.
            login(BYSTANDER).expectStatus().isCreated().expectHeader().doesNotExist("X-RateLimit-Degraded");
            read(BYSTANDER).expectStatus().isOk().expectHeader().doesNotExist("X-RateLimit-Degraded");

            assertThat(StubUpstream.hits.get() - hitsBefore).as("tudo menos o login da vítima").isEqualTo(3);
            assertThat(storeErrors("timeout")).isGreaterThanOrEqualTo(1);
            assertThat(decisions("login", "fail-closed")).isEqualTo(1);
            // O gateway continua saudável: o health não depende do Redis.
            client.get().uri("/health").exchange().expectStatus().isOk();
        } finally {
            FAILING.getDockerClient().unpauseContainerCmd(FAILING.getContainerId()).exec();
        }
    }

    @Test
    @Order(3)
    void whenRedisComesBackTheLimitIsEnforcedAgain() {
        await().atMost(Duration.ofSeconds(5)).untilAsserted(() ->
                login(VICTIM).expectStatus().isCreated().expectHeader().exists("X-RateLimit-Remaining"));
        await().atMost(Duration.ofSeconds(5)).untilAsserted(() ->
                read(VICTIM).expectStatus().isOk().expectHeader().doesNotExist("X-RateLimit-Degraded"));
    }

    @Test
    @Order(4)
    void redisStoppedConnectionLostFailsWithoutWaitingForTheTimeout() {
        FAILING.getDockerClient().stopContainerCmd(FAILING.getContainerId()).exec();

        // Logo depois do stop, o Lettuce ainda pode estar notando que a conexão caiu.
        await().atMost(Duration.ofSeconds(5)).untilAsserted(() -> login(VICTIM).expectStatus().isEqualTo(503));
        read(VICTIM).expectStatus().isOk().expectHeader().valueEquals("X-RateLimit-Degraded", "local");
        login(BYSTANDER).expectStatus().isCreated();

        // Com a conexão caída, o comando é recusado na hora, sem esperar os 50 ms.
        double unavailableBefore = storeErrors("unavailable");
        long start = System.nanoTime();
        for (int i = 0; i < 20; i++) {
            login(VICTIM).expectStatus().isEqualTo(503);
        }
        Duration each = Duration.ofNanos(System.nanoTime() - start).dividedBy(20);
        // O acerto em segundo plano também falha e conta: pelo menos as 20 do login.
        assertThat(storeErrors("unavailable") - unavailableBefore).isGreaterThanOrEqualTo(20);
        assertThat(each).isLessThan(Duration.ofMillis(45));
    }

    private RestTestClient.ResponseSpec login(String user) {
        return client.post().uri("/api/login").header("X-User-Id", user)
                .contentType(MediaType.APPLICATION_JSON).body("{\"username\":\"u\",\"password\":\"p\"}")
                .exchange();
    }

    private RestTestClient.ResponseSpec read(String user) {
        return client.get().uri("/api/links/abc").header("X-User-Id", user).exchange();
    }

    private double storeErrors(String reason) {
        return registry.find("ratelimit.store.errors").tag("reason", reason).counters().stream()
                .mapToDouble(Counter::count).sum();
    }

    private double decisions(String rule, String decision) {
        return registry.find("ratelimit.decisions").tag("rule", rule).tag("decision", decision).counters().stream()
                .mapToDouble(Counter::count).sum();
    }
}

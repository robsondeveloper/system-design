package dev.systemdesign.ratelimiter.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import dev.systemdesign.ratelimiter.gateway.RateLimitRule.FailureMode;
import dev.systemdesign.ratelimiter.gateway.RateLimitRule.Sync;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.util.pattern.PathPatternParser;
import org.testcontainers.containers.GenericContainer;

/**
 * Etapa 5: o contador local acertado com o Redis. Cada {@link LocalSyncedBuckets} faz o papel de
 * um gateway; três deles dividindo o Redis são os três gateways do compose. O relógio é um
 * {@link MutableClock}, e os acertos são chamados à mão ({@code syncNow}), sem o agendador:
 * o teste decide quando cada gateway fala com o Redis.
 *
 * <p>Regra de teste: capacidade 10, uma ficha a cada 6 s (10/min), a mesma do lab.
 */
class LocalSyncedBucketsTest {

    static final Instant START = Instant.parse("2026-12-12T12:00:00Z");
    static final Duration SYNC = Duration.ofMillis(200);
    static final RateLimitRule RULE = rule(10, 10);

    final MutableClock clock = new MutableClock(START);
    final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    final RedisShards shards = RedisSupport.shards(registry);
    final RedisTokenBucket redis = new RedisTokenBucket(shards, clock);

    @BeforeEach
    void cleanRedis() {
        RedisSupport.flush(shards);
    }

    @AfterEach
    void closeConnections() {
        shards.close();
    }

    @AfterAll
    static void closeDedicatedRedis() {
        if (dedicated != null) {
            dedicated.stop();
        }
    }

    LocalSyncedBuckets gateway() {
        return new LocalSyncedBuckets(redis, shards, clock, SYNC);
    }

    /** Um gateway sozinho dá as mesmas respostas que o script da Etapa 4 (RedisTokenBucketTest). */
    @Test
    void aSingleGatewayIsExact() {
        var gateway = gateway();
        for (int i = 1; i <= 10; i++) {
            var decision = gateway.tryAcquire(RULE, "user:a").decision();
            assertThat(decision.allowed()).as("requisição %d", i).isTrue();
            assertThat(decision.remaining()).isEqualTo(10 - i);
        }
        var rejected = gateway.tryAcquire(RULE, "user:a").decision();
        assertThat(rejected.allowed()).isFalse();
        assertThat(rejected.retryAfterSeconds()).isEqualTo(6);

        gateway.syncNow();                             // o acerto não muda a conta
        clock.advance(Duration.ofMillis(5_999));
        assertThat(gateway.tryAcquire(RULE, "user:a").decision().allowed()).isFalse();
        clock.advance(Duration.ofMillis(1));
        assertThat(gateway.tryAcquire(RULE, "user:a").decision().allowed()).isTrue();
    }

    /**
     * O ponto da etapa: o cliente frequente custa uma leitura no primeiro contato e depois um
     * acerto por intervalo, por mais requisições que faça. Na Etapa 4 seriam 100 idas ao Redis.
     */
    @Test
    void aHotClientCostsOneRedisCallPerSyncIntervalNotPerRequest() {
        var gateway = gateway();
        var big = rule(10_000, 10_000);
        for (int i = 0; i < 50; i++) {
            gateway.tryAcquire(big, "user:hot");
        }
        assertThat(redisCalls("first-contact")).isEqualTo(1);
        assertThat(redisCalls("sync")).isZero();

        gateway.syncNow();
        assertThat(redisCalls("sync")).isEqualTo(1);
        assertThat(redisTokens(big, "user:hot")).isEqualTo(10_000 - 50, org.assertj.core.data.Offset.offset(1e-6));

        for (int i = 0; i < 50; i++) {
            gateway.tryAcquire(big, "user:hot");
        }
        gateway.syncNow();
        gateway.syncNow();                             // sem gasto pendente: não vai ao Redis
        assertThat(redisCalls("sync")).isEqualTo(2);
        assertThat(redisCalls("first-contact")).isEqualTo(1);
    }

    /**
     * O trade-off: entre dois acertos, cada gateway gasta a sua cópia sem saber dos outros. Cada
     * um gasta o saldo que leu no primeiro contato: 10, depois 9, depois 8 (cada primeiro contato
     * já gastou uma ficha no Redis). Com rajadas simultâneas, os três leem 10, e o pior caso é
     * 3 × a capacidade (ThreeGatewaysTest). O excesso vira dívida no Redis, com teto de uma
     * capacidade, e o cliente fica bloqueado até o refill pagá-la.
     */
    @Test
    void betweenSyncsEachGatewaySpendsItsCopyAndTheExcessBecomesDebt() {
        var gateways = List.of(gateway(), gateway(), gateway());
        int allowed = 0;
        for (var gateway : gateways) {
            for (int i = 0; i < 15; i++) {
                if (gateway.tryAcquire(RULE, "user:burst").decision().allowed()) allowed++;
            }
        }
        assertThat(allowed).as("10 + 9 + 8, antes de qualquer acerto").isEqualTo(27);

        gateways.forEach(LocalSyncedBuckets::syncNow);
        // 10 - 27 = -17, mas a dívida para em -10 (uma capacidade).
        assertThat(redisTokens(RULE, "user:burst")).isEqualTo(-10.0);

        // Depois do acerto, ninguém passa. O último a acertar sabe da dívida inteira.
        for (var gateway : gateways) {
            assertThat(gateway.tryAcquire(RULE, "user:burst").decision().allowed()).isFalse();
        }
    }

    /**
     * No longo prazo, a dívida corrige o excesso: um cliente abusivo batendo nos três gateways
     * durante 10 minutos consegue quase o mesmo que conseguiria com a decisão exata da Etapa 4
     * (a rajada de 10 e mais 10 por minuto = 110).
     */
    @Test
    void inTheLongRunTheDebtKeepsTheAverageAtTheRuleRate() {
        var gateways = List.of(gateway(), gateway(), gateway());
        int allowed = 0;
        for (int ms = 0; ms < 600_000; ms += 100) {    // 10 min, uma tentativa por gateway a cada 100 ms
            for (var gateway : gateways) {
                if (gateway.tryAcquire(RULE, "user:abuser").decision().allowed()) allowed++;
            }
            if (ms % SYNC.toMillis() == 0) {
                gateways.forEach(LocalSyncedBuckets::syncNow);
            }
            clock.advance(Duration.ofMillis(100));
        }
        // Exato seria 110, e dá 110: com uma tentativa por gateway a cada 100 ms, cada um gasta no
        // máximo 2 fichas entre dois acertos, e a dívida devolve o que passou a mais. A folga de 5
        // é para quem mudar a cadência do teste; o pior caso de verdade está no teste anterior.
        assertThat(allowed).isBetween(110, 115);
    }

    /** O primeiro contato lê o saldo: um gateway novo não dá balde cheio a quem está em dívida. */
    @Test
    void aGatewayThatDidNotKnowTheClientReadsItsBalanceFirst() {
        var first = gateway();
        for (int i = 0; i < 10; i++) {
            first.tryAcquire(RULE, "user:known");
        }
        first.syncNow();

        var second = gateway();
        assertThat(second.tryAcquire(RULE, "user:known").decision().allowed()).isFalse();
    }

    /** Cópia sem gasto e sem acerto há 5 intervalos é descartada; a próxima requisição relê o Redis. */
    @Test
    void anIdleCopyIsDroppedAndTheNextRequestRereadsTheRedis() {
        var gateway = gateway();
        gateway.tryAcquire(RULE, "user:idle");
        gateway.syncNow();
        assertThat(gateway.size()).isEqualTo(1);

        clock.advance(Duration.ofMillis(5 * SYNC.toMillis() + 1));
        gateway.syncNow();
        assertThat(gateway.size()).isZero();

        gateway.tryAcquire(RULE, "user:idle");
        assertThat(redisCalls("first-contact")).isEqualTo(2);
    }

    /** O lock da cópia local: 5.000 tentativas concorrentes num gateway, capacidade 100 → 100. */
    @Test
    void concurrentRequestsOnOneGatewayNeverExceedTheCopy() throws Exception {
        var gateway = gateway();
        var big = rule(100, 0.00006);
        var allowed = new AtomicInteger();
        var start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(32)) {
            for (int i = 0; i < 5_000; i++) {
                pool.submit(() -> {
                    start.await();
                    if (gateway.tryAcquire(big, "user:concurrent").decision().allowed()) allowed.incrementAndGet();
                    return null;
                });
            }
            start.countDown();
        }
        assertThat(allowed).hasValue(100);
        assertThat(redisCalls("first-contact")).as("os outros threads esperaram o primeiro contato").isEqualTo(1);
    }

    /**
     * Redis travado: as cópias continuam limitando, cada uma no seu gateway, e o gasto fica
     * pendente. Quando o Redis volta, o acerto manda tudo. Um Redis só deste teste, porque ele o trava.
     */
    @Test
    void withRedisFrozenTheCopyKeepsLimitingAndTheSpendingIsSentWhenItComesBack() {
        var own = new RedisShards(List.of(RedisSupport.address(dedicated())), Duration.ofMillis(50), registry);
        var gateway = new LocalSyncedBuckets(new RedisTokenBucket(own, clock), own, clock, SYNC);
        var docker = dedicated().getDockerClient();

        gateway.tryAcquire(RULE, "user:outage");       // conhecido antes da queda
        gateway.syncNow();
        docker.pauseContainerCmd(dedicated().getContainerId()).exec();
        try {
            int allowed = 1;
            for (int i = 0; i < 20; i++) {
                var result = gateway.tryAcquire(RULE, "user:outage");
                if (result.decision().allowed()) allowed++;
            }
            gateway.syncNow();                         // falha: o gasto fica pendente
            assertThat(allowed).as("o limite continua valendo neste gateway").isEqualTo(10);
            assertThat(gateway.tryAcquire(RULE, "user:outage").degraded()).isTrue();

            // Cliente novo com o Redis fora: balde cheio, também limitado.
            int fresh = 0;
            for (int i = 0; i < 20; i++) {
                if (gateway.tryAcquire(RULE, "user:new").decision().allowed()) fresh++;
            }
            assertThat(fresh).isEqualTo(10);
        } finally {
            docker.unpauseContainerCmd(dedicated().getContainerId()).exec();
        }

        gateway.syncNow();
        assertThat(gateway.tryAcquire(RULE, "user:outage").degraded()).isFalse();
        double tokens = Double.parseDouble((String) own.all().getFirst().redis().opsForHash()
                .get(RedisTokenBucket.key(RULE.name(), "user:outage"), "tokens"));
        assertThat(tokens).as("as 9 que passaram com o Redis fora chegaram a ele").isLessThan(1.0);
        own.close();
    }

    // Redis só do teste de queda, criado na primeira vez que é pedido.
    static GenericContainer<?> dedicated;

    static GenericContainer<?> dedicated() {
        if (dedicated == null) {
            dedicated = RedisSupport.start();
        }
        return dedicated;
    }

    double redisCalls(String op) {
        var counter = registry.find("ratelimit.redis.calls").tag("op", op).counter();
        return counter == null ? 0 : counter.count();
    }

    double redisTokens(RateLimitRule rule, String client) {
        Object tokens = shards.shardFor(client).redis().opsForHash().get(RedisTokenBucket.key(rule.name(), client), "tokens");
        return Double.parseDouble((String) tokens);
    }

    static RateLimitRule rule(int capacity, double perMinute) {
        return new RateLimitRule("test", null, PathPatternParser.defaultInstance.parse("/**"), capacity, perMinute / 60.0,
                Sync.PERIODIC, FailureMode.LOCAL);
    }
}

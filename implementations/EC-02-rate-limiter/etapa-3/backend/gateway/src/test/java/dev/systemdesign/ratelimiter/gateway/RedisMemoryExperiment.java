package dev.systemdesign.ratelimiter.gateway;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Properties;
import java.util.concurrent.Executors;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;

/**
 * Experimento 3 (versão Redis): quanto o estado de cada algoritmo ocupa no Redis, com os
 * scripts Lua de verdade. Não roda no "./mvnw test" normal:
 *
 * <pre>
 *   ./mvnw -q -pl gateway test -Dtest=RedisMemoryExperiment -Dexperiment=redis-memory -Dsurefire.failIfNoSpecifiedTests=false
 * </pre>
 *
 * Duas medidas: {@code used_memory} do {@code INFO memory} antes e depois de encher (o custo
 * real, com o dicionário de chaves e os TTLs), e {@code MEMORY USAGE} de uma chave (o que o
 * Redis atribui a ela). As duas incluem a chave ({@code rl:tb:user:123}): no Redis, a chave é
 * parte do estado de cada cliente.
 */
@EnabledIfSystemProperty(named = "experiment", matches = "redis-memory")
class RedisMemoryExperiment {

    static final int CLIENTS = Integer.getInteger("clients", 100_000);
    static final int LIMIT = 100;
    // Janela de um dia, e não de 60 s. Os scripts põem TTL relativo nas chaves, e o TTL corre em
    // tempo real: com 60 s (e 0,6 s para um balde que gastou uma ficha), as primeiras chaves
    // venceriam antes de o enchimento terminar. O tamanho de cada estrutura não depende da janela.
    static final Duration WINDOW = Duration.ofDays(1);

    final StringRedisTemplate redis = RedisSupport.redis();
    // Relógio parado: todas as requisições caem na mesma janela e nenhuma ficha volta.
    final MutableClock clock = new MutableClock(Instant.parse("2026-12-12T12:34:00Z"));

    @Test
    void redisMemoryPerAlgorithm() throws Exception {
        for (int requests : new int[] {1, 10, LIMIT}) {
            System.out.printf("%n%,d clientes, %d requisições aceitas por cliente:%n", CLIENTS, requests);
            measure("fixed-window", requests, c -> RedisLuaRateLimiter.fixedWindow(redis, LIMIT, WINDOW, c));
            measure("sliding-log", requests, c -> RedisLuaRateLimiter.slidingLog(redis, LIMIT, WINDOW, c));
            measure("token-bucket", requests, c -> RedisLuaRateLimiter.tokenBucket(redis, LIMIT, LIMIT / (double) WINDOW.toSeconds(), c));
        }
    }

    private void measure(String name, int requests, Function<MutableClock, RateLimiter> factory) throws Exception {
        RedisSupport.flush();
        long before = usedMemory();
        RateLimiter limiter = factory.apply(clock);
        // Várias threads: o Lettuce põe os comandos delas em fila na mesma conexão (pipelining).
        try (var pool = Executors.newFixedThreadPool(32)) {
            for (int i = 0; i < CLIENTS; i++) {
                String client = "user:" + i;
                pool.submit(() -> {
                    for (int r = 0; r < requests; r++) {
                        if (!limiter.tryAcquire(client).allowed()) throw new IllegalStateException("rejeitou " + client);
                    }
                    return null;
                });
            }
        }
        long after = usedMemory();
        if (limiter.trackedClients() != CLIENTS) throw new IllegalStateException("chaves venceram durante a medida");
        String sampleKey = redis.keys("rl:*").stream().findFirst().orElseThrow();
        System.out.printf("  %-13s %,7.1f MB  ≈ %,5d bytes por cliente  [MEMORY USAGE %s = %d bytes; tipo %s; %d chaves]%n",
                name, (after - before) / 1e6, (after - before) / CLIENTS, sampleKey, memoryUsage(sampleKey),
                redis.type(sampleKey).code(), limiter.trackedClients());
    }

    private long usedMemory() {
        Properties info = redis.execute((RedisCallback<Properties>) c -> c.serverCommands().info("memory"));
        return Long.parseLong(info.getProperty("used_memory"));
    }

    private long memoryUsage(String key) {
        // Por um script de uma linha: o execute() genérico do Lettuce não sabe ler a resposta inteira.
        return redis.execute(RedisScript.of("return redis.call('MEMORY', 'USAGE', KEYS[1])", Long.class), List.of(key));
    }
}

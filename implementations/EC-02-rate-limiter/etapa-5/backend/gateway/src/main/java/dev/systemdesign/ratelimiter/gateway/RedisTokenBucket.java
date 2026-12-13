package dev.systemdesign.ratelimiter.gateway;

import dev.systemdesign.ratelimiter.gateway.RedisShards.Shard;
import java.time.Clock;
import java.util.List;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.script.RedisScript;

/**
 * Token bucket com o estado no Redis, em dois scripts Lua, cada um executado pelo Redis como um
 * comando só:
 * <ul>
 *   <li>{@code redis/token_bucket.lua}: gasta uma ficha e decide (regras {@code every-request},
 *       igual à Etapa 4);</li>
 *   <li>{@code redis/token_bucket_sync.lua}: desconta de uma vez o que um gateway deixou passar
 *       sozinho e devolve o saldo global (regras {@code periodic}, Etapa 5).</li>
 * </ul>
 *
 * <p>A chave leva a regra e o cliente ({@code rl:tb:login:ip:1.2.3.4}); o shard sai só do cliente
 * ({@link RedisShards#shardFor}).
 *
 * <p>Falhas do Redis (timeout, conexão caída) sobem como {@link DataAccessException}. Quem
 * decide o que fazer com elas é quem chamou, pela regra; aqui não há política.
 */
final class RedisTokenBucket {

    private final RedisShards shards;
    private final RedisScript<List> acquire;
    private final RedisScript<List> sync;
    private final Clock clock;

    RedisTokenBucket(RedisShards shards, Clock clock) {
        this.shards = shards;
        // DefaultRedisScript manda EVALSHA (só o hash do script) e, se o Redis ainda não o
        // conhece, cai para EVAL com o texto inteiro uma vez. Depois que o Redis reinicia, o
        // cache de scripts está vazio, e é esse fallback que faz o gateway voltar sozinho.
        this.acquire = RedisScript.of(new ClassPathResource("redis/token_bucket.lua"), List.class);
        this.sync = RedisScript.of(new ClassPathResource("redis/token_bucket_sync.lua"), List.class);
        this.clock = clock;
    }

    static String key(String rule, String client) {
        return "rl:tb:" + rule + ":" + client;
    }

    Decision tryAcquire(RateLimitRule rule, String client) {
        return tryAcquire(rule.name(), client, rule.capacity(), rule.refillPerSecond());
    }

    /**
     * Gasta uma ficha do balde (regra, cliente), se houver.
     *
     * @throws DataAccessException se o Redis não respondeu dentro do timeout ou está fora
     */
    @SuppressWarnings("unchecked")
    Decision tryAcquire(String rule, String client, int capacity, double refillPerSecond) {
        long now = clock.millis();
        Shard shard = shards.shardFor(client);
        List<Long> r = shards.call(shard, "acquire", rule, () -> shard.redis().execute(acquire, List.of(key(rule, client)),
                Integer.toString(capacity), Double.toString(refillPerSecond / 1000.0), Long.toString(now)));
        // {permitida, restantes, cheio_em_ms, próxima_permitida_em_ms}
        return Decision.of(r.get(0) == 1, capacity, r.get(1).intValue(), r.get(2), now, r.get(3));
    }

    /**
     * Acerto periódico: desconta {@code consumed} fichas do balde global e devolve o saldo, que
     * pode ser negativo (dívida).
     *
     * @throws DataAccessException se o Redis não respondeu dentro do timeout ou está fora
     */
    double sync(RateLimitRule rule, String client, long consumed, long now) {
        return runSync(rule, client, consumed, now, false, "sync").tokens();
    }

    /**
     * Primeiro contato: lê o saldo global e já tenta gastar uma ficha para a requisição que chegou.
     *
     * @throws DataAccessException se o Redis não respondeu dentro do timeout ou está fora
     */
    SyncResult firstContact(RateLimitRule rule, String client, long now) {
        return runSync(rule, client, 0, now, true, "first-contact");
    }

    /** @param tokens saldo depois do acerto; {@code allowed}: a ficha do primeiro contato foi gasta */
    record SyncResult(double tokens, boolean allowed) {}

    @SuppressWarnings("unchecked")
    private SyncResult runSync(RateLimitRule rule, String client, long consumed, long now, boolean tryAcquire, String op) {
        Shard shard = shards.shardFor(client);
        List<Object> r = shards.call(shard, op, rule.name(), () -> shard.redis().execute(sync,
                List.of(key(rule.name(), client)), Integer.toString(rule.capacity()),
                Double.toString(rule.refillPerSecond() / 1000.0), Long.toString(now), Long.toString(consumed),
                tryAcquire ? "1" : "0"));
        return new SyncResult(Double.parseDouble((String) r.get(0)), ((Long) r.get(1)) == 1);
    }

    /**
     * Resultado de uma tentativa, com o que os headers precisam.
     *
     * @param limit               a capacidade do balde
     * @param remaining           quantas ainda cabem agora, sem esperar
     * @param resetEpochSeconds   quando o balde estará cheio, se o cliente parar
     * @param retryAfterSeconds   quanto esperar até a próxima requisição passar (usado no 429)
     * @param nextAllowedAtMillis o instante exato em que a próxima passa: até lá, o gateway
     *                            recusa sem perguntar ao Redis ({@link BlockedClients})
     */
    record Decision(boolean allowed, int limit, int remaining, long resetEpochSeconds, long retryAfterSeconds,
                    long nextAllowedAtMillis) {

        static Decision of(boolean allowed, int limit, int remaining, long fullAtMillis, long nowMillis, long nextAllowedAtMillis) {
            return new Decision(
                    allowed,
                    limit,
                    remaining,
                    Math.ceilDiv(fullAtMillis, 1000),
                    // Retry-After é em segundos inteiros: arredonda para cima, senão o cliente que
                    // obedece volta uma fração de segundo cedo e leva outro 429. Nunca é 0.
                    Math.max(1, Math.ceilDiv(nextAllowedAtMillis - nowMillis, 1000)),
                    nextAllowedAtMillis);
        }
    }
}

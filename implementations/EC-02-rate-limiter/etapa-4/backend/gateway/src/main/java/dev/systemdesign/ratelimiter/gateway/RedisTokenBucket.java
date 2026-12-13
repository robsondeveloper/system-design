package dev.systemdesign.ratelimiter.gateway;

import java.time.Clock;
import java.util.List;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;

/**
 * Token bucket com o estado no Redis, decidido pelo script {@code redis/token_bucket.lua} (Etapa 3).
 * O Redis executa o script inteiro como um comando só: ler, reabastecer, gastar e gravar não se
 * intercalam com nenhum outro gateway.
 *
 * <p>Nesta etapa, os parâmetros vêm de cada regra ({@link RateLimitRule}), e a chave leva o nome
 * dela: {@code rl:tb:login:ip:1.2.3.4} e {@code rl:tb:read-link:ip:1.2.3.4} são baldes
 * diferentes do mesmo cliente.
 *
 * <p>Falhas do Redis (timeout, conexão caída) sobem como {@link DataAccessException}. Quem
 * decide o que fazer com elas é o {@link RateLimitFilter}, pela regra; aqui não há política.
 */
final class RedisTokenBucket {

    private final StringRedisTemplate redis;
    private final RedisScript<List> script;
    private final Clock clock;

    RedisTokenBucket(StringRedisTemplate redis, Clock clock) {
        this.redis = redis;
        // DefaultRedisScript manda EVALSHA (só o hash do script) e, se o Redis ainda não o
        // conhece, cai para EVAL com o texto inteiro uma vez. Depois que o Redis reinicia, o
        // cache de scripts está vazio, e é esse fallback que faz o gateway voltar sozinho.
        this.script = RedisScript.of(new ClassPathResource("redis/token_bucket.lua"), List.class);
        this.clock = clock;
    }

    /**
     * Gasta uma ficha do balde {@code key}, se houver.
     *
     * @throws DataAccessException se o Redis não respondeu dentro do timeout ou está fora
     */
    @SuppressWarnings("unchecked")
    Decision tryAcquire(String key, int capacity, double refillPerSecond) {
        long now = clock.millis();
        List<Long> r = redis.execute(script, List.of("rl:tb:" + key),
                Integer.toString(capacity), Double.toString(refillPerSecond / 1000.0), Long.toString(now));
        // {permitida, restantes, cheio_em_ms, próxima_permitida_em_ms}
        return Decision.of(r.get(0) == 1, capacity, r.get(1).intValue(), r.get(2), now, r.get(3));
    }

    /**
     * Quantos baldes existem: as chaves do Redis, que só guarda as do limiter. DBSIZE é O(1);
     * contar com SCAN custaria uma varredura a cada raspagem do Prometheus.
     */
    int trackedBuckets() {
        try {
            Long size = redis.execute((RedisCallback<Long>) RedisConnection::dbSize);
            return size == null ? -1 : size.intValue();
        } catch (DataAccessException e) {
            return -1; // Redis fora: a métrica não derruba a raspagem
        }
    }

    /**
     * Resultado de uma tentativa, com o que os headers precisam.
     *
     * @param limit             a capacidade do balde
     * @param remaining         quantas ainda cabem agora, sem esperar
     * @param resetEpochSeconds quando o balde estará cheio, se o cliente parar
     * @param retryAfterSeconds quanto esperar até a próxima requisição passar (usado no 429)
     */
    record Decision(boolean allowed, int limit, int remaining, long resetEpochSeconds, long retryAfterSeconds) {

        static Decision of(boolean allowed, int limit, int remaining, long fullAtMillis, long nowMillis, long nextAllowedAtMillis) {
            return new Decision(
                    allowed,
                    limit,
                    remaining,
                    Math.ceilDiv(fullAtMillis, 1000),
                    // Retry-After é em segundos inteiros: arredonda para cima, senão o cliente que
                    // obedece volta uma fração de segundo cedo e leva outro 429. Nunca é 0.
                    Math.max(1, Math.ceilDiv(nextAllowedAtMillis - nowMillis, 1000)));
        }
    }
}

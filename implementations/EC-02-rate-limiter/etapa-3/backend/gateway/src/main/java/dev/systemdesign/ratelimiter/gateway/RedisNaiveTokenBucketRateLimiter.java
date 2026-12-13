package dev.systemdesign.ratelimiter.gateway;

import dev.systemdesign.ratelimiter.gateway.TokenBucketRateLimiter.Bucket;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.LongAdder;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * <b>Errado de propósito.</b> Token bucket com o estado no Redis, mas lido e gravado em comandos
 * separados: {@code HMGET} → calcula no gateway → {@code HSET} + {@code PEXPIRE}. Existe para
 * demonstrar a race condition (Experimento 5); a correção é o {@link RedisLuaRateLimiter}.
 *
 * <p>A conta é a mesma da versão em memória ({@link TokenBucketRateLimiter#step}). O que falta é
 * a trava: entre o {@code HMGET} e o {@code HSET} de uma requisição cabem os de outras, de
 * qualquer gateway (e de outras threads do mesmo). Duas que leem "1 ficha" decidem as duas que
 * passam e gravam as duas "0 fichas": o segundo {@code HSET} apaga o gasto do primeiro
 * (<i>lost update</i>). Sob rajada concorrente, passam bem mais que a capacidade.
 *
 * <p>São três idas e voltas ao Redis por decisão, contra uma do script.
 */
final class RedisNaiveTokenBucketRateLimiter implements RateLimiter, RedisBacked {

    private final StringRedisTemplate redis;
    private final int capacity;
    private final double refillPerMilli;
    private final Clock clock;
    private final LongAdder roundTrips = new LongAdder();

    /** Só para o teste: roda entre a leitura e a escrita, para forçar a intercalação. */
    volatile Runnable betweenReadAndWrite = () -> {};

    RedisNaiveTokenBucketRateLimiter(StringRedisTemplate redis, int capacity, double refillPerSecond, Clock clock) {
        this.redis = redis;
        this.capacity = capacity;
        this.refillPerMilli = refillPerSecond / 1000.0;
        this.clock = clock;
    }

    @Override
    public Decision tryAcquire(String clientKey) {
        long now = clock.millis();
        String key = "rl:tb:" + clientKey; // mesma chave e formato do script: dá para trocar de modo sem limpar

        // 1. GET
        List<Object> state = redis.opsForHash().multiGet(key, List.of("tokens", "last_refill"));
        roundTrips.increment();
        Bucket bucket = state.get(0) == null ? null
                : new Bucket(Double.parseDouble((String) state.get(0)), Long.parseLong((String) state.get(1)));

        // 2. calcula, aqui no gateway. Daqui até o HSET, o Redis atende quem chegar.
        var step = TokenBucketRateLimiter.step(bucket, now, capacity, refillPerMilli);
        betweenReadAndWrite.run();

        // 3. SET: grava o resultado, por cima do que outro tenha gravado nesse meio-tempo.
        redis.opsForHash().putAll(key, Map.of(
                "tokens", Double.toString(step.bucket().tokens()),
                "last_refill", Long.toString(now)));
        redis.expire(key, Duration.ofMillis(Math.max(1, step.decision().resetEpochSeconds() * 1000 - now)));
        roundTrips.add(2);
        return step.decision();
    }

    @Override
    public int evictExpired() {
        return 0; // TTL, como no script
    }

    @Override
    public int trackedClients() {
        return RedisBacked.dbSize(redis);
    }

    @Override
    public long roundTrips() {
        return roundTrips.sum();
    }
}

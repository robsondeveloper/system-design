package dev.systemdesign.ratelimiter.gateway;

import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.LongAdder;
import java.util.function.BiFunction;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;

/**
 * Os três algoritmos com o estado no Redis, cada um num script Lua ({@code src/main/resources/redis/}).
 *
 * <p>Por que Lua: o Redis executa um comando por vez, e um script inteiro conta como um comando.
 * Ler o estado, decidir e gravar viram uma operação só, sem nenhum comando de outro gateway no
 * meio. É a versão distribuída do {@code compute()} do {@code ConcurrentHashMap}, que só travava
 * as threads de uma JVM. Bônus: uma ida e volta ao Redis por decisão, em vez de três.
 *
 * <p>O instante vai do gateway para o script ({@code ARGV}). A alternativa é o script ler
 * {@code TIME} do próprio Redis, o que dá a todos os gateways o mesmo relógio, mas tira dos
 * testes o relógio controlado. Com relógios sincronizados (NTP; aqui, o mesmo host), o erro é
 * de milissegundos. Ver o NOTES.md.
 *
 * <p>As chaves levam o algoritmo no prefixo ({@code rl:fw:}, {@code rl:sl:}, {@code rl:tb:}):
 * trocar de algoritmo sem limpar o Redis não faz um script ler a estrutura do outro.
 */
final class RedisLuaRateLimiter implements RateLimiter, RedisBacked {

    /** Uma chamada ao script: a chave do cliente e os argumentos. */
    private record Call(String key, String... args) {}

    private final StringRedisTemplate redis;
    private final RedisScript<List> script;
    private final int limit;
    private final Clock clock;
    private final BiFunction<String, Long, Call> call;
    private final LongAdder roundTrips = new LongAdder();

    private RedisLuaRateLimiter(StringRedisTemplate redis, String scriptFile, int limit, Clock clock,
                                BiFunction<String, Long, Call> call) {
        this.redis = redis;
        // DefaultRedisScript manda EVALSHA (só o hash do script) e, se o Redis ainda não o
        // conhece, cai para EVAL com o texto inteiro uma vez.
        this.script = RedisScript.of(new ClassPathResource("redis/" + scriptFile), List.class);
        this.limit = limit;
        this.clock = clock;
        this.call = call;
    }

    static RedisLuaRateLimiter fixedWindow(StringRedisTemplate redis, int limit, Duration window, Clock clock) {
        long windowMillis = window.toMillis();
        return new RedisLuaRateLimiter(redis, "fixed_window.lua", limit, clock, (client, now) -> {
            long start = now - Math.floorMod(now, windowMillis);
            // Uma chave por janela: a da janela anterior vence sozinha pelo TTL.
            return new Call("rl:fw:" + client + ":" + start, str(limit), str(now), str(start + windowMillis));
        });
    }

    static RedisLuaRateLimiter slidingLog(StringRedisTemplate redis, int limit, Duration window, Clock clock) {
        long windowMillis = window.toMillis();
        return new RedisLuaRateLimiter(redis, "sliding_log.lua", limit, clock, (client, now) -> {
            // Membro do sorted set: o instante mais 64 bits aleatórios. Só o instante faria duas
            // requisições no mesmo ms virarem uma (ZADD de membro repetido só troca o score).
            String member = now + "-" + Long.toHexString(ThreadLocalRandom.current().nextLong());
            return new Call("rl:sl:" + client, str(limit), str(now), str(windowMillis), member);
        });
    }

    static RedisLuaRateLimiter tokenBucket(StringRedisTemplate redis, int capacity, double refillPerSecond, Clock clock) {
        String refillPerMilli = Double.toString(refillPerSecond / 1000.0);
        return new RedisLuaRateLimiter(redis, "token_bucket.lua", capacity, clock, (client, now) ->
                new Call("rl:tb:" + client, str(capacity), refillPerMilli, str(now)));
    }

    @Override
    @SuppressWarnings("unchecked")
    public Decision tryAcquire(String clientKey) {
        long now = clock.millis();
        Call c = call.apply(clientKey, now);
        List<Long> r = redis.execute(script, List.of(c.key()), (Object[]) c.args());
        roundTrips.increment();
        // {permitida, restantes, cheio_em_ms, próxima_permitida_em_ms}
        return Decision.of(r.get(0) == 1, limit, r.get(1).intValue(), r.get(2), now, r.get(3));
    }

    /** Nada a fazer: cada script põe TTL na chave, e o Redis apaga o estado vencido sozinho. */
    @Override
    public int evictExpired() {
        return 0;
    }

    @Override
    public int trackedClients() {
        return RedisBacked.dbSize(redis);
    }

    @Override
    public long roundTrips() {
        return roundTrips.sum();
    }

    private static String str(long value) {
        return Long.toString(value);
    }
}

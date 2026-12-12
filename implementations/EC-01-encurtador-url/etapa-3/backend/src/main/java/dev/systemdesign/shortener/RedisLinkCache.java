package dev.systemdesign.shortener;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * A camada Redis do cache: {@code link:<código>} → URL longa, sem TTL.
 *
 * <p><b>Sem TTL porque o mapeamento nunca muda.</b> Um TTL serve para limitar por quanto tempo o
 * cache pode servir um valor velho. Aqui não existe valor velho: o código {@code aB3dE9x} aponta
 * para a mesma URL para sempre. Quem tira as chaves é o {@code maxmemory-policy allkeys-lru} do
 * Redis, quando a memória enche: saem os links que ninguém clica há mais tempo. (O
 * {@code volatile-lru} só despejaria chaves com TTL, e com nenhuma o Redis recusaria as escritas.)
 *
 * <p><b>O Redis nunca derruba um redirect (RNF-04).</b> Toda falha vira um resultado
 * {@link Result#ERROR} e o chamador segue para o banco. O tempo máximo que uma falha custa é o
 * {@code spring.data.redis.timeout}, e com a conexão caída o Lettuce recusa o comando na hora
 * (ver {@code ShortenerConfig}).
 */
final class RedisLinkCache {

    private static final Logger log = LoggerFactory.getLogger(RedisLinkCache.class);
    private static final String KEY_PREFIX = "link:";

    enum Result { HIT, MISS, ERROR, DISABLED }

    record Lookup(Result result, String longUrl) {
        static final Lookup MISS = new Lookup(Result.MISS, null);
        static final Lookup ERROR = new Lookup(Result.ERROR, null);
        static final Lookup DISABLED = new Lookup(Result.DISABLED, null);
    }

    private final StringRedisTemplate redis;
    private final boolean enabled;
    private final Counter hits;
    private final Counter misses;
    private final Counter readErrors;
    private final Counter writes;
    private final Counter writeErrors;
    // Só para o log: registra a transição "ok → falhando" e a volta, não cada falha. A 8.000
    // redirects/s, uma linha por falha afogaria o log justo quando ele é preciso. Leitura e escrita
    // em separado: com noeviction e a memória cheia, o GET funciona e o SET falha o tempo todo.
    private volatile boolean readsFailing;
    private volatile boolean writesFailing;

    RedisLinkCache(StringRedisTemplate redis, boolean enabled, MeterRegistry registry) {
        this.redis = redis;
        this.enabled = enabled;
        this.hits = cacheRequests(registry, "hit");
        this.misses = cacheRequests(registry, "miss");
        this.readErrors = cacheRequests(registry, "error");
        this.writes = cacheWrites(registry, "ok");
        this.writeErrors = cacheWrites(registry, "error");
    }

    Lookup get(String code) {
        if (!enabled) {
            return Lookup.DISABLED;
        }
        try {
            String longUrl = redis.opsForValue().get(KEY_PREFIX + code);
            if (readsFailing) {
                readsFailing = false;
                log.info("Redis voltou a responder ao GET; cache ligado");
            }
            if (longUrl == null) {
                misses.increment();
                return Lookup.MISS;
            }
            hits.increment();
            return new Lookup(Result.HIT, longUrl);
        } catch (RuntimeException e) {
            // RuntimeException, e não só as exceções do Redis: o cache é uma otimização, e
            // nenhum erro dele pode virar um 500 no redirect.
            readErrors.increment();
            if (!readsFailing) {
                readsFailing = true;
                log.warn("GET no Redis falhou; servindo do banco até ele voltar: {}", e.toString());
            }
            return Lookup.ERROR;
        }
    }

    void put(String code, String longUrl) {
        if (!enabled) {
            return;
        }
        try {
            redis.opsForValue().set(KEY_PREFIX + code, longUrl);
            writes.increment();
            if (writesFailing) {
                writesFailing = false;
                log.info("Redis voltou a aceitar o SET");
            }
        } catch (RuntimeException e) {
            // Com maxmemory-policy noeviction e a memória cheia, o Redis responde "OOM command
            // not allowed" e a falha cai aqui: o link é servido do banco, só não fica em cache.
            writeErrors.increment();
            if (!writesFailing) {
                writesFailing = true;
                log.warn("SET no Redis falhou; o link foi servido, mas não ficou em cache: {}", e.toString());
            }
        }
    }

    private static Counter cacheRequests(MeterRegistry registry, String result) {
        return Counter.builder("cache.requests")
                .description("consultas a cada camada do cache")
                .tag("layer", "redis")
                .tag("result", result)
                .register(registry);
    }

    private static Counter cacheWrites(MeterRegistry registry, String result) {
        return Counter.builder("cache.writes")
                .description("gravações no Redis depois de ler o banco")
                .tag("layer", "redis")
                .tag("result", result)
                .register(registry);
    }
}

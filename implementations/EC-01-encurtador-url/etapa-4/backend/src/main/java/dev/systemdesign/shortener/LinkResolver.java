package dev.systemdesign.shortener;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.Optional;

/**
 * O caminho de leitura do redirect, em três camadas:
 *
 * <pre>
 *   LRU local (memória do app) → Redis → Postgres (fonte da verdade)
 * </pre>
 *
 * <p>É cache-aside: quem preenche o cache é a aplicação, depois de um miss. O Postgres nunca fala
 * com o Redis, e a criação de um link não escreve no cache. O primeiro clique num link novo é
 * sempre um miss, e um link que ninguém clica nunca ocupa memória no cache.
 *
 * <p><b>Por que dá para cachear sem medo.</b> O mapeamento código → URL é imutável: uma vez
 * gravado, nunca muda nem some (nesta etapa). Não existe invalidação, não existe valor velho, e
 * nenhuma camada precisa de TTL. Qualquer cópia, em qualquer camada e de qualquer idade, está
 * certa. A Etapa 5 quebra essa premissa ao permitir desativar e expirar links.
 *
 * <p>Os 404 não ficam em cache. "Não existe" não é imutável: os códigos saem embaralhados, e um
 * código que hoje dá 404 pode ser criado amanhã. Guardar o 404 traria de volta a staleness que o
 * resto do desenho evita.
 */
final class LinkResolver {

    private final LruCache<String, String> local; // null quando shortener.cache.local-size = 0
    private final RedisLinkCache redis;
    private final LinkRepository links;
    private final SingleFlight<String, Optional<String>> singleFlight; // null quando coalesce = false
    private final Counter localHits;
    private final Counter localMisses;

    LinkResolver(LruCache<String, String> local, RedisLinkCache redis, LinkRepository links,
            boolean coalesce, MeterRegistry registry) {
        this.local = local;
        this.redis = redis;
        this.links = links;
        this.localHits = Counter.builder("cache.requests").tag("layer", "local").tag("result", "hit").register(registry);
        this.localMisses = Counter.builder("cache.requests").tag("layer", "local").tag("result", "miss").register(registry);
        Counter coalesced = Counter.builder("cache.coalesced")
                .description("requisições que esperaram a carga de outra em vez de ir ao Redis e ao banco")
                .register(registry);
        this.singleFlight = coalesce ? new SingleFlight<>(coalesced::increment) : null;
        if (local != null) {
            Gauge.builder("cache.local.size", local, LruCache::size).register(registry);
            Gauge.builder("cache.local.evictions", local, LruCache::evictions).register(registry);
        }
    }

    Optional<String> resolve(String code) {
        if (local != null) {
            String longUrl = local.get(code);
            if (longUrl != null) {
                localHits.increment();
                return Optional.of(longUrl);
            }
            localMisses.increment();
        }
        return singleFlight != null
                ? singleFlight.load(code, () -> loadRemote(code))
                : loadRemote(code);
    }

    /** Redis e, se ele não tiver, o banco. Com o single flight, roda uma vez por código por vez. */
    private Optional<String> loadRemote(String code) {
        if (local != null) {
            // Segunda olhada no LRU: quem errou o LRU enquanto o líder carregava, mas chegou ao
            // single flight depois de o líder terminar, acha o valor aqui e não vira um segundo
            // líder. Sem isso, com o Redis desligado, seriam duas leituras no banco.
            String longUrl = local.get(code);
            if (longUrl != null) {
                return Optional.of(longUrl);
            }
        }

        RedisLinkCache.Lookup cached = redis.get(code);
        if (cached.result() == RedisLinkCache.Result.HIT) {
            remember(code, cached.longUrl());
            return Optional.of(cached.longUrl());
        }

        // Miss, erro ou Redis desligado: a fonte da verdade responde.
        Optional<String> fromDb = links.findLongUrl(code);
        fromDb.ifPresent(longUrl -> {
            // Se o GET acabou de falhar, o SET falharia também e custaria outro timeout. A
            // requisição já pagou um; não paga dois.
            if (cached.result() != RedisLinkCache.Result.ERROR) {
                redis.put(code, longUrl);
            }
            remember(code, longUrl);
        });
        return fromDb;
    }

    private void remember(String code, String longUrl) {
        if (local != null) {
            local.put(code, longUrl);
        }
    }
}

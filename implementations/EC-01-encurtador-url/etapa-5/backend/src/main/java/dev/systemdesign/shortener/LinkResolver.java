package dev.systemdesign.shortener;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;

/**
 * O caminho de leitura do redirect, em três camadas:
 *
 * <pre>
 *   LRU local (memória do app) → Redis → Postgres (fonte da verdade)
 * </pre>
 *
 * <p>É cache-aside: quem preenche o cache é a aplicação, depois de um miss. O Postgres nunca fala
 * com o Redis, e a criação de um link não escreve no cache.
 *
 * <p><b>Etapa 5: o fim do "cache sem medo".</b> Até a Etapa 4, o mapeamento código → URL era
 * imutável, e qualquer cópia de qualquer idade estava certa. Agora um link pode expirar ou ser
 * desativado:
 * <ul>
 *   <li><b>Expirar</b> não pede invalidação: a cópia leva o {@code expiresAt}, e o estado é
 *       calculado na leitura ({@link Link#state}). Uma cópia em cache expira junto com o link.</li>
 *   <li><b>Desativar</b> é uma escrita que as cópias não veem. O Redis é um só e é sobrescrito na
 *       hora ({@link RedisLinkCache#markDisabled}). O LRU local é um por instância, e cada uma
 *       precisa ficar sabendo: {@link #invalidate} publica o código no pub/sub do Redis, e cada
 *       instância apaga a sua cópia ({@link #evictLocal}).</li>
 *   <li>O pub/sub do Redis entrega no máximo uma vez: uma instância desconectada no momento perde o
 *       aviso. Por isso o LRU local ganhou um TTL curto ({@code shortener.cache.local-ttl}). É o
 *       limite de quanto tempo uma instância pode servir um link já desativado no pior caso.</li>
 * </ul>
 *
 * <p>Os 404 não ficam em cache: um código que hoje não existe pode ser criado amanhã. Já os 410
 * ficam: expirado e desativado são estados finais.
 */
final class LinkResolver {

    /** O que fica no LRU local: o link e quando ele foi guardado, para o TTL. */
    private record Cached(Link link, Instant cachedAt) {
    }

    private final LruCache<String, Cached> local; // null quando shortener.cache.local-size = 0
    private final RedisLinkCache redis;
    private final LinkRepository links;
    private final SingleFlight<String, Optional<Link>> singleFlight; // null quando coalesce = false
    private final Clock clock;
    private final Duration localTtl;
    // Muda a cada invalidação recebida. Uma carga que começou antes de uma invalidação não grava no
    // LRU local o que leu (ver loadRemote).
    private final AtomicLong invalidationEpoch = new AtomicLong();
    private final Counter localHits;
    private final Counter localMisses;
    private final Counter localExpired;
    private final Counter localInvalidations;

    /** @param localSize capacidade do LRU local; 0 desliga a camada */
    LinkResolver(int localSize, RedisLinkCache redis, LinkRepository links,
            boolean coalesce, Duration localTtl, Clock clock, MeterRegistry registry) {
        this.local = localSize > 0 ? new LruCache<>(localSize) : null;
        this.redis = redis;
        this.links = links;
        this.localTtl = localTtl;
        this.clock = clock;
        this.localHits = Counter.builder("cache.requests").tag("layer", "local").tag("result", "hit").register(registry);
        this.localMisses = Counter.builder("cache.requests").tag("layer", "local").tag("result", "miss").register(registry);
        this.localExpired = Counter.builder("cache.local.ttl.expired")
                .description("cópias do LRU local descartadas por passarem do local-ttl")
                .register(registry);
        this.localInvalidations = Counter.builder("cache.invalidations")
                .description("códigos apagados do LRU local por uma desativação (desta ou de outra instância)")
                .tag("layer", "local")
                .register(registry);
        Counter coalesced = Counter.builder("cache.coalesced")
                .description("requisições que esperaram a carga de outra em vez de ir ao Redis e ao banco")
                .register(registry);
        this.singleFlight = coalesce ? new SingleFlight<>(coalesced::increment) : null;
        if (local != null) {
            Gauge.builder("cache.local.size", local, LruCache::size).register(registry);
            Gauge.builder("cache.local.evictions", local, LruCache::evictions).register(registry);
        }
    }

    /** O link, em qualquer estado (quem decide entre 302 e 410 é o chamador), ou vazio se não existe. */
    Optional<Link> resolve(String code) {
        Link cached = localGet(code);
        if (cached != null) {
            localHits.increment();
            return Optional.of(cached);
        }
        if (local != null) {
            localMisses.increment();
        }
        return singleFlight != null
                ? singleFlight.load(code, () -> loadRemote(code))
                : loadRemote(code);
    }

    /**
     * Depois de o banco marcar o link como desativado: apaga a cópia desta instância, sobrescreve
     * a do Redis e avisa as outras instâncias. Devolve {@code false} se o Redis não confirmou a
     * marca ou o aviso. Aí o banco já está certo, mas as cópias só somem pelo TTL.
     *
     * <p>A ordem importa: banco primeiro, cache depois. Invalidar antes de gravar no banco deixaria
     * uma janela em que um miss lê o link ainda ativo e o põe de volta no cache.
     */
    boolean invalidate(String code, Link disabled) {
        evictLocal(code); // esta instância não depende do Redis para parar de redirecionar
        boolean marked = redis.markDisabled(code, disabled);
        boolean published = redis.publishInvalidation(code);
        return marked && published;
    }

    /** Apaga a cópia local de um código. Chamado pelo pub/sub quando qualquer instância desativa um link. */
    void evictLocal(String code) {
        invalidationEpoch.incrementAndGet();
        if (local != null && local.remove(code)) {
            localInvalidations.increment();
        }
    }

    /** Redis e, se ele não tiver, o banco. Com o single flight, roda uma vez por código por vez. */
    private Optional<Link> loadRemote(String code) {
        // Segunda olhada no LRU: quem errou o LRU enquanto o líder carregava, mas chegou ao
        // single flight depois de o líder terminar, acha o valor aqui e não vira um segundo líder.
        Link cached = localGet(code);
        if (cached != null) {
            return Optional.of(cached);
        }
        long epoch = invalidationEpoch.get();

        RedisLinkCache.Lookup fromRedis = redis.get(code);
        if (fromRedis.result() == RedisLinkCache.Result.HIT) {
            remember(code, fromRedis.link(), epoch);
            return Optional.of(fromRedis.link());
        }

        // Miss, erro ou Redis desligado: a fonte da verdade responde.
        Optional<Link> fromDb = links.findLink(code);
        fromDb.ifPresent(link -> {
            // Se o GET acabou de falhar, o SET falharia também e custaria outro timeout. A
            // requisição já pagou um; não paga dois.
            if (fromRedis.result() != RedisLinkCache.Result.ERROR) {
                redis.fill(code, link, clock.instant());
            }
            remember(code, link, epoch);
        });
        return fromDb;
    }

    /**
     * Guarda no LRU local, a menos que uma invalidação tenha chegado durante a carga.
     *
     * <p>Sem essa checagem: a carga lê o link ativo, a invalidação chega e apaga o LRU (vazio, nada
     * a apagar), e a carga grava a cópia ativa, que fica até o TTL local. A época é uma só para
     * todos os códigos: uma invalidação de outro código também descarta a gravação, o que custa no
     * máximo uma ida a mais ao Redis. Desativar é raro; errar para o lado de não guardar é barato.
     */
    private void remember(String code, Link link, long epochBeforeLoad) {
        if (local != null && invalidationEpoch.get() == epochBeforeLoad) {
            local.put(code, new Cached(link, clock.instant()));
        }
    }

    private Link localGet(String code) {
        if (local == null) {
            return null;
        }
        Cached cached = local.get(code);
        if (cached == null) {
            return null;
        }
        if (Duration.between(cached.cachedAt(), clock.instant()).compareTo(localTtl) >= 0) {
            // Passou do TTL: conta como miss e a carga substitui a cópia. Para o link viral, é uma
            // ida ao Redis a cada local-ttl por instância: nada perto dos milhares de cliques por
            // segundo que o LRU absorve.
            localExpired.increment();
            return null;
        }
        return cached.link();
    }
}

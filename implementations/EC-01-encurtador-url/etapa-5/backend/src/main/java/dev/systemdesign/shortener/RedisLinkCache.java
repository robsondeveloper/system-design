package dev.systemdesign.shortener;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * A camada Redis do cache: {@code link:<código>} → o link codificado (estado, expiração e URL).
 *
 * <p><b>Etapa 5: o mapeamento deixou de ser imutável.</b> Até a Etapa 4 a chave não tinha TTL,
 * porque não existia valor velho. Agora um link pode ser desativado, e uma cópia antiga em cache
 * continuaria redirecionando para o golpe. Três mudanças:
 * <ul>
 *   <li>o valor leva a expiração e o estado, e o redirect confere os dois a cada leitura;</li>
 *   <li>desativar <b>sobrescreve</b> a chave com uma marca de desativado (não apaga: ver
 *       {@link #markDisabled});</li>
 *   <li>toda chave ganha um TTL máximo ({@code shortener.cache.redis-ttl}). Ele não é o mecanismo
 *       principal, é o limite do pior caso: se a invalidação falhar (Redis fora no momento do
 *       DELETE), a cópia velha dura no máximo isso. E nunca passa da expiração do link.</li>
 * </ul>
 *
 * <p><b>O Redis nunca derruba um redirect (RNF-04).</b> Toda falha vira um resultado
 * {@link Result#ERROR} e o chamador segue para o banco. O tempo máximo que uma falha custa é o
 * {@code spring.data.redis.timeout}, e com a conexão caída o Lettuce recusa o comando na hora
 * (ver {@code ShortenerConfig}).
 */
final class RedisLinkCache {

    private static final Logger log = LoggerFactory.getLogger(RedisLinkCache.class);
    static final String KEY_PREFIX = "link:";
    /** Canal do pub/sub em que cada instância avisa as outras para esquecer um código do LRU local. */
    static final String INVALIDATION_CHANNEL = "link-invalidations";

    enum Result { HIT, MISS, ERROR, DISABLED }

    record Lookup(Result result, Link link) {
        static final Lookup MISS = new Lookup(Result.MISS, null);
        static final Lookup ERROR = new Lookup(Result.ERROR, null);
        static final Lookup DISABLED = new Lookup(Result.DISABLED, null);
    }

    private final StringRedisTemplate redis;
    private final boolean enabled;
    private final Duration maxTtl;
    private final Counter hits;
    private final Counter misses;
    private final Counter readErrors;
    private final Counter writes;
    private final Counter writesSkipped;
    private final Counter writeErrors;
    // Só para o log: registra a transição "ok → falhando" e a volta, não cada falha. A 8.000
    // redirects/s, uma linha por falha afogaria o log justo quando ele é preciso. Leitura e escrita
    // em separado: com noeviction e a memória cheia, o GET funciona e o SET falha o tempo todo.
    private volatile boolean readsFailing;
    private volatile boolean writesFailing;

    RedisLinkCache(StringRedisTemplate redis, boolean enabled, Duration maxTtl, MeterRegistry registry) {
        this.redis = redis;
        this.enabled = enabled;
        this.maxTtl = maxTtl;
        this.hits = cacheRequests(registry, "hit");
        this.misses = cacheRequests(registry, "miss");
        this.readErrors = cacheRequests(registry, "error");
        this.writes = cacheWrites(registry, "ok");
        this.writesSkipped = cacheWrites(registry, "skipped");
        this.writeErrors = cacheWrites(registry, "error");
    }

    boolean enabled() {
        return enabled;
    }

    Lookup get(String code) {
        if (!enabled) {
            return Lookup.DISABLED;
        }
        try {
            String value = redis.opsForValue().get(KEY_PREFIX + code);
            if (readsFailing) {
                readsFailing = false;
                log.info("Redis voltou a responder ao GET; cache ligado");
            }
            if (value == null) {
                misses.increment();
                return Lookup.MISS;
            }
            hits.increment();
            return new Lookup(Result.HIT, decode(value));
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

    /**
     * Preenche o cache depois de um miss, com {@code SET NX}: só grava se a chave não existir.
     *
     * <p>O NX fecha a corrida clássica do cache-aside com invalidação:
     * <pre>
     *   leitor:      lê o banco (ativo) ...................... SET link:x "ativo"
     *   desativador:          UPDATE disabled ─ SET link:x "desativado"
     * </pre>
     * Sem o NX, o SET atrasado do leitor sobrescreveria a marca de desativado, e o golpe voltaria a
     * redirecionar até o TTL. Com o NX, ele encontra a marca e não grava. Se ele chegar antes da
     * marca, a marca o sobrescreve. Sobra uma janela: a marca ser despejada pelo LRU entre os dois
     * SETs, que dura milissegundos e exige o Redis sem memória.
     */
    void fill(String code, Link link, Instant now) {
        if (!enabled) {
            return;
        }
        try {
            Boolean stored = redis.opsForValue().setIfAbsent(KEY_PREFIX + code, encode(link), ttl(link, now, maxTtl));
            (Boolean.TRUE.equals(stored) ? writes : writesSkipped).increment();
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

    /**
     * Sobrescreve a chave com o link desativado. Devolve {@code false} se o Redis não confirmou.
     *
     * <p>Por que sobrescrever em vez de apagar ({@code DEL}): depois do DEL, o leitor atrasado do
     * {@link #fill} encontraria a chave vazia e gravaria a cópia ativa. A marca ocupa o lugar e
     * ainda poupa o banco: o link desativado que continua recebendo cliques (o golpe já espalhado)
     * é servido do cache, como qualquer link quente.
     */
    boolean markDisabled(String code, Link disabled) {
        if (!enabled) {
            return true;
        }
        try {
            redis.opsForValue().set(KEY_PREFIX + code, encode(disabled), maxTtl);
            return true;
        } catch (RuntimeException e) {
            log.warn("não deu para gravar a desativação de {} no Redis: {}", code, e.toString());
            return false;
        }
    }

    /** Avisa as outras instâncias (e esta) para esquecer o código do LRU local. */
    boolean publishInvalidation(String code) {
        if (!enabled) {
            return true;
        }
        try {
            redis.convertAndSend(INVALIDATION_CHANNEL, code);
            return true;
        } catch (RuntimeException e) {
            log.warn("não deu para publicar a invalidação de {}: {}", code, e.toString());
            return false;
        }
    }

    /**
     * Quanto tempo uma cópia pode ficar em cache: o TTL máximo, mas nunca além da expiração.
     *
     * <p>É o cuidado que o EC pede ("o TTL do cache não pode passar da expiração"). Aqui ele é a
     * segunda linha de defesa: o valor leva o {@code expiresAt}, e a leitura confere o relógio.
     * Num cache que guardasse só a URL, como o das Etapas 3 e 4, ele seria a única. Um link que já
     * expirou ou foi desativado não muda mais (não há reativar): fica o TTL máximo.
     */
    static Duration ttl(Link link, Instant now, Duration max) {
        if (link.isGone(now) || link.expiresAt() == null) {
            return max;
        }
        Duration untilExpiry = Duration.between(now, link.expiresAt());
        Duration ttl = untilExpiry.compareTo(max) < 0 ? untilExpiry : max;
        return ttl.compareTo(Duration.ofMillis(1)) < 0 ? Duration.ofMillis(1) : ttl;
    }

    /**
     * {@code <A|D> <expiresAt em ms, ou -> <url>}, ex.: {@code A - https://example.com}.
     * Texto simples em vez de JSON: legível no redis-cli e sem custo de parse no caminho quente.
     * A URL vai por último e pode ter qualquer caractere, menos espaço, que o {@code URI} recusa.
     */
    static String encode(Link link) {
        String expires = link.expiresAt() == null ? "-" : Long.toString(link.expiresAt().toEpochMilli());
        return (link.disabled() ? "D " : "A ") + expires + " " + link.longUrl();
    }

    static Link decode(String value) {
        int first = value.indexOf(' ');
        int second = value.indexOf(' ', first + 1);
        String expires = value.substring(first + 1, second);
        return new Link(value.substring(second + 1),
                "-".equals(expires) ? null : Instant.ofEpochMilli(Long.parseLong(expires)),
                value.charAt(0) == 'D');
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
                .description("gravações no Redis depois de ler o banco (skipped: o SET NX achou a chave)")
                .tag("layer", "redis")
                .tag("result", result)
                .register(registry);
    }
}

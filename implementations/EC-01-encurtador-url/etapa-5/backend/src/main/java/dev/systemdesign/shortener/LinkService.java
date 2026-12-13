package dev.systemdesign.shortener;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Instant;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

@Service
class LinkService {

    private static final Logger log = LoggerFactory.getLogger(LinkService.class);

    private final CodeGenerator generator;
    private final LinkRepository links;
    private final int maxAttempts;
    private final Counter linksCreated;
    private final Counter retries;
    private final boolean counterStrategy;
    private final LinkResolver resolver;
    private final Counter disables;

    LinkService(CodeGenerator generator, LinkRepository links, LinkResolver resolver, ShortenerProperties props,
            MeterRegistry registry) {
        this.generator = generator;
        this.links = links;
        this.resolver = resolver;
        this.disables = Counter.builder("links.disabled").description("links desativados (RF-07)").register(registry);
        this.maxAttempts = props.maxAttempts();
        this.counterStrategy = props.codeStrategy() == ShortenerProperties.CodeStrategy.COUNTER;
        String strategy = props.codeStrategy().name().toLowerCase();
        // "links.shortened", não "links.created": o Prometheus reserva o sufixo _created para o
        // horário de criação de um contador, e o Micrometer cortaria o nome para links_total.
        this.linksCreated = Counter.builder("links.shortened")
                .tag("strategy", strategy)
                .register(registry);
        // Quantas vezes um código proposto já existia e foi preciso tentar outro.
        // Com o hash, cresce junto com a tabela. Com o contador fica em zero, a menos que o
        // contador repita números (o ingênuo da Etapa 2): aí cada repetição é um retry.
        this.retries = Counter.builder("code.generation.retries")
                .tag("strategy", strategy)
                .register(registry);
        // Configuração ativa, para os scripts k6 dizerem o que mediram. O nome não termina em
        // _info porque o Micrometer cortaria o sufixo, como faz com _created.
        Gauge.builder("shortener.config", () -> 1)
                .description("configuração ativa do gerador de códigos e do cache")
                .tag("strategy", strategy)
                .tag("counter", props.counter().name().toLowerCase().replace('_', '-'))
                .tag("scrambler", props.scrambler().name().toLowerCase())
                .tag("id_block_size", String.valueOf(props.idBlockSize()))
                .tag("instance", props.instanceId())
                .tag("local_cache_size", String.valueOf(props.cache().localSize()))
                .tag("redis_cache", String.valueOf(props.cache().redis()))
                .tag("coalesce", String.valueOf(props.cache().coalesce()))
                .tag("local_ttl", props.cache().localTtl().toString())
                .tag("broadcast_invalidation", String.valueOf(props.cache().broadcastInvalidation()))
                .tag("click_strategy", props.clicks().strategy().name().toLowerCase())
                .tag("click_flush_interval", props.clicks().flushInterval().toString())
                .register(registry);
    }

    /**
     * Cria o link e devolve o código.
     *
     * <p>O laço é o mesmo para as duas estratégias. Com o contador, a primeira tentativa
     * sempre dá certo. Com o hash, cada colisão custa uma ida a mais ao banco.
     *
     * @param expiresAt quando o link deixa de valer, ou {@code null} para nunca (RF-05)
     */
    String create(String longUrl, Instant expiresAt) {
        for (int attempt = 0; attempt < maxAttempts; attempt++) {
            String code = generator.candidate(longUrl, attempt);
            if (links.insertIfAbsent(code, longUrl, expiresAt)) {
                linksCreated.increment();
                return code;
            }
            // Colisão. Se o código já aponta para este mesmo link (mesma URL e mesma expiração),
            // ele foi encurtado antes (o hash da mesma URL dá o mesmo código): devolve o existente.
            // Um link desativado nunca é devolvido: quem pede de novo ganharia um link morto.
            Link wanted = new Link(longUrl, expiresAt, false);
            if (links.findLinkAfterCollision(code).filter(wanted::equals).isPresent()) {
                return code;
            }
            retries.increment();
            if (counterStrategy) {
                // Com o contador, toda colisão é um número entregue duas vezes. O log sobrevive ao
                // restart da instância (o contador de métricas não): o experimento de restart da
                // Etapa 4 procura esta linha.
                log.warn("código repetido pelo contador: {} já existia", code);
            }
        }
        // Com o hash, o espaço de códigos está enchendo. Com o contador, isto não deveria
        // acontecer nunca: é o sintoma do contador que repete números (o ingênuo da Etapa 2).
        throw new IllegalStateException("os " + maxAttempts
                + " códigos propostos já existiam: o espaço do hash está saturando ou o contador está repetindo números");
    }

    /** Resultado de {@link #disable}. */
    enum DisableResult { DISABLED, NOT_FOUND, CACHE_NOT_INVALIDATED }

    /**
     * Desativa o link (RF-07): marca no banco e invalida o cache.
     *
     * <p>O código nunca é reaproveitado: o contador não volta atrás, e o link desativado continua na
     * tabela. Se o código fosse liberado, um link antigo, já espalhado por aí, passaria a levar à URL
     * de outra pessoa.
     */
    DisableResult disable(String code) {
        Optional<Link> disabled = links.disable(code);
        if (disabled.isEmpty()) {
            return DisableResult.NOT_FOUND;
        }
        disables.increment();
        if (!resolver.invalidate(code, disabled.get())) {
            log.warn("link {} desativado no banco, mas o cache não confirmou a invalidação", code);
            return DisableResult.CACHE_NOT_INVALIDATED;
        }
        log.info("link {} desativado", code);
        return DisableResult.DISABLED;
    }
}

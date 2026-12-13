package dev.systemdesign.shortener;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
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

    LinkService(CodeGenerator generator, LinkRepository links, ShortenerProperties props, MeterRegistry registry) {
        this.generator = generator;
        this.links = links;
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
                .register(registry);
    }

    /**
     * Cria o link e devolve o código.
     *
     * <p>O laço é o mesmo para as duas estratégias. Com o contador, a primeira tentativa
     * sempre dá certo. Com o hash, cada colisão custa uma ida a mais ao banco.
     */
    String create(String longUrl) {
        for (int attempt = 0; attempt < maxAttempts; attempt++) {
            String code = generator.candidate(longUrl, attempt);
            if (links.insertIfAbsent(code, longUrl)) {
                linksCreated.increment();
                return code;
            }
            // Colisão. Se o código já aponta para esta mesma URL, ela foi encurtada antes
            // (o hash da mesma URL dá o mesmo código): devolve o link existente.
            if (links.findLongUrlAfterCollision(code).filter(longUrl::equals).isPresent()) {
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
}

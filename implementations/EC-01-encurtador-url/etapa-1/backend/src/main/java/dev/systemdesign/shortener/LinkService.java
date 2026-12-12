package dev.systemdesign.shortener;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.Optional;
import org.springframework.stereotype.Service;

@Service
class LinkService {

    private final CodeGenerator generator;
    private final LinkRepository links;
    private final int maxAttempts;
    private final Counter linksCreated;
    private final Counter retries;

    LinkService(CodeGenerator generator, LinkRepository links, ShortenerProperties props, MeterRegistry registry) {
        this.generator = generator;
        this.links = links;
        this.maxAttempts = props.maxAttempts();
        String strategy = props.codeStrategy().name().toLowerCase();
        // "links.shortened", não "links.created": o Prometheus reserva o sufixo _created para o
        // horário de criação de um contador, e o Micrometer cortaria o nome para links_total.
        this.linksCreated = Counter.builder("links.shortened")
                .tag("strategy", strategy)
                .register(registry);
        // Quantas vezes um código proposto já existia e foi preciso tentar outro.
        // Com o contador fica em zero; com o hash, cresce junto com a tabela.
        this.retries = Counter.builder("code.generation.retries")
                .tag("strategy", strategy)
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
        }
        throw new IllegalStateException(
                "nenhum código livre em " + maxAttempts + " tentativas: o espaço de códigos está saturado");
    }

    Optional<String> resolve(String code) {
        return links.findLongUrl(code);
    }
}

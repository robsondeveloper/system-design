package dev.systemdesign.shortener;

import com.fasterxml.jackson.annotation.JsonProperty;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.net.URI;
import java.net.URISyntaxException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
class LinkController {

    private static final Logger log = LoggerFactory.getLogger(LinkController.class);
    private static final int MAX_URL_LENGTH = 2048;

    record CreateLinkRequest(String url) {
    }

    record CreateLinkResponse(String code, @JsonProperty("short_url") String shortUrl) {
    }

    private final LinkService service;
    private final LinkResolver resolver;
    private final String baseUrl;
    private final HttpStatus redirectStatus;
    private final Counter redirectsFound;
    private final Counter redirectsNotFound;

    LinkController(LinkService service, LinkResolver resolver, ShortenerProperties props, MeterRegistry registry) {
        this.service = service;
        this.resolver = resolver;
        this.baseUrl = props.baseUrl();
        this.redirectStatus = HttpStatus.valueOf(props.redirectStatus());
        this.redirectsFound = Counter.builder("redirects").tag("result", "found").register(registry);
        this.redirectsNotFound = Counter.builder("redirects").tag("result", "not_found").register(registry);
    }

    @PostMapping("/api/links")
    ResponseEntity<CreateLinkResponse> create(@RequestBody CreateLinkRequest request) {
        String longUrl = validHttpUrl(request.url());
        String code = service.create(longUrl);
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(new CreateLinkResponse(code, baseUrl + "/" + code));
    }

    /**
     * O regex recusa, sem ir ao banco, o que não pode ser código (ex.: {@code /favicon.ico}).
     *
     * <p>Os códigos dividem o espaço de nomes com as outras rotas do app: {@code /metrics},
     * {@code /health} e {@code /error} também são base62 válidos, mas as rotas fixas têm
     * prioridade. Um link com um desses códigos ficaria inacessível. Por isso serviços
     * reais servem os links num domínio só deles e a API em outro.
     */
    @GetMapping("/{code:[0-9a-zA-Z]{1,7}}")
    ResponseEntity<Void> redirect(@PathVariable String code) {
        // LRU local → Redis → Postgres (LinkResolver). O controller não sabe de onde veio a URL.
        return resolver.resolve(code)
                .map(longUrl -> {
                    redirectsFound.increment();
                    // Com 302 o navegador volta ao servidor a cada clique. Com 301 ele guarda
                    // o destino e os cliques seguintes nem chegam aqui (experimento 6: veja
                    // quantas vezes esta linha aparece no log).
                    log.debug("redirect code={} status={}", code, redirectStatus.value());
                    return ResponseEntity.status(redirectStatus).location(URI.create(longUrl)).<Void>build();
                })
                .orElseGet(() -> {
                    redirectsNotFound.increment();
                    return ResponseEntity.notFound().build();
                });
    }

    private static String validHttpUrl(String raw) {
        if (raw == null || raw.isBlank()) {
            throw badRequest("o campo url é obrigatório");
        }
        String url = raw.strip();
        if (url.length() > MAX_URL_LENGTH) {
            throw badRequest("a url passa de " + MAX_URL_LENGTH + " caracteres");
        }
        try {
            URI uri = new URI(url);
            boolean http = "http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme());
            if (!http || uri.getHost() == null) {
                throw badRequest("use uma url absoluta http ou https");
            }
        } catch (URISyntaxException e) {
            throw badRequest("url inválida: " + e.getReason());
        }
        return url;
    }

    private static ResponseStatusException badRequest(String reason) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, reason);
    }
}

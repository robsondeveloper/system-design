package dev.systemdesign.shortener;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.net.URI;
import java.net.URISyntaxException;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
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

    /** @param expiresAt opcional (RF-05), ISO-8601: {@code "2027-01-31T23:59:59Z"} */
    record CreateLinkRequest(String url, @JsonProperty("expires_at") Instant expiresAt) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record CreateLinkResponse(String code, @JsonProperty("short_url") String shortUrl,
            @JsonProperty("expires_at") Instant expiresAt) {
    }

    /**
     * {@code clicks} é o que já foi consolidado no Postgres: fica até um {@code flush_interval}
     * atrás dos cliques de verdade (strategy redis ou memory).
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record StatsResponse(String code, String url, long clicks,
            @JsonProperty("created_at") Instant createdAt,
            @JsonProperty("expires_at") Instant expiresAt,
            String state,
            @JsonProperty("click_strategy") String clickStrategy,
            @JsonProperty("flush_interval_seconds") long flushIntervalSeconds) {
    }

    private final LinkService service;
    private final LinkResolver resolver;
    private final LinkRepository links;
    private final ClickCounter clicks;
    private final Clock clock;
    private final String baseUrl;
    private final HttpStatus redirectStatus;
    private final ShortenerProperties.Clicks clickConfig;
    private final Counter redirectsFound;
    private final Counter redirectsNotFound;
    private final Counter redirectsExpired;
    private final Counter redirectsDisabled;

    LinkController(LinkService service, LinkResolver resolver, LinkRepository links, ClickCounter clicks, Clock clock,
            ShortenerProperties props, MeterRegistry registry) {
        this.service = service;
        this.resolver = resolver;
        this.links = links;
        this.clicks = clicks;
        this.clock = clock;
        this.baseUrl = props.baseUrl();
        this.redirectStatus = HttpStatus.valueOf(props.redirectStatus());
        this.clickConfig = props.clicks();
        this.redirectsFound = Counter.builder("redirects").tag("result", "found").register(registry);
        this.redirectsNotFound = Counter.builder("redirects").tag("result", "not_found").register(registry);
        this.redirectsExpired = Counter.builder("redirects").tag("result", "expired").register(registry);
        this.redirectsDisabled = Counter.builder("redirects").tag("result", "disabled").register(registry);
    }

    @PostMapping("/api/links")
    ResponseEntity<CreateLinkResponse> create(@RequestBody CreateLinkRequest request) {
        String longUrl = validHttpUrl(request.url());
        Instant expiresAt = request.expiresAt();
        if (expiresAt != null && !expiresAt.isAfter(clock.instant())) {
            throw badRequest("expires_at precisa estar no futuro");
        }
        String code = service.create(longUrl, expiresAt);
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(new CreateLinkResponse(code, baseUrl + "/" + code, expiresAt));
    }

    @GetMapping("/api/links/{code:[0-9a-zA-Z]{1,7}}/stats")
    ResponseEntity<StatsResponse> stats(@PathVariable String code) {
        Optional<LinkRepository.Stats> stats = links.stats(code);
        return stats.map(s -> ResponseEntity.ok(new StatsResponse(s.code(), s.longUrl(), s.clicks(), s.createdAt(),
                        s.expiresAt(),
                        new Link(s.longUrl(), s.expiresAt(), s.disabled()).state(clock.instant()).name().toLowerCase(),
                        clickConfig.strategy().name().toLowerCase(), clickConfig.flushInterval().toSeconds())))
                .orElseGet(() -> ResponseEntity.notFound().build());
    }

    /**
     * Desativa o link (RF-07). Idempotente: repetir dá 204 de novo.
     *
     * <p>503 quando o banco marcou, mas o Redis não confirmou a invalidação. O link já está
     * desativado na fonte da verdade, mas cópias antigas podem redirecionar até o TTL. Repetir o
     * DELETE é seguro e termina o serviço. O nginx também pode repeti-lo em outra instância, porque
     * DELETE é idempotente (o POST não é).
     */
    @DeleteMapping("/api/links/{code:[0-9a-zA-Z]{1,7}}")
    ResponseEntity<Void> disable(@PathVariable String code) {
        return switch (service.disable(code)) {
            case DISABLED -> ResponseEntity.noContent().build();
            case NOT_FOUND -> ResponseEntity.notFound().build();
            case CACHE_NOT_INVALIDATED -> ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                    .header("Retry-After", "1").build();
        };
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
        // LRU local → Redis → Postgres (LinkResolver). O controller não sabe de onde veio o link.
        Optional<Link> link = resolver.resolve(code);
        if (link.isEmpty()) {
            redirectsNotFound.increment();
            return ResponseEntity.notFound().build();
        }
        return switch (link.get().state(clock.instant())) {
            case ACTIVE -> {
                redirectsFound.increment();
                // O +1 do clique. Nas estratégias redis e memory, não espera o banco (ClickCounter).
                clicks.record(code);
                // Com 302 o navegador volta ao servidor a cada clique: é o que permite contar o
                // clique e desativar o link depois. Com 301 ele guarda o destino, e os cliques
                // seguintes nem chegam aqui (experimento 6 da Etapa 1).
                log.debug("redirect code={} status={}", code, redirectStatus.value());
                yield ResponseEntity.status(redirectStatus).location(URI.create(link.get().longUrl())).build();
            }
            // 410 Gone, e não 404: o link existiu e não volta. Clientes e buscadores podem esquecê-lo.
            case EXPIRED -> {
                redirectsExpired.increment();
                yield ResponseEntity.status(HttpStatus.GONE).build();
            }
            case DISABLED -> {
                redirectsDisabled.increment();
                yield ResponseEntity.status(HttpStatus.GONE).build();
            }
        };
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

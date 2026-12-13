package dev.systemdesign.ratelimiter.gateway;

import io.micrometer.core.instrument.MeterRegistry;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.util.Collections;
import java.util.Set;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.util.UriComponentsBuilder;

/**
 * RF-01: encaminha ao upstream o que o {@link RateLimitFilter} deixou passar, com método,
 * caminho, query, headers e corpo, e devolve a resposta do upstream como veio (inclusive 4xx e
 * 5xx). É um proxy reverso mínimo: o objeto de estudo é o limite, não o proxy.
 */
@RestController
class ProxyController {

    // Headers "hop-by-hop" valem só para uma conexão e não são repassados (RFC 9110, 7.6.1).
    // Host e Content-Length o cliente HTTP recalcula; o HttpClient do JDK recusa os dois.
    private static final Set<String> NOT_FORWARDED = Set.of(
            "connection", "keep-alive", "proxy-connection", "transfer-encoding", "te", "trailer",
            "upgrade", "proxy-authorization", "proxy-authenticate", "host", "content-length", "expect");

    private final RestClient upstream;
    private final URI upstreamUrl;
    private final MeterRegistry registry;
    private final ClientIdentifier identifier;

    ProxyController(RestClient upstream, GatewayProperties properties, MeterRegistry registry,
                    ClientIdentifier identifier) {
        this.upstream = upstream;
        this.identifier = identifier;
        this.upstreamUrl = properties.upstreamUrl();
        this.registry = registry;
    }

    @RequestMapping("/**")
    ResponseEntity<byte[]> forward(HttpServletRequest request, @RequestBody(required = false) byte[] body) {
        URI target = UriComponentsBuilder.fromUri(upstreamUrl)
                .path(request.getRequestURI())
                .query(request.getQueryString())
                .build(true) // caminho e query já chegam codificados: não codificar de novo
                .toUri();

        var spec = upstream.method(HttpMethod.valueOf(request.getMethod()))
                .uri(target)
                .headers(headers -> copyRequestHeaders(request, headers, identifier.clientIp(request)));
        if (body != null) {
            spec.body(body);
        }
        // exchange() em vez de retrieve(): o 404 ou 500 do upstream é resposta a repassar,
        // não exceção.
        return spec.exchange((req, res) -> ResponseEntity.status(res.getStatusCode())
                .headers(headers -> copyResponseHeaders(res.getHeaders(), headers))
                .body(res.getBody().readAllBytes()));
    }

    @ExceptionHandler(ResourceAccessException.class)
    ResponseEntity<String> upstreamUnavailable(ResourceAccessException e) {
        registry.counter("gateway.upstream.failures").increment();
        return ResponseEntity.status(HttpStatus.BAD_GATEWAY).body("upstream indisponível\n");
    }

    private static void copyRequestHeaders(HttpServletRequest request, HttpHeaders target, String clientIp) {
        for (String name : Collections.list(request.getHeaderNames())) {
            if (!NOT_FORWARDED.contains(name.toLowerCase())) {
                target.addAll(name, Collections.list(request.getHeaders(name)));
            }
        }
        // O upstream vê o IP do gateway na conexão; o do cliente vai neste header. É o IP que o
        // ClientIdentifier aceitou: o X-Forwarded-For do nginx vale, o que o cliente forjou não.
        target.set("X-Forwarded-For", clientIp);
    }

    private static void copyResponseHeaders(HttpHeaders source, HttpHeaders target) {
        source.forEach((name, values) -> {
            if (!NOT_FORWARDED.contains(name.toLowerCase())) {
                target.addAll(name, values);
            }
        });
    }
}

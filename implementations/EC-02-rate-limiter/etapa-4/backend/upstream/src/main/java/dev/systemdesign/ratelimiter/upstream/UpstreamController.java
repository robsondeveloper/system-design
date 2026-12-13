package dev.systemdesign.ratelimiter.upstream;

import io.micrometer.core.instrument.MeterRegistry;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * Serviço fictício que o gateway protege. Não tem lógica de verdade: o que importa é contar
 * quantas requisições <b>chegaram</b> aqui ({@code upstream_requests_total{route}}). Comparando
 * com o que os clientes mandaram ao gateway, vê-se que o excesso foi barrado antes de virar
 * trabalho.
 *
 * <p>As três rotas existem desde já porque a Etapa 4 dá a cada uma um limite diferente
 * (login restrito, leitura folgada). Nesta etapa todas dividem o mesmo limite por cliente.
 */
@RestController
class UpstreamController {

    record LoginRequest(String username, String password) {}

    record LoginResponse(String token) {}

    record CreateLinkRequest(String url) {}

    record Link(String code, String url) {}

    private final Map<String, Link> links = new ConcurrentHashMap<>();
    private final AtomicLong sequence = new AtomicLong();
    private final MeterRegistry registry;

    UpstreamController(MeterRegistry registry) {
        this.registry = registry;
    }

    /** Login fictício: qualquer usuário com senha não vazia entra. */
    @PostMapping("/api/login")
    ResponseEntity<LoginResponse> login(@RequestBody LoginRequest request) {
        count("login");
        if (request.username() == null || request.password() == null || request.password().isBlank()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
        }
        return ResponseEntity.ok(new LoginResponse(UUID.randomUUID().toString()));
    }

    @PostMapping("/api/links")
    ResponseEntity<Link> createLink(@RequestBody CreateLinkRequest request) {
        count("create_link");
        if (request.url() == null || request.url().isBlank()) {
            return ResponseEntity.badRequest().build();
        }
        String code = Long.toString(sequence.incrementAndGet(), 36);
        var link = new Link(code, request.url());
        links.put(code, link);
        return ResponseEntity.status(HttpStatus.CREATED).body(link);
    }

    @GetMapping("/api/links/{code}")
    ResponseEntity<Link> getLink(@PathVariable String code) {
        count("get_link");
        var link = links.get(code);
        return link == null ? ResponseEntity.notFound().build() : ResponseEntity.ok(link);
    }

    private void count(String route) {
        registry.counter("upstream.requests", "route", route).increment();
    }
}

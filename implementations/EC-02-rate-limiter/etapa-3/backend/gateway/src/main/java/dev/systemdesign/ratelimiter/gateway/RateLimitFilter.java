package dev.systemdesign.ratelimiter.gateway;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tags;
import io.micrometer.core.instrument.Timer;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * O rate limit propriamente dito. Roda como filtro do servlet, antes do controller que
 * encaminha: a requisição rejeitada não chega a abrir conexão com o upstream. É o sentido de
 * pôr o limiter na porta de entrada: o excesso é barrado antes de virar trabalho.
 */
final class RateLimitFilter extends OncePerRequestFilter {

    // Endpoints do próprio gateway: o Prometheus raspando /metrics não deve gastar o limite
    // de ninguém nem ser barrado.
    private static final Set<String> GATEWAY_PATHS = Set.of("/metrics", "/health", "/error");

    private final RateLimiter limiter;
    private final ClientIdentifier identifier;
    private final String nodeId;
    private final Counter allowed;
    private final Counter rejected;
    private final Timer decisionTime;

    RateLimitFilter(RateLimiter limiter, ClientIdentifier identifier, String nodeId, Tags tags, MeterRegistry registry) {
        this.limiter = limiter;
        this.identifier = identifier;
        this.nodeId = nodeId;
        // Os rótulos algorithm e store dizem o que está rodando: os scripts k6 os leem daqui.
        this.allowed = registry.counter("ratelimit.decisions", tags.and("decision", "allowed"));
        this.rejected = registry.counter("ratelimit.decisions", tags.and("decision", "rejected"));
        // Quanto custa decidir: microssegundos na memória, uma ou três idas ao Redis fora dela.
        // p50 e p99 calculados no próprio gateway, sobre os últimos ~2 min: a média seria puxada
        // pelo aquecimento (JIT, conexão nova com o Redis).
        this.decisionTime = Timer.builder("ratelimit.decision.duration").tags(tags)
                .publishPercentiles(0.5, 0.99).register(registry);
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return GATEWAY_PATHS.contains(request.getRequestURI());
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        // Qual dos gateways atendeu: com o load balancer, muda a cada requisição.
        response.setHeader("X-Gateway-Node", nodeId);
        String client = identifier.identify(request);
        var decision = decisionTime.record(() -> limiter.tryAcquire(client));

        // RF-05: os headers vão em toda resposta, inclusive no 429 (com Remaining = 0), para o
        // cliente bem-comportado poder se regular antes de ser barrado.
        response.setHeader("X-RateLimit-Limit", Integer.toString(decision.limit()));
        response.setHeader("X-RateLimit-Remaining", Integer.toString(decision.remaining()));
        response.setHeader("X-RateLimit-Reset", Long.toString(decision.resetEpochSeconds()));

        if (decision.allowed()) {
            allowed.increment();
            chain.doFilter(request, response);
            return;
        }

        // RF-04: rejeita na hora, não enfileira. Uma fila só adiaria o problema: o abusador
        // continua mandando, a fila cresce, e o usuário normal espera atrás dele.
        rejected.increment();
        response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
        response.setHeader(HttpHeaders.RETRY_AFTER, Long.toString(decision.retryAfterSeconds()));
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write("""
                {"error":"too_many_requests","limit":%d,"retry_after_seconds":%d}"""
                .formatted(decision.limit(), decision.retryAfterSeconds()));
    }
}

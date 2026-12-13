package dev.systemdesign.ratelimiter.gateway;

import dev.systemdesign.ratelimiter.gateway.RateLimitRule.FailureMode;
import dev.systemdesign.ratelimiter.gateway.RedisTokenBucket.Decision;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * O rate limit propriamente dito. Roda como filtro do servlet, antes do controller que
 * encaminha: a requisição rejeitada não chega a abrir conexão com o upstream.
 *
 * <p>Nesta etapa, cada requisição passa por três perguntas:
 * <ol>
 *   <li>qual regra vale para esta rota ({@link RateLimitRules}, RF-06);</li>
 *   <li>quem é o cliente ({@link ClientIdentifier});</li>
 *   <li>o balde (regra, cliente) tem ficha? Se o Redis não responde em ~50 ms, a regra decide:
 *       fail-open deixa passar, fail-closed responde {@code 503} (RNF-04).</li>
 * </ol>
 */
final class RateLimitFilter extends OncePerRequestFilter {

    private static final Logger log = LoggerFactory.getLogger(RateLimitFilter.class);

    // Endpoints do próprio gateway: o Prometheus raspando /metrics não deve gastar o limite
    // de ninguém nem ser barrado.
    private static final Set<String> GATEWAY_PATHS = Set.of("/metrics", "/health", "/error");

    /**
     * Retry-After do 503 do fail-closed. Não há como saber quando o Redis volta; 5 s é um palpite
     * que evita o cliente martelar a cada 100 ms e não o deixa esperando um minuto por uma queda
     * que costuma durar o tempo de um restart.
     */
    static final long FAIL_CLOSED_RETRY_AFTER_SECONDS = 5;

    private final RateLimitRules rules;
    private final RedisTokenBucket bucket;
    private final ClientIdentifier identifier;
    private final String nodeId;
    private final MeterRegistry registry;
    private final Map<String, Counter> decisions = new HashMap<>();
    private final Timer decisionOk;
    private final Timer decisionFailed;
    // Para logar a queda e a volta do Redis uma vez cada, e não a cada requisição: a 2.000 req/s,
    // um log por falha seriam 2.000 linhas por segundo justo quando o sistema já está mal.
    private final AtomicBoolean storeHealthy = new AtomicBoolean(true);

    RateLimitFilter(RateLimitRules rules, RedisTokenBucket bucket, ClientIdentifier identifier, String nodeId,
                    MeterRegistry registry) {
        this.rules = rules;
        this.bucket = bucket;
        this.identifier = identifier;
        this.nodeId = nodeId;
        this.registry = registry;
        // Registradas na partida, uma série por regra e desfecho: aparecem no /metrics com 0
        // antes da primeira requisição, e o PromQL não precisa tratar série ausente.
        for (RateLimitRule rule : rules.all()) {
            for (String decision : new String[] {"allowed", "rejected", "fail-open", "fail-closed"}) {
                decisions.put(rule.name() + "/" + decision, Counter.builder("ratelimit.decisions")
                        .tag("rule", rule.name()).tag("decision", decision).register(registry));
            }
        }
        // Quanto custa decidir, separado pelo resultado: com o Redis ok, ~0,1 ms; com o Redis
        // travado, o timeout inteiro. p50 e p99 calculados no próprio gateway.
        this.decisionOk = decisionTimer(registry, "ok");
        this.decisionFailed = decisionTimer(registry, "store-error");
    }

    private static Timer decisionTimer(MeterRegistry registry, String result) {
        return Timer.builder("ratelimit.decision.duration").tag("result", result)
                .publishPercentiles(0.5, 0.99).register(registry);
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return GATEWAY_PATHS.contains(request.getRequestURI());
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        response.setHeader("X-Gateway-Node", nodeId);
        RateLimitRule rule = rules.match(request);
        // Qual regra pegou esta requisição: ajuda a depurar um rules.yml com a ordem errada.
        response.setHeader("X-RateLimit-Rule", rule.name());
        String client = identifier.identify(request);

        Decision decision;
        long start = System.nanoTime();
        try {
            decision = bucket.tryAcquire(rule.name() + ":" + client, rule.capacity(), rule.refillPerSecond());
            decisionOk.record(System.nanoTime() - start, TimeUnit.NANOSECONDS);
            storeRecovered();
        } catch (DataAccessException e) {
            decisionFailed.record(System.nanoTime() - start, TimeUnit.NANOSECONDS);
            storeFailed(e);
            onStoreFailure(rule, request, response, chain);
            return;
        }

        // RF-05: os headers vão em toda resposta decidida, inclusive no 429 (com Remaining = 0).
        response.setHeader("X-RateLimit-Limit", Integer.toString(decision.limit()));
        response.setHeader("X-RateLimit-Remaining", Integer.toString(decision.remaining()));
        response.setHeader("X-RateLimit-Reset", Long.toString(decision.resetEpochSeconds()));

        if (decision.allowed()) {
            count(rule, "allowed");
            chain.doFilter(request, response);
            return;
        }

        // RF-04: rejeita na hora, não enfileira.
        count(rule, "rejected");
        writeError(response, HttpStatus.TOO_MANY_REQUESTS, decision.retryAfterSeconds(), """
                {"error":"too_many_requests","rule":"%s","limit":%d,"retry_after_seconds":%d}"""
                .formatted(rule.name(), decision.limit(), decision.retryAfterSeconds()));
    }

    /**
     * RNF-04: o Redis não respondeu. Sem os headers {@code X-RateLimit-*}: não se sabe quantas
     * fichas o cliente tem, e inventar um número seria pior que não dizer.
     */
    private void onStoreFailure(RateLimitRule rule, HttpServletRequest request, HttpServletResponse response,
                                FilterChain chain) throws ServletException, IOException {
        if (rule.failureMode() == FailureMode.OPEN) {
            // Passa sem limite. O header deixa visível que esta resposta não foi limitada.
            count(rule, "fail-open");
            response.setHeader("X-RateLimit-Degraded", "fail-open");
            chain.doFilter(request, response);
            return;
        }
        // 503, e não 429: o cliente não fez nada de errado. O serviço é que não consegue
        // garantir o limite agora.
        count(rule, "fail-closed");
        writeError(response, HttpStatus.SERVICE_UNAVAILABLE, FAIL_CLOSED_RETRY_AFTER_SECONDS, """
                {"error":"rate_limiter_unavailable","rule":"%s","retry_after_seconds":%d}"""
                .formatted(rule.name(), FAIL_CLOSED_RETRY_AFTER_SECONDS));
    }

    private void storeFailed(DataAccessException e) {
        // Timeout: o Redis está lá, mas não respondeu a tempo (travado, sobrecarregado, rede).
        // O resto: a conexão caiu, e o Lettuce recusa o comando na hora, sem esperar.
        String reason = e instanceof QueryTimeoutException ? "timeout" : "unavailable";
        registry.counter("ratelimit.store.errors", "reason", reason).increment();
        if (storeHealthy.compareAndSet(true, false)) {
            log.warn("Redis do rate limit falhou ({}: {}). Regras fail-open deixam passar; fail-closed respondem 503.",
                    reason, e.getMostSpecificCause().getMessage());
        }
    }

    private void storeRecovered() {
        if (!storeHealthy.get() && storeHealthy.compareAndSet(false, true)) {
            log.info("Redis do rate limit voltou a responder.");
        }
    }

    private void count(RateLimitRule rule, String decision) {
        decisions.get(rule.name() + "/" + decision).increment();
    }

    private static void writeError(HttpServletResponse response, HttpStatus status, long retryAfter, String json)
            throws IOException {
        response.setStatus(status.value());
        response.setHeader(HttpHeaders.RETRY_AFTER, Long.toString(retryAfter));
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write(json);
    }
}

package dev.systemdesign.ratelimiter.gateway;

import dev.systemdesign.ratelimiter.gateway.RateLimitRule.FailureMode;
import dev.systemdesign.ratelimiter.gateway.RateLimitRule.Sync;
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
import java.time.Clock;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * O rate limit propriamente dito. Roda como filtro do servlet, antes do controller que
 * encaminha: a requisição rejeitada não chega a abrir conexão com o upstream.
 *
 * <p>Cada requisição passa por três perguntas:
 * <ol>
 *   <li>qual regra vale para esta rota ({@link RateLimitRules}, RF-06);</li>
 *   <li>quem é o cliente ({@link ClientIdentifier});</li>
 *   <li>o balde (regra, cliente) tem ficha? Quem responde depende da regra (Etapa 5):
 *     <ul>
 *       <li>{@code every-request}: o Redis do shard do cliente, como na Etapa 4, exceto para quem
 *           já está bloqueado ({@link BlockedClients}). Se o Redis não responde, fail-open ou
 *           fail-closed;</li>
 *       <li>{@code periodic}: a cópia local do balde ({@link LocalSyncedBuckets}), acertada com o
 *           Redis em segundo plano. Com o Redis fora, a cópia continua decidindo.</li>
 *     </ul>
 *   </li>
 * </ol>
 *
 * <p>O header {@code X-RateLimit-Decided-By} ({@code redis} ou {@code local}) diz quem decidiu.
 */
final class RateLimitFilter extends OncePerRequestFilter {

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
    private final LocalSyncedBuckets local;
    private final BlockedClients blocked;
    private final ClientIdentifier identifier;
    private final Clock clock;
    private final String nodeId;
    private final Map<String, Counter> decisions = new HashMap<>();
    private final Map<String, Timer> timers = new HashMap<>();

    RateLimitFilter(RateLimitRules rules, RedisTokenBucket bucket, LocalSyncedBuckets local, BlockedClients blocked,
                    ClientIdentifier identifier, Clock clock, String nodeId, MeterRegistry registry) {
        this.rules = rules;
        this.bucket = bucket;
        this.local = local;
        this.blocked = blocked;
        this.identifier = identifier;
        this.clock = clock;
        this.nodeId = nodeId;
        // Registradas na partida, uma série por desfecho possível de cada regra: aparecem no
        // /metrics com 0 antes da primeira requisição, e o PromQL não precisa tratar série ausente.
        // "where" diz quem decidiu: o Redis, ou o gateway sem ir ao Redis.
        for (RateLimitRule rule : rules.all()) {
            for (String outcome : outcomes(rule)) {
                String[] parts = outcome.split("/");
                decisions.put(rule.name() + "/" + outcome, Counter.builder("ratelimit.decisions")
                        .tag("rule", rule.name()).tag("decision", parts[0]).tag("where", parts[1]).register(registry));
            }
        }
        // Quanto custa decidir, por quem decidiu: no Redis, ~0,1 ms; localmente, microssegundos;
        // com o Redis travado, o timeout inteiro. p50 e p99 calculados no próprio gateway.
        for (String source : new String[] {"redis/ok", "redis/store-error", "local/ok"}) {
            String[] parts = source.split("/");
            timers.put(source, Timer.builder("ratelimit.decision.duration").tag("source", parts[0]).tag("result", parts[1])
                    .publishPercentiles(0.5, 0.99).register(registry));
        }
    }

    private static List<String> outcomes(RateLimitRule rule) {
        if (rule.sync() == Sync.PERIODIC) {
            return List.of("allowed/local", "rejected/local");
        }
        return List.of("allowed/redis", "rejected/redis", "rejected/local", "fail-open/none", "fail-closed/none");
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
        long start = System.nanoTime();

        if (rule.sync() == Sync.PERIODIC) {
            var result = local.tryAcquire(rule, client);
            timers.get("local/ok").record(System.nanoTime() - start, TimeUnit.NANOSECONDS);
            if (result.degraded()) {
                // O shard deste cliente está fora: o saldo é o deste gateway, sem os outros.
                response.setHeader("X-RateLimit-Degraded", "local");
            }
            respond(rule, result.decision(), "local", request, response, chain);
            return;
        }

        String key = rule.name() + ":" + client;
        Decision stillBlocked = blocked.check(key, clock.millis());
        if (stillBlocked != null) {
            timers.get("local/ok").record(System.nanoTime() - start, TimeUnit.NANOSECONDS);
            respond(rule, stillBlocked, "local", request, response, chain);
            return;
        }

        Decision decision;
        try {
            decision = bucket.tryAcquire(rule, client);
            timers.get("redis/ok").record(System.nanoTime() - start, TimeUnit.NANOSECONDS);
        } catch (DataAccessException e) {
            // Contado e logado em RedisShards.call; aqui só a política da regra.
            timers.get("redis/store-error").record(System.nanoTime() - start, TimeUnit.NANOSECONDS);
            onStoreFailure(rule, request, response, chain);
            return;
        }
        if (!decision.allowed()) {
            blocked.block(key, decision);
        }
        respond(rule, decision, "redis", request, response, chain);
    }

    private void respond(RateLimitRule rule, Decision decision, String where, HttpServletRequest request,
                         HttpServletResponse response, FilterChain chain) throws ServletException, IOException {
        response.setHeader("X-RateLimit-Decided-By", where);
        // RF-05: os headers vão em toda resposta decidida, inclusive no 429 (com Remaining = 0).
        response.setHeader("X-RateLimit-Limit", Integer.toString(decision.limit()));
        response.setHeader("X-RateLimit-Remaining", Integer.toString(decision.remaining()));
        response.setHeader("X-RateLimit-Reset", Long.toString(decision.resetEpochSeconds()));

        if (decision.allowed()) {
            count(rule, "allowed/" + where);
            chain.doFilter(request, response);
            return;
        }

        // RF-04: rejeita na hora, não enfileira.
        count(rule, "rejected/" + where);
        writeError(response, HttpStatus.TOO_MANY_REQUESTS, decision.retryAfterSeconds(), """
                {"error":"too_many_requests","rule":"%s","limit":%d,"retry_after_seconds":%d}"""
                .formatted(rule.name(), decision.limit(), decision.retryAfterSeconds()));
    }

    /**
     * RNF-04, regras every-request: o Redis não respondeu. Sem os headers {@code X-RateLimit-*}:
     * não se sabe quantas fichas o cliente tem, e inventar um número seria pior que não dizer.
     */
    private void onStoreFailure(RateLimitRule rule, HttpServletRequest request, HttpServletResponse response,
                                FilterChain chain) throws ServletException, IOException {
        if (rule.failureMode() == FailureMode.OPEN) {
            // Passa sem limite. O header deixa visível que esta resposta não foi limitada.
            count(rule, "fail-open/none");
            response.setHeader("X-RateLimit-Degraded", "fail-open");
            chain.doFilter(request, response);
            return;
        }
        // 503, e não 429: o cliente não fez nada de errado. O serviço é que não consegue
        // garantir o limite agora.
        count(rule, "fail-closed/none");
        writeError(response, HttpStatus.SERVICE_UNAVAILABLE, FAIL_CLOSED_RETRY_AFTER_SECONDS, """
                {"error":"rate_limiter_unavailable","rule":"%s","retry_after_seconds":%d}"""
                .formatted(rule.name(), FAIL_CLOSED_RETRY_AFTER_SECONDS));
    }

    private void count(RateLimitRule rule, String outcome) {
        decisions.get(rule.name() + "/" + outcome).increment();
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

package dev.systemdesign.ratelimiter.gateway;

import dev.systemdesign.ratelimiter.gateway.GatewayProperties.RuleProperties;
import dev.systemdesign.ratelimiter.gateway.RateLimitRule.FailureMode;
import dev.systemdesign.ratelimiter.gateway.RateLimitRule.Sync;
import jakarta.servlet.http.HttpServletRequest;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.stream.Stream;
import org.springframework.http.HttpMethod;
import org.springframework.http.server.PathContainer;
import org.springframework.web.util.pattern.PathPatternParser;

/**
 * As regras do {@code rules.yml}, na ordem do arquivo: vale a primeira que casar com o método e o
 * caminho; se nenhuma casar, a regra padrão. A ordem importa como num firewall: uma regra
 * genérica ({@code /api/**}) antes de uma específica a esconderia.
 *
 * <p>Tudo é validado na partida. Uma regra errada (capacidade 0, nome repetido, padrão inválido)
 * derruba o gateway antes de ele atender, em vez de virar um limite errado em produção.
 */
final class RateLimitRules {

    static final String DEFAULT_RULE = "default";

    private final List<RateLimitRule> rules;
    private final RateLimitRule defaultRule;

    RateLimitRules(GatewayProperties.RateLimit config) {
        var names = new HashSet<String>();
        var parsed = new ArrayList<RateLimitRule>();
        for (RuleProperties properties : config.rules()) {
            var rule = parse(properties, "gateway.rate-limit.rules[" + parsed.size() + "]");
            if (rule.name().equals(DEFAULT_RULE) || !names.add(rule.name())) {
                throw new IllegalArgumentException("nome de regra repetido ou reservado: " + rule.name());
            }
            parsed.add(rule);
        }
        this.rules = List.copyOf(parsed);
        var d = config.defaultRule();
        if (d.method() != null || d.path() != null) {
            throw new IllegalArgumentException("gateway.rate-limit.default-rule vale para o que sobrou: sem method nem path");
        }
        this.defaultRule = parse(new RuleProperties(DEFAULT_RULE, null, "/**", d.capacity(), d.refillPerMinute(),
                d.sync(), d.failureMode()), "gateway.rate-limit.default-rule");
    }

    RateLimitRule match(HttpServletRequest request) {
        return match(HttpMethod.valueOf(request.getMethod()), request.getRequestURI());
    }

    RateLimitRule match(HttpMethod method, String path) {
        PathContainer container = PathContainer.parsePath(path);
        for (RateLimitRule rule : rules) {
            if (rule.matches(method, container)) {
                return rule;
            }
        }
        return defaultRule;
    }

    /** As regras e a padrão, por último: para registrar as métricas de cada uma na partida. */
    List<RateLimitRule> all() {
        return Stream.concat(rules.stream(), Stream.of(defaultRule)).toList();
    }

    private static RateLimitRule parse(RuleProperties p, String where) {
        if (p.name() == null || !p.name().matches("[a-z0-9-]+")) {
            // O nome vai para a chave do Redis e para o rótulo da métrica: nada de espaço ou ':'.
            throw new IllegalArgumentException(where + ".name deve ter só [a-z0-9-]: " + p.name());
        }
        if (p.path() == null) {
            throw new IllegalArgumentException(where + ".path é obrigatório");
        }
        if (p.capacity() == null || p.capacity() < 1) {
            throw new IllegalArgumentException(where + ".capacity deve ser ao menos 1: " + p.capacity());
        }
        double perMinute = p.refillPerMinute() != null ? p.refillPerMinute() : p.capacity();
        if (perMinute <= 0) {
            throw new IllegalArgumentException(where + ".refill-per-minute deve ser positivo: " + perMinute);
        }
        if (p.failureMode() == null) {
            // Sem padrão de propósito: abrir ou fechar é decisão de quem escreve a regra.
            throw new IllegalArgumentException(where + ".failure-mode é obrigatório (open, closed ou local)");
        }
        // Sem sync, a regra é a da Etapa 4: o Redis decide cada requisição.
        Sync sync = p.sync() != null ? p.sync() : Sync.EVERY_REQUEST;
        // O modo de falha "local" só existe onde há balde local; e uma regra periodic, sem o Redis,
        // continua com o balde local de qualquer jeito: open ou closed ali seriam uma mentira.
        if ((sync == Sync.PERIODIC) != (p.failureMode() == FailureMode.LOCAL)) {
            throw new IllegalArgumentException(where + ": failure-mode local vai com sync periodic, e só com ele"
                    + " (sync " + sync + ", failure-mode " + p.failureMode() + ")");
        }
        HttpMethod method = p.method() == null || p.method().isBlank() ? null : HttpMethod.valueOf(p.method().strip().toUpperCase());
        return new RateLimitRule(p.name(), method, PathPatternParser.defaultInstance.parse(p.path()), p.capacity(),
                perMinute / 60.0, sync, p.failureMode());
    }
}

package dev.systemdesign.ratelimiter.gateway;

import java.net.URI;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Configuração do gateway. Padrões em {@code application.yml}; as regras de limite em
 * {@code rules.yml} (RF-06), importado pelo {@code application.yml}. No compose, o mesmo
 * {@code rules.yml} é montado no container: muda-se a regra sem rebuild.
 *
 * @param upstreamUrl    para onde as requisições permitidas são encaminhadas
 * @param nodeId         nome desta instância, no header {@code X-Gateway-Node} (mostra o round-robin)
 * @param trustedProxies IPs ou faixas CIDR de quem pode informar o IP do cliente no
 *                       {@code X-Forwarded-For} (o load balancer). Vazio: o header é ignorado
 * @param rateLimit      as regras por rota
 */
@ConfigurationProperties("gateway")
record GatewayProperties(URI upstreamUrl, String nodeId, List<String> trustedProxies, RateLimit rateLimit) {

    GatewayProperties {
        if (trustedProxies == null) {
            trustedProxies = List.of();
        }
    }

    /**
     * @param defaultRule a regra de quem não casa com nenhuma das {@code rules}
     * @param rules       regras por rota, na ordem: vale a primeira que casar
     */
    record RateLimit(RuleProperties defaultRule, List<RuleProperties> rules) {
        RateLimit {
            if (defaultRule == null) {
                throw new IllegalArgumentException("gateway.rate-limit.default-rule é obrigatória: toda rota precisa de um limite");
            }
            if (rules == null) {
                rules = List.of();
            }
        }
    }

    /**
     * Uma linha do {@code rules.yml}. Validada e convertida em {@link RateLimitRule} por
     * {@link RateLimitRules}.
     *
     * @param name            nome da regra: entra na chave do Redis e no rótulo das métricas
     * @param method          método HTTP; vazio casa com qualquer um
     * @param path            padrão de caminho do Spring ({@code /api/links/{code}}, {@code /api/**})
     * @param capacity        rajada máxima (fichas no balde)
     * @param refillPerMinute taxa sustentada; vazio = {@code capacity} (N/min com rajada de N)
     * @param failureMode     o que fazer quando o Redis não responde
     */
    record RuleProperties(String name, String method, String path, Integer capacity, Double refillPerMinute,
                          RateLimitRule.FailureMode failureMode) {}
}

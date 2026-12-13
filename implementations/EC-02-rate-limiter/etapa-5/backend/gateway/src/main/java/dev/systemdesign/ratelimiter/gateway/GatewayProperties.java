package dev.systemdesign.ratelimiter.gateway;

import java.net.URI;
import java.time.Duration;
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
 * @param redis          os shards do Redis e o timeout de cada comando
 * @param rateLimit      as regras por rota
 */
@ConfigurationProperties("gateway")
record GatewayProperties(URI upstreamUrl, String nodeId, List<String> trustedProxies, Redis redis, RateLimit rateLimit) {

    GatewayProperties {
        if (trustedProxies == null) {
            trustedProxies = List.of();
        }
    }

    /**
     * Etapa 5: o estado fica em vários Redis, e cada cliente mora em um só ({@link RedisShards}).
     *
     * @param shards  {@code host:port} de cada instância. A ordem importa: o shard de um cliente é
     *                {@code hash(cliente) % N}, e N é o tamanho desta lista
     * @param timeout teto de cada comando (50 ms; ver a Etapa 4)
     */
    record Redis(List<String> shards, Duration timeout) {
        Redis {
            if (shards == null || shards.isEmpty()) {
                throw new IllegalArgumentException("gateway.redis.shards precisa de ao menos um host:port");
            }
            if (timeout == null) {
                timeout = Duration.ofMillis(50);
            }
        }
    }

    /**
     * @param syncInterval de quanto em quanto tempo as regras {@code periodic} mandam ao Redis o que
     *                     gastaram localmente (Etapa 5)
     * @param defaultRule  a regra de quem não casa com nenhuma das {@code rules}
     * @param rules        regras por rota, na ordem: vale a primeira que casar
     */
    record RateLimit(Duration syncInterval, RuleProperties defaultRule, List<RuleProperties> rules) {
        RateLimit {
            if (syncInterval == null) {
                syncInterval = Duration.ofMillis(200);
            }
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
     * @param sync            quem decide: o Redis a cada requisição, ou o gateway com acerto periódico
     * @param failureMode     o que fazer quando o Redis não responde
     */
    record RuleProperties(String name, String method, String path, Integer capacity, Double refillPerMinute,
                          RateLimitRule.Sync sync, RateLimitRule.FailureMode failureMode) {}
}

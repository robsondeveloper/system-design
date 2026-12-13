package dev.systemdesign.ratelimiter.gateway;

import java.net.URI;
import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Configuração do gateway. Padrões em {@code application.yml}; no compose, por variável de
 * ambiente (ex.: {@code GATEWAY_RATE_LIMIT_ALGORITHM=sliding-log}).
 *
 * @param upstreamUrl    para onde as requisições permitidas são encaminhadas
 * @param nodeId         nome desta instância, no header {@code X-Gateway-Node} (mostra o round-robin)
 * @param trustedProxies IPs ou faixas CIDR de quem pode informar o IP do cliente no
 *                       {@code X-Forwarded-For} (o load balancer). Vazio: o header é ignorado
 * @param rateLimit      limite por cliente
 */
@ConfigurationProperties("gateway")
record GatewayProperties(URI upstreamUrl, String nodeId, List<String> trustedProxies, RateLimit rateLimit) {

    GatewayProperties {
        if (trustedProxies == null) {
            trustedProxies = List.of();
        }
    }

    enum Algorithm { FIXED_WINDOW, SLIDING_LOG, TOKEN_BUCKET }

    /**
     * Onde fica o estado dos clientes.
     * <ul>
     *   <li>{@code MEMORY}: no mapa de cada gateway (Etapa 2). Com N gateways, cada um conta só o
     *       que passou por ele, e o cliente consegue até N × o limite.</li>
     *   <li>{@code REDIS_NAIVE}: no Redis, com leitura e escrita separadas. Compartilhado, mas com
     *       race condition. Errado de propósito; só para o token bucket.</li>
     *   <li>{@code REDIS_LUA}: no Redis, num script Lua atômico. A correção.</li>
     * </ul>
     */
    enum Store { MEMORY, REDIS_NAIVE, REDIS_LUA }

    /**
     * @param algorithm   qual algoritmo decide
     * @param store       onde fica o estado
     * @param limit       requisições por janela (RF-03: 100; o lab usa 10). Fixed window e
     *                    sliding log usam direto; o token bucket deriva dele o que não for dado
     * @param window      tamanho da janela
     * @param tokenBucket capacidade e taxa do token bucket
     */
    record RateLimit(Algorithm algorithm, Store store, int limit, Duration window, TokenBucket tokenBucket) {
        RateLimit {
            if (store == Store.REDIS_NAIVE && algorithm != Algorithm.TOKEN_BUCKET) {
                // Um exemplo de race basta; os outros dois algoritmos só existem na versão correta.
                throw new IllegalArgumentException("gateway.rate-limit.store=redis-naive só existe para o token-bucket");
            }
            if (limit < 1) {
                throw new IllegalArgumentException("gateway.rate-limit.limit deve ser ao menos 1: " + limit);
            }
            if (window.toMillis() < 1000) {
                throw new IllegalArgumentException("gateway.rate-limit.window deve ter ao menos 1 s: " + window);
            }
            if (tokenBucket == null) {
                tokenBucket = new TokenBucket(null, null);
            }
        }

        /** Rajada máxima: a configurada, ou o próprio limite. */
        int capacity() {
            return tokenBucket.capacity() != null ? tokenBucket.capacity() : limit;
        }

        /** Taxa sustentada: a configurada, ou limite / janela (100/min → 1,67 ficha/s). */
        double refillPerSecond() {
            return tokenBucket.refillPerSecond() != null
                    ? tokenBucket.refillPerSecond()
                    : limit / (window.toMillis() / 1000.0);
        }
    }

    /** Campos vazios (null) são derivados do limite e da janela. */
    record TokenBucket(Integer capacity, Double refillPerSecond) {
        TokenBucket {
            if (capacity != null && capacity < 1) {
                throw new IllegalArgumentException("gateway.rate-limit.token-bucket.capacity deve ser ao menos 1: " + capacity);
            }
            if (refillPerSecond != null && refillPerSecond <= 0) {
                throw new IllegalArgumentException("gateway.rate-limit.token-bucket.refill-per-second deve ser positivo: " + refillPerSecond);
            }
        }
    }
}

package dev.systemdesign.ratelimiter.gateway;

import java.net.URI;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Configuração do gateway. Padrões em {@code application.yml}; no compose, por variável de
 * ambiente (ex.: {@code GATEWAY_RATE_LIMIT_ALGORITHM=sliding-log}).
 *
 * @param upstreamUrl para onde as requisições permitidas são encaminhadas
 * @param rateLimit   limite por cliente
 */
@ConfigurationProperties("gateway")
record GatewayProperties(URI upstreamUrl, RateLimit rateLimit) {

    enum Algorithm { FIXED_WINDOW, SLIDING_LOG, TOKEN_BUCKET }

    /**
     * @param algorithm   qual algoritmo decide
     * @param limit       requisições por janela (RF-03: 100; o lab usa 10). Fixed window e
     *                    sliding log usam direto; o token bucket deriva dele o que não for dado
     * @param window      tamanho da janela
     * @param tokenBucket capacidade e taxa do token bucket
     */
    record RateLimit(Algorithm algorithm, int limit, Duration window, TokenBucket tokenBucket) {
        RateLimit {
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

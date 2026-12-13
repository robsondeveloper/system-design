package dev.systemdesign.ratelimiter.gateway;

import java.net.URI;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Configuração do gateway. Padrões em {@code application.yml}; no compose, por variável de
 * ambiente (ex.: {@code GATEWAY_RATE_LIMIT_LIMIT=10} para o lab do curso).
 *
 * @param upstreamUrl para onde as requisições permitidas são encaminhadas
 * @param rateLimit   limite por cliente
 */
@ConfigurationProperties("gateway")
record GatewayProperties(URI upstreamUrl, RateLimit rateLimit) {

    /**
     * @param limit  requisições permitidas por janela (RF-03: 100; o lab usa 10)
     * @param window tamanho da janela, alinhada ao relógio (60 s → zera a cada minuto cheio)
     */
    record RateLimit(int limit, Duration window) {
        RateLimit {
            if (limit < 1) {
                throw new IllegalArgumentException("gateway.rate-limit.limit deve ser ao menos 1: " + limit);
            }
            if (window.toMillis() < 1000) {
                throw new IllegalArgumentException("gateway.rate-limit.window deve ter ao menos 1 s: " + window);
            }
        }
    }
}

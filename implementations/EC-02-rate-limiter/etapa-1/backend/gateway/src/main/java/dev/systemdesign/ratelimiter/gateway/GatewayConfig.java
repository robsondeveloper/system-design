package dev.systemdesign.ratelimiter.gateway;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.net.http.HttpClient;
import java.time.Clock;
import java.time.Duration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.web.client.RestClient;

@Configuration(proxyBeanMethods = false)
class GatewayConfig {

    /** Relógio injetável: os testes avançam o tempo para atravessar a borda da janela. */
    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }

    @Bean
    FixedWindowRateLimiter rateLimiter(GatewayProperties properties, Clock clock, MeterRegistry registry) {
        var config = properties.rateLimit();
        var limiter = new FixedWindowRateLimiter(config.limit(), config.window(), clock);
        // Quantos clientes têm estado agora: é a memória que o limiter ocupa (Experimento 3).
        Gauge.builder("ratelimit.clients.tracked", limiter, FixedWindowRateLimiter::trackedClients)
                .register(registry);
        return limiter;
    }

    @Bean
    RateLimitFilter rateLimitFilter(FixedWindowRateLimiter limiter, MeterRegistry registry) {
        return new RateLimitFilter(limiter, registry);
    }

    @Bean
    RestClient upstreamClient() {
        // HTTP/1.1 explícito: o padrão do HttpClient do JDK tenta o upgrade para h2c a cada
        // conexão nova, um vaivém inútil com o Tomcat do upstream.
        var http = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(1))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
        var factory = new JdkClientHttpRequestFactory(http);
        factory.setReadTimeout(Duration.ofSeconds(5));
        return RestClient.builder().requestFactory(factory).build();
    }

    @Bean
    ExpiredWindowCleaner expiredWindowCleaner(FixedWindowRateLimiter limiter) {
        return new ExpiredWindowCleaner(limiter);
    }

    /** Limpa as janelas vencidas a cada 10 s; o estado de um cliente parado some em até ~1 janela. */
    static final class ExpiredWindowCleaner {
        private final FixedWindowRateLimiter limiter;

        ExpiredWindowCleaner(FixedWindowRateLimiter limiter) {
            this.limiter = limiter;
        }

        @Scheduled(fixedDelay = 10_000)
        void clean() {
            limiter.evictExpired();
        }
    }
}

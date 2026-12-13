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

    /** O algoritmo vem da config; o resto do gateway só conhece a interface. */
    @Bean
    RateLimiter rateLimiter(GatewayProperties properties, Clock clock, MeterRegistry registry) {
        var config = properties.rateLimit();
        RateLimiter limiter = switch (config.algorithm()) {
            case FIXED_WINDOW -> new FixedWindowRateLimiter(config.limit(), config.window(), clock);
            case SLIDING_LOG -> new SlidingWindowLogRateLimiter(config.limit(), config.window(), clock);
            case TOKEN_BUCKET -> new TokenBucketRateLimiter(config.capacity(), config.refillPerSecond(), clock);
        };
        // Quantos clientes têm estado agora: é a memória que o limiter ocupa (Experimento 3).
        Gauge.builder("ratelimit.clients.tracked", limiter, RateLimiter::trackedClients)
                .tag("algorithm", algorithmTag(config.algorithm()))
                .register(registry);
        return limiter;
    }

    @Bean
    RateLimitFilter rateLimitFilter(RateLimiter limiter, GatewayProperties properties, MeterRegistry registry) {
        return new RateLimitFilter(limiter, algorithmTag(properties.rateLimit().algorithm()), registry);
    }

    /** O mesmo nome da config: FIXED_WINDOW → fixed-window. */
    static String algorithmTag(GatewayProperties.Algorithm algorithm) {
        return algorithm.name().toLowerCase().replace('_', '-');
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
    ExpiredWindowCleaner expiredWindowCleaner(RateLimiter limiter) {
        return new ExpiredWindowCleaner(limiter);
    }

    /** Limpa o estado vencido a cada 10 s; o de um cliente parado some em até ~1 janela. */
    static final class ExpiredWindowCleaner {
        private final RateLimiter limiter;

        ExpiredWindowCleaner(RateLimiter limiter) {
            this.limiter = limiter;
        }

        @Scheduled(fixedDelay = 10_000)
        void clean() {
            limiter.evictExpired();
        }
    }
}

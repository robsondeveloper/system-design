package dev.systemdesign.ratelimiter.gateway;

import io.micrometer.core.instrument.FunctionCounter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Tags;
import java.net.http.HttpClient;
import java.time.Clock;
import java.time.Duration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.StringRedisTemplate;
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

    /** O algoritmo e o lugar do estado vêm da config; o resto do gateway só conhece a interface. */
    @Bean
    RateLimiter rateLimiter(GatewayProperties properties, Clock clock, MeterRegistry registry, StringRedisTemplate redis) {
        var config = properties.rateLimit();
        RateLimiter limiter = switch (config.store()) {
            case MEMORY -> switch (config.algorithm()) {
                case FIXED_WINDOW -> new FixedWindowRateLimiter(config.limit(), config.window(), clock);
                case SLIDING_LOG -> new SlidingWindowLogRateLimiter(config.limit(), config.window(), clock);
                case TOKEN_BUCKET -> new TokenBucketRateLimiter(config.capacity(), config.refillPerSecond(), clock);
            };
            case REDIS_LUA -> switch (config.algorithm()) {
                case FIXED_WINDOW -> RedisLuaRateLimiter.fixedWindow(redis, config.limit(), config.window(), clock);
                case SLIDING_LOG -> RedisLuaRateLimiter.slidingLog(redis, config.limit(), config.window(), clock);
                case TOKEN_BUCKET -> RedisLuaRateLimiter.tokenBucket(redis, config.capacity(), config.refillPerSecond(), clock);
            };
            // GatewayProperties já recusou redis-naive com outro algoritmo.
            case REDIS_NAIVE -> new RedisNaiveTokenBucketRateLimiter(redis, config.capacity(), config.refillPerSecond(), clock);
        };
        Tags tags = tags(config);
        // Quantos clientes têm estado agora: é a memória que o limiter ocupa (Experimento 3).
        // Na memória, os deste gateway; no Redis, as chaves de todos.
        Gauge.builder("ratelimit.clients.tracked", limiter, RateLimiter::trackedClients).tags(tags).register(registry);
        if (limiter instanceof RedisBacked redisBacked) {
            FunctionCounter.builder("ratelimit.redis.roundtrips", redisBacked, RedisBacked::roundTrips)
                    .description("idas e voltas ao Redis: 1 por decisão com Lua, 3 no modo ingênuo")
                    .tags(tags).register(registry);
        }
        return limiter;
    }

    @Bean
    ClientIdentifier clientIdentifier(GatewayProperties properties) {
        return new ClientIdentifier(properties.trustedProxies());
    }

    @Bean
    RateLimitFilter rateLimitFilter(RateLimiter limiter, ClientIdentifier identifier, GatewayProperties properties,
                                    MeterRegistry registry) {
        return new RateLimitFilter(limiter, identifier, properties.nodeId(), tags(properties.rateLimit()), registry);
    }

    /** Rótulos das métricas do limiter, com os nomes da config: FIXED_WINDOW → fixed-window. */
    static Tags tags(GatewayProperties.RateLimit config) {
        return Tags.of("algorithm", name(config.algorithm()), "store", name(config.store()));
    }

    private static String name(Enum<?> value) {
        return value.name().toLowerCase().replace('_', '-');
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

    /**
     * Limpa o estado vencido a cada 10 s; o de um cliente parado some em até ~1 janela. Só tem
     * efeito na memória: no Redis, o TTL de cada chave faz esse trabalho.
     */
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

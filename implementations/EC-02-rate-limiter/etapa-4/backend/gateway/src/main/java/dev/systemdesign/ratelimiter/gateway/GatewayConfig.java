package dev.systemdesign.ratelimiter.gateway;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.net.http.HttpClient;
import java.time.Clock;
import java.time.Duration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

@Configuration(proxyBeanMethods = false)
class GatewayConfig {

    /** Relógio injetável: os testes avançam o tempo para testar refill e Retry-After. */
    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }

    @Bean
    RateLimitRules rateLimitRules(GatewayProperties properties) {
        return new RateLimitRules(properties.rateLimit());
    }

    @Bean
    RedisTokenBucket redisTokenBucket(StringRedisTemplate redis, Clock clock, MeterRegistry registry) {
        var bucket = new RedisTokenBucket(redis, clock);
        // Quantos baldes existem agora (chaves no Redis): -1 quando o Redis está fora.
        Gauge.builder("ratelimit.buckets.tracked", bucket, RedisTokenBucket::trackedBuckets).register(registry);
        return bucket;
    }

    @Bean
    ClientIdentifier clientIdentifier(GatewayProperties properties) {
        return new ClientIdentifier(properties.trustedProxies());
    }

    @Bean
    RateLimitFilter rateLimitFilter(RateLimitRules rules, RedisTokenBucket bucket, ClientIdentifier identifier,
                                    GatewayProperties properties, MeterRegistry registry) {
        return new RateLimitFilter(rules, bucket, identifier, properties.nodeId(), registry);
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
}

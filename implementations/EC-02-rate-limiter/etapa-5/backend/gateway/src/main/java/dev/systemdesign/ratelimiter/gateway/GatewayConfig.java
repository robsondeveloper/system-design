package dev.systemdesign.ratelimiter.gateway;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.net.http.HttpClient;
import java.time.Clock;
import java.time.Duration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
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

    /** Uma conexão por shard do Redis (Etapa 5). Fechada com o contexto (AutoCloseable). */
    @Bean
    RedisShards redisShards(GatewayProperties properties, MeterRegistry registry) {
        return new RedisShards(properties.redis().shards(), properties.redis().timeout(), registry);
    }

    @Bean
    RedisTokenBucket redisTokenBucket(RedisShards shards, Clock clock) {
        return new RedisTokenBucket(shards, clock);
    }

    @Bean
    LocalSyncedBuckets localSyncedBuckets(RedisTokenBucket bucket, RedisShards shards, Clock clock,
                                          GatewayProperties properties, MeterRegistry registry) {
        var local = new LocalSyncedBuckets(bucket, shards, clock, properties.rateLimit().syncInterval());
        // Quantas cópias locais de balde este gateway guarda agora.
        Gauge.builder("ratelimit.local.buckets", local, LocalSyncedBuckets::size).register(registry);
        return local;
    }

    @Bean
    BlockedClients blockedClients(MeterRegistry registry) {
        var blocked = new BlockedClients();
        // Quantos clientes este gateway recusa agora sem perguntar ao Redis.
        Gauge.builder("ratelimit.blocked.clients", blocked, BlockedClients::size).register(registry);
        return blocked;
    }

    @Bean
    SyncScheduler syncScheduler(LocalSyncedBuckets local, BlockedClients blocked, Clock clock,
                                GatewayProperties properties, MeterRegistry registry) {
        return new SyncScheduler(local, blocked, clock, properties.rateLimit().syncInterval(), registry);
    }

    @Bean
    ClientIdentifier clientIdentifier(GatewayProperties properties) {
        return new ClientIdentifier(properties.trustedProxies());
    }

    @Bean
    RateLimitFilter rateLimitFilter(RateLimitRules rules, RedisTokenBucket bucket, LocalSyncedBuckets local,
                                    BlockedClients blocked, ClientIdentifier identifier, Clock clock,
                                    GatewayProperties properties, MeterRegistry registry) {
        return new RateLimitFilter(rules, bucket, local, blocked, identifier, clock, properties.nodeId(), registry);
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

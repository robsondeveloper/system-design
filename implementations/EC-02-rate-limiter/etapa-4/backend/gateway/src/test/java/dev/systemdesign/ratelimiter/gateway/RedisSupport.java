package dev.systemdesign.ratelimiter.gateway;

import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * Um Redis de verdade (Testcontainers), com a mesma imagem e configuração do docker-compose.yml,
 * dividido por todos os testes da JVM: sobe uma vez e morre com ela.
 */
final class RedisSupport {

    static final GenericContainer<?> REDIS = start();
    private static final StringRedisTemplate TEMPLATE = template();

    private RedisSupport() {}

    static String host() {
        return REDIS.getHost();
    }

    static int port() {
        return REDIS.getMappedPort(6379);
    }

    /** Um StringRedisTemplate fora do Spring, para os testes dos algoritmos sozinhos. */
    static StringRedisTemplate redis() {
        return TEMPLATE;
    }

    /** Apaga tudo: cada teste de algoritmo começa sem estado, como um mapa novo em memória. */
    static void flush() {
        TEMPLATE.execute((org.springframework.data.redis.core.RedisCallback<Void>) c -> {
            c.serverCommands().flushAll();
            return null;
        });
    }

    private static GenericContainer<?> start() {
        var redis = new GenericContainer<>(DockerImageName.parse("redis:8"))
                .withExposedPorts(6379)
                .withCommand("redis-server", "--save", "", "--appendonly", "no");
        redis.start();
        return redis;
    }

    private static StringRedisTemplate template() {
        var factory = new LettuceConnectionFactory(new RedisStandaloneConfiguration(host(), port()));
        factory.afterPropertiesSet();
        factory.start();
        return new StringRedisTemplate(factory);
    }
}

package dev.systemdesign.ratelimiter.gateway;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.util.List;
import org.springframework.data.redis.core.RedisCallback;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * Redis de verdade (Testcontainers), com a mesma imagem e configuração do docker-compose.yml,
 * divididos por todos os testes da JVM: sobem uma vez e morrem com ela. São dois, para os testes
 * de sharding; o segundo só sobe se algum teste pedir.
 */
final class RedisSupport {

    static final GenericContainer<?> REDIS = start();

    private RedisSupport() {}

    /** O segundo shard, criado na primeira vez que alguém o pede. */
    private static final class Second {
        static final GenericContainer<?> REDIS = start();
    }

    static GenericContainer<?> start() {
        var redis = new GenericContainer<>(DockerImageName.parse("redis:8"))
                .withExposedPorts(6379)
                .withCommand("redis-server", "--save", "", "--appendonly", "no");
        redis.start();
        return redis;
    }

    static String address(GenericContainer<?> redis) {
        return redis.getHost() + ":" + redis.getMappedPort(6379);
    }

    /** {@code host:port} do Redis principal: um shard só. */
    static String shard() {
        return address(REDIS);
    }

    /** Dois shards, para gateway.redis.shards. */
    static String twoShards() {
        return address(REDIS) + "," + address(Second.REDIS);
    }

    /**
     * Um {@link RedisShards} fora do Spring, para os testes dos algoritmos sozinhos. Timeout de
     * 2 s: os testes de rajada dividem a máquina com o Redis, e o assunto ali não é o timeout.
     */
    static RedisShards shards(SimpleMeterRegistry registry, String... addresses) {
        return new RedisShards(List.of(addresses.length == 0 ? new String[] {shard()} : addresses),
                Duration.ofSeconds(2), registry);
    }

    /** Apaga tudo: cada teste de algoritmo começa sem estado. */
    static void flush(RedisShards shards) {
        for (var shard : shards.all()) {
            shard.redis().execute((RedisCallback<Void>) c -> {
                c.serverCommands().flushAll();
                return null;
            });
        }
    }
}

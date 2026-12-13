package dev.systemdesign.ratelimiter.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.util.HashSet;
import java.util.Set;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

/** Etapa 5: cada cliente mora num shard só, o mesmo em todo gateway, e os clientes se espalham por igual. */
class RedisShardsTest {

    @Test
    void theShardDependsOnlyOnTheClientAndIsStable() {
        // Valores fixos: CRC32 é o mesmo em qualquer JVM e em qualquer gateway.
        int shard = RedisShards.index("user:alice", 3);
        for (int i = 0; i < 100; i++) {
            assertThat(RedisShards.index("user:alice", 3)).isEqualTo(shard);
        }
        assertThat(RedisShards.index("user:alice", 1)).isZero();
    }

    @Test
    void clientsSpreadEvenlyAcrossShards() {
        int clients = 30_000;
        int[] perShard = new int[3];
        IntStream.range(0, clients).forEach(i -> perShard[RedisShards.index("user:user-" + i, 3)]++);
        for (int count : perShard) {
            assertThat(count).isBetween((int) (clients / 3 * 0.95), (int) (clients / 3 * 1.05));
        }
    }

    /**
     * Mudar o número de shards remapeia a maioria dos clientes (módulo, e não consistent hashing).
     * De 3 para 4, só fica no lugar quem tem hash % 3 == hash % 4: cerca de 1/4.
     */
    @Test
    void changingTheShardCountMovesMostClients() {
        int clients = 30_000;
        long stayed = IntStream.range(0, clients)
                .filter(i -> RedisShards.index("user:user-" + i, 3) == RedisShards.index("user:user-" + i, 4))
                .count();
        assertThat((double) stayed / clients).isBetween(0.20, 0.30);
    }

    /** Os baldes de todas as regras de um cliente ficam no mesmo shard: a chave do hash é o cliente. */
    @Test
    void allBucketsOfAClientLiveInTheSameShard() {
        try (var shards = RedisSupport.shards(new SimpleMeterRegistry(), RedisSupport.twoShards().split(","))) {
            RedisSupport.flush(shards);
            var bucket = new RedisTokenBucket(shards, Clock.systemUTC());
            for (String rule : new String[] {"login", "create-link", "default"}) {
                bucket.tryAcquire(rule, "user:alice", 10, 1);
                bucket.tryAcquire(rule, "user:bob", 10, 1);
            }
            for (String client : new String[] {"user:alice", "user:bob"}) {
                var home = shards.shardFor(client);
                for (var shard : shards.all()) {
                    Set<String> keys = keys(shard, "rl:tb:*:" + client);
                    assertThat(keys).as("%s no shard %s", client, shard.name()).hasSize(shard == home ? 3 : 0);
                }
            }
        }
    }

    private static Set<String> keys(RedisShards.Shard shard, String pattern) {
        Set<String> keys = shard.redis().keys(pattern);
        return keys == null ? Set.of() : new HashSet<>(keys);
    }

}

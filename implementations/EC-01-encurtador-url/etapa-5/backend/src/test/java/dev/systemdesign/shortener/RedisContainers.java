package dev.systemdesign.shortener;

import java.util.Map;
import java.util.stream.Collectors;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.utility.DockerImageName;

/** Redis com a mesma configuração do docker-compose.yml, variando só a memória e a política. */
final class RedisContainers {

    private RedisContainers() {
    }

    static GenericContainer<?> create(String maxmemory, String policy) {
        return new GenericContainer<>(DockerImageName.parse("redis:8"))
                .withExposedPorts(6379)
                // Cache não persiste nada (--save "" e --appendonly no): o que se perde num
                // restart volta do Postgres no próximo miss.
                .withCommand("redis-server", "--maxmemory", maxmemory, "--maxmemory-policy", policy,
                        "--save", "", "--appendonly", "no");
    }

    /** Campos do INFO do Redis (ex.: {@code evicted_keys}), lidos pelo redis-cli do container. */
    static Map<String, String> info(GenericContainer<?> redis) {
        try {
            String out = redis.execInContainer("redis-cli", "INFO").getStdout();
            return out.lines()
                    .filter(line -> line.contains(":") && !line.startsWith("#"))
                    .map(line -> line.strip().split(":", 2))
                    .collect(Collectors.toMap(kv -> kv[0], kv -> kv[1], (a, b) -> b));
        } catch (Exception e) {
            throw new IllegalStateException("não deu para ler o INFO do Redis", e);
        }
    }
}

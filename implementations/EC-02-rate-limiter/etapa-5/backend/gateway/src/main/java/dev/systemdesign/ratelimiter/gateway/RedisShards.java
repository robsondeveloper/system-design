package dev.systemdesign.ratelimiter.gateway;

import io.lettuce.core.ClientOptions;
import io.lettuce.core.ClientOptions.DisconnectedBehavior;
import io.lettuce.core.SocketOptions;
import io.lettuce.core.resource.ClientResources;
import io.lettuce.core.resource.Delay;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;
import java.util.zip.CRC32;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceClientConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * Etapa 5: o estado do rate limit dividido entre vários Redis (sharding por chave).
 *
 * <p>Um Redis faz ~100 mil operações/s: basta para os 35 mil/s do pico do curso, mas 1M req/s
 * pediria ~10. Cada cliente mora num shard só, escolhido por {@code hash(cliente) % N}. É o
 * cliente, e não a chave inteira ({@code regra:cliente}), que entra no hash: todos os baldes de um
 * cliente ficam na mesma instância. O script Lua continua atômico, porque toca uma chave de um
 * shard só, e um shard fora do ar só afeta os clientes que moram nele.
 *
 * <p>Também faz, para cada shard, o que a Etapa 4 fazia para o Redis único: timeout de 50 ms,
 * recusar comandos com a conexão caída, reconexão rápida, um log na queda e um na volta, e as
 * métricas de chamadas e de erros.
 */
final class RedisShards implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(RedisShards.class);

    /**
     * Uma instância do Redis.
     *
     * @param name    {@code host:port}, também o rótulo {@code shard} das métricas
     * @param healthy o último comando mandado a ele deu certo? Usado para logar a queda e a volta
     *                uma vez cada, e para marcar as decisões locais feitas com ele fora
     */
    record Shard(int index, String name, StringRedisTemplate redis, LettuceConnectionFactory factory,
                 AtomicBoolean healthy) {

        boolean isHealthy() {
            return healthy.get();
        }
    }

    private final List<Shard> shards;
    private final ClientResources resources;
    private final MeterRegistry registry;
    private final ConcurrentHashMap<String, Counter> counters = new ConcurrentHashMap<>();

    RedisShards(List<String> addresses, Duration timeout, MeterRegistry registry) {
        this.registry = registry;
        // Recursos do Lettuce (threads de I/O, reconexão) divididos por todas as conexões.
        // Reconexão de 10 ms a 1 s: ver a Etapa 4 (o padrão do Lettuce vai até 30 s).
        this.resources = ClientResources.builder()
                .reconnectDelay(Delay.exponential(Duration.ofMillis(10), Duration.ofSeconds(1), 2, TimeUnit.MILLISECONDS))
                .build();
        var list = new ArrayList<Shard>();
        for (String address : addresses) {
            list.add(connect(list.size(), address.strip(), timeout));
        }
        this.shards = List.copyOf(list);
        for (Shard shard : shards) {
            // Quantos baldes existem em cada shard: mostra se o hash espalhou os clientes por igual.
            Gauge.builder("ratelimit.buckets.tracked", shard, RedisShards::dbSize)
                    .tag("shard", shard.name()).register(registry);
        }
    }

    private Shard connect(int index, String address, Duration timeout) {
        int colon = address.lastIndexOf(':');
        if (colon < 0) {
            throw new IllegalArgumentException("gateway.redis.shards espera host:port, veio: " + address);
        }
        var server = new RedisStandaloneConfiguration(address.substring(0, colon), Integer.parseInt(address.substring(colon + 1)));
        var client = LettuceClientConfiguration.builder()
                .commandTimeout(timeout)
                .clientResources(resources)
                // REJECT_COMMANDS: com a conexão caída, falha na hora em vez de enfileirar e
                // esperar o timeout (ver a Etapa 4).
                .clientOptions(ClientOptions.builder()
                        .disconnectedBehavior(DisconnectedBehavior.REJECT_COMMANDS)
                        .socketOptions(SocketOptions.builder().connectTimeout(timeout).build())
                        .build())
                .build();
        var factory = new LettuceConnectionFactory(server, client);
        factory.afterPropertiesSet();
        factory.start();
        return new Shard(index, address, new StringRedisTemplate(factory), factory, new AtomicBoolean(true));
    }

    /** O shard de um cliente. O mesmo em todos os gateways, desde que a lista seja a mesma. */
    Shard shardFor(String client) {
        return shards.get(index(client, shards.size()));
    }

    /**
     * {@code CRC32(cliente) % N}. Determinístico entre processos, ao contrário do
     * {@code String.hashCode} misturado com aleatoriedade de outras linguagens, e bem espalhado.
     *
     * <p>Módulo simples, e não consistent hashing (EC-05): mudar N remapeia quase todos os
     * clientes. Aqui isso é barato, porque o estado é descartável: o cliente remapeado chega a um
     * shard sem o balde dele e começa com o balde cheio, uma vez.
     */
    static int index(String client, int shardCount) {
        var crc = new CRC32();
        crc.update(client.getBytes(StandardCharsets.UTF_8));
        return (int) (crc.getValue() % shardCount);
    }

    List<Shard> all() {
        return shards;
    }

    /**
     * Executa um comando no shard, contando a chamada ({@code ratelimit_redis_calls_total}) e,
     * se falhar, o erro ({@code ratelimit_store_errors_total}). A falha sobe para quem chamou
     * decidir o que fazer: a política é da regra, não daqui.
     *
     * @param op o motivo da chamada: {@code acquire}, {@code sync} ou {@code first-contact}
     */
    <T> T call(Shard shard, String op, String rule, Supplier<T> command) {
        counter("ratelimit.redis.calls", "shard", shard.name(), "op", op, "rule", rule).increment();
        try {
            T result = command.get();
            if (!shard.healthy().get() && shard.healthy().compareAndSet(false, true)) {
                log.info("Redis {} do rate limit voltou a responder.", shard.name());
            }
            return result;
        } catch (DataAccessException e) {
            // Timeout: o Redis está lá, mas não respondeu a tempo (travado, sobrecarregado, rede).
            // O resto: a conexão caiu, e o Lettuce recusa o comando na hora, sem esperar.
            String reason = e instanceof QueryTimeoutException ? "timeout" : "unavailable";
            counter("ratelimit.store.errors", "shard", shard.name(), "reason", reason).increment();
            if (shard.healthy().compareAndSet(true, false)) {
                log.warn("Redis {} do rate limit falhou ({}: {}). Os clientes deste shard ficam com o modo de falha da regra.",
                        shard.name(), reason, e.getMostSpecificCause().getMessage());
            }
            throw e;
        }
    }

    private Counter counter(String name, String... tags) {
        return counters.computeIfAbsent(name + String.join(",", tags), k -> registry.counter(name, tags));
    }

    /** DBSIZE é O(1); -1 com o shard fora, para a métrica não derrubar a raspagem. */
    private static double dbSize(Shard shard) {
        try {
            Long size = shard.redis().execute((RedisCallback<Long>) RedisConnection::dbSize);
            return size == null ? -1 : size;
        } catch (DataAccessException e) {
            return -1;
        }
    }

    @Override
    public void close() {
        shards.forEach(shard -> shard.factory().destroy());
        resources.shutdown();
    }
}

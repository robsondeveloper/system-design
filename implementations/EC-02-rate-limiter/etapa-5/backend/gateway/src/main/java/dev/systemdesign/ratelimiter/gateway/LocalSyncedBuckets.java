package dev.systemdesign.ratelimiter.gateway;

import dev.systemdesign.ratelimiter.gateway.RedisShards.Shard;
import dev.systemdesign.ratelimiter.gateway.RedisTokenBucket.Decision;
import java.time.Clock;
import java.time.Duration;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import org.springframework.dao.DataAccessException;

/**
 * Etapa 5: contador local no gateway, acertado com o Redis a cada {@code sync-interval} (regras
 * {@code periodic}). É a abordagem descrita para a Stripe.
 *
 * <p>Cada gateway guarda, para cada (regra, cliente) que viu há pouco, uma cópia do balde. A
 * requisição é decidida nessa cópia, sem ida ao Redis. A cada 200 ms, um thread manda ao Redis
 * quanto cada balde gastou desde o último acerto ({@code token_bucket_sync.lua}) e recebe o saldo
 * global, que inclui o que os outros gateways gastaram. A cópia passa a valer esse saldo.
 *
 * <p>O trade-off do EC: entre dois acertos, cada gateway gasta a sua cópia sem saber dos outros.
 * Com N gateways, o pior caso é N vezes o que havia no balde. O que passou a mais vira dívida no
 * Redis (saldo negativo) e é cobrado depois: o cliente fica bloqueado até o refill pagar a dívida.
 * O limite fica frouxo no curto prazo, e a média no longo prazo continua sendo a taxa da regra.
 *
 * <p>Ciclo de vida de uma cópia:
 * <ol>
 *   <li><b>Primeiro contato:</b> o gateway não conhece o cliente e pergunta ao Redis, que decide
 *       essa requisição (como uma regra every-request) e devolve o saldo. Sem isso, um cliente
 *       bloqueado (em dívida) ganharia um balde cheio em cada gateway que ainda não o conhece.</li>
 *   <li><b>Cliente frequente:</b> decidido localmente; o gasto vai ao Redis no próximo acerto.</li>
 *   <li><b>Cliente que sumiu:</b> sem gasto pendente e sem acerto há 5 intervalos (1 s), a cópia é
 *       descartada; a próxima requisição dele volta ao passo 1. A cópia nunca fica velha: ou foi
 *       acertada há menos de 1 s, ou não existe.</li>
 * </ol>
 *
 * <p>Por isso o contador local só economiza idas ao Redis para quem faz várias requisições por
 * intervalo no mesmo gateway: os clientes pesados e os abusivos, justamente quem custa caro. O
 * usuário que faz uma requisição a cada poucos segundos paga um primeiro contato por requisição,
 * uma ida ao Redis, como na Etapa 4. (Numa primeira versão, o primeiro contato só lia o saldo, e
 * a requisição ia no acerto seguinte: duas idas. O Experimento 8 mostrou o dobro de chamadas
 * para esses clientes.)
 *
 * <p><b>Redis fora:</b> o acerto falha, o gasto fica pendente (vai quando o Redis voltar) e as
 * cópias continuam decidindo, cada uma com o refill local. O limite vira "por gateway", até N
 * vezes mais frouxo, mas existe. Cliente novo com o Redis fora começa com o balde cheio.
 */
final class LocalSyncedBuckets {

    // Somas de frações de ficha dão 0,99999999 em vez de 1 (o mesmo EPSILON do script Lua).
    private static final double EPSILON = 1e-9;

    /** A cópia local do balde de um (regra, cliente). Toda leitura e escrita sob o lock dela. */
    private static final class Entry {
        final RateLimitRule rule;
        final String client;
        final double ratePerMs;
        // O primeiro contato é feito por um thread só; os outros que chegarem esperam por ele.
        final CountDownLatch loaded = new CountDownLatch(1);

        double tokens;      // saldo conhecido; negativo = dívida
        long updatedAt;     // instante a que o saldo se refere (o refill local conta daí)
        long pending;       // requisições deixadas passar desde o último acerto
        long lastSyncAt;    // último acerto bem-sucedido com o Redis
        boolean removed;    // descartada pela varredura: quem a tinha em mãos deve buscar outra

        Entry(RateLimitRule rule, String client) {
            this.rule = rule;
            this.client = client;
            this.ratePerMs = rule.refillPerSecond() / 1000.0;
        }

        void refill(long now) {
            if (now > updatedAt) {
                tokens = Math.min(rule.capacity(), tokens + (now - updatedAt) * ratePerMs);
                updatedAt = now;
            }
        }

        /** O mesmo cálculo do token_bucket.lua, sobre a cópia local. */
        Decision acquire(long now) {
            refill(now);
            boolean allowed = tokens >= 1 - EPSILON;
            if (allowed) {
                tokens -= 1;
                pending++;
            }
            return decision(allowed, now);
        }

        /** Os headers de uma decisão já tomada (pelo Redis no primeiro contato, ou por acquire). */
        Decision decision(boolean allowed, long now) {
            long nextAllowed = allowed ? now : now + millisToGain(1 - tokens);
            long fullAt = now + millisToGain(rule.capacity() - tokens);
            int remaining = (int) Math.max(0, Math.floor(tokens + EPSILON));
            return Decision.of(allowed, rule.capacity(), remaining, fullAt, now, nextAllowed);
        }

        long millisToGain(double needed) {
            return (long) Math.ceil(needed / ratePerMs - 1e-6);
        }
    }

    /**
     * @param degraded decidido com o shard do cliente fora: o saldo pode estar desatualizado, e
     *                 o limite vale só neste gateway
     */
    record Result(Decision decision, boolean degraded) {}

    private final RedisTokenBucket redis;
    private final RedisShards shards;
    private final Clock clock;
    private final long staleAfterMillis;
    private final ConcurrentHashMap<String, Entry> entries = new ConcurrentHashMap<>();

    /** @param syncInterval o intervalo dos acertos; a cópia sem uso é descartada após 5 deles */
    LocalSyncedBuckets(RedisTokenBucket redis, RedisShards shards, Clock clock, Duration syncInterval) {
        this.redis = redis;
        this.shards = shards;
        this.clock = clock;
        this.staleAfterMillis = 5 * syncInterval.toMillis();
    }

    Result tryAcquire(RateLimitRule rule, String client) {
        String key = rule.name() + ":" + client;
        while (true) {
            Entry entry = entries.get(key);
            if (entry == null) {
                var fresh = new Entry(rule, client);
                entry = entries.putIfAbsent(key, fresh);
                if (entry == null) {
                    // Este thread criou a cópia: o Redis decide esta requisição e diz o saldo.
                    Decision decided = firstContact(fresh);
                    if (decided != null) {
                        return new Result(decided, false);
                    }
                    entry = fresh; // Redis fora: decide localmente, com o balde cheio
                }
            }
            awaitLoaded(entry);
            synchronized (entry) {
                if (entry.removed) {
                    continue; // a varredura a descartou entre o get e o lock: busca de novo
                }
                Decision decision = entry.acquire(clock.millis());
                return new Result(decision, !shards.shardFor(client).isHealthy());
            }
        }
    }

    /**
     * Pergunta ao Redis, que decide a requisição que chegou e devolve o saldo global. Com o Redis
     * fora, a cópia começa com o balde cheio e devolve {@code null}: a requisição é decidida nela.
     */
    private Decision firstContact(Entry entry) {
        long now = clock.millis();
        try {
            var result = redis.firstContact(entry.rule, entry.client, now);
            synchronized (entry) {
                entry.tokens = result.tokens(); // a ficha desta requisição já saiu no Redis
                entry.updatedAt = now;
                entry.lastSyncAt = now;
                return entry.decision(result.allowed(), now);
            }
        } catch (DataAccessException e) {
            synchronized (entry) {
                entry.tokens = entry.rule.capacity();
                entry.updatedAt = now;
                // lastSyncAt fica 0: com o Redis de volta, a cópia é descartada (se não tiver
                // gasto pendente) e o próximo pedido refaz o primeiro contato.
            }
            return null;
        } finally {
            entry.loaded.countDown();
        }
    }

    private static void awaitLoaded(Entry entry) {
        try {
            entry.loaded.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    /**
     * Um acerto: manda ao Redis o gasto pendente de cada cópia e traz o saldo global. Descarta as
     * cópias paradas. Chamado a cada {@code sync-interval} pelo {@link SyncScheduler}; os testes
     * o chamam à mão.
     */
    void syncNow() {
        // Um shard que falhou nesta rodada é pulado no resto dela: com o Redis travado, cada
        // chamada esperaria os 50 ms do timeout, e mil cópias levariam 50 s.
        Set<Shard> failed = new HashSet<>();
        for (var e : entries.entrySet()) {
            Entry entry = e.getValue();
            if (entry.loaded.getCount() > 0) {
                continue; // primeiro contato em andamento
            }
            Shard shard = shards.shardFor(entry.client);
            long now = clock.millis();
            long consumed;
            synchronized (entry) {
                if (entry.removed) {
                    continue;
                }
                if (entry.pending == 0) {
                    // Parada: só sai com o shard saudável. Com ele fora, a cópia é o único limite
                    // que resta, e descartá-la daria um balde cheio ao cliente na volta.
                    if (now - entry.lastSyncAt > staleAfterMillis && shard.isHealthy()) {
                        entry.removed = true;
                        entries.remove(e.getKey(), entry);
                    }
                    continue;
                }
                if (failed.contains(shard)) {
                    continue; // o gasto fica pendente para a próxima rodada
                }
                consumed = entry.pending;
            }
            try {
                double tokens = redis.sync(entry.rule, entry.client, consumed, now);
                synchronized (entry) {
                    // O saldo do Redis vale para o instante `now`. O que passou aqui enquanto a
                    // chamada estava no ar ainda não foi mandado: continua pendente e sai do saldo.
                    entry.pending -= consumed;
                    entry.tokens = tokens - entry.pending;
                    entry.updatedAt = now;
                    entry.lastSyncAt = now;
                }
            } catch (DataAccessException ex) {
                failed.add(shard); // nada mudou na cópia: o gasto vai na próxima rodada
            }
        }
    }

    int size() {
        return entries.size();
    }
}

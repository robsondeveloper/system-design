package dev.systemdesign.shortener;

import io.micrometer.core.instrument.Counter;
import java.util.Map;
import java.util.TreeMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * Estratégia {@code redis}: {@code HINCRBY clicks:pending <código> 1} a cada clique, e um
 * consolidador que move o hash inteiro para o Postgres.
 *
 * <p>É a sugestão do EC. Comparada à {@code memory}:
 * <ul>
 *   <li>matar uma instância não perde clique: eles já estão no Redis;</li>
 *   <li>mas o Redis desta arquitetura é cache, sem persistência (Etapa 3). Reiniciar o Redis perde
 *       os cliques ainda não consolidados de todas as instâncias;</li>
 *   <li>e cada clique custa uma ida ao Redis, inclusive os que o LRU local servia sem rede. Com o
 *       Redis travado, cada redirect espera o timeout do HINCRBY.</li>
 * </ul>
 */
final class RedisClickCounter implements ClickCounter {

    private static final Logger log = LoggerFactory.getLogger(RedisClickCounter.class);
    static final String PENDING = "clicks:pending";

    private final StringRedisTemplate redis;
    private final ClickStore store;
    private final String flushingKey;
    private final Counter recorded;
    private final Counter lost;
    private volatile boolean failing;

    RedisClickCounter(StringRedisTemplate redis, ClickStore store, String instanceId, Counter recorded, Counter lost) {
        this.redis = redis;
        this.store = store;
        // Um por instância: as duas podem consolidar ao mesmo tempo sem pegar o lote uma da outra.
        this.flushingKey = "clicks:flushing:" + instanceId;
        this.recorded = recorded;
        this.lost = lost;
    }

    @Override
    public void record(String code) {
        recorded.increment();
        try {
            redis.opsForHash().increment(PENDING, code, 1);
            if (failing) {
                failing = false;
                log.info("Redis voltou a aceitar os cliques");
            }
        } catch (RuntimeException e) {
            lost.increment();
            if (!failing) {
                failing = true;
                log.warn("HINCRBY no Redis falhou; os cliques se perdem até ele voltar: {}", e.toString());
            }
        }
    }

    /**
     * {@code RENAME clicks:pending clicks:flushing:<instância>} tira o hash inteiro de uma vez, de
     * forma atômica: os próximos HINCRBY criam um hash novo e não se misturam com o lote. Depois o
     * lote vai para o Postgres e é apagado.
     *
     * <p>Se a instância morrer entre gravar no Postgres e apagar o lote, a próxima rodada encontra
     * o lote e grava de novo: os cliques contam duas vezes. É entrega pelo menos uma vez. Fazer
     * exatamente uma vez pediria guardar no Postgres, na mesma transação, um identificador do lote
     * já aplicado.
     */
    @Override
    public void flush() {
        try {
            // Um lote que sobrou de uma rodada que falhou vai primeiro; só então se pega um novo.
            if (!Boolean.TRUE.equals(redis.hasKey(flushingKey))) {
                if (!Boolean.TRUE.equals(redis.hasKey(PENDING))) {
                    return;
                }
                try {
                    redis.rename(PENDING, flushingKey);
                } catch (RuntimeException e) {
                    return; // outra instância levou o hash entre o EXISTS e o RENAME
                }
            }
            Map<Object, Object> entries = redis.opsForHash().entries(flushingKey);
            var batch = new TreeMap<String, Long>();
            entries.forEach((code, clicks) -> batch.put((String) code, Long.parseLong((String) clicks)));
            store.addAll(batch);
            redis.delete(flushingKey);
        } catch (RuntimeException e) {
            log.warn("consolidação dos cliques do Redis falhou; tento de novo na próxima rodada: {}", e.toString());
        }
    }
}

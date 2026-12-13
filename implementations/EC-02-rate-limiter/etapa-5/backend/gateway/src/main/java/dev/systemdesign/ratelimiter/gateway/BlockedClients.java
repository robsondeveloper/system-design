package dev.systemdesign.ratelimiter.gateway;

import dev.systemdesign.ratelimiter.gateway.RedisTokenBucket.Decision;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Etapa 5: clientes já bloqueados são recusados sem ir ao Redis (regras {@code every-request}).
 *
 * <p>Quando o Redis responde "não" com "a próxima ficha entra em T", o gateway guarda T. Até lá,
 * recusa sozinho. É o caso do script que martela a API: na Etapa 4, cada uma das suas milhares de
 * requisições recusadas custava uma ida ao Redis. Agora custa uma consulta a um mapa.
 *
 * <p><b>Isto não afrouxa o limite.</b> Num balde sem fichas, nenhum outro gateway consegue
 * devolver fichas: as outras requisições do cliente só gastam. O único jeito de uma ficha entrar
 * é o refill, e T é exatamente quando ele traz a próxima. Recusar antes de T sem perguntar dá a
 * mesma resposta que o Redis daria. (O contrário, deixar passar sem perguntar, é o que o
 * {@link LocalSyncedBuckets} faz, e aquele sim afrouxa.)
 *
 * <p>A memória é limitada pelo tempo: cada entrada vale até o refill da próxima ficha, e as
 * vencidas saem na varredura periódica ({@link #evictExpired}).
 */
final class BlockedClients {

    /** Bloqueado até {@code untilMillis}; o resto é para repetir os headers do último 429. */
    private record Block(long untilMillis, int limit, long resetEpochSeconds) {}

    private final ConcurrentHashMap<String, Block> blocks = new ConcurrentHashMap<>();

    /** O 429 local, se o cliente ainda está bloqueado; {@code null} se é preciso perguntar ao Redis. */
    Decision check(String key, long nowMillis) {
        Block block = blocks.get(key);
        if (block == null) {
            return null;
        }
        if (nowMillis >= block.untilMillis()) {
            blocks.remove(key, block);
            return null;
        }
        return new Decision(false, block.limit(), 0, block.resetEpochSeconds(),
                Math.max(1, Math.ceilDiv(block.untilMillis() - nowMillis, 1000)), block.untilMillis());
    }

    /** Guarda um "não" do Redis. */
    void block(String key, Decision rejected) {
        blocks.put(key, new Block(rejected.nextAllowedAtMillis(), rejected.limit(), rejected.resetEpochSeconds()));
    }

    void evictExpired(long nowMillis) {
        blocks.values().removeIf(block -> nowMillis >= block.untilMillis());
    }

    int size() {
        return blocks.size();
    }
}

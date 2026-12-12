package dev.systemdesign.shortener;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;

/**
 * Junta cargas simultâneas da mesma chave numa só (o "singleflight" do Go).
 *
 * <p>Sem isto, o cache-aside tem uma janela: o link viral acabou de ser criado, ou acabou de sair
 * do cache, e 200 cliques chegam juntos. Os 200 erram o cache antes que o primeiro termine de
 * carregar, e os 200 vão ao banco (cache stampede, ou thundering herd). Aqui o primeiro a errar
 * vira o líder e faz a carga; os outros esperam o resultado dele.
 *
 * <p>Vale dentro de um processo. Com N instâncias (Etapa 4), são até N cargas por chave, o que
 * continua limitado. Juntar entre instâncias pediria um lock no Redis, com os problemas de lock
 * distribuído (prazo, dono que morre segurando o lock).
 */
final class SingleFlight<K, V> {

    private final ConcurrentHashMap<K, CompletableFuture<V>> inFlight = new ConcurrentHashMap<>();
    private final Runnable onCoalesced;

    /** @param onCoalesced chamado a cada requisição que pegou carona na carga de outra */
    SingleFlight(Runnable onCoalesced) {
        this.onCoalesced = onCoalesced;
    }

    V load(K key, Supplier<V> loader) {
        var mine = new CompletableFuture<V>();
        // putIfAbsent é atômico: entre as requisições que chegam juntas, só uma vê null.
        CompletableFuture<V> leader = inFlight.putIfAbsent(key, mine);
        if (leader != null) {
            onCoalesced.run();
            return await(leader);
        }
        try {
            V value = loader.get();
            mine.complete(value);
            return value;
        } catch (RuntimeException e) {
            // Os seguidores recebem o mesmo erro. A próxima requisição tenta de novo, porque a
            // entrada sai do mapa no finally: um erro não fica guardado.
            mine.completeExceptionally(e);
            throw e;
        } finally {
            inFlight.remove(key, mine);
        }
    }

    /** Quantas cargas estão em andamento agora. */
    int inFlight() {
        return inFlight.size();
    }

    private static <V> V await(CompletableFuture<V> future) {
        try {
            return future.join();
        } catch (CompletionException e) {
            if (e.getCause() instanceof RuntimeException cause) {
                throw cause;
            }
            throw e;
        }
    }
}

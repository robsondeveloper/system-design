package dev.systemdesign.shortener;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.IntFunction;

/** Roda a mesma tarefa muitas vezes ao mesmo tempo, para as race conditions aparecerem. */
final class Concurrently {

    private Concurrently() {
    }

    /**
     * Executa {@code task(0..calls-1)} em {@code threads} threads e devolve os resultados na ordem.
     * As primeiras {@code threads} chamadas esperam numa trava e largam juntas.
     */
    static <T> List<T> run(int calls, int threads, IntFunction<T> task) {
        var start = new CountDownLatch(1);
        var futures = new ArrayList<Future<T>>(calls);
        try (var pool = Executors.newFixedThreadPool(threads)) {
            for (int i = 0; i < calls; i++) {
                int index = i;
                futures.add(pool.submit(() -> {
                    start.await();
                    return task.apply(index);
                }));
            }
            start.countDown();
        } // close() espera todas as tarefas terminarem
        return futures.stream().map(Concurrently::result).toList();
    }

    private static <T> T result(Future<T> future) {
        try {
            return future.get();
        } catch (ExecutionException e) {
            throw new IllegalStateException("uma das chamadas concorrentes falhou", e.getCause());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}

package dev.systemdesign.shortener;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.time.Duration;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.springframework.context.SmartLifecycle;

/**
 * Chama {@link ClickCounter#flush()} a cada {@code shortener.clicks.flush-interval} e uma última vez
 * no desligamento.
 *
 * <p>{@link SmartLifecycle}, e não {@code @Scheduled}: o {@code stop()} roda no início do
 * desligamento, antes de o pool de conexões fechar, e a última consolidação ainda acha o banco.
 * É o que faz o {@code docker compose stop} não perder cliques na estratégia {@code memory}.
 */
final class ClickFlusher implements SmartLifecycle {

    private final ClickCounter counter;
    private final Duration interval;
    private final Timer flushTimer;
    private ScheduledExecutorService scheduler;

    ClickFlusher(ClickCounter counter, Duration interval, MeterRegistry registry) {
        this.counter = counter;
        this.interval = interval;
        this.flushTimer = Timer.builder("clicks.flush")
                .description("rodadas de consolidação dos cliques no Postgres")
                .register(registry);
    }

    @Override
    public synchronized void start() {
        scheduler = Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().name("click-flusher").daemon().factory());
        // fixedDelay: a próxima rodada começa um intervalo depois do fim da anterior. Com o banco
        // lento, as rodadas não se acumulam.
        scheduler.scheduleWithFixedDelay(this::flush, interval.toMillis(), interval.toMillis(), TimeUnit.MILLISECONDS);
    }

    @Override
    public synchronized void stop() {
        scheduler.shutdown();
        try {
            scheduler.awaitTermination(10, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        scheduler = null;
        flush(); // o que ficou na memória desde a última rodada
    }

    /**
     * Fases maiores param primeiro. O servidor web para nas fases {@code DEFAULT_PHASE - 1024}
     * (graceful shutdown: termina as requisições em andamento) e {@code - 2048}. Com uma fase
     * menor, o flusher para depois dele: os cliques das últimas requisições já estão no mapa
     * quando a consolidação final roda.
     */
    @Override
    public int getPhase() {
        return DEFAULT_PHASE - 4096;
    }

    @Override
    public synchronized boolean isRunning() {
        return scheduler != null;
    }

    private void flush() {
        flushTimer.record(counter::flush);
    }
}

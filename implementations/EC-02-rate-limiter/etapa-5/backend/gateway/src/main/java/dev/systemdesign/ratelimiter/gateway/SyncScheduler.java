package dev.systemdesign.ratelimiter.gateway;

import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * O relógio da Etapa 5: a cada {@code sync-interval}, acerta os baldes locais com o Redis
 * ({@link LocalSyncedBuckets#syncNow}) e limpa os bloqueios vencidos ({@link BlockedClients}).
 *
 * <p>Um thread só, com espera fixa entre o fim de uma rodada e o começo da próxima: se o Redis
 * estiver lento, as rodadas se espaçam em vez de se acumular.
 */
final class SyncScheduler implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(SyncScheduler.class);

    private final ScheduledExecutorService executor =
            Executors.newSingleThreadScheduledExecutor(Thread.ofPlatform().daemon().name("ratelimit-sync").factory());

    SyncScheduler(LocalSyncedBuckets local, BlockedClients blocked, Clock clock, Duration interval, MeterRegistry registry) {
        // Quanto dura uma rodada: com o Redis normal, ~0,1 ms por balde com gasto pendente.
        Timer duration = Timer.builder("ratelimit.sync.duration").publishPercentiles(0.5, 0.99).register(registry);
        executor.scheduleWithFixedDelay(() -> {
            // Uma exceção aqui cancelaria o agendamento para sempre: os baldes nunca mais seriam acertados.
            try {
                duration.record(local::syncNow);
                blocked.evictExpired(clock.millis());
            } catch (RuntimeException e) {
                log.warn("rodada de acerto com o Redis falhou", e);
            }
        }, interval.toMillis(), interval.toMillis(), TimeUnit.MILLISECONDS);
    }

    @Override
    public void close() {
        executor.shutdownNow();
    }
}

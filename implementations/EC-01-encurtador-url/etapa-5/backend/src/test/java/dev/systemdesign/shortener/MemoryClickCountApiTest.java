package dev.systemdesign.shortener;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** RF-06 com a estratégia padrão, {@code memory}: soma na instância, consolida em lote. */
class MemoryClickCountApiTest extends ClickTestSupport {

    @Autowired
    ClickFlusher flusher;

    @Test
    void concurrentClicksOnTheViralLinkBecomeOneWrite() {
        String code = createLink("https://example.com/viral/" + UUID.randomUUID()).code();
        double writesBefore = clickWrites();

        List<Integer> statuses = Concurrently.run(300, 50, i -> redirectStatus(code));
        assertThat(statuses).containsOnly(302);
        // Antes da consolidação, os cliques estão só na memória.
        assertThat(statsClicks(code)).isZero();
        assertThat(metric("clicks_pending")).isGreaterThanOrEqualTo(300);

        clicks.flush();

        assertThat(statsClicks(code)).isEqualTo(300);
        assertThat(clickWrites() - writesBefore).as("300 cliques, 1 instrução").isEqualTo(1);
        assertThat(metric("clicks_pending")).isZero();
    }

    @Test
    void manyLinksAreConsolidatedInASingleStatement() {
        var codes = List.of(
                createLink("https://example.com/" + UUID.randomUUID()).code(),
                createLink("https://example.com/" + UUID.randomUUID()).code(),
                createLink("https://example.com/" + UUID.randomUUID()).code());
        for (int i = 0; i < codes.size(); i++) {
            for (int c = 0; c <= i; c++) {
                client.get().uri("/" + codes.get(i)).exchange().expectStatus().isFound();
            }
        }
        double writesBefore = clickWrites();

        clicks.flush();

        assertThat(clickWrites() - writesBefore).isEqualTo(1);
        assertThat(codes.stream().map(this::statsClicks)).containsExactly(1L, 2L, 3L);
    }

    // O flush tira cada código do mapa junto com o valor. Cliques que chegam durante o flush ficam
    // para a próxima rodada: nenhum se perde nem conta duas vezes.
    @Test
    void noClickIsLostOrDoubleCountedWhileFlushing() throws InterruptedException {
        String code = createLink("https://example.com/" + UUID.randomUUID()).code();
        var stop = new AtomicBoolean();
        Thread flushing = Thread.ofPlatform().start(() -> {
            while (!stop.get()) {
                clicks.flush();
            }
        });

        Concurrently.run(8, 8, t -> {
            for (int i = 0; i < 2_000; i++) {
                clicks.record(code);
            }
            return null;
        });
        stop.set(true);
        flushing.join();
        clicks.flush();

        assertThat(statsClicks(code)).isEqualTo(16_000);
    }

    // No desligamento normal (docker compose stop), a última consolidação roda antes de o pool de
    // conexões fechar: nada se perde.
    @Test
    void stoppingTheFlusherConsolidatesWhatIsPending() {
        String code = createLink("https://example.com/" + UUID.randomUUID()).code();
        for (int i = 0; i < 7; i++) {
            client.get().uri("/" + code).exchange().expectStatus().isFound();
        }

        flusher.stop();
        flusher.start();

        assertThat(statsClicks(code)).isEqualTo(7);
    }

    @Test
    void notFoundIsNotAClickAndUnknownStatsReturn404() {
        double recordedBefore = metric("clicks_recorded_total");
        client.get().uri("/ZZZZZZW").exchange().expectStatus().isNotFound();
        assertThat(metric("clicks_recorded_total")).isEqualTo(recordedBefore);

        client.get().uri("/api/links/ZZZZZZW/stats").exchange().expectStatus().isNotFound();
    }

    @Test
    void metricsDescribeTheClickStrategy() {
        assertThat(metric("shortener_config", "click_strategy=memory")).isEqualTo(1);
    }
}

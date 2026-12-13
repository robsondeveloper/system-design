package dev.systemdesign.shortener;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Alocação de IDs em blocos (Etapa 4).
 *
 * <p>Em vez de ir ao contador central a cada link, a instância reserva um intervalo inteiro
 * (ex.: 10.000 números) numa única operação atômica e distribui os números da memória. Com
 * {@code size} = 10.000, o contador central recebe uma chamada a cada 10.000 criações por
 * instância, e não uma por criação.
 *
 * <p>Por que continua sem repetir números com N instâncias e restarts:
 * <ul>
 *   <li>a reserva é atômica no banco ({@link IdCounters#reserveBlock}): dois blocos nunca se
 *       sobrepõem, venham da mesma instância ou de instâncias diferentes;</li>
 *   <li>dentro da instância, o {@code synchronized} garante que duas threads nunca recebem o
 *       mesmo número do bloco;</li>
 *   <li>o bloco só existe na memória. Se a instância morre, o resto dele se perde, e a próxima
 *       subida reserva um bloco novo, depois de todos os já entregues. O preço é uma lacuna na
 *       sequência, nunca uma repetição. Lacunas não importam: o código só precisa ser único,
 *       não consecutivo, e o embaralhamento já esconde a ordem.</li>
 * </ul>
 *
 * <p>Consequência visível: os códigos de uma instância saem de um bloco, e os da outra, de outro.
 * A ordem global de criação deixa de bater com a ordem dos números. Ninguém depende dela.
 */
final class BlockIdCounter implements IdCounter {

    private static final Logger log = LoggerFactory.getLogger(BlockIdCounter.class);

    /** De onde vêm os blocos: reserva {@code size} números e devolve o último deles. */
    @FunctionalInterface
    interface BlockSource {
        long reserve(int size);
    }

    private final BlockSource source;
    private final int size;
    private final Counter reservations;

    // O bloco atual é [next, end]. Começa vazio: o primeiro next() reserva.
    // Guardados pelo lock do objeto.
    private long next = 1;
    private long end = 0;

    BlockIdCounter(BlockSource source, int size, MeterRegistry registry) {
        if (size < 1) {
            throw new IllegalArgumentException("shortener.id-block-size deve ser ao menos 1: " + size);
        }
        this.source = source;
        this.size = size;
        // Idas ao contador central. Na Etapa 3 seria uma por link criado.
        this.reservations = Counter.builder("id.block.reservations")
                .description("blocos de IDs reservados no contador central")
                .register(registry);
        Gauge.builder("id.block.remaining", this, BlockIdCounter::remaining)
                .description("números ainda não usados do bloco atual; somem se a instância morrer")
                .register(registry);
    }

    /**
     * A reserva acontece dentro do lock: enquanto ela vai ao banco (~1 ms), as outras threads que
     * querem um número esperam. Acontece uma vez a cada {@code size} criações, então a espera é
     * rara. Buscar o próximo bloco antes de o atual acabar eliminaria até essa espera (ver NOTES).
     */
    @Override
    public synchronized long next() {
        if (next > end) {
            long last = source.reserve(size); // se falhar, o bloco continua vazio e o próximo next() tenta de novo
            end = last;
            next = last - size + 1;
            reservations.increment();
            log.info("bloco de IDs reservado: [{}, {}]", next, end);
        }
        return next++;
    }

    synchronized long remaining() {
        return end - next + 1;
    }
}

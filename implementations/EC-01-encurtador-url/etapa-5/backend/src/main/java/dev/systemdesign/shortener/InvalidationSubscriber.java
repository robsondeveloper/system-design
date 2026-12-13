package dev.systemdesign.shortener;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.SmartLifecycle;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;

/**
 * Inscreve a instância no canal de invalidação sem segurar a subida, e tenta de novo a cada 5 s até
 * o Redis aceitar (RNF-04: o app sobe e serve sem o Redis). Depois de inscrito, se a conexão cair,
 * o próprio container se reinscreve.
 *
 * <p>Por que não deixar o container ligar sozinho ({@code autoStartup}): com o Redis fora, o
 * {@code start()} dele lança exceção e derruba a subida do app.
 *
 * <p>O sucesso é conferido com {@code isListening()}, e não pela ausência de exceção. Depois de um
 * {@code start()} que falhou, o container fica marcado como rodando, e o {@code start()} seguinte
 * volta sem erro e sem se inscrever. Sem a conferência, a instância logava "inscrito" e nunca
 * recebia aviso nenhum: os links desativados pelas outras só saíam do LRU dela pelo local-ttl. O
 * {@code stop()} antes de tentar de novo zera esse estado.
 *
 * <p>{@link SmartLifecycle}, e não um {@code ApplicationRunner}, para ligar e desligar junto com o
 * contexto, inclusive quando ele é parado e religado (o Spring pausa os contextos de teste em cache
 * que não estão em uso).
 */
final class InvalidationSubscriber implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(InvalidationSubscriber.class);

    private final RedisMessageListenerContainer container;
    private final boolean enabled;
    private Thread worker;

    InvalidationSubscriber(RedisMessageListenerContainer container, boolean enabled) {
        this.container = container;
        this.enabled = enabled;
    }

    @Override
    public synchronized void start() {
        if (enabled && worker == null) {
            worker = Thread.ofVirtual().name("invalidation-subscriber").start(this::subscribeUntilListening);
        }
    }

    @Override
    public synchronized void stop() {
        if (worker != null) {
            worker.interrupt();
            worker = null;
        }
        container.stop();
    }

    @Override
    public synchronized boolean isRunning() {
        return worker != null;
    }

    private void subscribeUntilListening() {
        boolean warned = false;
        try {
            while (!Thread.currentThread().isInterrupted()) {
                try {
                    container.start();
                } catch (RuntimeException e) {
                    if (!warned) {
                        warned = true;
                        log.warn("Redis indisponível para o pub/sub; tento a cada 5 s. Até lá, links desativados por "
                                + "outra instância saem do LRU local só pelo local-ttl: {}", e.toString());
                    }
                }
                // A inscrição termina de forma assíncrona: dá até 2 s para ela aparecer.
                for (int i = 0; i < 20 && !container.isListening(); i++) {
                    Thread.sleep(100);
                }
                if (container.isListening()) {
                    log.info("inscrito no canal {}", RedisLinkCache.INVALIDATION_CHANNEL);
                    return;
                }
                container.stop();
                Thread.sleep(5_000);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}

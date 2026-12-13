package dev.systemdesign.ratelimiter.gateway;

import io.lettuce.core.ClientOptions.DisconnectedBehavior;
import io.lettuce.core.resource.Delay;
import java.time.Duration;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.data.redis.autoconfigure.ClientResourcesBuilderCustomizer;
import org.springframework.boot.data.redis.autoconfigure.LettuceClientOptionsBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * Como o gateway fala com o Redis quando o Redis vai mal. O timeout do comando (50 ms) está no
 * {@code application.yml} ({@code spring.data.redis.timeout}); aqui ficam os outros dois casos.
 *
 * <p>Há dois jeitos de o Redis "cair", e eles pedem tratamentos diferentes:
 * <ul>
 *   <li><b>Conexão caída</b> (o processo morreu, {@code docker compose stop}): o socket fecha, e o
 *       Lettuce sabe na hora. Por padrão ele <i>guardaria</i> os comandos numa fila até reconectar,
 *       e cada requisição esperaria o timeout inteiro por nada. Com {@code REJECT_COMMANDS}, o
 *       comando falha imediatamente, e o fail-open/closed custa microssegundos.</li>
 *   <li><b>Redis travado</b> (sobrecarga, {@code docker compose pause}, rede perdendo pacotes):
 *       a conexão parece viva, e só o timeout salva. Cada requisição paga os 50 ms.</li>
 * </ul>
 */
@Configuration(proxyBeanMethods = false)
class RedisClientConfig {

    private static final Logger log = LoggerFactory.getLogger(RedisClientConfig.class);

    @Bean
    LettuceClientOptionsBuilderCustomizer rejectCommandsWhileDisconnected() {
        return options -> options.disconnectedBehavior(DisconnectedBehavior.REJECT_COMMANDS);
    }

    /**
     * Reconexão com espera exponencial de 10 ms a 1 s. O padrão do Lettuce vai até 30 s: o Redis
     * voltaria em 1 s e o gateway ficaria até meio minuto em modo degradado sem necessidade. O
     * teto baixo custa uma tentativa de conexão por segundo enquanto o Redis está fora.
     */
    @Bean
    ClientResourcesBuilderCustomizer fastReconnect() {
        return resources -> resources.reconnectDelay(
                Delay.exponential(Duration.ofMillis(10), Duration.ofSeconds(1), 2, TimeUnit.MILLISECONDS));
    }

    /**
     * Abre a conexão e carrega as classes do Lettuce na partida. Sem isso, a primeira requisição
     * pagaria a conexão, o PING e o carregamento de classes da JVM fria, e estouraria os 50 ms:
     * um login legítimo levaria 503 logo depois do deploy. Se o Redis estiver fora, o gateway
     * sobe assim mesmo, e as regras decidem o que fazer.
     */
    @Bean
    ApplicationRunner warmUpRedis(StringRedisTemplate redis) {
        return args -> {
            for (int i = 0; i < 5; i++) {
                try {
                    redis.hasKey("rl:warm-up");
                } catch (DataAccessException e) {
                    log.debug("aquecimento do Redis falhou ({}), tentativa {}", e.getMessage(), i + 1);
                }
            }
        };
    }
}

package dev.systemdesign.ratelimiter.gateway;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.dao.DataAccessException;

/**
 * Aquecimento das conexões com os shards. O timeout, o {@code REJECT_COMMANDS} e a reconexão
 * rápida, que na Etapa 4 ficavam aqui como customizações do Spring Boot, agora estão em
 * {@link RedisShards}, que monta as conexões à mão (uma por shard).
 */
@Configuration(proxyBeanMethods = false)
class RedisClientConfig {

    private static final Logger log = LoggerFactory.getLogger(RedisClientConfig.class);

    /**
     * Abre a conexão com cada shard e carrega as classes do Lettuce na partida. Sem isso, a
     * primeira requisição pagaria a conexão e o carregamento de classes da JVM fria, e estouraria
     * os 50 ms: um login legítimo levaria 503 logo depois do deploy. Se um shard estiver fora, o
     * gateway sobe assim mesmo, e as regras decidem o que fazer.
     */
    @Bean
    ApplicationRunner warmUpRedis(RedisShards shards) {
        return args -> {
            for (var shard : shards.all()) {
                for (int i = 0; i < 5; i++) {
                    try {
                        shard.redis().hasKey("rl:warm-up");
                    } catch (DataAccessException e) {
                        log.debug("aquecimento do Redis {} falhou ({}), tentativa {}", shard.name(), e.getMessage(), i + 1);
                    }
                }
            }
        };
    }
}

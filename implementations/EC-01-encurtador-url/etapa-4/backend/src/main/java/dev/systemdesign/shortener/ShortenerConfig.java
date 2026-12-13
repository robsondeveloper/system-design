package dev.systemdesign.shortener;

import dev.systemdesign.shortener.ShortenerProperties.CounterType;
import io.lettuce.core.ClientOptions;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.data.redis.autoconfigure.LettuceClientOptionsBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.web.filter.OncePerRequestFilter;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(ShortenerProperties.class)
class ShortenerConfig {

    /**
     * Desde a Etapa 4, o padrão é o contador em blocos: uma ida ao banco a cada
     * {@code id-block-size} links, e não uma por link.
     *
     * <p>{@code id_counter_db_calls_total} conta as idas ao contador central em qualquer variante,
     * para comparar: com a {@code sequence}, uma por link; com {@code block}, uma por bloco.
     */
    @Bean
    IdCounter idCounter(ShortenerProperties props, IdCounters counters, MeterRegistry registry) {
        Counter dbCalls = Counter.builder("id.counter.db.calls")
                .description("idas ao contador central no banco")
                .register(registry);
        if (props.counter() == CounterType.BLOCK) {
            return new BlockIdCounter(size -> {
                dbCalls.increment();
                return counters.reserveBlock(size);
            }, props.idBlockSize(), registry);
        }
        IdCounter perLink = counters.of(props.counter());
        return () -> {
            dbCalls.increment();
            return perLink.next();
        };
    }

    /**
     * Header {@code X-Instance} em toda resposta: diz qual instância atendeu, para ver o load
     * balancer distribuindo as requisições (curl -i, testes de carga).
     */
    @Bean
    OncePerRequestFilter instanceHeader(ShortenerProperties props) {
        return new OncePerRequestFilter() {
            @Override
            protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                    FilterChain chain) throws ServletException, IOException {
                response.setHeader("X-Instance", props.instanceId());
                chain.doFilter(request, response);
            }
        };
    }

    /**
     * Um parâmetro inválido (ex.: P par no afim) derruba o app na subida, antes do primeiro
     * link. Melhor que descobrir pelas colisões.
     */
    @Bean
    IdScrambler idScrambler(ShortenerProperties props) {
        return switch (props.scrambler()) {
            case NONE -> IdScrambler.NONE;
            case AFFINE -> new AffineScrambler(props.affineMultiplier(), props.affineOffset(), Base62.CODE_SPACE);
            case FEISTEL -> new FeistelScrambler(props.feistelKey(), Base62.CODE_SPACE);
        };
    }

    /** A estratégia vem da configuração; o resto do sistema só conhece {@link CodeGenerator}. */
    @Bean
    CodeGenerator codeGenerator(ShortenerProperties props, IdCounter counter, IdScrambler scrambler) {
        return switch (props.codeStrategy()) {
            case COUNTER -> new CounterCodeGenerator(counter, scrambler);
            case HASH -> new HashCodeGenerator(props.hashLength());
        };
    }

    @Bean
    LinkResolver linkResolver(ShortenerProperties props, StringRedisTemplate redis, LinkRepository links,
            MeterRegistry registry) {
        ShortenerProperties.Cache cache = props.cache();
        LruCache<String, String> local = cache.localSize() > 0 ? new LruCache<>(cache.localSize()) : null;
        return new LinkResolver(local, new RedisLinkCache(redis, cache.redis(), registry), links,
                cache.coalesce(), registry);
    }

    /**
     * Com a conexão ao Redis caída, o padrão do Lettuce é enfileirar os comandos até ela voltar,
     * e cada um espera o timeout inteiro. Recusar na hora transforma "Redis fora" em um miss
     * imediato: o redirect segue para o banco sem esperar nada. O Lettuce continua tentando
     * reconectar em segundo plano, e o cache volta sozinho.
     */
    @Bean
    LettuceClientOptionsBuilderCustomizer failFastWhenRedisIsDisconnected() {
        return options -> options.disconnectedBehavior(ClientOptions.DisconnectedBehavior.REJECT_COMMANDS);
    }

    /**
     * Abre a conexão com o Redis na subida, antes de o app aceitar tráfego.
     *
     * <p>O Lettuce conecta na primeira requisição. Numa JVM recém-subida, abrir a conexão (Netty,
     * handshake, classes carregando) passa dos 100 ms do connect-timeout, e a primeira rajada de
     * cliques sai toda do banco. Medido: 200 cliques simultâneos logo após o restart, sem single
     * flight, deram até 89 erros no Redis e 200 leituras no banco.
     *
     * <p>Se o Redis estiver fora, o app sobe assim mesmo (RNF-04): o PING falha, fica no log, e o
     * cache entra quando o Redis aparecer.
     */
    @Bean
    ApplicationRunner warmUpRedisConnection(StringRedisTemplate redis, ShortenerProperties props) {
        return args -> {
            if (!props.cache().redis()) {
                return;
            }
            try {
                redis.execute((RedisCallback<String>) c -> c.ping());
            } catch (RuntimeException e) {
                LoggerFactory.getLogger(ShortenerConfig.class)
                        .warn("Redis indisponível na subida; o app sobe e serve pelo banco: {}", e.toString());
            }
        };
    }
}

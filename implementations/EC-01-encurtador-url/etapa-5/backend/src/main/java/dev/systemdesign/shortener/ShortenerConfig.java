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
import java.time.Clock;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.data.redis.autoconfigure.LettuceClientOptionsBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.RedisCallback;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import org.springframework.jdbc.core.JdbcTemplate;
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

    /** Relógio da expiração e dos TTLs. Um bean, para os testes poderem trocá-lo. */
    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }

    @Bean
    LinkResolver linkResolver(ShortenerProperties props, StringRedisTemplate redis, LinkRepository links,
            Clock clock, MeterRegistry registry) {
        ShortenerProperties.Cache cache = props.cache();
        return new LinkResolver(cache.localSize(), new RedisLinkCache(redis, cache.redis(), cache.redisTtl(), registry),
                links, cache.coalesce(), cache.localTtl(), clock, registry);
    }

    /**
     * Escuta o canal de invalidação: quando qualquer instância desativa um link, esta apaga a sua
     * cópia do LRU local.
     *
     * <p>O pub/sub do Redis não guarda mensagens: quem não estava inscrito no momento não recebe.
     * O que se perde enquanto a inscrição está fora fica coberto pelo local-ttl.
     *
     * <p>Sem autoStartup: com o Redis fora, o {@code start()} do container lança exceção e
     * derrubaria a subida do app. Quem o liga é o {@link InvalidationSubscriber}, em segundo plano.
     *
     * <p>O nome do método substitui o container que o Spring Boot cria sozinho com esse nome (para
     * os {@code @RedisListener}), que este app não usa.
     */
    @Bean
    RedisMessageListenerContainer redisMessageListenerContainer(RedisConnectionFactory connections, LinkResolver resolver) {
        var container = new RedisMessageListenerContainer();
        container.setConnectionFactory(connections);
        container.setAutoStartup(false);
        container.addMessageListener((message, pattern) -> resolver.evictLocal(new String(message.getBody())),
                new ChannelTopic(RedisLinkCache.INVALIDATION_CHANNEL));
        return container;
    }

    @Bean
    InvalidationSubscriber invalidationSubscriber(RedisMessageListenerContainer container, ShortenerProperties props) {
        return new InvalidationSubscriber(container, props.cache().redis() && props.cache().broadcastInvalidation());
    }

    @Bean
    ClickCounter clickCounter(ShortenerProperties props, JdbcTemplate jdbc, StringRedisTemplate redis,
            MeterRegistry registry) {
        String strategy = props.clicks().strategy().name().toLowerCase();
        Counter recorded = Counter.builder("clicks.recorded")
                .description("cliques contados no redirect")
                .tag("strategy", strategy)
                .register(registry);
        Counter lost = Counter.builder("clicks.lost")
                .description("cliques que não puderam ser contados (Redis ou banco fora)")
                .tag("strategy", strategy)
                .register(registry);
        ClickStore store = new ClickStore(jdbc, registry);
        return switch (props.clicks().strategy()) {
            case NONE -> ClickCounter.NONE;
            case DB -> new DbClickCounter(store, recorded, lost);
            case REDIS -> new RedisClickCounter(redis, store, props.instanceId(), recorded, lost);
            case MEMORY -> new MemoryClickCounter(store, recorded, registry);
        };
    }

    @Bean
    ClickFlusher clickFlusher(ClickCounter counter, ShortenerProperties props, MeterRegistry registry) {
        return new ClickFlusher(counter, props.clicks().flushInterval(), registry);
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

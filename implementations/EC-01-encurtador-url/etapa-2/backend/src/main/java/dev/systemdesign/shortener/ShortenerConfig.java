package dev.systemdesign.shortener;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(ShortenerProperties.class)
class ShortenerConfig {

    @Bean
    IdCounter idCounter(ShortenerProperties props, IdCounters counters) {
        return counters.of(props.counter());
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
}

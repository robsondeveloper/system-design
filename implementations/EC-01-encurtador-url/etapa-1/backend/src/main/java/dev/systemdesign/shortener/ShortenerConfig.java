package dev.systemdesign.shortener;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(ShortenerProperties.class)
class ShortenerConfig {

    /** A estratégia vem da configuração; o resto do sistema só conhece {@link CodeGenerator}. */
    @Bean
    CodeGenerator codeGenerator(ShortenerProperties props, LinkRepository links) {
        return switch (props.codeStrategy()) {
            case COUNTER -> new CounterCodeGenerator(links);
            case HASH -> new HashCodeGenerator(props.hashLength());
        };
    }
}

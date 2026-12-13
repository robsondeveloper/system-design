package dev.systemdesign.ratelimiter.gateway;

import org.springframework.http.HttpMethod;
import org.springframework.http.server.PathContainer;
import org.springframework.web.util.pattern.PathPattern;

/**
 * RF-06: o limite de uma rota. Cada regra tem o próprio balde por cliente: gastar as 5 tentativas
 * de login não tira nada das 10.000 leituras do mesmo cliente.
 *
 * <p>Os números vêm do custo e do risco de cada rota, não de um limite único:
 * <ul>
 *   <li>login: 5/min. Cada tentativa é uma senha adivinhada; um humano erra poucas vezes.</li>
 *   <li>criar link: 100/min. Escreve no banco; 100/min já é muito para um humano.</li>
 *   <li>ler link: 10.000/min. Barato (cache) e é o produto: limitar demais quebra o uso legítimo.</li>
 * </ul>
 *
 * @param method          {@code null} casa com qualquer método
 * @param refillPerSecond fichas por segundo (a taxa sustentada)
 */
record RateLimitRule(String name, HttpMethod method, PathPattern path, int capacity, double refillPerSecond,
                     Sync sync, FailureMode failureMode) {

    /**
     * Etapa 5: quem decide se a requisição passa.
     */
    enum Sync {
        /**
         * O Redis, a cada requisição (script Lua, Etapas 3 e 4). Exato com N gateways, ao custo de
         * uma ida ao Redis por requisição. Só o cliente já bloqueado é recusado sem ir ao Redis
         * ({@link BlockedClients}). Para limites pequenos, em que errar por poucas fichas importa:
         * o login (5/min).
         */
        EVERY_REQUEST,
        /**
         * O gateway, com um balde local por cliente, acertado com o Redis a cada
         * {@code sync-interval} ({@link LocalSyncedBuckets}, a abordagem descrita para a Stripe).
         * Quase nenhuma ida ao Redis para o cliente frequente, ao custo de um limite frouxo entre
         * os acertos. Para limites grandes, em que algumas fichas a mais não fazem diferença: a
         * leitura (10.000/min).
         */
        PERIODIC
    }

    /**
     * RNF-04: o que a regra faz quando o Redis, que guarda os baldes, não responde a tempo.
     * Não há resposta certa para todas as rotas; a escolha é por regra.
     */
    enum FailureMode {
        /**
         * Deixa passar, sem limite. Padrão para a API comum: o limiter protege a disponibilidade,
         * e derrubar todo o tráfego porque o contador caiu seria causar a indisponibilidade que
         * ele devia evitar.
         */
        OPEN,
        /**
         * Bloqueia com {@code 503}. Para o login: sem limite, um atacante adivinha senhas à
         * vontade enquanto o Redis estiver fora. Melhor ninguém entrar por alguns segundos.
         */
        CLOSED,
        /**
         * Etapa 5, só para regras {@link Sync#PERIODIC}: continua decidindo com o balde local de
         * cada gateway. O limite vira "por gateway" (até N vezes mais frouxo com N gateways), mas
         * continua existindo: um teto grosseiro em vez de nenhum.
         */
        LOCAL
    }

    boolean matches(HttpMethod requestMethod, PathContainer requestPath) {
        return (method == null || method.equals(requestMethod)) && path.matches(requestPath);
    }
}

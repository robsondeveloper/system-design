package dev.systemdesign.shortener;

import dev.systemdesign.shortener.ShortenerProperties.CounterType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * As formas de contar, lado a lado: as cinco do experimento da race condition (Etapa 2) e a
 * reserva de blocos da Etapa 4 ({@link #reserveBlock}).
 *
 * <p>A {@link #sequence} foi o padrão até a Etapa 3, e a reserva de blocos é o padrão desde a
 * Etapa 4. As outras usam a linha {@code 'links'} da tabela {@code counters}. Duas estão erradas de propósito ({@link #naive} e
 * {@link #naiveTransaction}) e duas são correções que travam a linha
 * ({@link #updateReturning} e {@link #selectForUpdate}). Todas passam em qualquer teste
 * sequencial. A diferença só aparece com requisições ao mesmo tempo.
 *
 * <p>O isolamento é o padrão do Postgres, READ COMMITTED.
 */
@Repository
class IdCounters {

    private final JdbcClient jdbc;
    private final TransactionTemplate tx;

    IdCounters(JdbcClient jdbc, PlatformTransactionManager transactionManager) {
        this.jdbc = jdbc;
        this.tx = new TransactionTemplate(transactionManager);
    }

    IdCounter of(CounterType type) {
        return switch (type) {
            case SEQUENCE -> this::sequence;
            case UPDATE_RETURNING -> this::updateReturning;
            case SELECT_FOR_UPDATE -> this::selectForUpdate;
            case NAIVE -> this::naive;
            case NAIVE_TRANSACTION -> this::naiveTransaction;
            // O bloco guarda estado na memória da instância: quem monta é o ShortenerConfig.
            case BLOCK -> throw new IllegalArgumentException("o contador em blocos é um BlockIdCounter sobre reserveBlock");
        };
    }

    /**
     * Reserva {@code size} números de uma vez e devolve o último (Etapa 4).
     *
     * <p>É o {@link #updateReturning} somando o tamanho do bloco em vez de 1: uma instrução,
     * atômica, que trava a linha só durante ela. Duas instâncias que reservam ao mesmo tempo
     * recebem blocos vizinhos, sem sobreposição.
     *
     * <p>Roda em autocommit, fora de qualquer transação do chamador. A reserva fica gravada mesmo
     * que o INSERT do link falhe depois: se ela voltasse atrás num rollback, a próxima reserva
     * entregaria de novo números que a instância já pode ter distribuído.
     *
     * <p>Usa a mesma linha {@code 'links'} das variantes da Etapa 2, então trocar entre
     * {@code update-returning} e {@code block} no mesmo banco não repete números. A {@code sequence}
     * é um contador separado: misturar as duas no mesmo volume gera colisões (que a PRIMARY KEY
     * barra e viram retries).
     */
    long reserveBlock(int size) {
        return jdbc.sql("UPDATE counters SET value = value + :size WHERE name = 'links' RETURNING value")
                .param("size", size)
                .query(Long.class)
                .single();
    }

    /**
     * Correto, e o padrão das Etapas 1 a 3. O {@code nextval} é atômico e não participa da
     * transação: não segura lock até o commit e não volta atrás num rollback. Duas chamadas
     * simultâneas nunca recebem o mesmo número e uma não espera pela outra.
     */
    long sequence() {
        return jdbc.sql("SELECT nextval('link_id_seq')").query(Long.class).single();
    }

    /**
     * ERRADO: ler, somar 1 e gravar em passos separados.
     *
     * <p>Duas requisições leem o mesmo valor (5), as duas gravam 6 e as duas devolvem 6.
     * Pior: a mais lenta pode gravar 6 depois de outra já ter gravado 7, e o contador volta
     * atrás. Os números repetidos chegam ao INSERT, e quem segura é a PRIMARY KEY: cada
     * repetição vira um retry ({@code code_generation_retries_total}). Com um banco que
     * sobrescreve a chave (um {@code SET} do Redis, um upsert), o link de alguém passaria a
     * apontar para a URL de outra pessoa, sem erro nenhum.
     */
    long naive() {
        long current = jdbc.sql("SELECT value FROM counters WHERE name = 'links'").query(Long.class).single();
        long next = current + 1; // ← janela da corrida: outra requisição pode ler o mesmo "current" agora
        jdbc.sql("UPDATE counters SET value = :next WHERE name = 'links'").param("next", next).update();
        return next;
    }

    /**
     * Continua ERRADO: o mesmo código dentro de uma transação. É o engano mais comum.
     *
     * <p>Em READ COMMITTED o SELECT não trava nada: duas transações leem 5. O UPDATE da segunda
     * espera o commit da primeira e depois grava 6 por cima do 6, porque o valor veio pronto do
     * Java. A transação garante que os dois passos vão juntos ou não vão, não que ninguém lê o
     * mesmo valor no meio. (Em REPEATABLE READ o segundo UPDATE falharia com erro de
     * serialização: correto, mas a requisição precisaria tentar de novo.)
     */
    long naiveTransaction() {
        return tx.execute(status -> naive());
    }

    /**
     * Correto: o incremento acontece no banco, numa instrução só. O UPDATE trava a linha, e
     * quem chega depois espera o commit e soma 1 ao valor novo, não ao que tinha lido.
     * O lock dura só a instrução (autocommit), mas todas as criações passam por essa linha,
     * uma de cada vez.
     */
    long updateReturning() {
        return jdbc.sql("UPDATE counters SET value = value + 1 WHERE name = 'links' RETURNING value")
                .query(Long.class)
                .single();
    }

    /**
     * Correto: o código ingênuo, com lock explícito. O {@code FOR UPDATE} trava a linha na
     * leitura, e a próxima transação só lê depois do commit desta. O lock dura a transação
     * inteira: SELECT, UPDATE e COMMIT, três idas ao banco em vez de uma.
     */
    long selectForUpdate() {
        return tx.execute(status -> {
            long current = jdbc.sql("SELECT value FROM counters WHERE name = 'links' FOR UPDATE")
                    .query(Long.class)
                    .single();
            long next = current + 1;
            jdbc.sql("UPDATE counters SET value = :next WHERE name = 'links'").param("next", next).update();
            return next;
        });
    }
}

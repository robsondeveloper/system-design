package dev.systemdesign.shortener;

import dev.systemdesign.shortener.ShortenerProperties.CounterType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * As cinco formas de contar, lado a lado, para o experimento da race condition (Etapa 2).
 *
 * <p>Só a {@link #sequence} vai para produção; as outras usam a linha {@code 'links'} da
 * tabela {@code counters}. Duas estão erradas de propósito ({@link #naive} e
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
        };
    }

    /**
     * Correto, e o padrão desde a Etapa 1. O {@code nextval} é atômico e não participa da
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

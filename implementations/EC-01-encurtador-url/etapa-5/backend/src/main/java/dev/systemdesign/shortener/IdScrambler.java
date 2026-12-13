package dev.systemdesign.shortener;

/**
 * Embaralha o número do contador antes do base62 (Etapa 2, RF-04).
 *
 * <p>Com o número do contador codificado direto, o código é sequencial: quem decodifica o
 * próprio código e subtrai 1 acha o link do vizinho. Embaralhar esconde a ordem.
 *
 * <p>Toda implementação tem de ser uma <b>bijeção</b> de [0, 62⁷) em [0, 62⁷): números
 * diferentes viram números diferentes, e todo resultado ainda cabe em 7 caracteres. É isso
 * que preserva a garantia da Etapa 1. O contador nunca repete um número, a bijeção nunca
 * junta dois números no mesmo resultado, e por isso o código nunca colide e não precisa de
 * retry. Um hash qualquer esconderia a ordem, mas traria as colisões de volta.
 *
 * <p>{@link #unscramble} é a prova de que a função é bijetora (os testes conferem que desfaz
 * {@link #scramble}). Ele também permitiria guardar o número no banco em vez do código: veja
 * as alternativas no NOTES.md.
 */
interface IdScrambler {

    long scramble(long id);

    long unscramble(long scrambled);

    /** Sem embaralhamento: o comportamento da Etapa 1, para medir o "antes" no mesmo build. */
    IdScrambler NONE = new IdScrambler() {
        @Override
        public long scramble(long id) {
            return id;
        }

        @Override
        public long unscramble(long scrambled) {
            return scrambled;
        }
    };
}

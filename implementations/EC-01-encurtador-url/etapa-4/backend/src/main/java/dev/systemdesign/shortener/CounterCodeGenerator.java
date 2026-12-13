package dev.systemdesign.shortener;

/**
 * Contador → embaralhamento → base62. É a estratégia padrão.
 *
 * <p>Cada passo preserva a unicidade do anterior:
 * <ul>
 *   <li>o contador nunca entrega o mesmo número duas vezes (RNF-03). A Etapa 2 mostra o que
 *       acontece quando ele entrega: veja {@link IdCounters#naive};</li>
 *   <li>o embaralhamento é uma bijeção de [0, 62⁷) nele mesmo: números distintos continuam
 *       distintos, e o código deixa de ser sequencial (RF-04);</li>
 *   <li>o base62 também é uma bijeção.</li>
 * </ul>
 * Por isso esta estratégia continua sem colisões e sem retries, não importa o tamanho da tabela.
 *
 * <p>O código sempre tem 7 caracteres, completados com '0' à esquerda. O número embaralhado
 * cai em qualquer ponto de [0, 62⁷), e sem completar ~1,6% dos códigos sairiam mais curtos.
 */
class CounterCodeGenerator implements CodeGenerator {

    private final IdCounter counter;
    private final IdScrambler scrambler;

    CounterCodeGenerator(IdCounter counter, IdScrambler scrambler) {
        this.counter = counter;
        this.scrambler = scrambler;
    }

    @Override
    public String candidate(String longUrl, int attempt) {
        // A URL e a tentativa não importam: cada chamada consome um número novo do contador.
        return Base62.encode(scrambler.scramble(counter.next()), Base62.CODE_LENGTH);
    }
}

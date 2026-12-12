package dev.systemdesign.shortener;

/**
 * Contador global → base62. É a estratégia padrão.
 *
 * <p>O contador é uma sequence do Postgres, e é ela que garante a unicidade (RNF-03):
 * <ul>
 *   <li>{@code nextval} é atômico: duas requisições simultâneas nunca recebem o mesmo número;</li>
 *   <li>não volta atrás num rollback nem depois de um crash. No máximo pula números
 *       (lacunas), e lacuna não é problema: ninguém precisa de códigos consecutivos.</li>
 * </ul>
 * Números distintos viram códigos distintos porque base62 é uma bijeção. Por isso esta
 * estratégia nunca colide e nunca precisa de retry, não importa o tamanho da tabela.
 *
 * <p>O preço: os códigos são sequenciais. Quem decodifica o próprio código e soma 1 acha o
 * link do vizinho (RF-04 não atendido). A Etapa 2 resolve isso.
 */
class CounterCodeGenerator implements CodeGenerator {

    private final LinkRepository links;

    CounterCodeGenerator(LinkRepository links) {
        this.links = links;
    }

    @Override
    public String candidate(String longUrl, int attempt) {
        // A URL e a tentativa não importam: cada chamada consome um número novo da sequence.
        return Base62.encode(links.nextId());
    }
}

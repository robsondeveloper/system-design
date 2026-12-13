package dev.systemdesign.shortener;

/**
 * Conta os cliques de cada link (RF-06) sem atrasar o redirect.
 *
 * <p>A pergunta do EC é onde fica o {@code +1}. As estratégias ({@code shortener.clicks.strategy}):
 * <ul>
 *   <li>{@code none}: não conta. É o redirect das Etapas 1 a 4, o "antes" no mesmo build.</li>
 *   <li>{@code db}: um {@code UPDATE} no Postgres por clique, dentro do redirect. É o jeito óbvio e o
 *       problema que a etapa demonstra: o link viral vira uma única linha disputada por todas as
 *       requisições, e cada clique vira uma escrita, um commit e WAL para a réplica.</li>
 *   <li>{@code redis}: {@code HINCRBY} no Redis por clique e consolidação periódica no Postgres
 *       (a sugestão do EC). Uma ida ao Redis por clique, até nos que o LRU local servia sem rede.</li>
 *   <li>{@code memory} (padrão): soma na memória da instância e consolida no Postgres a cada
 *       {@code flush-interval}. Nenhuma rede no redirect; o preço é perder os cliques ainda não
 *       consolidados se a instância morrer sem desligar direito.</li>
 * </ul>
 */
interface ClickCounter {

    /** Chamado a cada redirect que deu 302. Não pode falhar nem demorar: o redirect não espera por ele. */
    void record(String code);

    /** Grava no Postgres o que estiver pendente. Chamado pelo {@link ClickFlusher}; nos testes, à mão. */
    void flush();

    ClickCounter NONE = new ClickCounter() {
        @Override
        public void record(String code) {
        }

        @Override
        public void flush() {
        }
    };
}

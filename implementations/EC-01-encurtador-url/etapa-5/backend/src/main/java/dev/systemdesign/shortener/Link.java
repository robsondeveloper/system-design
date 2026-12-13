package dev.systemdesign.shortener;

import java.time.Instant;

/**
 * O que o redirect precisa saber de um link: para onde vai e se ainda vale.
 *
 * <p>Até a Etapa 4 o cache guardava só a URL, porque o mapeamento era imutável. Com expiração e
 * desativação, a URL sozinha não basta: o cache guarda o link inteiro, e quem decide se ele vale é
 * {@link #state(Instant)}, na hora da leitura, em qualquer camada.
 *
 * @param longUrl   destino do redirect
 * @param expiresAt quando o link deixa de valer; {@code null} = nunca
 * @param disabled  desativado (ex.: aponta para um golpe)
 */
record Link(String longUrl, Instant expiresAt, boolean disabled) {

    enum State { ACTIVE, EXPIRED, DISABLED }

    /**
     * Expirar não precisa de ninguém mudar nada: é só o relógio passar do {@code expiresAt}. Por
     * isso a checagem é feita a cada leitura, e não por um job que marque os links vencidos (que
     * deixaria o link valendo até a próxima rodada do job).
     */
    State state(Instant now) {
        if (disabled) {
            return State.DISABLED;
        }
        if (expiresAt != null && !now.isBefore(expiresAt)) {
            return State.EXPIRED;
        }
        return State.ACTIVE;
    }

    /** Os dois estados finais: nenhum volta a {@link State#ACTIVE} (não há reativar nem prorrogar). */
    boolean isGone(Instant now) {
        return state(now) != State.ACTIVE;
    }

    Link asDisabled() {
        return new Link(longUrl, expiresAt, true);
    }
}

package dev.systemdesign.shortener;

/** De onde vem o número que vira código. As implementações ficam em {@link IdCounters}. */
@FunctionalInterface
interface IdCounter {

    /** Um número que nenhuma outra chamada recebeu, nem antes nem ao mesmo tempo. */
    long next();
}

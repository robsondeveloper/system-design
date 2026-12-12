package dev.systemdesign.shortener;

/**
 * Estratégia de geração de códigos curtos.
 *
 * <p>As duas implementações ficam atrás desta interface para o experimento "hash vs contador"
 * rodar com o mesmo serviço, o mesmo INSERT e as mesmas métricas: só muda de onde vem o código.
 */
interface CodeGenerator {

    /**
     * Propõe um código para a URL.
     *
     * @param attempt 0 na primeira tentativa; cresce a cada colisão com um código já gravado
     */
    String candidate(String longUrl, int attempt);
}

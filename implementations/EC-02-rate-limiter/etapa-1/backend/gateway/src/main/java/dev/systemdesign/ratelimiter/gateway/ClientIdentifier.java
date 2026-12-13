package dev.systemdesign.ratelimiter.gateway;

import jakarta.servlet.http.HttpServletRequest;

/**
 * Quem é o cliente, para efeito de limite (RF-02).
 *
 * <ul>
 *   <li>Logado: pela conta. O header {@code X-User-Id} simula o que um gateway real tiraria de
 *       um token validado. Sem autenticação de verdade (fora de escopo), qualquer um pode mandar
 *       um {@code X-User-Id} diferente a cada requisição e escapar do limite.</li>
 *   <li>Anônimo: pelo IP de quem abriu a conexão TCP ({@code getRemoteAddr()}). Não usa
 *       {@code X-Forwarded-For}: o cliente escreve o que quiser nesse header. Ele só vale quando
 *       vem de um proxy confiável, o que entra na Etapa 3 com o load balancer.</li>
 * </ul>
 *
 * <p>Os prefixos {@code user:} e {@code ip:} separam os espaços de nomes: um usuário chamado
 * "10.0.0.1" não divide o contador com o IP 10.0.0.1.
 */
final class ClientIdentifier {

    static final String USER_HEADER = "X-User-Id";

    private ClientIdentifier() {}

    static String identify(HttpServletRequest request) {
        String userId = request.getHeader(USER_HEADER);
        if (userId != null && !userId.isBlank()) {
            return "user:" + userId.strip();
        }
        return "ip:" + request.getRemoteAddr();
    }
}

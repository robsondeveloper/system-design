package dev.systemdesign.ratelimiter.gateway;

import jakarta.servlet.http.HttpServletRequest;
import java.net.InetAddress;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Quem é o cliente, para efeito de limite (RF-02).
 *
 * <ul>
 *   <li>Logado: pela conta. O header {@code X-User-Id} simula o que um gateway real tiraria de
 *       um token validado. Sem autenticação de verdade (fora de escopo), qualquer um pode mandar
 *       um {@code X-User-Id} diferente a cada requisição e escapar do limite.</li>
 *   <li>Anônimo: pelo IP do cliente ({@link #clientIp}).</li>
 * </ul>
 *
 * <p>Os prefixos {@code user:} e {@code ip:} separam os espaços de nomes: um usuário chamado
 * "10.0.0.1" não divide o contador com o IP 10.0.0.1.
 */
final class ClientIdentifier {

    static final String USER_HEADER = "X-User-Id";

    private final List<IpRange> trustedProxies;

    /** @param trustedProxies IPs ou faixas CIDR dos proxies na frente do gateway (o nginx) */
    ClientIdentifier(List<String> trustedProxies) {
        this.trustedProxies = trustedProxies.stream().map(IpRange::parse).toList();
    }

    String identify(HttpServletRequest request) {
        String userId = request.getHeader(USER_HEADER);
        if (userId != null && !userId.isBlank()) {
            return "user:" + userId.strip();
        }
        return "ip:" + clientIp(request);
    }

    /**
     * O IP do cliente. Atrás do load balancer, quem abre a conexão TCP com o gateway é sempre o
     * nginx: contar por {@code getRemoteAddr()} poria todos os anônimos num contador só. O IP
     * verdadeiro vem no {@code X-Forwarded-For}, mas esse header qualquer um escreve. Ele só
     * vale quando quem o entregou é um proxy confiável.
     *
     * <p>Regra: se a conexão não veio de um proxy confiável, o IP é o da conexão e o header é
     * ignorado. Se veio, lê o header da direita para a esquerda (cada salto acrescenta à direita
     * o IP de quem o chamou) e para no primeiro IP que não é de proxy confiável: esse é o
     * cliente. O que está à esquerda dele foi escrito pelo próprio cliente e não vale nada.
     */
    String clientIp(HttpServletRequest request) {
        String client = normalize(request.getRemoteAddr());
        if (!isTrusted(client)) {
            return client;
        }
        List<String> hops = forwardedFor(request);
        for (int i = hops.size() - 1; i >= 0; i--) {
            String hop = normalize(hops.get(i));
            if (hop == null) {
                break; // lixo no header: fica com o último salto confiável
            }
            client = hop;
            if (!isTrusted(hop)) {
                break;
            }
        }
        return client;
    }

    private boolean isTrusted(String ip) {
        if (ip == null || trustedProxies.isEmpty()) {
            return false;
        }
        InetAddress address = InetAddress.ofLiteral(ip);
        return trustedProxies.stream().anyMatch(range -> range.contains(address));
    }

    /** Todas as ocorrências do header, na ordem, separadas por vírgula. */
    private static List<String> forwardedFor(HttpServletRequest request) {
        var hops = new ArrayList<String>();
        for (String value : Collections.list(request.getHeaders("X-Forwarded-For"))) {
            for (String hop : value.split(",")) {
                if (!hop.isBlank()) {
                    hops.add(hop.strip());
                }
            }
        }
        return hops;
    }

    /**
     * Forma canônica do IP ("::1" e "0:0:0:0:0:0:0:1" viram a mesma chave), ou {@code null} se
     * não for um IP literal. {@code ofLiteral} nunca consulta o DNS, ao contrário de
     * {@code getByName}: um header com um nome de host não vira uma consulta DNS por requisição.
     */
    private static String normalize(String ip) {
        try {
            return InetAddress.ofLiteral(ip).getHostAddress();
        } catch (IllegalArgumentException | NullPointerException e) {
            return null;
        }
    }

    /** Um IP ({@code 10.0.0.5}) ou uma faixa CIDR ({@code 10.0.0.0/24}). */
    record IpRange(byte[] network, int prefixBits) {

        static IpRange parse(String spec) {
            String[] parts = spec.strip().split("/", 2);
            byte[] network = InetAddress.ofLiteral(parts[0]).getAddress();
            int bits = parts.length == 2 ? Integer.parseInt(parts[1]) : network.length * 8;
            if (bits < 0 || bits > network.length * 8) {
                throw new IllegalArgumentException("faixa inválida em gateway.trusted-proxies: " + spec);
            }
            return new IpRange(network, bits);
        }

        boolean contains(InetAddress address) {
            byte[] ip = address.getAddress();
            if (ip.length != network.length) {
                return false; // IPv4 contra faixa IPv6, ou o contrário
            }
            for (int bit = 0; bit < prefixBits; bit++) {
                int mask = 0x80 >>> (bit % 8);
                if ((ip[bit / 8] & mask) != (network[bit / 8] & mask)) {
                    return false;
                }
            }
            return true;
        }
    }
}

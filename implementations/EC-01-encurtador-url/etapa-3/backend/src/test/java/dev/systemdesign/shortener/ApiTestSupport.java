package dev.systemdesign.shortener;

import org.springframework.context.annotation.Import;

/**
 * Configuração padrão: Postgres e Redis compartilhados.
 *
 * <p>As classes de teste com a mesma configuração dividem o contexto, o banco e o cache, então
 * cada teste usa URLs próprias e mede métricas pela diferença antes/depois, nunca pelo valor absoluto.
 */
@Import(TestcontainersConfiguration.class)
abstract class ApiTestSupport extends ApiClientSupport {
}

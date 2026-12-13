-- Etapa 5: expiração opcional, desativação e contagem de cliques.
--
-- ADD COLUMN com DEFAULT constante (ou sem DEFAULT) só muda o catálogo desde o Postgres 11: a
-- tabela não é reescrita e o lock dura milissegundos, mesmo com os 3,6 bilhões de linhas de 10 anos.
-- Antes do 11, este ALTER reescreveria a tabela inteira com ela travada.
ALTER TABLE links
    ADD COLUMN expires_at TIMESTAMPTZ,                    -- NULL = não expira (o padrão do curso)
    ADD COLUMN disabled   BOOLEAN NOT NULL DEFAULT false;

-- Cliques numa tabela à parte, e não numa coluna de links.
-- No Postgres, todo UPDATE grava uma versão nova da linha inteira (MVCC). Com o contador em links,
-- cada consolidação reescreveria as linhas que o redirect lê, deixaria versões mortas para o vacuum
-- e mandaria a linha inteira (URL incluída) no WAL para a réplica. Aqui a linha de links continua
-- praticamente imutável, e a linha que muda tem 3 colunas.
CREATE TABLE link_clicks (
    code       VARCHAR(7)  PRIMARY KEY REFERENCES links (code),
    clicks     BIGINT      NOT NULL CHECK (clicks >= 0),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- Contador global dos códigos. MAXVALUE = 62^7 - 1, o maior número que cabe em
-- 7 caracteres base62 (RF-03). Se um dia acabar, o nextval falha em vez de gerar
-- um código de 8 caracteres.
CREATE SEQUENCE link_id_seq START 1 MAXVALUE 3521614606207;

-- Acesso chave-valor: um código, uma URL, sem joins. A PRIMARY KEY dá o índice
-- da leitura do redirect e garante que nenhum código se repete.
CREATE TABLE links (
    code       VARCHAR(7)  PRIMARY KEY,
    long_url   TEXT        NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

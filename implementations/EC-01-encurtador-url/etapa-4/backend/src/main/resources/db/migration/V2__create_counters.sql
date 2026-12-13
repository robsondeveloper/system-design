-- Etapa 2: contador em tabela, só para o experimento da race condition.
-- O padrão continua sendo a sequence link_id_seq. As variantes de IdCounters que leem e
-- gravam um valor (naive, naive-transaction, update-returning, select-for-update) usam esta
-- linha, e assim o experimento compara o mesmo dado mudando só a atomicidade.
CREATE TABLE counters (
    name  TEXT   PRIMARY KEY,
    -- O mesmo limite da sequence: 62^7 - 1 (RF-03).
    value BIGINT NOT NULL CHECK (value BETWEEN 0 AND 3521614606207)
);

INSERT INTO counters (name, value) VALUES ('links', 0);

#!/bin/sh
# Roda uma vez, quando o volume do primário está vazio (/docker-entrypoint-initdb.d).
#
# Prepara o primário para a streaming replication:
#   - um usuário só para replicar, sem acesso às tabelas;
#   - um replication slot para a réplica: o primário guarda o WAL que ela ainda não recebeu,
#     mesmo que ela fique horas fora. Sem o slot, um WAL já reciclado obrigaria a refazer a
#     réplica do zero (pg_basebackup de novo);
#   - a linha do pg_hba.conf que libera conexões de replicação. A linha "host all all all" da
#     imagem não vale para replicação: "all" não inclui o pseudo-banco "replication".
set -eu

psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname "$POSTGRES_DB" <<SQL
CREATE ROLE replicator WITH REPLICATION LOGIN PASSWORD '${REPLICATION_PASSWORD}';
SELECT pg_create_physical_replication_slot('replica1');
SQL

echo "host replication replicator all scram-sha-256" >> "$PGDATA/pg_hba.conf"

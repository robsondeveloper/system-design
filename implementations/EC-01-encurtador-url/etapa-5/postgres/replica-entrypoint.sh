#!/bin/sh
# Réplica por streaming replication (física, assíncrona por padrão).
#
# Na primeira subida, com o volume vazio, copia o primário inteiro com pg_basebackup. O
# --write-recovery-conf cria o standby.signal e grava no postgresql.auto.conf como falar com o
# primário (primary_conninfo, primary_slot_name). Daí em diante, o Postgres sobe em modo standby:
# recebe o WAL do primário, reaplica cada mudança e aceita só leituras.
#
# Variáveis: PRIMARY_HOST, PGUSER e PGPASSWORD (o usuário de replicação), REPLICA_SLOT.
set -eu

if [ ! -s "$PGDATA/PG_VERSION" ]; then
  echo "réplica vazia: copiando o primário ($PRIMARY_HOST) com pg_basebackup"
  rm -rf "$PGDATA"
  until pg_basebackup --host="$PRIMARY_HOST" --pgdata="$PGDATA" --wal-method=stream \
        --slot="$REPLICA_SLOT" --write-recovery-conf --checkpoint=fast; do
    echo "primário ainda não aceita a cópia; nova tentativa em 2 s"
    rm -rf "$PGDATA"
    sleep 2
  done
  chmod 0700 "$PGDATA"
fi

# cluster_name vira o application_name da conexão de replicação: é o nome que o primário mostra
# em pg_stat_replication e o que synchronous_standby_names usa para esperar por esta réplica.
exec postgres -c cluster_name="$REPLICA_SLOT" -c hot_standby=on

#!/usr/bin/env bash
# Etapa 4: quanto a réplica fica atrás do primário com criações a toda velocidade.
#
#   load/replication-lag.sh                                   # assíncrona (padrão)
#   PG_SYNC_STANDBY=replica1 docker compose up -d postgres    # síncrona; depois rode o script de novo
#
# Roda o counter-throughput.js (criações sem parar) e, a cada segundo, lê no primário o
# pg_stat_replication: o atraso em tempo (replay_lag) e em bytes de WAL ainda não reaplicados.
set -euo pipefail
cd "$(dirname "$0")/.."

docker compose run --rm -e VUS -e WARMUP -e DURATION k6 run /scripts/counter-throughput.js > /tmp/replication-lag-k6.log 2>&1 &
K6=$!
echo "segundo | sync_state | write_lag | replay_lag | bytes atrás"
i=0
while kill -0 "$K6" 2>/dev/null; do
  docker compose exec -T postgres psql -U shortener -d shortener -AtF ' | ' -c "
    SELECT $i, sync_state, coalesce(write_lag::text, '-'), coalesce(replay_lag::text, '-'),
           pg_wal_lsn_diff(pg_current_wal_lsn(), replay_lsn)
    FROM pg_stat_replication WHERE application_name = 'replica1'" || true
  i=$((i + 1))
  sleep 1
done
grep -E "\{ scenario:measure \}|idas ao" /tmp/replication-lag-k6.log | sed 's/time=.*msg="//'

#!/usr/bin/env bash
# Etapa 4: o backup restaura? Um backup que nunca foi restaurado é só uma esperança.
#
#   load/backup-restore.sh
#
# 1. faz um pg_dump agora, da réplica (o mesmo script do serviço "backup");
# 2. restaura o dump num banco novo (restore_check) no primário;
# 3. compara as contagens com o banco de origem.
set -euo pipefail
cd "$(dirname "$0")/.."

echo "=== backup"
docker compose exec -T backup sh /scripts/backup.sh --once
FILE=$(ls -1t backups/shortener-*.dump | head -1)

echo "=== restore de $FILE num banco novo"
docker compose exec -T postgres sh -c 'dropdb -U shortener --if-exists restore_check && createdb -U shortener restore_check'
START=$(date +%s)
docker compose exec -T postgres pg_restore -U shortener -d restore_check < "$FILE"
echo "restore em $(( $(date +%s) - START )) s"

echo "=== origem (primário) x restaurado"
for db in shortener restore_check; do
  docker compose exec -T postgres psql -U shortener -d "$db" -Atc \
    "SELECT '$db', count(*), (SELECT value FROM counters WHERE name = 'links') FROM links"
done
echo "(links criados depois do dump aparecem só na origem)"

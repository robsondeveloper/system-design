#!/usr/bin/env bash
# Etapa 5, experimento 4 — quantos cliques se perdem quando uma instância morre?
#
#   load/clicks-kill.sh kill    # SIGKILL na app1 no meio da carga (sem desligar direito)
#   load/clicks-kill.sh stop    # docker compose stop app1 (graceful: consolida antes de sair)
#
# Rode com cada estratégia (CLICKS=memory é o padrão; CLICKS=redis docker compose up -d).
# Compara os 302 que o k6 recebeu (contados no cliente) com o stats.clicks depois da consolidação.
# Variável repassada ao k6: RATE (padrão 2000).
set -euo pipefail

MODE=${1:-kill}
case "$MODE" in
  kill|stop) ;;
  *) echo "uso: $0 kill|stop" >&2; exit 1 ;;
esac

cd "$(dirname "$0")/.."
LOG=$(mktemp -t clicks-kill.XXXXXX)
trap 'docker compose start app1 >/dev/null 2>&1 || true' EXIT

docker compose run --rm -e RATE -e WARMUP=10s -e DURATION=30s -e SETTLE=10 k6 run /scripts/clicks.js 2>&1 | tee "$LOG" &
K6=$!

until grep -q "FASES COMEÇAM AGORA" "$LOG"; do
  kill -0 "$K6" 2>/dev/null || { echo "o k6 terminou antes das fases" >&2; exit 1; }
  sleep 0.2
done
CODE=$(grep -o 'code=[0-9a-zA-Z]*' "$LOG" | head -1 | cut -d= -f2)

sleep 20
echo ">>> $(date +%T) docker compose $MODE app1"
docker compose "$MODE" app1
sleep 10
echo ">>> $(date +%T) docker compose start app1"
docker compose start app1
wait "$K6"

RECEIVED=$(grep -E '^[[:space:]]*redirects_302\.\.' "$LOG" | head -1 | awk '{print $2}')
CLICKS=$(curl -s "localhost:10180/api/links/$CODE/stats" | sed -E 's/.*"clicks":([0-9]+).*/\1/')
echo
echo "=== $MODE app1, code=$CODE"
echo "302 recebidos pelo k6: $RECEIVED"
echo "stats.clicks:          $CLICKS"
echo "perdidos:              $((RECEIVED - CLICKS))"
echo "log completo: $LOG"

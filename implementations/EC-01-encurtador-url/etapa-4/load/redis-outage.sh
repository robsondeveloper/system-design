#!/usr/bin/env bash
# Experimento 7: roda o redis-outage.js e derruba o Redis no meio da carga.
#
#   load/redis-outage.sh stop    # docker compose stop/start: Redis desligado, conexão recusada
#   load/redis-outage.sh pause   # docker compose pause/unpause: Redis travado, nenhuma resposta
#
# Variáveis repassadas ao k6: LINKS, RATE, PHASE (segundos por fase; padrão 30).
# Linha do tempo, contada do fim do setup do k6:
#   0 ── warmup ── PHASE ── before ── 2·PHASE ── during (Redis fora) ── 3·PHASE ── after ── 4·PHASE
set -euo pipefail

MODE=${1:-stop}
PHASE=${PHASE:-30}
case "$MODE" in
  stop)  DOWN="stop";  UP="start" ;;
  pause) DOWN="pause"; UP="unpause" ;;
  *) echo "uso: $0 stop|pause" >&2; exit 1 ;;
esac

cd "$(dirname "$0")/.."
LOG=$(mktemp -t redis-outage.XXXXXX)
trap 'docker compose $UP redis >/dev/null 2>&1 || true' EXIT

docker compose run --rm -e LINKS -e RATE -e PHASE="$PHASE" k6 run /scripts/redis-outage.js 2>&1 | tee "$LOG" &
K6=$!

until grep -q "FASES COMEÇAM AGORA" "$LOG"; do
  kill -0 "$K6" 2>/dev/null || { echo "o k6 terminou antes das fases" >&2; exit 1; }
  sleep 0.2
done

sleep $((2 * PHASE))
echo ">>> $(date +%T) docker compose $DOWN redis"
docker compose "$DOWN" redis
sleep "$PHASE"
echo ">>> $(date +%T) docker compose $UP redis"
docker compose "$UP" redis
wait "$K6"
echo "log completo: $LOG"

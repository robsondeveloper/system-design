#!/usr/bin/env bash
# Experimento 6: derruba um Redis no meio do tráfego e o devolve.
#
#   ./load/redis-outage.sh stop             # o processo do redis-1 morre: a conexão cai
#   ./load/redis-outage.sh pause            # o redis-1 trava com a conexão aberta (só o timeout percebe)
#   ./load/redis-outage.sh stop "redis-0 redis-1 redis-2"   # todos os shards de uma vez
#
# Linha do tempo: WARM s de tráfego normal, OUTAGE s com o Redis fora, AFTER s depois da volta.
# O k6 (redis-outage.js) roda na rede do compose durante tudo isso e, no fim, imprime latência e
# status por rota, separados em respostas normais e degradadas.
#
# PROJECT escolhe a etapa: o mesmo experimento contra a Etapa 4 (o "antes", um Redis só) é
# PROJECT=ec02-etapa4 ./load/redis-outage.sh stop redis, com a Etapa 4 de pé.
set -euo pipefail

MODE=${1:-stop}
SERVICES=${2:-redis-1}
PROJECT=${PROJECT:-ec02-etapa5}
WARM=${WARM:-20}
OUTAGE=${OUTAGE:-20}
AFTER=${AFTER:-20}
LOAD_DIR=$(cd "$(dirname "$0")" && pwd)

case "$MODE" in
  stop) DOWN=stop; UP=start ;;
  pause) DOWN=pause; UP=unpause ;;
  *) echo "uso: $0 [stop|pause] [serviços]" >&2; exit 2 ;;
esac

now_ms() { python3 -c 'import time; print(int(time.time() * 1000))'; }

docker run --rm --network "${PROJECT}_default" \
  -e GATEWAY_URL=http://lb:80 -e UPSTREAM_URL=http://upstream:8080 \
  -e DURATION="$((WARM + OUTAGE + AFTER))s" \
  -v "$LOAD_DIR:/scripts:ro" grafana/k6:2.4.0 run --quiet /scripts/redis-outage.js &
K6=$!

sleep $((WARM + 3))   # +3: o container do k6 subir e o setup esperar os serviços
echo "  [$(now_ms)] docker compose $DOWN $SERVICES"
# shellcheck disable=SC2086  # SERVICES é uma lista separada por espaço, de propósito
docker compose -p "$PROJECT" "$DOWN" $SERVICES >/dev/null 2>&1
sleep "$OUTAGE"
echo "  [$(now_ms)] docker compose $UP $SERVICES"
# shellcheck disable=SC2086
docker compose -p "$PROJECT" "$UP" $SERVICES >/dev/null 2>&1
wait "$K6"

#!/usr/bin/env bash
# Experimento 8: idas ao Redis por requisição, por tipo de cliente.
#
#   ./load/redis-calls.sh                    # as quatro fases, contra a Etapa 5
#   ./load/redis-calls.sh heavy abuser       # só algumas
#   PROJECT=ec02-etapa4 ./load/redis-calls.sh   # o "antes", com a Etapa 4 de pé
#
# Para cada fase: zera as estatísticas de comandos de cada Redis (CONFIG RESETSTAT), roda o k6
# (redis-calls.js) e soma as chamadas de EVALSHA e EVAL de todos os shards. Os scripts do rate
# limit são os únicos comandos desses tipos, e cada EVALSHA é uma decisão (Etapa 4) ou uma
# decisão, um acerto ou um primeiro contato (Etapa 5).
set -euo pipefail

PROJECT=${PROJECT:-ec02-etapa5}
DURATION=${DURATION:-30s}
PHASES=${*:-heavy light login abuser}
LOAD_DIR=$(cd "$(dirname "$0")" && pwd)
REDISES=$(docker compose -p "$PROJECT" ps --services | grep '^redis' | sort)

script_calls() {
  local total=0 per=""
  for r in $REDISES; do
    local n
    n=$(docker compose -p "$PROJECT" exec -T "$r" redis-cli INFO commandstats \
      | tr -d '\r' | awk -F'[:=,]' '/^cmdstat_(evalsha|eval):/ { s += $3 } END { print s + 0 }')
    total=$((total + n))
    per="$per $r=$n"
  done
  echo "$total ($per )"
}

for phase in $PHASES; do
  for r in $REDISES; do docker compose -p "$PROJECT" exec -T "$r" redis-cli CONFIG RESETSTAT >/dev/null; done
  line=$(docker run --rm --network "${PROJECT}_default" \
    -e GATEWAY_URL=http://lb:80 -e UPSTREAM_URL=http://upstream:8080 \
    -e PHASE="$phase" -e DURATION="$DURATION" -e RUN="run$(date +%s)" \
    -v "$LOAD_DIR:/scripts:ro" grafana/k6:2.4.0 run --quiet /scripts/redis-calls.js 2>/dev/null | grep '^K6')
  sleep 1   # o último acerto de 200 ms
  calls=$(script_calls)
  requests=$(echo "$line" | sed -E 's/.*requests=([0-9]+).*/\1/')
  ratio=$(python3 -c "print(f'{${calls%% *} / $requests:.4f}')")
  echo "  $line  redis_scripts=$calls  por_requisição=$ratio"
done

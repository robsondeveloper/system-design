#!/usr/bin/env bash
# Etapa 4: roda o instance-outage.js e derruba/reinicia instâncias do app no meio da carga.
#
#   load/instance-outage.sh stop      # docker compose stop app1 / start app1
#   load/instance-outage.sh kill      # docker compose kill app1 (SIGKILL) / start app1
#   load/instance-outage.sh restart   # docker compose restart app1 no "during", app2 no "after"
#
# Variáveis repassadas ao k6: LINKS, RATE, CREATE_RATE, PHASE (segundos por fase; padrão 30),
# BASE_URL e INSTANCES (para o "antes": uma instância só, sem load balancer).
# No final, confere no banco o critério de aceite: nenhum código repetido, e quanto da
# sequência virou lacuna.
set -euo pipefail

MODE=${1:-stop}
PHASE=${PHASE:-30}
case "$MODE" in
  stop|kill|restart) ;;
  *) echo "uso: $0 stop|kill|restart" >&2; exit 1 ;;
esac

cd "$(dirname "$0")/.."
LOG=$(mktemp -t instance-outage.XXXXXX)
trap 'docker compose start app1 app2 >/dev/null 2>&1 || true' EXIT

K6_ENV=(-e LINKS -e RATE -e CREATE_RATE -e PHASE="$PHASE")
[ -n "${BASE_URL:-}" ] && K6_ENV+=(-e BASE_URL)
[ -n "${INSTANCES:-}" ] && K6_ENV+=(-e INSTANCES)
docker compose run --rm "${K6_ENV[@]}" k6 run /scripts/instance-outage.js 2>&1 | tee "$LOG" &
K6=$!

until grep -q "FASES COMEÇAM AGORA" "$LOG"; do
  kill -0 "$K6" 2>/dev/null || { echo "o k6 terminou antes das fases" >&2; exit 1; }
  sleep 0.2
done
RUN=$(grep -o 'run=[a-z0-9]*' "$LOG" | head -1 | cut -d= -f2)

sleep $((2 * PHASE))
case "$MODE" in
  stop)    echo ">>> $(date +%T) docker compose stop app1";    docker compose stop app1 ;;
  kill)    echo ">>> $(date +%T) docker compose kill app1";    docker compose kill app1 ;;
  restart) echo ">>> $(date +%T) docker compose restart app1"; docker compose restart app1 ;;
esac
sleep "$PHASE"
case "$MODE" in
  stop|kill) echo ">>> $(date +%T) docker compose start app1";   docker compose start app1 ;;
  restart)   echo ">>> $(date +%T) docker compose restart app2"; docker compose restart app2 ;;
esac
wait "$K6"

echo
echo "=== no banco (Postgres primário)"
docker compose exec -T postgres psql -U shortener -d shortener -P footer=off <<SQL
-- A PRIMARY KEY torna um código repetido impossível de gravar; o que se confere é que nenhuma
-- criação precisou de retry (o contador não entregou número repetido) e quantas falharam.
SELECT count(*)                                   AS links_criados_no_teste,
       count(DISTINCT code)                       AS codigos_distintos
FROM links WHERE long_url LIKE 'https://example.com/outage-create/${RUN}/%';
-- Lacuna: números reservados que nunca viraram link (resto dos blocos perdidos e blocos abertos).
SELECT c.value                                    AS numeros_reservados,
       (SELECT count(*) FROM links)               AS links_no_total,
       c.value - (SELECT count(*) FROM links)     AS lacuna
FROM counters c WHERE c.name = 'links';
SQL
echo "=== códigos repetidos pelo contador (retries), em todas as vidas das instâncias: $(docker compose logs app1 app2 2>/dev/null | grep -c 'código repetido pelo contador' || true)"
echo "=== blocos reservados (logs, desde o último up)"
docker compose logs app1 app2 2>/dev/null | grep 'bloco de IDs reservado' | sed -E 's/^(app[12])-1 .*reservado: (.*)/\1 \2/' || true
echo "log completo: $LOG"

#!/bin/sh
# Backup lógico agendado: pg_dump a cada BACKUP_INTERVAL segundos, guardando os BACKUP_KEEP mais
# recentes em BACKUP_DIR (padrão /backups). Com --once, faz um só e sai (usado nos testes e no experimento de restore).
#
# Lê da réplica (PGHOST) para não pesar no primário. Se a réplica estiver fora, usa o primário
# (PGHOST_FALLBACK): um backup que não acontece é pior que um backup mais caro.
#
# Por que backup, se já existe réplica: a réplica copia tudo, inclusive os erros. Um
# "DELETE FROM links" sem WHERE chega a ela em milissegundos. O backup é a cópia que fica no
# passado e permite voltar a um ponto anterior ao erro.
set -eu

BACKUP_INTERVAL=${BACKUP_INTERVAL:-3600}
BACKUP_KEEP=${BACKUP_KEEP:-24}
BACKUP_DIR=${BACKUP_DIR:-/backups}
PGHOST_FALLBACK=${PGHOST_FALLBACK:-}

backup() {
  file="$BACKUP_DIR/shortener-$(date -u +%Y%m%dT%H%M%SZ).dump"
  for host in "$PGHOST" $PGHOST_FALLBACK; do
    # -Fc: formato custom, comprimido; pg_restore restaura tudo ou só uma tabela.
    # Escreve num .tmp e renomeia: um dump pela metade nunca parece um backup completo.
    if pg_dump --host="$host" --format=custom --file="$file.tmp"; then
      mv "$file.tmp" "$file"
      echo "$(date -u +%FT%TZ) backup ok: $file ($(wc -c < "$file") bytes, lido de $host)"
      # Mantém só os BACKUP_KEEP mais novos (os nomes ordenam pela data).
      ls -1 "$BACKUP_DIR"/shortener-*.dump | head -n -"$BACKUP_KEEP" | xargs -r rm -f
      return 0
    fi
    echo "$(date -u +%FT%TZ) pg_dump em $host falhou" >&2
    rm -f "$file.tmp"
  done
  return 1
}

if [ "${1:-}" = "--once" ]; then
  backup
  exit
fi

while true; do
  backup || echo "$(date -u +%FT%TZ) BACKUP FALHOU; nova tentativa em ${BACKUP_INTERVAL}s" >&2
  sleep "$BACKUP_INTERVAL"
done

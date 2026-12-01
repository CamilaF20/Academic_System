#!/usr/bin/env bash
# Exporta las líneas JSON (una por petición) de los contenedores de docker compose a <root>/raw/.
# Uso (desde la raíz del repo, con el compose levantado):  ./scripts/export_logs.sh [root]
# Guarda la hora de la última exportación para no duplicar líneas entre ejecuciones.
set -euo pipefail

ROOT="${1:-analytics/datalake}"
SERVICES="api-gateway auth-service students-service subjects-service enrollments-service"
STATE_FILE="$ROOT/.last_export"
UNTIL="$(date -u +%Y-%m-%dT%H:%M:%SZ)"
SINCE="$(cat "$STATE_FILE" 2>/dev/null || echo 1970-01-01T00:00:00Z)"
STAMP="$(date -u +%Y%m%d-%H%M%S)"

mkdir -p "$ROOT/raw"
for service in $SERVICES; do
  target="$ROOT/raw/$service-$STAMP.jsonl"
  # Solo las líneas de petición: el resto del log (arranque de Spring, etc.) no es JSON de petición.
  docker compose logs --no-log-prefix --since "$SINCE" --until "$UNTIL" "$service" 2>/dev/null \
    | grep '^{"ts"' > "$target" || true
  if [ -s "$target" ]; then
    echo "$service: $(wc -l < "$target") líneas"
  else
    rm -f "$target"
  fi
done
echo "$UNTIL" > "$STATE_FILE"
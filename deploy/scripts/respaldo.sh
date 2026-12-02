#!/usr/bin/env bash
# Copia de la base de datos y de los PDF; conserva 14 días. Lo ejecuta cron cada día.
set -euo pipefail
cd "$(dirname "$0")/.."
ENV_FILE="$HOME/redcell-app/.env"
DESTINO="$HOME/redcell-app/respaldos"
umask 077
mkdir -p "$DESTINO"
sello="$(date -u +%Y%m%d-%H%M%S)"
compose() { docker compose --env-file "$ENV_FILE" -f docker-compose.yml "$@"; }  # solo se usa el servicio db

compose exec -T db sh -c 'pg_dump -U "$POSTGRES_USER" -d "$POSTGRES_DB" -Fc' > "$DESTINO/db-$sello.dump.tmp"
mv "$DESTINO/db-$sello.dump.tmp" "$DESTINO/db-$sello.dump"
# El backend guarda los PDF con permisos 600 de su propio usuario: solo root del contenedor los lee todos.
# El archivo resultante queda a nombre de tu usuario y con permisos 600 (contiene datos personales de clientes).
docker run --rm -v redcell_pdfs:/datos:ro -v "$DESTINO":/salida alpine:3 \
  sh -c "umask 077 && tar czf /salida/pdfs-$sello.tar.gz -C /datos . && chown $(id -u):$(id -g) /salida/pdfs-$sello.tar.gz"

find "$DESTINO" -type f \( -name 'db-*.dump' -o -name 'pdfs-*.tar.gz' \) -mtime +14 -delete
echo "[$(date -u +%FT%TZ)] respaldo correcto: db-$sello.dump pdfs-$sello.tar.gz"

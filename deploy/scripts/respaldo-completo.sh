#!/usr/bin/env bash
# Desde tu Mac: hace un respaldo nuevo en la VM, lo comprueba restaurándolo en una base desechable
# y deja una copia completa (base de datos, PDF, configuración y código) en tu computador.
# Uso:  deploy/scripts/respaldo-completo.sh [carpeta-destino]      (por defecto ~/respaldos-redcell)
set -euo pipefail
RAIZ="$(cd "$(dirname "$0")/../.." && pwd)"
export LLAVE_SSH="${LLAVE_SSH:-$HOME/.ssh/ssh-key-2026-12-01.key}"
export VM_HOST="${VM_HOST:-ubuntu@157.137.229.21}"
SSH=(ssh -i "$LLAVE_SSH" -o IdentitiesOnly=yes "$VM_HOST")
DESTINO="${1:-$HOME/respaldos-redcell}"
umask 077
mkdir -p "$DESTINO"

echo "1/4 Creando el respaldo en el servidor..."
salida="$("${SSH[@]}" '~/redcell-app/src/deploy/scripts/respaldo.sh')"
db="$(echo "$salida" | grep -o 'db-[0-9-]*\.dump' | tail -1)"
pdfs="$(echo "$salida" | grep -o 'pdfs-[0-9-]*\.tar\.gz' | tail -1)"
[ -n "$db" ] && [ -n "$pdfs" ] || { echo "No se pudo identificar el respaldo creado: $salida" >&2; exit 1; }
echo "    $db  $pdfs"

echo "2/4 Comprobando que se puede restaurar (en una base desechable, sin tocar la real)..."
"${SSH[@]}" bash -s -- "$db" "$pdfs" <<'REMOTO'
set -euo pipefail
umask 077
R=~/redcell-app/respaldos
c="redcell-verif-$$"
tmp="$(mktemp -d)"
trap 'docker rm -f -v "$c" >/dev/null 2>&1 || true; rm -rf "$tmp"' EXIT
docker run -d --name "$c" --network none -e POSTGRES_PASSWORD="$(openssl rand -hex 16)" postgres:17-alpine >/dev/null
for i in $(seq 1 60); do docker exec "$c" pg_isready -h 127.0.0.1 -U postgres -q && break; sleep 1; done
docker exec -i "$c" pg_restore -U postgres -d postgres --no-owner --no-privileges --exit-on-error < "$R/$1"
fallo=0
for t in users polizas poliza_documentos historial_recordatorios_soat configuracion_tarifas; do
  copia="$(docker exec "$c" psql -U postgres -tAc "select count(*) from $t")"
  real="$(docker exec redcell-db-1 sh -c "psql -U \"\$POSTGRES_USER\" -d \"\$POSTGRES_DB\" -tAc 'select count(*) from $t'")"
  echo "    $t: $copia en la copia, $real en el sistema"
  [ "$copia" = "$real" ] || fallo=1
done
tar xzf "$R/$2" -C "$tmp"
docker exec "$c" psql -U postgres -tAc "select ruta_relativa, sha256 from poliza_documentos" > "$tmp/.lista"
bien=0; mal=0
while IFS='|' read -r ruta suma; do
  [ -n "$ruta" ] || continue
  if [ -f "$tmp/$ruta" ] && [ "$(sha256sum "$tmp/$ruta" | cut -d' ' -f1)" = "$suma" ]; then
    bien=$((bien + 1))
  else
    mal=$((mal + 1))
  fi
done < "$tmp/.lista"
echo "    PDF originales: $bien intactos, $mal con problemas"
[ "$fallo" = 0 ] && [ "$mal" = 0 ] || { echo "El respaldo NO coincide con el sistema" >&2; exit 1; }
REMOTO

echo "3/4 Copiando a tu Mac..."
"$RAIZ/deploy/scripts/traer-respaldos.sh" "$DESTINO" >/dev/null
carpeta="$DESTINO/completo-$(date +%Y%m%d-%H%M)"
mkdir -p "$carpeta"
cp "$DESTINO/$db" "$DESTINO/$pdfs" "$carpeta/"
scp -q -i "$LLAVE_SSH" -o IdentitiesOnly=yes "$VM_HOST:redcell-app/.env" "$carpeta/config-servidor.env"
git -C "$RAIZ" bundle create "$carpeta/codigo.bundle" --all >/dev/null 2>&1
cat > "$carpeta/LEEME.txt" <<EOF
Respaldo completo de RedCell SOAT - $(date '+%Y-%m-%d %H:%M')

CONTIENE DATOS PERSONALES DE CLIENTES Y CONTRASEÑAS DEL SISTEMA. No lo compartas ni lo subas a internet sin cifrar.

  $db
      Base de datos (usuarios, pólizas, notas, recordatorios, tarifas).
  $pdfs
      PDF originales de las pólizas.
  config-servidor.env
      Configuración y claves del servidor (el archivo ~/redcell-app/.env).
  codigo.bundle
      Todo el código con su historial. Para recuperarlo:  git clone codigo.bundle redcell

No incluye la sesión de WhatsApp: si se reconstruye el servidor, se vuelve a escanear el código QR.

Restaurar: sigue deploy/README.md (preparar la VM, copiar config-servidor.env como ~/redcell-app/.env,
subir el código y restaurar la base y los PDF).
EOF
chmod -R go-rwx "$carpeta"

echo "4/4 Comprobando las copias de tu Mac..."
for f in "$db" "$pdfs"; do
  alla="$("${SSH[@]}" "sha256sum ~/redcell-app/respaldos/$f" | cut -d' ' -f1)"
  aqui="$(shasum -a 256 "$carpeta/$f" | cut -d' ' -f1)"
  [ "$alla" = "$aqui" ] || { echo "La copia de $f no coincide con la del servidor" >&2; exit 1; }
done
git -C "$RAIZ" bundle verify "$carpeta/codigo.bundle" >/dev/null 2>&1 || { echo "El paquete de código está dañado" >&2; exit 1; }
[ -s "$carpeta/config-servidor.env" ] || { echo "No se copió la configuración" >&2; exit 1; }
echo
echo "Respaldo completo y verificado en: $carpeta"
ls -lh "$carpeta" | tail -n +2

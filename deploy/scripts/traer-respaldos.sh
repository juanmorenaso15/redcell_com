#!/usr/bin/env bash
# Desde tu Mac: copia los respaldos de la VM a una carpeta local (una copia fuera de Oracle).
# Uso:  deploy/scripts/traer-respaldos.sh [carpeta-destino]
set -euo pipefail
RAIZ="$(cd "$(dirname "$0")/../.." && pwd)"
LLAVE="${LLAVE_SSH:-$RAIZ/ssh-key-2026-12-01.key}"
HOST="${VM_HOST:-ubuntu@157.137.229.21}"
DESTINO="${1:-$HOME/respaldos-redcell}"
umask 077
mkdir -p "$DESTINO"
rsync -az -e "ssh -i $LLAVE -o IdentitiesOnly=yes" "$HOST:redcell-app/respaldos/" "$DESTINO/"
echo "Respaldos en $DESTINO"

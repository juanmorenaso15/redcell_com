#!/usr/bin/env bash
# Desde tu Mac: sube el código a la VM y reconstruye los contenedores. Nunca sube .env, llaves ni el token del túnel.
# Uso:  deploy/scripts/subir.sh        (variables opcionales: LLAVE_SSH, VM_HOST)
set -euo pipefail
RAIZ="$(cd "$(dirname "$0")/../.." && pwd)"
LLAVE="${LLAVE_SSH:-$HOME/.ssh/ssh-key-2026-12-01.key}"
HOST="${VM_HOST:-ubuntu@157.137.229.21}"
SSH="ssh -i $LLAVE -o IdentitiesOnly=yes"

rsync -az --delete -e "$SSH" \
  --exclude '.git' --exclude 'node_modules' --exclude 'target' --exclude '.venv' --exclude 'dist' \
  --exclude '__pycache__' --exclude '.DS_Store' --exclude 'chrome-profile' \
  --exclude '/soat/data' --exclude '/pg-ms-whastapp-config/data' \
  --exclude '.env' --exclude '*.key' --exclude '*.key.pub' --exclude 'ssh-key-*' --exclude '*.pem' \
  --exclude 'cloudflared-token*' --exclude '*token*.txt' --exclude 'tunnel-token*' \
  "$RAIZ/" "$HOST:redcell-app/src/"

# Si el .env tiene CLOUDFLARE_TUNNEL_TOKEN se usa también docker-compose.tunel.yml (modo túnel de Cloudflare)
$SSH "$HOST" 'cd ~/redcell-app/src/deploy && F="-f docker-compose.yml"; grep -q "^CLOUDFLARE_TUNNEL_TOKEN=." ~/redcell-app/.env && F="$F -f docker-compose.tunel.yml"; docker compose --env-file ~/redcell-app/.env $F up -d --build --remove-orphans && docker compose --env-file ~/redcell-app/.env $F ps'

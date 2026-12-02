#!/usr/bin/env bash
# Crea ~/redcell-app/.env con claves aleatorias (no sobrescribe uno existente).
# Uso (en la VM):  bash generar-env.sh <dominio>
set -euo pipefail
ENV_FILE="$HOME/redcell-app/.env"
if [ -e "$ENV_FILE" ]; then echo "$ENV_FILE ya existe: no se toca"; exit 0; fi
DOMINIO="${1:?uso: generar-env.sh <dominio>}"
gen() { openssl rand -base64 "$1" | tr -d '\n=+/' | cut -c1-"$2"; }
umask 077
cat > "$ENV_FILE" <<ENV
DOMINIO=$DOMINIO
POSTGRES_DB=redcell
POSTGRES_USER=redcell
POSTGRES_PASSWORD=$(gen 36 32)
JWT_SECRET=$(gen 96 80)
RESEND_API_KEY=
RESEND_FROM=RedCell SOAT <onboarding@resend.dev>
WHATSAPP_API_KEY=$(gen 48 40)
ENV
chmod 600 "$ENV_FILE"
echo "Creado $ENV_FILE (solo falta RESEND_API_KEY y RESEND_FROM)"

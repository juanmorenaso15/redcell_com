#!/usr/bin/env bash
# Desde tu Mac: abre un túnel cifrado (SSH) a la base de datos para verla con TablePlus o DBeaver.
# La base NO está publicada en internet; solo se puede ver mientras esta ventana siga abierta.
# Uso:  deploy/scripts/ver-bd.sh            abre el túnel y copia la contraseña para pegarla
#       deploy/scripts/ver-bd.sh consola    consola SQL directa, sin instalar nada (\q para salir)
set -euo pipefail
LLAVE="${LLAVE_SSH:-$HOME/.ssh/ssh-key-2026-12-01.key}"
HOST="${VM_HOST:-ubuntu@157.137.229.21}"
PUERTO="${PUERTO:-15432}"
SSH=(ssh -i "$LLAVE" -o IdentitiesOnly=yes)

if [ "${1:-}" = "consola" ]; then
  echo "Consola de la base REAL, en modo de solo lectura. Ejemplos:  \\dt   |   select placa, hasta from polizas order by hasta;   |   \\q"
  exec "${SSH[@]}" -t "$HOST" 'docker exec -it -e PGOPTIONS="-c default_transaction_read_only=on" redcell-db-1 sh -c '\''psql -U "$POSTGRES_USER" -d "$POSTGRES_DB"'\'''
fi

read -r ip usuario base < <("${SSH[@]}" "$HOST" 'echo "$(docker inspect -f "{{range .NetworkSettings.Networks}}{{.IPAddress}}{{end}}" redcell-db-1) $(docker exec redcell-db-1 printenv POSTGRES_USER) $(docker exec redcell-db-1 printenv POSTGRES_DB)"')

clave="(en el servidor, variable POSTGRES_PASSWORD de ~/redcell-app/.env)"
if [ "${COPIAR:-si}" = "si" ] && command -v pbcopy >/dev/null; then
  "${SSH[@]}" "$HOST" 'docker exec redcell-db-1 printenv POSTGRES_PASSWORD' | tr -d '\n' | pbcopy
  clave="ya está copiada: pégala con Cmd+V"
fi

cat <<EOF

Abre TablePlus o DBeaver y crea una conexión con estos datos:
  Tipo:        PostgreSQL
  Host:        127.0.0.1
  Puerto:      $PUERTO
  Base:        $base
  Usuario:     $usuario
  Contraseña:  $clave
  SSL:         desactivado (el túnel ya va cifrado)

Es la base REAL: activa el modo de solo lectura del programa para no cambiar nada sin querer.
Deja esta ventana abierta mientras la miras. Para cerrar: Ctrl+C.
EOF
exec "${SSH[@]}" -o ExitOnForwardFailure=yes -N -L "127.0.0.1:$PUERTO:$ip:5432" "$HOST"

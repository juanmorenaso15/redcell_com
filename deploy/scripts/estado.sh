#!/usr/bin/env bash
# Desde tu Mac: foto del estado del sistema. Solo lee, no cambia nada.
# Uso:  deploy/scripts/estado.sh              resumen
#       deploy/scripts/estado.sh registros    lo que va haciendo el sistema, en vivo (Ctrl+C para salir)
set -euo pipefail
LLAVE="${LLAVE_SSH:-$HOME/.ssh/ssh-key-2026-12-01.key}"
HOST="${VM_HOST:-ubuntu@157.137.229.21}"
SITIO="${SITIO:-https://redcell.pulsegym.uk}"
SSH=(ssh -i "$LLAVE" -o IdentitiesOnly=yes)

if [ "${1:-}" = "registros" ]; then
  exec "${SSH[@]}" -t "$HOST" 'docker logs -f --tail 100 redcell-backend-1'
fi

echo "== Sitio web"
codigo="$(curl -s -o /dev/null -w '%{http_code}' --max-time 20 "$SITIO/api/health" || true)"
if [ "$codigo" = 200 ]; then echo "   En línea: $SITIO"; else echo "   NO responde (código $codigo): $SITIO"; fi

"${SSH[@]}" "$HOST" bash -s <<'REMOTO'
set -uo pipefail
q() { docker exec redcell-db-1 sh -c "psql -U \"\$POSTGRES_USER\" -d \"\$POSTGRES_DB\" -tAc \"$1\""; }
echo "== Programas del servidor"
docker ps -a --filter name=redcell- --format '{{.Names}}|{{.Status}}' | while IFS='|' read -r n s; do
  printf '   %-24s %s\n' "$n" "$s"
done
echo "== Máquina"
df -h / | awk 'NR==2{print "   Disco: "$3" usados de "$2" ("$5")"}'
free -h | awk 'NR==2{print "   Memoria: "$3" usada de "$2}'
echo "   Encendida: $(uptime -p)"
echo "== WhatsApp"
docker exec redcell-whatsapp-1 python -c "
import json, os, urllib.request as u
d = json.load(u.urlopen(u.Request('http://127.0.0.1:8095/status', headers={'X-API-Key': os.environ['WHATSAPP_API_KEY']}), timeout=40))
print('   ' + ', '.join(f'{k}: {v}' for k, v in d.items() if isinstance(v, (bool, str, int)) and len(str(v)) < 60))
" 2>/dev/null || echo "   no se pudo consultar"
echo "== Datos"
echo "   Pólizas activas: $(q 'select count(*) from polizas where activo')"
echo "   Vencen en los próximos 30 días: $(q 'select count(*) from polizas where activo and hasta between current_date and current_date + 30')"
echo "   Recordatorios marcados como enviados en 7 días (incluye los marcados a mano): $(q "select count(*) from historial_recordatorios_soat where enviado_whatsapp and enviado_en > now() - interval '7 days'") de WhatsApp"
echo "   Mensajes de WhatsApp que envió el sistema en las últimas 48 horas: $(docker logs --since 48h redcell-whatsapp-1 2>&1 | grep -c 'POST /enviar.* 200')"
echo "== Respaldos automáticos (cada día a las 3:00 a. m. de Colombia)"
echo "   Último: $(tail -1 ~/redcell-app/respaldos/respaldo.log 2>/dev/null || echo 'sin registro')"
echo "== Errores del sistema en las últimas 24 horas: $(docker logs --since 24h redcell-backend-1 2>&1 | grep -c ' ERROR ')"
docker logs --since 24h redcell-backend-1 2>&1 | grep ' ERROR ' | tail -5 | cut -c1-220 | sed 's/^/   /'
true
REMOTO

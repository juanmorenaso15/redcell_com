# Despliegue en Oracle Cloud (Always Free)

Todo corre en una VM (Ubuntu 24.04 ARM) con Docker Compose:

```
Internet ──443──▶ Caddy ──┬─ /            frontend (archivos estáticos)
                          └─ /api/*  ──▶  backend (Spring Boot) ──▶ db (PostgreSQL 17)
                                                  │             └─▶ volumen de PDF
                                                  └──────────────▶ whatsapp (Chromium + Selenium)
```

Solo Caddy publica puertos (80 y 443). La base de datos y el servicio de WhatsApp están en la red interna de Docker.
El certificado HTTPS lo obtiene y renueva Caddy solo.

## Archivos

| Archivo | Para qué |
|---|---|
| `docker-compose.yml` | Los cuatro servicios y sus volúmenes (`pgdata`, `pdfs`, `whatsapp_data`, `caddy_*`). |
| `Caddyfile` | HTTPS, cabeceras de seguridad, `/api` hacia el backend y el frontend. |
| `web.Dockerfile` | Compila el frontend y lo sirve con Caddy. |
| `.env.example` | Variables del servidor (el `.env` real vive solo en la VM: `~/redcell-app/.env`, permisos 600). |
| `scripts/preparar-vm.sh` | Una vez: memoria de intercambio, firewall, rotación de logs, fail2ban, respaldo diario. |
| `scripts/generar-env.sh` | Una vez: crea el `.env` con claves aleatorias. |
| `scripts/subir.sh` | Desde tu Mac: sube el código y reconstruye (nunca sube `.env` ni llaves). |
| `scripts/respaldo.sh` | En la VM (cron a las 03:00 hora de Bogotá): base de datos y PDF, 14 días. |
| `scripts/traer-respaldos.sh` | Desde tu Mac: copia los respaldos fuera de Oracle. |

## Tareas habituales

Todas desde tu Mac, en la raíz del repositorio. La llave SSH no se guarda en el repositorio: pásala por `LLAVE_SSH`.

```bash
# Publicar cambios
LLAVE_SSH=~/.ssh/ssh-key-2026-12-01.key deploy/scripts/subir.sh

# Ver registros / estado
ssh -i $LLAVE_SSH ubuntu@157.137.229.21 'cd ~/redcell-app/src/deploy && docker compose --env-file ~/redcell-app/.env -f docker-compose.yml logs -f --tail 100 backend'
ssh -i $LLAVE_SSH ubuntu@157.137.229.21 'cd ~/redcell-app/src/deploy && docker compose --env-file ~/redcell-app/.env -f docker-compose.yml ps'

# Copia de los respaldos a tu Mac (hazlo con frecuencia: Oracle puede suspender una cuenta gratuita)
LLAVE_SSH=~/.ssh/ssh-key-2026-12-01.key deploy/scripts/traer-respaldos.sh
```

### Restaurar la base de datos desde un respaldo
```bash
# en la VM, con el backend detenido
docker compose --env-file ~/redcell-app/.env -f docker-compose.yml stop backend
docker compose --env-file ~/redcell-app/.env -f docker-compose.yml exec -T db sh -c \
  'pg_restore --clean --if-exists --no-owner -U "$POSTGRES_USER" -d "$POSTGRES_DB"' < ~/redcell-app/respaldos/db-AAAAMMDD-HHMMSS.dump
docker compose --env-file ~/redcell-app/.env -f docker-compose.yml start backend
```
Los PDF se restauran con `tar xzf pdfs-….tar.gz` dentro del volumen `redcell_pdfs`.

### Cambiar de dominio
Cambia `DOMINIO` en `~/redcell-app/.env` (y el registro DNS A hacia la IP de la VM) y ejecuta `docker compose … up -d`. Caddy pide el certificado nuevo. El backend permite como origen solo `https://<DOMINIO>`.

### Correo (Resend)
Pon `RESEND_API_KEY` y `RESEND_FROM` en `~/redcell-app/.env` y `docker compose … up -d backend`. Sin la clave, los correos de recuperación y de recordatorio no salen (queda un error en el log). Para escribir a cualquier destinatario, el remitente debe ser de un dominio verificado en Resend.

### WhatsApp
1. Entra como ADMIN → **WhatsApp** en el menú → escanea el QR (WhatsApp → Dispositivos vinculados) o pide el código de 8 caracteres.
2. Con el número vinculado, los recordatorios programados salen también por WhatsApp (de 8:00 a 17:00, con 25–60 s entre mensajes). `WHATSAPP_AUTOMATICO=false` en el `.env` lo apaga.
3. La sesión vive en el volumen `whatsapp_data`: sobrevive a reinicios y a `subir.sh`. Si WhatsApp la cierra, la sección vuelve a pedir el QR.
4. Si WhatsApp cambia su página web, el servicio puede dejar de encontrar el QR o el botón de enviar: con `ENABLE_DEBUG_ENDPOINTS=true` en el `.env` se habilitan `/debug/screenshot` y `/debug/html` (solo dentro de la red interna y con la clave) para ajustar los selectores de `pg-ms-whastapp-config/src/whatsapp_client.py`. Apágalo al terminar.

## Seguridad

- Firewall de la VM: solo 22, 80 y 443 (`preparar-vm.sh`). Además debe permitirlos la lista de seguridad de la VCN en Oracle; restringe el 22 a tu IP.
- SSH solo con llave y `fail2ban` activo; actualizaciones de seguridad automáticas.
- Los secretos solo están en `~/redcell-app/.env`. Para rotar `JWT_SECRET`: edítalo y `up -d backend` (cierra todas las sesiones).
- Los respaldos contienen datos personales de clientes: permisos 600, y la carpeta es solo tuya.

#!/usr/bin/env bash
# Prepara la VM de Oracle (Ubuntu 24.04 ARM). Se puede ejecutar varias veces sin problema.
# Uso:  sudo bash preparar-vm.sh
set -euo pipefail
[ "$(id -u)" -eq 0 ] || { echo "Ejecútalo con sudo"; exit 1; }
USUARIO="${SUDO_USER:-ubuntu}"
HOME_APP="/home/$USUARIO/redcell-app"

echo "== 1. Memoria de intercambio (4 GB) =="
if ! swapon --show | grep -q /swapfile; then
  fallocate -l 4G /swapfile
  chmod 600 /swapfile
  mkswap /swapfile >/dev/null
  swapon /swapfile
  grep -q '^/swapfile' /etc/fstab || echo '/swapfile none swap sw 0 0' >> /etc/fstab
fi
echo 'vm.swappiness=10' > /etc/sysctl.d/99-redcell.conf
sysctl -q -p /etc/sysctl.d/99-redcell.conf

echo "== 2. Firewall de la VM: solo 22, 80 y 443 =="
# La regla que se había agregado antes quedó después del REJECT (no servía) y abría puertos de más.
VIEJA="-p tcp -m state --state NEW -m multiport --dports 80,443,8080,9000,9001 -j ACCEPT"
while iptables -C INPUT $VIEJA 2>/dev/null; do iptables -D INPUT $VIEJA; done
NUEVA="-p tcp -m state --state NEW -m multiport --dports 80,443 -j ACCEPT"
if ! iptables -C INPUT $NUEVA 2>/dev/null; then
  pos="$(iptables -L INPUT --line-numbers -n | awk '$2=="REJECT"{print $1; exit}')"
  if [ -n "$pos" ]; then iptables -I INPUT "$pos" $NUEVA; else iptables -A INPUT $NUEVA; fi
fi
netfilter-persistent save >/dev/null

echo "== 3. Docker: rotación de logs =="
if [ ! -f /etc/docker/daemon.json ]; then
  cat > /etc/docker/daemon.json <<'JSON'
{ "log-driver": "json-file", "log-opts": { "max-size": "10m", "max-file": "3" } }
JSON
  systemctl restart docker
fi

echo "== 4. Actualizaciones automáticas y fail2ban =="
export DEBIAN_FRONTEND=noninteractive
apt-get install -y -qq fail2ban unattended-upgrades >/dev/null
cat > /etc/apt/apt.conf.d/20auto-upgrades <<'APT'
APT::Periodic::Update-Package-Lists "1";
APT::Periodic::Unattended-Upgrade "1";
APT
systemctl enable --now fail2ban >/dev/null 2>&1

echo "== 5. Carpetas y respaldo diario =="
install -d -o "$USUARIO" -g "$USUARIO" -m 755 "$HOME_APP" "$HOME_APP/src"
install -d -o "$USUARIO" -g "$USUARIO" -m 700 "$HOME_APP/respaldos"
LINEA="0 8 * * * $HOME_APP/src/deploy/scripts/respaldo.sh >> $HOME_APP/respaldos/respaldo.log 2>&1"  # 08:00 UTC = 03:00 Bogotá
( sudo -u "$USUARIO" crontab -l 2>/dev/null | grep -v 'respaldo.sh' || true; echo "$LINEA" ) | sudo -u "$USUARIO" crontab -

echo "== Listo =="
swapon --show
iptables -S INPUT

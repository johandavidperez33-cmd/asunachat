#!/usr/bin/env bash
# 💬 Instala o actualiza el servidor de AsunaChat en Ubuntu/Debian (correr como root).
#   curl -fsSL https://raw.githubusercontent.com/johandavidperez33-cmd/asunachat/claude/gallant-cray-x6jfz4/servidor/instalar.sh | bash
# Deja: el código en /opt/asunachat, los datos en /var/lib/asunachat, el servicio "asunachat" (puerto 8200)
# y, si los puertos 80/443 están libres, HTTPS automático con Caddy en <ip>.sslip.io.
set -euo pipefail
RAMA="claude/gallant-cray-x6jfz4"
REPO="https://github.com/johandavidperez33-cmd/asunachat.git"
[ "$(id -u)" = 0 ] || { echo "❌ Corre esto como root"; exit 1; }

echo "📦 Paquetes básicos…"
apt-get update -qq && apt-get install -y -qq curl git ca-certificates ffmpeg >/dev/null

# Node 22 o más nuevo (trae SQLite incluido)
if ! command -v node >/dev/null || [ "$(node -p 'process.versions.node.split(".")[0]')" -lt 22 ]; then
  echo "🟢 Instalando Node 22…"
  curl -fsSL https://deb.nodesource.com/setup_22.x | bash - >/dev/null
  apt-get install -y -qq nodejs >/dev/null
fi

echo "⬇️  Código…"
if [ -d /opt/asunachat/.git ]; then git -C /opt/asunachat fetch -q origin "$RAMA" && git -C /opt/asunachat reset -q --hard FETCH_HEAD
else git clone -q --depth 1 -b "$RAMA" "$REPO" /opt/asunachat; fi
mkdir -p /var/lib/asunachat
# 📱 WhatsApp vinculado (panel 👑 › Mi WhatsApp): único paquete extra del servidor (baileys)
echo "📱 Paquete de WhatsApp…"
command -v npm >/dev/null || apt-get install -y -qq npm >/dev/null
(cd /opt/asunachat/servidor && npm install --omit=dev --no-audit --no-fund --loglevel=error) || echo "⚠️  No se pudo instalar WhatsApp vinculado (lo demás funciona igual)"

# 💾 Memoria de reserva (swap de 1 GB) si el VPS no tiene: evita que un pico de RAM tumbe el servidor
if ! swapon --show 2>/dev/null | grep -q . && [ ! -f /swapfile ]; then
  echo "💾 Creando swap de 1 GB…"
  { fallocate -l 1G /swapfile && chmod 600 /swapfile && mkswap /swapfile >/dev/null && swapon /swapfile \
    && echo '/swapfile none swap sw 0 0' >> /etc/fstab && sysctl -q vm.swappiness=10 \
    && echo 'vm.swappiness=10' > /etc/sysctl.d/99-asunachat.conf; } || { echo "⚠️  No se pudo crear la swap (sigue sin ella)"; swapoff /swapfile 2>/dev/null; rm -f /swapfile; }
fi

cat > /etc/systemd/system/asunachat.service <<UNIDAD
[Unit]
Description=AsunaChat
After=network.target
# 🔁 Que systemd nunca deje de reiniciarlo, aunque se caiga varias veces seguidas
StartLimitIntervalSec=0
[Service]
WorkingDirectory=/opt/asunachat/servidor
# 🧠 Memoria de JavaScript con tope (800 MB, por debajo de MemoryMax): limpia antes y no llega a que lo maten de golpe
ExecStart=$(command -v node) --no-warnings --max-old-space-size=800 servidor.js
Environment=PUERTO=8200
Environment=DATOS=/var/lib/asunachat
Environment=MALLOC_ARENA_MAX=2
# Claves de IA opcionales (GROQ_API_KEY=…, GEMINI_API_KEY=…, OPENROUTER_API_KEY=…)
EnvironmentFile=-/etc/asunachat.env
Restart=always
RestartSec=3
# 🧠 Hasta 1,2 GB de los 2 GB del VPS (con 400 MB se reiniciaba con varias subidas a la vez y todos se desconectaban)
MemoryMax=1200M
# 📡 Cada celular conectado usa un "archivo abierto": el tope normal (1.024) cortaba a la gente pasando de ~1.000 conectados
LimitNOFILE=65535
# ⏱️ Al reiniciar, si no se apaga en 15 s se fuerza (así vuelve rápido)
TimeoutStopSec=15
[Install]
WantedBy=multi-user.target
UNIDAD
systemctl daemon-reload
systemctl enable -q asunachat
systemctl restart asunachat
sleep 2
systemctl is-active -q asunachat && echo "✅ Servicio asunachat corriendo" || { echo "❌ No arrancó:"; journalctl -u asunachat -n 20 --no-pager; exit 1; }

IP=$(curl -fsS4 https://api.ipify.org 2>/dev/null || hostname -I | awk '{print $1}')
# Subdominio propio: no choca con otras páginas que ya use el servidor (ej. la terminal web)
DOMINIO="chat.${IP//./-}.sslip.io"
DIRECCION="http://$IP:8200"
# 🔒 HTTPS con Caddy si nadie más usa los puertos 80/443
if command -v caddy >/dev/null || ! ss -ltn | grep -qE ':(80|443) '; then
  NUEVO=0
  if ! command -v caddy >/dev/null; then
    NUEVO=1
    echo "🔒 Instalando Caddy (HTTPS automático)…"
    apt-get install -y -qq debian-keyring debian-archive-keyring apt-transport-https gnupg >/dev/null
    curl -fsSL https://dl.cloudsmith.io/public/caddy/stable/gpg.key | gpg --dearmor --yes -o /usr/share/keyrings/caddy-stable-archive-keyring.gpg
    curl -fsSL https://dl.cloudsmith.io/public/caddy/stable/debian.deb.txt > /etc/apt/sources.list.d/caddy-stable.list
    apt-get update -qq && apt-get install -y -qq caddy >/dev/null
  fi
  cp /etc/caddy/Caddyfile /etc/caddy/Caddyfile.antes-asunachat 2>/dev/null || true
  grep -q "$DOMINIO" /etc/caddy/Caddyfile 2>/dev/null || {
    # Solo se limpia el ejemplo que trae Caddy recién instalado; una configuración que ya existía no se toca
    [ "$NUEVO" = 1 ] && : > /etc/caddy/Caddyfile
    printf '\n%s {\n    reverse_proxy 127.0.0.1:8200\n}\n' "$DOMINIO" >> /etc/caddy/Caddyfile; }
  # ⚡ Que Caddy entregue los mensajes al instante (sin guardarlos en búfer)
  grep -q "flush_interval" /etc/caddy/Caddyfile || sed -i 's|^\(\s*\)reverse_proxy 127.0.0.1:8200$|\1reverse_proxy 127.0.0.1:8200 {\n\1    flush_interval -1\n\1}|' /etc/caddy/Caddyfile
  caddy validate --config /etc/caddy/Caddyfile >/dev/null 2>&1 || { echo "❌ El Caddyfile quedó mal; vuelvo al de antes"; cp /etc/caddy/Caddyfile.antes-asunachat /etc/caddy/Caddyfile; exit 1; }
  systemctl restart caddy; sleep 2; systemctl is-active --quiet caddy || systemctl restart caddy   # reload a veces tumba a Caddy (panic)
  DIRECCION="https://$DOMINIO"
else
  echo "ℹ️  Los puertos 80/443 están ocupados: queda sin HTTPS, en el puerto 8200."
fi
# 📞 TURN (coturn): hace que las llamadas conecten aunque los celulares estén con datos móviles
echo "📞 Servidor de llamadas (TURN)…"
command -v turnserver >/dev/null || apt-get install -y -qq coturn >/dev/null
touch /etc/asunachat.env; chmod 600 /etc/asunachat.env
grep -q '^TURN_SECRETO=' /etc/asunachat.env || echo "TURN_SECRETO=$(head -c 24 /dev/urandom | base64 | tr -d '/+=')" >> /etc/asunachat.env
sed -i '/^TURN_HOST=/d' /etc/asunachat.env; echo "TURN_HOST=$IP" >> /etc/asunachat.env
SECRETO=$(grep '^TURN_SECRETO=' /etc/asunachat.env | cut -d= -f2-)
cat > /etc/turnserver.conf <<TURN
listening-port=3478
external-ip=$IP
realm=asunachat
use-auth-secret
static-auth-secret=$SECRETO
min-port=49160
max-port=49260
fingerprint
no-cli
no-tlsv1
no-tlsv1_1
no-multicast-peers
denied-peer-ip=10.0.0.0-10.255.255.255
denied-peer-ip=172.16.0.0-172.31.255.255
denied-peer-ip=192.168.0.0-192.168.255.255
total-quota=40
TURN
sed -i 's/^#*TURNSERVER_ENABLED=.*/TURNSERVER_ENABLED=1/' /etc/default/coturn 2>/dev/null || true
systemctl enable -q coturn && systemctl restart coturn && echo "✅ TURN listo" || echo "⚠️  No arrancó coturn (las llamadas funcionarán solo en algunas redes)"
systemctl restart asunachat
command -v ufw >/dev/null && ufw status | grep -q active && { ufw allow 3478 >/dev/null; ufw allow 49160:49260/udp >/dev/null; } || true

command -v ufw >/dev/null && ufw status | grep -q active && ufw allow 80,443,8200/tcp >/dev/null || true

echo ""
echo "════════════════════════════════════════"
echo " 💬 AsunaChat listo"
echo " Dirección para la app:  $DIRECCION"
echo "════════════════════════════════════════"

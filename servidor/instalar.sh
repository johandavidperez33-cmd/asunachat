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
apt-get update -qq && apt-get install -y -qq curl git ca-certificates >/dev/null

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

cat > /etc/systemd/system/asunachat.service <<UNIDAD
[Unit]
Description=AsunaChat
After=network.target
[Service]
WorkingDirectory=/opt/asunachat/servidor
ExecStart=$(command -v node) --no-warnings servidor.js
Environment=PUERTO=8200
Environment=DATOS=/var/lib/asunachat
Environment=MALLOC_ARENA_MAX=2
# Claves de IA opcionales (GROQ_API_KEY=…, GEMINI_API_KEY=…, OPENROUTER_API_KEY=…)
EnvironmentFile=-/etc/asunachat.env
Restart=always
RestartSec=3
MemoryMax=400M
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
  caddy validate --config /etc/caddy/Caddyfile >/dev/null 2>&1 || { echo "❌ El Caddyfile quedó mal; vuelvo al de antes"; cp /etc/caddy/Caddyfile.antes-asunachat /etc/caddy/Caddyfile; exit 1; }
  systemctl reload caddy 2>/dev/null || systemctl restart caddy
  DIRECCION="https://$DOMINIO"
else
  echo "ℹ️  Los puertos 80/443 están ocupados: queda sin HTTPS, en el puerto 8200."
fi
command -v ufw >/dev/null && ufw status | grep -q active && ufw allow 80,443,8200/tcp >/dev/null || true

echo ""
echo "════════════════════════════════════════"
echo " 💬 AsunaChat listo"
echo " Dirección para la app:  $DIRECCION"
echo "════════════════════════════════════════"

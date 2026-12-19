#!/usr/bin/env bash
# 🔑 Conecta GitHub con este servidor (se corre UNA sola vez, como root):
#   curl -fsSL https://raw.githubusercontent.com/johandavidperez33-cmd/asunachat/claude/gallant-cray-x6jfz4/servidor/conectar-github.sh | bash
# Desde ahí, cada vez que se une un cambio en GitHub, GitHub actualiza AsunaChat aquí solo
# (.github/workflows/subir-al-servidor.yml). La llave de GitHub queda ENCERRADA: solo puede
# actualizar AsunaChat y ver qué versión tiene. No puede abrir una terminal ni hacer nada más.
set -euo pipefail
[ "$(id -u)" = 0 ] || { echo "❌ Corre esto como root"; exit 1; }
ENTRADA=/root/entrada-asunachat.sh
RAMA="claude/gallant-cray-x6jfz4"

# 1) La "puerta" de GitHub: solo estas dos órdenes
cat > "$ENTRADA" <<PUERTA
#!/bin/bash
# Puerta de GitHub para AsunaChat (ver servidor/conectar-github.sh). NO permite nada más.
case "\$SSH_ORIGINAL_COMMAND" in
  version) git -C /opt/asunachat rev-parse HEAD 2>/dev/null || echo ninguna ;;
  actualizar)
    curl -fsSL "https://raw.githubusercontent.com/johandavidperez33-cmd/asunachat/$RAMA/servidor/instalar.sh?\$(date +%s)" -o /tmp/asunachat-instalar.sh
    bash /tmp/asunachat-instalar.sh
    sleep 3
    systemctl is-active --quiet asunachat && echo "✅ AsunaChat corriendo en la versión \$(git -C /opt/asunachat log -1 --format=%h)" || { echo "❌ AsunaChat no arrancó:"; journalctl -u asunachat -n 30 --no-pager; exit 1; } ;;
  *) echo "❌ GitHub solo puede actualizar AsunaChat."; exit 1 ;;
esac
PUERTA
chmod 700 "$ENTRADA"

# 2) Llave nueva solo para GitHub (la privada se muestra una vez y se borra de aquí)
TMP=$(mktemp -d)
ssh-keygen -q -t ed25519 -N "" -C "github-asunachat" -f "$TMP/llave"
mkdir -p /root/.ssh && chmod 700 /root/.ssh
touch /root/.ssh/authorized_keys && chmod 600 /root/.ssh/authorized_keys
sed -i '/github-asunachat$/d' /root/.ssh/authorized_keys   # quita una llave vieja de GitHub, si había
echo "command=\"$ENTRADA\",no-pty,no-port-forwarding,no-agent-forwarding,no-X11-forwarding $(cat "$TMP/llave.pub")" >> /root/.ssh/authorized_keys

IP=$(curl -fsS4 --max-time 10 https://api.ipify.org 2>/dev/null || hostname -I | awk '{print $1}')
echo
echo "================= COPIA DESDE AQUÍ (SERVIDOR_LLAVE) ================="
cat "$TMP/llave"
echo "================= HASTA AQUÍ ========================================"
echo
echo "SERVIDOR_IP = $IP"
echo
echo "Guarda las dos en GitHub: asunachat → Settings → Secrets and variables → Actions → New repository secret."
rm -rf "$TMP"

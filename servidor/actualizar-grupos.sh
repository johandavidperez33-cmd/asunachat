#!/usr/bin/env bash
# Actualiza solo el servidor de la instalación estándar. No cambia SSH, Caddy ni TURN.
set -euo pipefail
umask 077
trap 'echo "No se completó la actualización. Revisa la línea $LINENO del script." >&2' ERR
[[ $EUID == 0 ]] || { echo "Ejecuta desde la consola de administrador"; exit 1; }
cd /opt/asunachat/servidor
systemctl is-active --quiet asunachat
[[ $(systemctl show -p WorkingDirectory --value asunachat) == "$PWD" ]]
pid=$(systemctl show -p MainPID --value asunachat)
grep -zqx 'DATOS=/var/lib/asunachat' "/proc/$pid/environ"
grep -zqx 'PUERTO=8200' "/proc/$pid/environ"
db=/var/lib/asunachat/asunachat.db
[[ -s "$db" && -f servidor.js && ! -L servidor.js ]]
antiguo=de54d666ed7e17aa7f3c3742116ad4f735757b836768cdb0cac1bbe23ead22b7
anterior=6e77f1f5629bbdc7b3f59c91627d5361a2be41b374f0e7119b990b76c64c077f
nuevo=c6266226c8fd4e12cee2125638f621cfae9e963bf9d33872c7ef3c744d5c8b77
actual=$(sha256sum servidor.js | cut -d' ' -f1)
if [[ $actual == "$nuevo" ]]; then echo "Ya instalado"; exit 0; fi
[[ $actual == "$antiguo" || $actual == "$anterior" || $actual == "e9626a12bcf3d763f1a0a058b81b683d51b4d864a5d87996082b1b84936caf3d" ]] || { echo "Versión diferente o cambios locales. Sin modificaciones."; exit 1; }
respaldo=$(mktemp -d /var/backups/asunachat.XXXXXXXX)
echo "Respaldo en $respaldo"
cp -p servidor.js "$respaldo/servidor.js"
curl -fsSL --max-time 60 https://raw.githubusercontent.com/johandavidperez33-cmd/asunachat/2c3328d22c0be43ee998a0cc816ab097566b6183/servidor/servidor.js -o "$respaldo/nuevo.js"
echo "$nuevo  $respaldo/nuevo.js" | sha256sum -c -
node --check "$respaldo/nuevo.js"
python3 - "$db" "$respaldo/asunachat.db" <<'PY'
import sqlite3,sys
with sqlite3.connect('file:'+sys.argv[1]+'?mode=ro',uri=True) as origen, sqlite3.connect(sys.argv[2]) as copia:
    origen.backup(copia)
    if copia.execute("pragma quick_check").fetchone()!=("ok",): raise SystemExit("Respaldo no válido")
PY
instalar() {
    local tmp
    tmp=$(mktemp ./servidor.js.XXXXXXXX)
    cp "$1" "$tmp"
    chmod --reference=servidor.js "$tmp"
    chown --reference=servidor.js "$tmp"
    mv -f "$tmp" servidor.js
}
salud() {
    curl -fsS --max-time 3 http://127.0.0.1:8200/api/salud | python3 -c 'import json,sys; r=json.load(sys.stdin);sys.exit(0 if r.get("ok") and r.get("nombre")=="AsunaChat" else 1)'
}
salud
instalar "$respaldo/nuevo.js"
if systemctl restart asunachat; then
    for intento in {1..15}; do
        sleep 1
        if salud 2>/dev/null && systemctl is-active --quiet asunachat; then
            echo "AsunaChat actualizado y activo"
            exit 0
        fi
    done
fi
echo "El servicio no respondió. Restaurando el código anterior sin sobrescribir mensajes."
instalar "$respaldo/servidor.js"
systemctl restart asunachat
sleep 2
salud
exit 1

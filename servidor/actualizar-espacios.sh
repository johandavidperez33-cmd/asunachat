#!/usr/bin/env bash
# Ejecutar desde el paquete descomprimido, fuera de la instalación activa.
set -euo pipefail
umask 077
origen=$(cd "$(dirname "$0")" && pwd -P)
cd "$origen"
node --check servidor.js
node --check espacios.js
node -e "require('node:sqlite')"
if [[ ${1:-} == --probar ]]; then
    node --test prueba-grupo.js prueba-premium.js
    node prueba.js
    exit 0
fi
[[ ${1:-} == --instalar && $EUID == 0 ]] || {
    echo 'Usa --probar o ejecuta --instalar como administrador del servidor.'
    exit 1
}
cd /opt/asunachat/servidor
[[ "$origen" != "$PWD" && ! -L servidor.js && ! -L espacios.js ]]
systemctl is-active --quiet asunachat
[[ $(systemctl show -p WorkingDirectory --value asunachat) == "$PWD" ]]
pid=$(systemctl show -p MainPID --value asunachat)
grep -zqx 'DATOS=/var/lib/asunachat' "/proc/$pid/environ"
grep -zqx 'PUERTO=8200' "/proc/$pid/environ"
db=/var/lib/asunachat/asunachat.db
[[ -s "$db" ]]
if cmp -s servidor.js "$origen/servidor.js" && cmp -s espacios.js "$origen/espacios.js"; then
    echo "Ambos archivos ya están instalados."
    exit 0
fi
# No reemplazar cambios locales ni versiones desconocidas.
case $(sha256sum servidor.js | cut -d' ' -f1) in
    c6266226c8fd4e12cee2125638f621cfae9e963bf9d33872c7ef3c744d5c8b77|925aa5943b8511fde2476d6a90c3d79917a761ee7ea5f5bcbca8f94bc4cb8e5c|6e77f1f5629bbdc7b3f59c91627d5361a2be41b374f0e7119b990b76c64c077f) ;;
    *) echo 'El servidor tiene otra versión. Revisa las diferencias antes de instalar.'; exit 1 ;;
esac
if [[ -e espacios.js ]] && ! cmp -s espacios.js "$origen/espacios.js"; then
    echo 'Hay cambios en espacios.js. Revisa las diferencias antes de instalar.'
    exit 1
fi
respaldo=$(mktemp -d /var/backups/asunachat.XXXXXXXX)
echo "Respaldo en $respaldo"
cp -p servidor.js "$respaldo/"
if [[ -f espacios.js ]]; then cp -p espacios.js "$respaldo/"; fi
python3 - "$db" "$respaldo/asunachat.db" <<'PY'
import sqlite3,sys
with sqlite3.connect('file:'+sys.argv[1]+'?mode=ro',uri=True) as origen, sqlite3.connect(sys.argv[2]) as copia:
    origen.backup(copia)
    if copia.execute('pragma quick_check').fetchone()!=('ok',): raise SystemExit('Respaldo no válido')
PY
instalar_archivo() {
    local tmp
    tmp=$(mktemp ./actualizacion.XXXXXXXX)
    cp "$1" "$tmp"
    chmod --reference=servidor.js "$tmp"
    chown --reference=servidor.js "$tmp"
    mv -f "$tmp" "$2"
}
revertir() {
    trap - ERR
    echo "Restaurando el código anterior. Se conservan los mensajes."
    instalar_archivo "$respaldo/servidor.js" servidor.js
    if [[ -f "$respaldo/espacios.js" ]]; then instalar_archivo "$respaldo/espacios.js" espacios.js; fi
    systemctl restart asunachat
    exit 1
}
trap revertir ERR
instalar_archivo "$origen/espacios.js" espacios.js
instalar_archivo "$origen/servidor.js" servidor.js
systemctl restart asunachat
for intento in {1..15}; do
    sleep 1
    if systemctl is-active --quiet asunachat &&
        curl -fsS --max-time 3 http://127.0.0.1:8200/api/salud | python3 -c 'import json,sys; r=json.load(sys.stdin);sys.exit(0 if r.get("ok") and r.get("nombre")=="AsunaChat" else 1)' &&
        [[ $(curl -sS -o /dev/null -w '%{http_code}' --max-time 3 http://127.0.0.1:8200/api/espacios) == 401 ]]; then
        echo "AsunaChat activo con Red y Difusión. La ruta exige autenticación."
        exit 0
    fi
done
revertir

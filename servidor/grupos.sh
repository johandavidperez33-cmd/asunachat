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
exec 9>/run/asunachat-grupos.lock
flock -n 9
respaldo=$(mktemp -d /var/backups/asunachat.XXXXXXXX)
echo "Respaldo en $respaldo"
cp -p servidor.js "$respaldo/servidor.js"
python3 - "$respaldo/servidor.js" "$respaldo/nuevo.js" <<'PY'
from pathlib import Path
import sys
src=Path(sys.argv[1]).read_bytes()
old=b'const salasGrupo = new Map();\nfunction salaGrupo(chatId, uid) {\n    const chat = q("SELECT * FROM chats WHERE id=? AND tipo=\'grupo\'").get(chatId);\n    if (!chat || !miembro(chatId, uid)) falla(403, \'No perteneces al grupo\');\n    let sala = salasGrupo.get(chatId);\n    if (sala) {\n        for (const [id, t] of sala.gente) if (Date.now()-t > 60000 || !miembro(chatId,id)) sala.gente.delete(id);\n        if (!sala.gente.size) { salasGrupo.delete(chatId); sala = null; }\n    }\n    return sala;\n}\nruta(\'POST\', \'/api/grupollamada/unir\', ({yo,cuerpo}) => {\n    const chatId = Number(cuerpo.chat);\n    let sala = salaGrupo(chatId,yo.id);\n    if (!sala) { sala = {video: !!cuerpo.video, gente: new Map(), id: crypto.randomUUID()}; salasGrupo.set(chatId,sala); }\n    if (!sala.gente.has(yo.id) && sala.gente.size >= 8) falla(409,\'Llamada llena\');\n    sala.gente.set(yo.id,Date.now());\n    return {id:sala.id, video:sala.video, participantes:[...sala.gente.keys()], ice:servidoresICE(yo.id)};\n});\nruta(\'POST\', \'/api/grupollamada/estado\', ({yo,cuerpo}) => {\n    const sala = salaGrupo(Number(cuerpo.chat),yo.id);\n    if (!sala) return {activa:false};\n    if (sala.gente.has(yo.id) && cuerpo.id === sala.id) sala.gente.set(yo.id,Date.now());\n    return {activa:true,id:sala.id,video:sala.video,participantes:[...sala.gente.keys()]};\n});\nruta(\'POST\', \'/api/grupollamada/senal\', ({yo,cuerpo}) => {\n    const chat = Number(cuerpo.chat), para = Number(cuerpo.para), sala = salaGrupo(chat,yo.id);\n    if (!sala || sala.id !== cuerpo.id || !sala.gente.has(yo.id) || !sala.gente.has(para) || para === yo.id) falla(403,\'Participante no disponible\');\n    if (!cuerpo.datos || JSON.stringify(cuerpo.datos).length > 100000) falla(400,\'Se\xc3\xb1al inv\xc3\xa1lida\');\n    avisar(para,{tipo:\'senal_grupo\',chat,sala:sala.id,de:yo.id,datos:cuerpo.datos});\n    return {ok:true};\n});\nruta(\'POST\', \'/api/grupollamada/salir\', ({yo,cuerpo}) => {\n    const chat = Number(cuerpo.chat), sala = salaGrupo(chat,yo.id);\n    if (sala && sala.id === cuerpo.id) {\n        sala.gente.delete(yo.id);\n        if (!sala.gente.size) salasGrupo.delete(chat);\n    }\n    return {ok:true};\n});'
new=b'const salasGrupo = new Map();\nfunction quitarParticipante(sala, id) {\n    sala.gente.delete(id);\n    for (const participante of sala.gente.values()) {\n        participante.cola = participante.cola?.filter(s => s.de !== id);\n    }\n}\n// Libera tambi\xc3\xa9n las se\xc3\xb1ales de salas abandonadas sin una petici\xc3\xb3n de salida.\nsetInterval(() => {\n    const limite = Date.now() - 60000;\n    for (const [chat, sala] of salasGrupo) {\n        for (const [id, participante] of sala.gente) {\n            if (participante.ultimo < limite) quitarParticipante(sala, id);\n        }\n        if (!sala.gente.size) salasGrupo.delete(chat);\n    }\n}, 30000).unref();\n\nfunction salaGrupo(chatId, uid) {\n    const chat = q("SELECT * FROM chats WHERE id=? AND tipo=\'grupo\'").get(chatId);\n    if (!chat || !miembro(chatId, uid)) falla(403, \'No perteneces al grupo\');\n    let sala = salasGrupo.get(chatId);\n    if (sala) {\n        for (const [id, t] of sala.gente) if (Date.now()-t.ultimo > 60000 || !miembro(chatId,id)) quitarParticipante(sala,id);\n        if (!sala.gente.size) { salasGrupo.delete(chatId); sala = null; }\n    }\n    return sala;\n}\nruta(\'POST\', \'/api/grupollamada/unir\', ({yo,cuerpo}) => {\n    const chatId = Number(cuerpo.chat);\n    let sala = salaGrupo(chatId,yo.id);\n    if (!sala) { sala = {video: !!cuerpo.video, gente: new Map(), secuencia: 0, id: crypto.randomUUID()}; salasGrupo.set(chatId,sala); }\n    if (!sala.gente.has(yo.id) && sala.gente.size >= 8) falla(409,\'Llamada llena\');\n    if (sala.gente.has(yo.id)) quitarParticipante(sala, yo.id);\n    sala.gente.set(yo.id, {ultimo: Date.now(), cola: cuerpo.confirmar === true ? [] : null});\n    return {id:sala.id, video:sala.video, participantes:[...sala.gente.keys()], ice:servidoresICE(yo.id)};\n});\nruta(\'POST\', \'/api/grupollamada/estado\', ({yo,cuerpo}) => {\n    const sala = salaGrupo(Number(cuerpo.chat),yo.id);\n    if (!sala) return {activa:false};\n    const participante = sala.gente.get(yo.id);\n    if (cuerpo.id === sala.id && participante) {\n        participante.ultimo = Date.now();\n        if (participante.cola) {\n            const recibido = Number.isSafeInteger(cuerpo.recibido) ? cuerpo.recibido : 0;\n            participante.cola = participante.cola.filter(s => s.numero > recibido);\n            return {activa:true,id:sala.id,video:sala.video,participantes:[...sala.gente.keys()],senales:participante.cola};\n        }\n    }\n    return {activa:true,id:sala.id,video:sala.video,participantes:[...sala.gente.keys()]};\n});\nruta(\'POST\', \'/api/grupollamada/senal\', ({yo,cuerpo}) => {\n    const chat = Number(cuerpo.chat), para = Number(cuerpo.para), sala = salaGrupo(chat,yo.id);\n    if (!sala || sala.id !== cuerpo.id || !sala.gente.has(yo.id) || !sala.gente.has(para) || para === yo.id) falla(403,\'Participante no disponible\');\n    if (!cuerpo.datos || JSON.stringify(cuerpo.datos).length > 100000) falla(400,\'Se\xc3\xb1al inv\xc3\xa1lida\');\n    // Los clientes anteriores siguen recibiendo las se\xc3\xb1ales por SSE.\n    const cola = sala.gente.get(para).cola;\n    if (cola) {\n        if (cola.length >= 256 || JSON.stringify(cola).length > 512000) falla(429,\'Demasiadas se\xc3\xb1ales pendientes\');\n        cola.push({numero: ++sala.secuencia, de:yo.id, datos:cuerpo.datos});\n    } else avisar(para,{tipo:\'senal_grupo\',chat,sala:sala.id,de:yo.id,datos:cuerpo.datos});\n    return {ok:true};\n});\nruta(\'POST\', \'/api/grupollamada/salir\', ({yo,cuerpo}) => {\n    const chat = Number(cuerpo.chat), sala = salaGrupo(chat,yo.id);\n    if (sala && sala.id === cuerpo.id) {\n        quitarParticipante(sala, yo.id);\n        if (!sala.gente.size) salasGrupo.delete(chat);\n    }\n    return {ok:true};\n});'
if b'\r\n' in src:
    old=old.replace(b'\n',b'\r\n')
    new=new.replace(b'\n',b'\r\n')
if new in src:
    print('Ya instalado')
    sys.exit(0)
if src.count(old)!=1 or b'salasGrupo' in src.replace(old,b'') or b'quitarParticipante' in src:
    sys.exit('El bloque de llamadas tiene cambios propios. Sin modificaciones.')
Path(sys.argv[2]).write_bytes(src.replace(old,new))
PY
[[ -f "$respaldo/nuevo.js" ]] || exit 0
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
cmp -s servidor.js "$respaldo/servidor.js"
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

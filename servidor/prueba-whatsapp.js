// 🧪 Prueba de "WhatsApp vinculado" con un WhatsApp de mentira (no se conecta a WhatsApp de verdad).
//    node --test servidor/prueba-whatsapp.js
const fs = require('fs');
const os = require('os');
const path = require('path');
process.env.DATOS = fs.mkdtempSync(path.join(os.tmpdir(), 'asunachat-wa-'));
process.env.PUERTO = '0';
const { EventEmitter } = require('events');
const whatsapp = require('./whatsapp');

// 🎭 Baileys de mentira
let falso = null;
const enviados = [], leidos = [];
whatsapp._pruebas.cambiarCarga(async () => ({
    Browsers: { windows: (b) => ['Windows', b, '10'] },
    DisconnectReason: { loggedOut: 401, restartRequired: 515 },
    jidNormalizedUser: (j) => String(j).replace(/:\d+@/, '@'),
    useMultiFileAuthState: async () => ({ state: { creds: {} }, saveCreds() { } }),
    makeWASocket: (opciones) => {
        const ev = new EventEmitter();
        falso = {
            opciones, ev, user: { id: '573009998877:5@s.whatsapp.net' },
            requestPairingCode: async (n) => { falso.numero = n; return 'ABCD1234'; },
            sendPresenceUpdate: async () => { },
            sendMessage: async (jid, c) => { enviados.push([jid, c.text]); return { key: { remoteJid: jid, fromMe: true, id: 'YO' + enviados.length }, message: { conversation: c.text }, messageTimestamp: Math.floor(Date.now() / 1000) }; },
            readMessages: async (keys) => { leidos.push(...keys); },
            groupMetadata: async () => ({ subject: 'Familia' }),
            logout: async () => { }, end() { },
        };
        setTimeout(() => ev.emit('connection.update', { qr: 'qr-falso' }), 10);
        return falso;
    },
}));

const { servidor } = require('./servidor');
const assert = require('node:assert/strict');
const { test } = require('node:test');

test('vincular por código, recibir y responder mensajes de WhatsApp', async t => {
    await new Promise(r => servidor.listen(0, '127.0.0.1', r));
    t.after(() => { servidor.close(); fs.rmSync(process.env.DATOS, { recursive: true, force: true }); });
    const url = (r) => 'http://127.0.0.1:' + servidor.address().port + '/api/' + r;
    async function pedir(metodo, ruta, cuenta, cuerpo, codigo = 200) {
        const res = await fetch(url(ruta), { method: metodo, body: cuerpo ? JSON.stringify(cuerpo) : undefined,
            headers: { 'Content-Type': 'application/json', Authorization: 'Bearer ' + cuenta?.token } });
        const d = await res.json();
        assert.equal(res.status, codigo, d.error);
        return d;
    }
    const owner = await pedir('POST', 'registro', null, { usuario: 'dueno', nombre: 'Dueño', clave: 'secreta1', telefono: '573001112233', correo: 'dueno@gmail.com' });
    const otro = await pedir('POST', 'registro', null, { usuario: 'otro', nombre: 'Otro', clave: 'secreta1', telefono: '573001112244', correo: 'otro@gmail.com' });

    // 🔒 Solo el Owner
    await pedir('GET', 'owner/whatsapp', otro, null, 403);
    await pedir('POST', 'owner/whatsapp/vincular', otro, { numero: '573009998877' }, 403);

    let st = await pedir('GET', 'owner/whatsapp', owner);
    assert.equal(st.instalado, true);
    assert.equal(st.estado, 'sin_vincular');

    // 🔢 Número malo y número bueno
    await pedir('POST', 'owner/whatsapp/vincular', owner, { numero: '123' }, 400);
    const v = await pedir('POST', 'owner/whatsapp/vincular', owner, { numero: '+57 300 999 8877' });
    assert.equal(v.codigo, 'ABCD1234');
    assert.equal(falso.numero, '573009998877');
    assert.equal(falso.opciones.syncFullHistory, false, 'sin historial');
    assert.equal(falso.opciones.markOnlineOnConnect, false, 'no marca en línea');
    assert.deepEqual(falso.opciones.browser.slice(0, 2), ['Windows', 'Chrome'], 'se ve como WhatsApp Web');
    st = await pedir('GET', 'owner/whatsapp', owner);
    assert.equal(st.estado, 'esperando_codigo');
    assert.equal(st.codigo, 'ABCD1234');

    // ✅ La persona puso el código en su celular
    falso.ev.emit('connection.update', { connection: 'open' });
    st = await pedir('GET', 'owner/whatsapp', owner);
    assert.equal(st.estado, 'conectado');
    assert.equal(st.numero, '+573009998877');

    // 📥 Llegan mensajes: privado (con lid + número), grupo, foto, estado (se ignora) y uno repetido
    const ts = Math.floor(Date.now() / 1000);
    falso.ev.emit('messages.upsert', { type: 'notify', messages: [
        { key: { remoteJid: '111@lid', remoteJidAlt: '573004445566@s.whatsapp.net', id: 'A1', fromMe: false }, pushName: 'Laura', message: { conversation: 'Hola!' }, messageTimestamp: ts },
        { key: { remoteJid: '111@lid', remoteJidAlt: '573004445566@s.whatsapp.net', id: 'A1', fromMe: false }, pushName: 'Laura', message: { conversation: 'Hola!' }, messageTimestamp: ts },
        { key: { remoteJid: '573004445566@s.whatsapp.net', id: 'A2', fromMe: false }, pushName: 'Laura', message: { imageMessage: { caption: 'mira' } }, messageTimestamp: ts + 1 },
        { key: { remoteJid: '1203@g.us', participant: '573007778899@s.whatsapp.net', id: 'G1', fromMe: false }, pushName: 'Pedro', message: { extendedTextMessage: { text: 'buenas' } }, messageTimestamp: ts + 2 },
        { key: { remoteJid: 'status@broadcast', id: 'S1', fromMe: false }, message: { conversation: 'mi estado' }, messageTimestamp: ts },
    ] });
    await new Promise(r => setTimeout(r, 30));
    const { chats } = await pedir('GET', 'owner/whatsapp/chats', owner);
    assert.equal(chats.length, 2, 'la misma persona no sale dos veces y los estados no entran');
    const laura = chats.find(c => c.jid === '573004445566@s.whatsapp.net');
    assert.equal(laura.nombre, 'Laura');
    assert.equal(laura.noLeidos, 2);
    assert.equal(laura.ultimo, '📷 Foto mira');
    const grupo = chats.find(c => c.grupo);
    assert.equal(grupo.nombre, 'Familia');
    assert.match(grupo.ultimo, /^Pedro: buenas/);

    // 👀 Abrir = leído (también en WhatsApp)
    const jid = encodeURIComponent(laura.jid);
    const conv = await pedir('GET', `owner/whatsapp/chats/${jid}/mensajes`, owner);
    assert.deepEqual(conv.mensajes.map(m => m.texto), ['Hola!', '📷 Foto mira']);
    await pedir('POST', `owner/whatsapp/chats/${jid}/leido`, owner, {});
    assert.equal(leidos.length, 2);
    assert.equal((await pedir('GET', 'owner/whatsapp/chats', owner)).chats.find(c => c.jid === laura.jid).noLeidos, 0);

    // 📤 Responder
    await pedir('POST', `owner/whatsapp/chats/${jid}/mensajes`, owner, { texto: '   ' }, 400);
    const r = await pedir('POST', `owner/whatsapp/chats/${jid}/mensajes`, owner, { texto: 'Hola Laura' });
    assert.equal(r.mensaje.texto, 'Hola Laura');
    assert.equal(r.mensaje.yo, true);
    assert.deepEqual(enviados.at(-1), [laura.jid, 'Hola Laura']);
    // El mismo mensaje vuelve por el evento de WhatsApp: no se duplica
    falso.ev.emit('messages.upsert', { type: 'append', messages: [{ key: { remoteJid: laura.jid, fromMe: true, id: 'YO1' }, message: { conversation: 'Hola Laura' }, messageTimestamp: ts + 5 }] });
    assert.equal((await pedir('GET', `owner/whatsapp/chats/${jid}/mensajes`, owner)).mensajes.length, 3);
    await pedir('POST', 'owner/whatsapp/chats/basura/mensajes', owner, { texto: 'x' }, 400);

    // 🗑️ Eliminado para todos
    falso.ev.emit('messages.upsert', { type: 'notify', messages: [{ key: { remoteJid: laura.jid, id: 'A3', fromMe: false }, message: { protocolMessage: { type: 0, key: { id: 'A1' } } } }] });
    assert.equal((await pedir('GET', `owner/whatsapp/chats/${jid}/mensajes`, owner)).mensajes[0].texto, '🚫 Se eliminó este mensaje');

    // 🔌 Desvincular borra todo
    await pedir('POST', 'owner/whatsapp/desvincular', owner, {});
    st = await pedir('GET', 'owner/whatsapp', owner);
    assert.equal(st.estado, 'sin_vincular');
    assert.equal((await pedir('GET', 'owner/whatsapp/chats', owner)).chats.length, 0);
    await pedir('POST', `owner/whatsapp/chats/${jid}/mensajes`, owner, { texto: 'hola' }, 409);
});

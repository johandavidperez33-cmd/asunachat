// 🧪 Prueba de "WhatsApp en una cuenta de prueba": el Owner y otra cuenta, cada uno con SU WhatsApp (de mentira).
//    Revisa que estén aislados (chats, contactos, estados, carpetas, límites) y que la caída de uno no toque al otro.
//    node --test servidor/prueba-whatsapp-multi.js
const fs = require('fs');
const os = require('os');
const path = require('path');
process.env.DATOS = fs.mkdtempSync(path.join(os.tmpdir(), 'asunachat-wa-multi-'));
process.env.PUERTO = '0';
process.env.WA_ESPERA_ACK = '400';
const { EventEmitter } = require('events');
const whatsapp = require('./whatsapp');
const assert = require('node:assert/strict');
const { test } = require('node:test');
const pausa = (ms) => new Promise(r => setTimeout(r, ms));

// 🎭 Baileys de mentira: un socket por carpeta de credenciales (= por sesión)
const JPG = Buffer.from('ffd8ffe000104a46494600010100000100010000ffd9', 'hex');
whatsapp._pruebas.cambiarMedia(async () => JPG);
whatsapp._pruebas.sinPausas();
whatsapp._pruebas.cambiarVoip(async () => { throw new Error('sin voip'); });
const estados = new Map();     // carpeta → { creds } (se guarda entre reconexiones, como el de verdad)
const sockets = new Map();     // carpeta → el último socket
const creados = new Map();     // carpeta → cuántos sockets se han creado (reconexiones)
const enviados = [];           // { carpeta, jid, c, o }
const deslogueados = [];
whatsapp._pruebas.cambiarCarga(async () => ({
    Browsers: { windows: (b) => ['Windows', b, '10'] },
    DisconnectReason: { loggedOut: 401, restartRequired: 515 },
    jidNormalizedUser: (j) => String(j).replace(/:\d+@/, '@'),
    useMultiFileAuthState: async (carpeta) => {
        if (!estados.has(carpeta)) estados.set(carpeta, { creds: {} });
        return { state: estados.get(carpeta), saveCreds() { } };
    },
    makeWASocket: (opciones) => {
        const carpeta = [...estados.entries()].find(([, st]) => st === opciones.auth)[0];
        creados.set(carpeta, (creados.get(carpeta) || 0) + 1);
        const ev = new EventEmitter();
        const ws = Object.assign(new EventEmitter(), { isOpen: true });
        const s = {
            carpeta, opciones, ev, ws, user: null,
            requestPairingCode: async (n) => { s.numero = n; s.user = { id: n + ':5@s.whatsapp.net' }; return 'COD' + n.slice(-5); },
            sendPresenceUpdate: async () => { }, presenceSubscribe: async () => { },
            sendMessage: async (jid, c, o = {}) => {
                enviados.push({ carpeta, jid, c, o });
                const key = { remoteJid: jid, fromMe: true, id: o.messageId || 'X' + enviados.length };
                setTimeout(() => ws.emit('CB:ack,class:message', { attrs: { id: key.id, class: 'message' } }), 5);
                return { key };
            },
            readMessages: async () => { }, rejectCall: async () => { },
            groupMetadata: async () => ({ subject: 'Grupo compartido' }),
            profilePictureUrl: async () => null,
            logout: async () => { deslogueados.push(carpeta); }, end() { },
        };
        sockets.set(carpeta, s);
        // Ya vinculado (reconexión): abre solo. Sin vincular: pide el código.
        if (opciones.auth.creds.account) setTimeout(() => abrir(s), 10);
        else setTimeout(() => ev.emit('connection.update', { qr: 'qr-falso' }), 10);
        return s;
    },
}));
function abrir(s) { s.opciones.auth.creds.account = {}; s.ev.emit('connection.update', { connection: 'open' }); }
const carpetaDe = (uid) => [...sockets.keys()].find(c => uid ? c.includes(path.sep + 'u' + uid + path.sep) : !/[\\/]u\d+[\\/]/.test(c));
const sockDe = (uid) => sockets.get(carpetaDe(uid));

const { servidor } = require('./servidor');

test('WhatsApp en una cuenta de prueba: aislado del Owner', async t => {
    await new Promise(r => servidor.listen(0, '127.0.0.1', r));
    t.after(() => { servidor.close(); fs.rmSync(process.env.DATOS, { recursive: true, force: true }); });
    const url = (r) => 'http://127.0.0.1:' + servidor.address().port + '/api/' + r;
    async function pedir(metodo, ruta, cuenta, cuerpo, codigo = 200) {
        const res = await fetch(url(ruta), { method: metodo, body: cuerpo ? JSON.stringify(cuerpo) : undefined,
            headers: { 'Content-Type': 'application/json', Authorization: 'Bearer ' + cuenta?.token } });
        const d = await res.json();
        assert.equal(res.status, codigo, ruta + ': ' + d.error);
        return d;
    }
    const esperar = async (f, msg) => { for (let i = 0; i < 200; i++) { if (await f()) return; await pausa(30); } assert.fail('No pasó: ' + msg); };
    const owner = await pedir('POST', 'registro', null, { usuario: 'dueno', nombre: 'Dueño', clave: 'secreta1', telefono: '573001112233', correo: 'dueno@gmail.com' });
    const minion = await pedir('POST', 'registro', null, { usuario: 'minion', nombre: 'Minion', clave: 'secreta1', telefono: '573001112244', correo: 'minion@gmail.com' });
    const tercero = await pedir('POST', 'registro', null, { usuario: 'tercero', nombre: 'Tercero', clave: 'secreta1', telefono: '573001112255', correo: 'tercero@gmail.com' });
    const cuarto = await pedir('POST', 'registro', null, { usuario: 'cuarto', nombre: 'Cuarto', clave: 'secreta1', telefono: '573001112266', correo: 'cuarto@gmail.com' });

    // 👥 Panel › Cuentas: solo cuentas de AsunaChat (las personas de WhatsApp no salen ni tapan a las de verdad)
    const revisarCuentas = async () => {
        const todas = (await pedir('GET', 'owner/usuarios', owner)).usuarios;
        assert.ok(todas.every(u => !u.whatsapp), 'sin personas de WhatsApp en Cuentas');
        assert.ok(todas.some(u => u.usuario === 'minion'));
        const busca = (await pedir('GET', 'owner/usuarios?q=%40minion', owner)).usuarios;
        assert.equal(busca[0].usuario, 'minion', 'buscar @minion la encuentra primero');
        assert.ok(busca.every(u => !u.whatsapp));
    };
    await revisarCuentas();

    // 🔒 Sin permiso: ni la pantalla ni el código. Y solo el Owner da permisos.
    assert.equal((await pedir('GET', 'yo', minion)).yo.wa_vincular, false);
    await pedir('GET', 'whatsapp', minion, null, 403);
    await pedir('POST', 'whatsapp/vincular', minion, { numero: '573150000001', acepto: true }, 403);
    await pedir('POST', 'owner/whatsapp/permitir', minion, { usuario: 'minion' }, 403);
    await pedir('GET', 'owner/whatsapp', minion, null, 403);

    // 👑 El Owner vincula el suyo (como siempre)
    await pedir('POST', 'owner/whatsapp/vincular', owner, { numero: '573009998877' });
    abrir(sockDe(0));
    await esperar(async () => (await pedir('GET', 'owner/whatsapp', owner)).estado === 'conectado', 'Owner conectado');

    const conPermiso = async () => (await pedir('GET', 'owner/usuarios?q=minion', owner)).usuarios.find(u => u.usuario === 'minion').wa_vincular;
    assert.equal(await conPermiso(), false);

    // ✅ El Owner le da permiso a @minion por su nombre de usuario
    const p = await pedir('POST', 'owner/whatsapp/permitir', owner, { usuario: '@Minion' });
    assert.equal(p.usuario, 'minion');
    assert.equal((await pedir('GET', 'yo', minion)).yo.wa_vincular, true, 'la app ya le muestra el botón');
    assert.equal(await conPermiso(), true, 'en Cuentas sale con 📱');
    assert.equal((await pedir('GET', 'yo', owner)).yo.wa_vincular, false, 'el Owner sigue usando su panel 👑');
    const st0 = await pedir('GET', 'whatsapp', minion);
    assert.equal(st0.estado, 'sin_vincular');
    assert.equal(st0.prueba, true);
    await pedir('GET', 'whatsapp', owner, null, 400);   // el Owner no usa esta ruta
    await pedir('GET', 'whatsapp', tercero, null, 403);

    // ⚠️ Sin aceptar el aviso de bloqueo no hay código · 🚫 el número del Owner no se puede vincular otra vez
    await pedir('POST', 'whatsapp/vincular', minion, { numero: '573150000001' }, 400);
    await pedir('POST', 'whatsapp/vincular', minion, { numero: '573009998877', acepto: true }, 409);
    const v = await pedir('POST', 'whatsapp/vincular', minion, { numero: '573150000001', acepto: true });
    assert.equal(v.codigo, 'COD00001');
    assert.equal((await pedir('GET', 'whatsapp', minion)).codigo, 'COD00001');
    assert.equal((await pedir('GET', 'owner/whatsapp', owner)).estado, 'conectado', 'el Owner sigue conectado');
    abrir(sockDe(minion.yo.id));
    await esperar(async () => (await pedir('GET', 'whatsapp', minion)).estado === 'conectado', 'minion conectado');
    assert.equal((await pedir('GET', 'whatsapp', minion)).numero, '+573150000001');
    assert.equal((await pedir('GET', 'owner/whatsapp', owner)).numero, '+573009998877');

    // 📁 Carpetas de credenciales separadas
    const cO = carpetaDe(0), cM = carpetaDe(minion.yo.id);
    assert.notEqual(cO, cM);
    assert.equal(cO, path.join(process.env.DATOS, 'whatsapp', 'sesion'), 'la del Owner sigue donde estaba');
    assert.equal(cM, path.join(process.env.DATOS, 'whatsapp', 'u' + minion.yo.id, 'sesion'));

    // 📥 Concurrencia: la MISMA persona y el MISMO grupo (mismos ids de WhatsApp) llegan a los dos a la vez
    const ts = Math.floor(Date.now() / 1000);
    const lote = (pref) => {
        const ms = [];
        for (let i = 0; i < 25; i++) ms.push({ key: { remoteJid: '573004445566@s.whatsapp.net', id: 'P' + i, fromMe: false }, pushName: 'Laura', message: { conversation: pref + ' privado ' + i }, messageTimestamp: ts + i });
        for (let i = 0; i < 25; i++) ms.push({ key: { remoteJid: '1203@g.us', participant: '573007778899@s.whatsapp.net', id: 'G' + i, fromMe: false }, pushName: 'Pedro', message: { conversation: pref + ' grupo ' + i }, messageTimestamp: ts + i });
        return ms;
    };
    const lO = lote('owner'), lM = lote('minion');
    sockDe(0).ev.emit('messages.upsert', { type: 'notify', messages: lO });
    sockDe(minion.yo.id).ev.emit('messages.upsert', { type: 'notify', messages: lM });
    // (y otra vez lo mismo: no se debe repetir nada)
    sockDe(0).ev.emit('messages.upsert', { type: 'notify', messages: lO });
    sockDe(minion.yo.id).ev.emit('messages.upsert', { type: 'notify', messages: lM });
    const cuenta = async (cta) => {
        const cs = (await pedir('GET', 'chats', cta)).chats;
        let n = 0; for (const c of cs) n += (await pedir('GET', `chats/${c.id}/mensajes`, cta)).mensajes.length;
        return { cs, n };
    };
    await esperar(async () => (await cuenta(owner)).n === 50 && (await cuenta(minion)).n === 50, '50 y 50 mensajes');
    await pausa(150);
    const A = await cuenta(owner), B = await cuenta(minion);
    assert.equal(A.n, 50, 'Owner: sin duplicados'); assert.equal(B.n, 50, 'minion: sin duplicados');
    assert.equal(A.cs.length, 2); assert.equal(B.cs.length, 2);
    const idsA = A.cs.map(c => c.id), idsB = B.cs.map(c => c.id);
    assert.equal(idsA.filter(i => idsB.includes(i)).length, 0, 'cada uno tiene SUS chats');
    for (const c of A.cs) for (const m of (await pedir('GET', `chats/${c.id}/mensajes`, owner)).mensajes) assert.match(m.texto, /^owner /, 'al Owner no le llega nada de minion');
    for (const c of B.cs) for (const m of (await pedir('GET', `chats/${c.id}/mensajes`, minion)).mensajes) assert.match(m.texto, /^minion /, 'a minion no le llega nada del Owner');
    // Ninguno puede abrir ni escribir en el chat del otro
    const lauraO = A.cs.find(c => c.tipo === 'privado'), lauraM = B.cs.find(c => c.tipo === 'privado');
    await pedir('GET', `chats/${lauraO.id}/mensajes`, minion, null, 404);
    await pedir('GET', `chats/${lauraM.id}/mensajes`, owner, null, 404);
    await pedir('POST', `chats/${lauraO.id}/mensajes`, minion, { texto: 'x' }, 404);
    await pedir('POST', `chats/${lauraM.id}/mensajes`, owner, { texto: 'x' }, 404);
    assert.equal((await pedir('GET', 'chats', tercero)).chats.length, 0);

    // 📤 Lo que escribe cada uno sale SOLO por su WhatsApp
    const antes = enviados.length;
    await Promise.all([
        pedir('POST', `chats/${lauraO.id}/mensajes`, owner, { texto: 'del owner' }),
        pedir('POST', `chats/${lauraM.id}/mensajes`, minion, { texto: 'de minion' }),
    ]);
    await esperar(() => enviados.length >= antes + 2, 'dos envíos');
    const nuevos = enviados.slice(antes);
    assert.equal(nuevos.find(x => x.c.text === 'del owner').carpeta, cO);
    assert.equal(nuevos.find(x => x.c.text === 'de minion').carpeta, cM);
    await esperar(async () => (await pedir('GET', `chats/${lauraM.id}/mensajes`, minion)).mensajes.at(-1).envio === null, 'minion: confirmado ✓');

    // 🛡️ Límite de envíos por sesión: minion gasta los suyos (20/min) y el Owner sigue pudiendo mandar
    let frenado = false;
    for (let i = 0; i < 25 && !frenado; i++) {
        const r = await fetch(url(`chats/${lauraM.id}/mensajes`), { method: 'POST', body: JSON.stringify({ texto: 'r' + i }), headers: { 'Content-Type': 'application/json', Authorization: 'Bearer ' + minion.token } });
        if (r.status === 429) frenado = true;
    }
    assert.ok(frenado, 'minion se frenó en su límite');
    await pedir('POST', `chats/${lauraO.id}/mensajes`, owner, { texto: 'owner sigue' });

    // 👥 Contactos y 📸 estados: cada uno los suyos
    sockDe(minion.yo.id).ev.emit('contacts.upsert', [{ id: '573008887766@s.whatsapp.net', name: 'Amigo de Minion' }]);
    sockDe(0).ev.emit('contacts.upsert', [{ id: '573001231234@s.whatsapp.net', name: 'Amigo del Owner' }]);
    await pausa(30);
    assert.deepEqual((await pedir('GET', 'whatsapp/contactos', minion)).contactos.map(c => c.nombre), ['Amigo de Minion']);
    assert.deepEqual((await pedir('GET', 'owner/whatsapp/contactos', owner)).contactos.map(c => c.nombre), ['Amigo del Owner']);
    await pedir('POST', 'whatsapp/abrir', minion, { jid: '573001231234@s.whatsapp.net' }, 404);   // contacto del Owner: no
    await pedir('POST', 'whatsapp/estados', minion, { activo: true }, 403);
    sockDe(minion.yo.id).ev.emit('messages.upsert', { type: 'notify', messages: [{ key: { remoteJid: 'status@broadcast', participant: '573008887766@s.whatsapp.net', id: 'E1', fromMe: false }, pushName: 'Amigo', message: { conversation: 'estado de minion' }, messageTimestamp: ts }] });
    await esperar(async () => (await pedir('GET', 'estados', minion)).estados?.some?.(e => e.estados.some(x => x.texto === 'estado de minion')) ?? JSON.stringify(await pedir('GET', 'estados', minion)).includes('estado de minion'), 'minion ve su estado de WhatsApp');
    assert.ok(!JSON.stringify(await pedir('GET', 'estados', owner)).includes('estado de minion'), 'el Owner no ve los estados del WhatsApp de minion');
    assert.ok(!JSON.stringify(await pedir('GET', 'estados', tercero)).includes('estado de minion'));

    // 🔌 Se cae la conexión de minion: reconecta sola y el Owner ni se entera
    const sOwner = sockDe(0), nOwner = creados.get(cO), nMin = creados.get(cM);
    sockDe(minion.yo.id).ev.emit('connection.update', { connection: 'close', lastDisconnect: { error: { output: { statusCode: 428 } } } });
    assert.equal((await pedir('GET', 'whatsapp', minion)).estado, 'desconectado');
    assert.equal((await pedir('GET', 'owner/whatsapp', owner)).estado, 'conectado');
    await esperar(async () => (await pedir('GET', 'whatsapp', minion)).estado === 'conectado', 'minion reconectó');
    assert.ok(creados.get(cM) > nMin, 'minion hizo un socket nuevo');
    assert.equal(creados.get(cO), nOwner, 'el socket del Owner no se tocó');
    assert.equal(sockDe(0), sOwner);
    // …y al revés
    sockDe(0).ev.emit('connection.update', { connection: 'close', lastDisconnect: { error: { output: { statusCode: 428 } } } });
    assert.equal((await pedir('GET', 'whatsapp', minion)).estado, 'conectado');
    await esperar(async () => (await pedir('GET', 'owner/whatsapp', owner)).estado === 'conectado', 'Owner reconectó');

    // 🔢 Límite de códigos por sesión (3 por hora): lo de minion no le quita los del Owner
    await pedir('POST', 'owner/whatsapp/permitir', owner, { usuario: 'tercero' });
    for (let i = 0; i < 3; i++) await pedir('POST', 'whatsapp/vincular', tercero, { numero: '57316000000' + i, acepto: true });
    await pedir('POST', 'whatsapp/vincular', tercero, { numero: '573160000009', acepto: true }, 429);
    assert.equal((await pedir('GET', 'owner/whatsapp', owner)).estado, 'conectado');

    // 🧮 Tope de sesiones (3 contando la del Owner): no se puede dar permiso a una cuarta cuenta
    await pedir('POST', 'owner/whatsapp/permitir', owner, { usuario: 'cuarto' }, 429);
    const lista = await pedir('GET', 'owner/whatsapp/permitidos', owner);
    assert.deepEqual(lista.cuentas.map(c => c.usuario), ['minion', 'tercero']);
    assert.equal(lista.max, 2);

    // 🧹 Desvincular borrando: solo los chats de esa cuenta; los del Owner ni se tocan. Conectado no deja borrar.
    await pedir('POST', 'owner/whatsapp/borrar-chats', owner, {}, 409);
    const delOwner = (await pedir('GET', 'chats', owner)).chats.length;
    assert.equal((await pedir('POST', 'whatsapp/desvincular', tercero, { borrar: true })).borrados, 0);
    assert.equal((await pedir('GET', 'chats', owner)).chats.length, delOwner);

    // 🚫 El Owner quita el permiso: se desvincula ese WhatsApp, se borran sus credenciales y el Owner sigue igual
    await pedir('POST', 'owner/whatsapp/permitir', owner, { usuario: 'minion', permitir: false });
    assert.ok(deslogueados.includes(cM), 'se cerró la sesión de minion en WhatsApp');
    assert.ok(!deslogueados.includes(cO));
    assert.ok(!fs.existsSync(cM), 'sus credenciales se borraron');
    await pedir('GET', 'whatsapp', minion, null, 403);
    assert.equal((await pedir('GET', 'yo', minion)).yo.wa_vincular, false);
    await pedir('POST', `chats/${lauraM.id}/mensajes`, minion, { texto: 'ya no' }, 409);
    assert.equal((await pedir('GET', 'chats', minion)).chats.length, 2, 'sus chats se quedan como historial');
    assert.equal((await pedir('GET', 'owner/whatsapp', owner)).estado, 'conectado');
    const antes2 = enviados.length;
    await pedir('POST', `chats/${lauraO.id}/mensajes`, owner, { texto: 'owner al final' });
    await esperar(() => enviados.slice(antes2).some(x => x.c.text === 'owner al final' && x.carpeta === cO), 'el Owner sigue mandando');

    // (con muchos contactos de WhatsApp del Owner, Cuentas sigue mostrando a minion)
    sockDe(0).ev.emit('messages.upsert', { type: 'notify', messages: Array.from({ length: 60 }, (_, i) => ({ key: { remoteJid: '5730055' + String(i).padStart(5, '0') + '@s.whatsapp.net', id: 'M' + i, fromMe: false }, pushName: 'Minion ' + i, message: { conversation: 'hola' }, messageTimestamp: 1 })) });
    await esperar(async () => (await pedir('GET', 'chats', owner)).chats.length >= 62, '60 chats más del Owner');
    await revisarCuentas();

    // 🧹 El Owner desvincula borrando (con un mensaje todavía en camino): se van los suyos, los de minion siguen
    const sFinal = sockDe(0);
    sFinal.ev.emit('messages.upsert', { type: 'notify', messages: [{ key: { remoteJid: '573007770000@s.whatsapp.net', id: 'TARDE', fromMe: false }, pushName: 'Tarde', message: { imageMessage: {} }, messageTimestamp: 1 }] });
    assert.ok((await pedir('POST', 'owner/whatsapp/desvincular', owner, { borrar: true })).borrados >= 62);
    await pausa(100);
    assert.equal((await pedir('GET', 'chats', owner)).chats.length, 0);
    assert.equal((await pedir('GET', 'chats', minion)).chats.length, 2);
});

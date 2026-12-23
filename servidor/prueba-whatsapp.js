// 🧪 Prueba de "WhatsApp vinculado" con un WhatsApp de mentira (no se conecta a WhatsApp de verdad).
//    node --test servidor/prueba-whatsapp.js
const fs = require('fs');
const os = require('os');
const path = require('path');
process.env.DATOS = fs.mkdtempSync(path.join(os.tmpdir(), 'asunachat-wa-'));
process.env.PUERTO = '0';
process.env.WA_ESPERA_ACK = '400';   // 📬 sin confirmación de WhatsApp en 0,4 s = conexión muerta (en la vida real, 20 s)
const { EventEmitter } = require('events');
const whatsapp = require('./whatsapp');

// 🎭 Baileys de mentira
let falso = null;
const enviados = [], leidos = [], presencias = [], suscritos = [], rechazadas = [];
let sinAck = 0;   // cuántos envíos no confirma WhatsApp (conexión muerta)
const JPG = Buffer.from('ffd8ffe000104a46494600010100000100010000ffd9', 'hex');
whatsapp._pruebas.cambiarMedia(async () => JPG);
whatsapp._pruebas.sinPausas();
// 🎙️ baileys-voip falso: una llamada que se puede contestar, con audio de ida y vuelta
const { PassThrough } = require('stream');
let gestor, llamadaFalsa, micFalso, camFalsa;
whatsapp._pruebas.cambiarVoip(async () => ({
    StreamType: { Raw: 'raw' }, CallStatus: { Active: 'active', Ended: 'ended' },
    createCallManager: () => (gestor = new EventEmitter()),
    createAudioPlayer: () => ({ play(r) { micFalso = r; } }),
    createAudioResource: (st) => st,
    VideoStreamType: { H264: 'h264' },
    createVideoPlayer: () => ({ play(r) { camFalsa = r; } }),
    createVideoResource: (st, o) => { assert.equal(o.inputType, 'h264'); return st; },
}));
function nuevaLlamadaFalsa(id) {
    llamadaFalsa = Object.assign(new EventEmitter(), { id, peer: '573204215813@s.whatsapp.net', colgada: false, silencio: false,
        voz: new PassThrough(), subscribe() { }, receiver: { subscribe: () => llamadaFalsa.voz }, videoReceiver: new EventEmitter(),
        claves: 0, requestKeyframe() { llamadaFalsa.claves++; }, camara: true, stopVideo: async () => { llamadaFalsa.camara = false; }, resumeVideo: async () => { llamadaFalsa.camara = true; },
        setMuted: async (m) => { llamadaFalsa.silencio = m; }, hangup: async () => { llamadaFalsa.colgada = true; } });
    return llamadaFalsa;
}
whatsapp._pruebas.cambiarCarga(async () => ({
    Browsers: { windows: (b) => ['Windows', b, '10'] },
    DisconnectReason: { loggedOut: 401, restartRequired: 515 },
    jidNormalizedUser: (j) => String(j).replace(/:\d+@/, '@'),
    useMultiFileAuthState: async () => ({ state: { creds: {} }, saveCreds() { } }),
    makeWASocket: (opciones) => {
        const ev = new EventEmitter();
        const ws = Object.assign(new EventEmitter(), { isOpen: true });
        falso = {
            opciones, ev, ws, user: { id: '573009998877:5@s.whatsapp.net' },
            requestPairingCode: async (n) => { falso.numero = n; return 'ABCD1234'; },
            sendPresenceUpdate: async (t, j) => { presencias.push([t, j]); },
            presenceSubscribe: async (j) => { suscritos.push(j); },
            sendMessage: async (jid, c, o = {}) => {
                enviados.push({ jid, c, o });
                const key = { remoteJid: jid, fromMe: true, id: o.messageId || 'X' + enviados.length };
                // 📬 Como el de verdad: el servidor de WhatsApp confirma (ack). sinAck = la conexión estaba muerta
                if (sinAck > 0) sinAck--; else setTimeout(() => ws.emit('CB:ack,class:message', { attrs: { id: key.id, class: 'message' } }), 5);
                // Como el de verdad: el mensaje propio también vuelve por el evento (no se debe repetir)
                if (c.text && !c.edit) ev.emit('messages.upsert', { type: 'append', messages: [{ key, message: { conversation: c.text }, messageTimestamp: 1 }] });
                return { key };
            },
            readMessages: async (keys) => { leidos.push(...keys); },
            rejectCall: async (id, de) => { rechazadas.push([id, de]); },
            groupMetadata: async () => ({ subject: 'Familia' }),
            profilePictureUrl: async () => null,
            logout: async () => { }, end() { },
        };
        setTimeout(() => ev.emit('connection.update', { qr: 'qr-falso' }), 10);
        return falso;
    },
}));

const { servidor } = require('./servidor');
const assert = require('node:assert/strict');
const { test } = require('node:test');
const pausa = (ms) => new Promise(r => setTimeout(r, ms));

test('WhatsApp vinculado: los chats de WhatsApp son chats normales de AsunaChat', async t => {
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

    // 🔢 Vincular con código
    await pedir('POST', 'owner/whatsapp/vincular', owner, { numero: '123' }, 400);
    const v = await pedir('POST', 'owner/whatsapp/vincular', owner, { numero: '+57 300 999 8877' });
    assert.equal(v.codigo, 'ABCD1234');
    assert.equal(falso.numero, '573009998877');
    assert.equal(falso.opciones.syncFullHistory, false, 'sin historial');
    assert.equal(falso.opciones.markOnlineOnConnect, false, 'no marca en línea');
    assert.deepEqual(falso.opciones.browser.slice(0, 2), ['Windows', 'Chrome'], 'se ve como WhatsApp Web');
    assert.equal((await pedir('GET', 'owner/whatsapp', owner)).codigo, 'ABCD1234');
    falso.ev.emit('connection.update', { connection: 'open' });
    const st = await pedir('GET', 'owner/whatsapp', owner);
    assert.equal(st.estado, 'conectado');
    assert.equal(st.numero, '+573009998877');

    // 📥 Llegan mensajes: privado (con lid + número), foto, grupo, estado (se ignora) y uno repetido
    const ts = Math.floor(Date.now() / 1000);
    falso.ev.emit('messages.upsert', { type: 'notify', messages: [
        { key: { remoteJid: '111@lid', remoteJidAlt: '573004445566@s.whatsapp.net', id: 'A1', fromMe: false }, pushName: 'Laura', message: { conversation: 'Hola!' }, messageTimestamp: ts },
        { key: { remoteJid: '111@lid', remoteJidAlt: '573004445566@s.whatsapp.net', id: 'A1', fromMe: false }, pushName: 'Laura', message: { conversation: 'Hola!' }, messageTimestamp: ts },
        { key: { remoteJid: '573004445566@s.whatsapp.net', id: 'A2', fromMe: false }, pushName: 'Laura', message: { imageMessage: { caption: 'mira', mimetype: 'image/jpeg' } }, messageTimestamp: ts + 1 },
        { key: { remoteJid: '1203@g.us', participant: '573007778899@s.whatsapp.net', id: 'G1', fromMe: false }, pushName: 'Pedro', message: { extendedTextMessage: { text: 'buenas' } }, messageTimestamp: ts + 2 },
        { key: { remoteJid: 'status@broadcast', id: 'S1', fromMe: false }, message: { conversation: 'mi estado' }, messageTimestamp: ts },
    ] });
    await pausa(80);

    // 💬 Salen en la lista NORMAL de chats del Owner (el nombre del grupo se pide aparte: se espera a que llegue)
    let chats = (await pedir('GET', 'chats', owner)).chats;
    for (let i = 0; i < 40 && chats.find(c => c.tipo === 'grupo')?.nombre !== 'Familia'; i++) { await pausa(25); chats = (await pedir('GET', 'chats', owner)).chats; }
    assert.equal(chats.length, 2, 'la misma persona no sale dos veces y los estados no entran');
    const laura = chats.find(c => c.tipo === 'privado');
    assert.equal(laura.nombre, 'Laura');
    assert.equal(laura.sinLeer, 2);
    const grupo = chats.find(c => c.tipo === 'grupo');
    assert.equal(grupo.nombre, 'Familia');
    assert.equal(grupo.ultimo.de.nombre, 'Pedro');
    const ms = (await pedir('GET', `chats/${laura.id}/mensajes`, owner)).mensajes;
    assert.equal(ms[0].texto, 'Hola!');
    assert.equal(ms[0].de.nombre, 'Laura');
    assert.equal(ms[1].texto, 'mira');
    assert.match(ms[1].foto, /\.jpg$/, 'la foto llega como foto de AsunaChat');

    // 🔒 Las cuentas de WhatsApp no se ven en AsunaChat
    assert.equal((await pedir('GET', 'buscar?q=wa573004445566', otro)).usuarios.length, 0);
    assert.equal((await pedir('GET', 'descubrir?q=Laura', otro)).usuarios.length, 0);
    assert.equal((await pedir('GET', 'chats', otro)).chats.length, 0, 'otra persona no ve los chats de WhatsApp');
    await pedir('POST', `chats/${laura.id}/mensajes`, otro, { texto: 'hola' }, 404);

    // 👀 Abrir = leído (también en WhatsApp)
    await pedir('POST', `chats/${laura.id}/leido`, owner, {});
    assert.equal(leidos.length, 2);

    // 📤 Responder desde el chat normal (citando)
    const r = await pedir('POST', `chats/${laura.id}/mensajes`, owner, { texto: 'Hola Laura', responde_a: ms[0].id });
    await pausa(1200);
    const ultimo = enviados.at(-1);
    assert.equal(ultimo.jid, '573004445566@s.whatsapp.net');
    assert.equal(ultimo.c.text, 'Hola Laura');
    assert.equal(ultimo.o.quoted.key.id, 'A1', 'la respuesta sale citada en WhatsApp');
    await pausa(30);
    assert.equal((await pedir('GET', `chats/${laura.id}/mensajes`, owner)).mensajes.length, 3, 'mi mensaje no se repite');

    // 📬 Conexión muerta: WhatsApp no confirma el primer envío. Se reconecta y se vuelve a mandar con el MISMO id
    sinAck = 1;
    const yaVan = enviados.length;
    const muerto = await pedir('POST', `chats/${laura.id}/mensajes`, owner, { texto: 'sin señal' });
    assert.equal(muerto.mensaje.envio, 'enviando', '🕓 hasta que WhatsApp confirme');
    falso.ev.emit('connection.update', { connection: 'open' });   // (la reconexión abre otra vez)
    for (let i = 0; i < 200 && enviados.length < yaVan + 2; i++) { await pausa(100); if (falso.ev.listenerCount('connection.update')) falso.ev.emit('connection.update', { connection: 'open' }); }
    const intentos = enviados.slice(yaVan).filter(x => x.c.text === 'sin señal');
    assert.equal(intentos.length, 2, 'se volvió a mandar');
    assert.equal(intentos[0].o.messageId, intentos[1].o.messageId, 'con el mismo id: WhatsApp no lo duplica');
    await pausa(100);
    const confirmado = (await pedir('GET', `chats/${laura.id}/mensajes`, owner)).mensajes.find(x => x.id === muerto.mensaje.id);
    assert.equal(confirmado.envio, null, 'confirmado: ya no sale el reloj');

    // 😀 Reacción y ✏️ edición desde AsunaChat
    await pedir('POST', `mensajes/${ms[0].id}/reaccion`, owner, { emoji: '❤️' });
    assert.equal(enviados.at(-1).c.react.text, '❤️');
    assert.equal(enviados.at(-1).c.react.key.id, 'A1');
    await pedir('POST', `mensajes/${r.mensaje.id}/editar`, owner, { texto: 'Hola Laurita' });
    assert.equal(enviados.at(-1).c.text, 'Hola Laurita');
    assert.equal(enviados.at(-1).c.edit.id, ultimo.o.messageId);

    // 📱 Lo que mando desde el celular también aparece (como mío)
    falso.ev.emit('messages.upsert', { type: 'append', messages: [{ key: { remoteJid: '573004445566@s.whatsapp.net', fromMe: true, id: 'CEL1' }, message: { conversation: 'desde el cel' }, messageTimestamp: ts + 9 }] });
    await pausa(30);
    const tras = (await pedir('GET', `chats/${laura.id}/mensajes`, owner)).mensajes;
    assert.equal(tras.at(-1).texto, 'desde el cel');
    assert.equal(tras.at(-1).de.nombre, 'Dueño');

    // 😀 Reacción y 🗑️ borrado que llegan de WhatsApp
    falso.ev.emit('messages.upsert', { type: 'notify', messages: [
        { key: { remoteJid: '573004445566@s.whatsapp.net', id: 'R1', fromMe: false }, pushName: 'Laura', message: { reactionMessage: { key: { id: ultimo.o.messageId }, text: '👍' } } },
        { key: { remoteJid: '573004445566@s.whatsapp.net', id: 'D1', fromMe: false }, message: { protocolMessage: { type: 0, key: { id: 'A2' } } } },
    ] });
    await pausa(30);
    const fin = (await pedir('GET', `chats/${laura.id}/mensajes`, owner)).mensajes;
    assert.equal(fin.find(m => m.id === r.mensaje.id).reacciones[0].emoji, '👍');
    assert.equal(fin[1].borrado, true);

    // 🟢 En línea y escribiendo
    assert.ok(suscritos.includes('573004445566@s.whatsapp.net'), 'al abrir el chat se pide su en línea');
    falso.ev.emit('presence.update', { id: '573004445566@s.whatsapp.net', presences: { '573004445566@s.whatsapp.net': { lastKnownPresence: 'composing' } } });
    assert.equal((await pedir('GET', 'chats', owner)).chats.find(c => c.id === laura.id).otro.enLinea, true, 'sale en línea');
    await pedir('POST', `chats/${laura.id}/escribiendo`, owner, {});
    assert.ok(presencias.some(([t, j]) => t === 'composing' && j === '573004445566@s.whatsapp.net'), 'mi "escribiendo…" sale en WhatsApp');
    await pedir('POST', 'presencia', owner, { activa: true });
    await pausa(10);
    assert.ok(presencias.some(([t, j]) => t === 'available' && !j), 'con la app abierta salgo en línea');
    await pedir('POST', 'presencia', owner, { activa: false });
    await pausa(10);
    assert.ok(presencias.some(([t, j]) => t === 'unavailable' && !j), 'al cerrar la app vuelvo a no disponible');

    // 👥 Contactos de la agenda
    falso.ev.emit('contacts.upsert', [{ id: '573004445566@s.whatsapp.net', name: 'Laura Prima' }, { id: '222@lid', phoneNumber: '573001231234@s.whatsapp.net', name: 'Tío Juan' }]);
    const { contactos } = await pedir('GET', 'owner/whatsapp/contactos', owner);
    assert.deepEqual(contactos.map(c => c.nombre), ['Laura Prima', 'Tío Juan']);
    assert.equal((await pedir('GET', 'chats', owner)).chats.find(c => c.id === laura.id).nombre, 'Laura Prima', 'sale con el nombre de tu agenda');
    const abierto = await pedir('POST', 'owner/whatsapp/abrir', owner, { jid: '573001231234@s.whatsapp.net' });
    assert.equal((await pedir('GET', 'chats', owner)).chats.find(c => c.id === abierto.chat.id).nombre, 'Tío Juan');
    await pedir('POST', 'owner/whatsapp/abrir', owner, { jid: '999@s.whatsapp.net' }, 404);
    await pedir('GET', 'owner/whatsapp/contactos', otro, null, 403);

    // 📸 Estados de WhatsApp: los ve solo el Owner
    falso.ev.emit('messages.upsert', { type: 'notify', messages: [
        { key: { remoteJid: 'status@broadcast', participant: '573007778899@s.whatsapp.net', id: 'E1', fromMe: false }, pushName: 'Pedro', message: { imageMessage: { caption: 'playa 🏖️' } }, messageTimestamp: ts },
        { key: { remoteJid: 'status@broadcast', participant: '573005550000@s.whatsapp.net', id: 'E2', fromMe: false }, pushName: 'Ana', message: { extendedTextMessage: { text: 'feliz día', backgroundArgb: 0xFF7E57C2 } }, messageTimestamp: ts },
    ] });
    await pausa(60);
    const est = (await pedir('GET', 'estados', owner)).estados ?? (await pedir('GET', 'estados', owner));
    const lista = Array.isArray(est) ? est : est.estados || est.lista || [];
    const nombres = lista.filter(x => !x.mio).map(x => x.usuario.nombre).sort();
    assert.deepEqual(nombres, ['Ana', 'Pedro']);
    const ana = lista.find(x => x.usuario.nombre === 'Ana').estados[0];
    assert.equal(ana.texto, 'feliz día'); assert.equal(ana.color, '#7e57c2');
    // 👁 Ver un estado de WhatsApp lo deja en «Vistos» (antes daba 404 por no tener chat con esa persona) y allá también queda visto
    const antesLeidos = leidos.length;
    await pedir('POST', `estados/${ana.id}/visto`, owner);
    const anaVisto = ((await pedir('GET', 'estados', owner)).estados || []).find(x => x.usuario.nombre === 'Ana').estados[0];
    assert.equal(anaVisto.visto, true, 'el estado de WhatsApp queda visto');
    assert.ok(leidos.slice(antesLeidos).some(k => k.remoteJid === 'status@broadcast' && k.id === 'E2'), 'en WhatsApp también queda visto');
    // 📢 Alguien menciona el grupo en su estado, y un estado publicado en el grupo: se ven como en WhatsApp
    falso.ev.emit('messages.upsert', { type: 'notify', messages: [
        { key: { remoteJid: '1203@g.us', participant: '573005550000@s.whatsapp.net', id: 'GM1', fromMe: false }, pushName: 'Ana',
            message: { groupStatusMentionMessage: { message: { protocolMessage: { type: 25, key: { remoteJid: 'status@broadcast', id: 'E2' } } } } }, messageTimestamp: ts + 3 },
        { key: { remoteJid: '1203@g.us', participant: '573005550000@s.whatsapp.net', id: 'GS1', fromMe: false }, pushName: 'Ana', isGroupStatus: true,
            message: { extendedTextMessage: { text: 'hola grupo' } }, messageTimestamp: ts + 4 },
    ] });
    await pausa(60);
    const grupoWa = (await pedir('GET', 'chats', owner)).chats.find(c => c.whatsapp && c.tipo === 'grupo');
    const textosGrupo = (await pedir('GET', `chats/${grupoWa.id}/mensajes`, owner)).mensajes.map(m => m.texto);
    assert.ok(textosGrupo.includes('📢 Mencionó este grupo en su estado\n“feliz día”'), 'la mención del grupo se ve');
    assert.ok(textosGrupo.includes('🟢 Estado del grupo\nhola grupo'), 'el estado del grupo se ve marcado');
    // 🔘 El código de #code llega con botón "Copiar código" (interactiveMessage): antes no salía en AsunaChat
    falso.ev.emit('messages.upsert', { type: 'notify', messages: [
        { key: { remoteJid: '1203@g.us', participant: '573005550000@s.whatsapp.net', id: 'GB1', fromMe: false }, pushName: 'Asuna',
            message: { interactiveMessage: { body: { text: '🔑 Tu código: *ABCD-1234*' }, nativeFlowMessage: { buttons: [{ name: 'cta_copy', buttonParamsJson: JSON.stringify({ display_text: 'Copiar código', copy_code: 'ABCD1234' }) }] } } }, messageTimestamp: ts + 5 },
        { key: { remoteJid: '1203@g.us', participant: '573005550000@s.whatsapp.net', id: 'GB2', fromMe: false }, pushName: 'Asuna',
            message: { viewOnceMessage: { message: { interactiveMessage: { body: { text: 'Toca para copiar' }, nativeFlowMessage: { buttons: [{ name: 'cta_copy', buttonParamsJson: JSON.stringify({ copy_code: 'ZZZZ9999' }) }] } } } } }, messageTimestamp: ts + 6 },
    ] });
    await pausa(60);
    const textosBot = (await pedir('GET', `chats/${grupoWa.id}/mensajes`, owner)).mensajes.map(m => m.texto);
    assert.ok(textosBot.includes('🔑 Tu código: *ABCD-1234*'), 'el código con botón se ve (sin repetirlo)');
    assert.ok(textosBot.includes('Toca para copiar\n📋 ZZZZ9999'), 'si el código solo está en el botón, se agrega al texto');
    const deOtro = await pedir('GET', 'estados', otro);
    assert.equal((Array.isArray(deOtro) ? deOtro : deOtro.estados || []).filter(x => !x.mio).length, 0, 'nadie más ve los estados de WhatsApp');
    falso.ev.emit('messages.upsert', { type: 'notify', messages: [{ key: { remoteJid: 'status@broadcast', participant: '573005550000@s.whatsapp.net', id: 'E3' }, message: { protocolMessage: { type: 0, key: { id: 'E2' } } } }] });
    await pausa(30);
    const est2 = await pedir('GET', 'estados', owner);
    assert.equal((est2.estados || []).filter(x => x.usuario.nombre === 'Ana').length, 0, 'si lo borra en WhatsApp, se borra aquí');

    // 🔗 La misma persona con lid y con número: se une en un solo chat
    falso.ev.emit('messages.upsert', { type: 'notify', messages: [{ key: { remoteJid: '777@lid', id: 'L1', fromMe: false }, pushName: 'Mary', message: { conversation: 'hols' }, messageTimestamp: ts + 20 }] });
    await pausa(40);
    falso.ev.emit('messages.upsert', { type: 'notify', messages: [{ key: { remoteJid: '573204215813@s.whatsapp.net', id: 'L2', fromMe: false }, pushName: 'Mary', message: { conversation: 'otra vez' }, messageTimestamp: ts + 21 }] });
    await pausa(40);
    let todos = (await pedir('GET', 'chats', owner)).chats;
    assert.equal(todos.filter(c => c.nombre === 'Mary').length, 2, 'antes de saber que son la misma, salen dos');
    falso.ev.emit('lid-mapping.update', { lid: '777@lid', pn: '573204215813@s.whatsapp.net' });
    await pausa(20);
    todos = (await pedir('GET', 'chats', owner)).chats;
    const mary = todos.filter(c => c.nombre === 'Mary');
    assert.equal(mary[0]?.whatsapp, true, 'el chat dice que es de WhatsApp (para el botón de llamar)');
    assert.equal(mary.length, 1, 'ahora sale una sola');
    assert.deepEqual((await pedir('GET', `chats/${mary[0].id}/mensajes`, owner)).mensajes.map(m => m.texto), ['hols', 'otra vez']);
    falso.ev.emit('messages.upsert', { type: 'notify', messages: [{ key: { remoteJid: '777@lid', id: 'L3', fromMe: false }, pushName: 'Mary', message: { conversation: 'y ya' }, messageTimestamp: ts + 22 }] });
    await pausa(40);
    assert.equal((await pedir('GET', `chats/${mary[0].id}/mensajes`, owner)).mensajes.length, 3, 'lo nuevo con lid llega al mismo chat');

    // 🏷️ Etiquetas: "@lid" se muestra con el nombre (como en WhatsApp); si no se sabe quién es, queda igual
    falso.ev.emit('lid-mapping.update', { lid: '92638753640543@lid', pn: '573204215813@s.whatsapp.net' });
    assert.deepEqual(whatsapp.nombrarMenciones('@92638753640543 @66447724278002 esté?'),
        { texto: '@Mary @66447724278002 esté?', etiquetas: ['@Mary'] });
    assert.deepEqual(whatsapp.nombrarMenciones('correo a@92638753640543'), { texto: 'correo a@92638753640543', etiquetas: [] });
    // 👤 Nombre "." o "!": se ve el número, como en WhatsApp
    assert.equal(whatsapp.nombreLegible('.', '573001112233@s.whatsapp.net'), '+573001112233 ~.');
    assert.equal(whatsapp.nombreLegible('!', '1234@lid'), 'Contacto de WhatsApp ~!');
    assert.equal(whatsapp.nombreLegible('💗', '573001112233@s.whatsapp.net'), '💗');
    assert.equal(whatsapp.nombreLegible('Mada 💗', '573001112233@s.whatsapp.net'), 'Mada 💗');
    // Al etiquetar desde la app sale "@wa573204215813": se ve "@Mary" y a WhatsApp va la mención real
    assert.deepEqual(whatsapp.nombrarMenciones('hola @wa573204215813'), { texto: 'hola @Mary', etiquetas: ['@Mary'] });
    assert.deepEqual(whatsapp.mencionesSalientes('hola @wa573204215813 y @nadie'),
        { texto: 'hola @573204215813 y @nadie', mentions: ['573204215813@s.whatsapp.net'] });

    // 🟢 En línea dura hasta que WhatsApp avisa que se fue
    falso.ev.emit('presence.update', { id: '573204215813@s.whatsapp.net', presences: { '573204215813@s.whatsapp.net': { lastKnownPresence: 'available' } } });
    assert.equal((await pedir('GET', 'chats', owner)).chats.find(c => c.id === mary[0].id).otro.enLinea, true);
    falso.ev.emit('presence.update', { id: '573204215813@s.whatsapp.net', presences: { '573204215813@s.whatsapp.net': { lastKnownPresence: 'unavailable', lastSeen: ts } } });
    assert.equal((await pedir('GET', 'chats', owner)).chats.find(c => c.id === mary[0].id).otro.enLinea, false);

    // 🕒 "últ. vez" nunca más vieja que su último mensaje
    falso.ev.emit('messages.upsert', { type: 'notify', messages: [{ key: { remoteJid: '573204215813@s.whatsapp.net', id: 'L4', fromMe: false }, pushName: 'Mary', message: { conversation: 'hola amor' }, messageTimestamp: ts + 600 }] });
    await pausa(40);
    assert.equal((await pedir('GET', 'chats', owner)).chats.find(c => c.id === mary[0].id).otro.ultimaVez, (ts + 600) * 1000, 'últ. vez = hora de su mensaje');

    // ✓ → ✓✓ gris → ✓✓ azul, con los avisos de WhatsApp
    const yaIban = enviados.length;
    const mio = (await pedir('POST', `chats/${mary[0].id}/mensajes`, owner, { texto: 'hola bb dime' })).mensaje;
    for (let i = 0; i < 100 && enviados.length === yaIban; i++) await pausa(50);   // (sale con una pausa de "escribiendo…")
    const waId = enviados.at(-1).o.messageId;
    const marcas = async () => (await pedir('GET', 'chats', owner)).chats.find(c => c.id === mary[0].id);
    assert.ok((await marcas()).entregadoPorTodos < mio.id, '✓ recién enviado');
    falso.ev.emit('messages.update', [{ key: { remoteJid: '573204215813@s.whatsapp.net', id: waId, fromMe: true }, update: { status: 3 } }]);
    assert.equal((await marcas()).entregadoPorTodos, mio.id, '✓✓ gris: le llegó');
    assert.ok((await marcas()).leidoPorTodos < mio.id, 'todavía no leído');
    falso.ev.emit('messages.update', [{ key: { remoteJid: '777@lid', id: waId, fromMe: true }, update: { status: 4 } }]);
    assert.equal((await marcas()).leidoPorTodos, mio.id, '✓✓ azul: lo leyó (aunque llegue con lid)');
    // Recibo con un @lid que todavía no se conoce: se encuentra por el id del mensaje
    const yaIban3 = enviados.length;
    const mio2 = (await pedir('POST', `chats/${mary[0].id}/mensajes`, owner, { texto: 'otra' })).mensaje;
    for (let i = 0; i < 100 && enviados.length === yaIban3; i++) await pausa(50);
    falso.ev.emit('messages.update', [{ key: { remoteJid: '999888777@lid', id: enviados.at(-1).o.messageId, fromMe: true }, update: { status: 4 } }]);
    assert.equal((await marcas()).leidoPorTodos, mio2.id, '✓✓ azul aunque el lid no se conozca');

    // 1️⃣ Foto de una vez: sale así a WhatsApp y llega así de WhatsApp
    const yaIban2 = enviados.length;
    await pedir('POST', `chats/${mary[0].id}/mensajes`, owner, { foto: JPG.toString('base64'), una_vez: 1 });
    for (let i = 0; i < 100 && enviados.length === yaIban2; i++) await pausa(50);
    assert.equal(enviados.at(-1).c.viewOnce, true, 'sale como "ver una vez"');
    assert.ok(enviados.at(-1).c.image, 'sale como foto');
    falso.ev.emit('messages.upsert', { type: 'notify', messages: [{ key: { remoteJid: '573204215813@s.whatsapp.net', id: 'V1', fromMe: false }, message: { viewOnceMessageV2: { message: { imageMessage: { viewOnce: true, mimetype: 'image/jpeg' } } } }, messageTimestamp: ts + 800 }] });
    await pausa(60);
    const vista = (await pedir('GET', `chats/${mary[0].id}/mensajes`, owner)).mensajes.at(-1);
    assert.equal(vista.unaVez, true, 'llega como "ver una vez"');
    // 🎤 Audio de una vez: llega para oírlo una vez en AsunaChat
    falso.ev.emit('messages.upsert', { type: 'notify', messages: [{ key: { remoteJid: '573204215813@s.whatsapp.net', id: 'V2', fromMe: false }, message: { viewOnceMessageV2: { message: { audioMessage: { viewOnce: true, ptt: true, mimetype: 'audio/mp4' } } } }, messageTimestamp: ts + 801 }] });
    let oida;
    for (let i = 0; i < 40; i++) { oida = (await pedir('GET', `chats/${mary[0].id}/mensajes`, owner)).mensajes.at(-1); if (oida.archivo) break; await pausa(50); }
    assert.equal(oida.unaVez, true, 'audio llega como "una vez"');
    assert.equal(oida.archivo?.tipo, 'voz', 'con el audio para oír');
    // 1️⃣ Nota de voz de una vez que WhatsApp manda vacía al vinculado: antes no salía nada, ahora queda el aviso
    falso.ev.emit('messages.upsert', { type: 'notify', messages: [{ key: { remoteJid: '573204215813@s.whatsapp.net', id: 'V3', fromMe: false }, message: { viewOnceMessageV2Extension: {} }, messageTimestamp: ts + 802 }] });
    let vacia;
    for (let i = 0; i < 40; i++) { vacia = (await pedir('GET', `chats/${mary[0].id}/mensajes`, owner)).mensajes.at(-1); if (vacia.id !== oida.id) break; await pausa(50); }
    assert.match(vacia.texto || '', /Nota de voz de una vez/, 'la nota de voz de una vez vacía se avisa');

    // 📸 Mis estados también en WhatsApp (prendido de entrada; se puede apagar)
    assert.equal((await pedir('GET', 'owner/whatsapp', owner)).estadosAWhatsApp, true, 'prendido de entrada');
    await pedir('POST', 'owner/whatsapp/estados', owner, { activo: false });
    const antesE = enviados.length;
    await pedir('POST', 'estados', owner, { texto: 'hola mundo' });
    await pausa(60);
    assert.equal(enviados.length, antesE, 'apagado: no sale a WhatsApp');
    assert.equal((await pedir('POST', 'owner/whatsapp/estados', owner, { activo: true })).estadosAWhatsApp, true);
    await pedir('POST', 'owner/whatsapp/estados', otro, { activo: true }, 403);
    await pedir('POST', 'estados', owner, { texto: 'ya en WhatsApp', color: '#336699' });
    for (let i = 0; i < 40 && !enviados.some(e => e.jid === 'status@broadcast'); i++) await pausa(50);
    const miEstado = enviados.find(e => e.jid === 'status@broadcast');
    assert.equal(miEstado?.c.text, 'ya en WhatsApp');
    assert.ok(miEstado.o.statusJidList.length > 0, 'con la lista de quién lo ve');
    // Los que te borran en WhatsApp también se pueden ver
    falso.ev.emit('messages.upsert', { type: 'notify', messages: [{ key: { remoteJid: '573204215813@s.whatsapp.net', id: 'B1', fromMe: false }, message: { conversation: 'te odio' }, messageTimestamp: ts + 900 }] });
    await pausa(40);
    const odio = (await pedir('GET', `chats/${mary[0].id}/mensajes`, owner)).mensajes.find(m => m.texto === 'te odio');
    falso.ev.emit('messages.upsert', { type: 'notify', messages: [{ key: { remoteJid: '573204215813@s.whatsapp.net', id: 'B2', fromMe: false }, message: { protocolMessage: { type: 0, key: { id: 'B1' } } }, messageTimestamp: ts + 901 }] });
    await pausa(40);
    assert.equal((await pedir('GET', `chats/${mary[0].id}/mensajes`, owner)).mensajes.find(m => m.id === odio.id).borrado, true);
    assert.equal((await pedir('GET', `owner/borrado/${odio.id}`, owner)).texto, 'te odio');

    // 📞 Llamadas de WhatsApp: aviso, perdida en el chat y rechazar desde la app
    const ultimoTexto = async () => (await pedir('GET', `chats/${mary[0].id}/mensajes`, owner)).mensajes.at(-1).texto;
    falso.ev.emit('call', [{ id: 'C1', from: '573204215813@s.whatsapp.net', status: 'offer', isVideo: false, offline: false }]);
    falso.ev.emit('call', [{ id: 'C1', from: '573204215813@s.whatsapp.net', status: 'timeout' }]);
    assert.equal(await ultimoTexto(), '📞 Llamada perdida de WhatsApp');
    falso.ev.emit('call', [{ id: 'C2', from: '573204215813@s.whatsapp.net', status: 'offer', isVideo: true, offline: false }]);
    await pedir('POST', 'owner/whatsapp/rechazar', otro, { id: 'C2' }, 403);
    await pedir('POST', 'owner/whatsapp/rechazar', owner, { id: 'C2' });
    assert.deepEqual(rechazadas.at(-1), ['C2', '573204215813@s.whatsapp.net']);
    falso.ev.emit('call', [{ id: 'C2', from: '573204215813@s.whatsapp.net', status: 'reject' }]);
    assert.equal(await ultimoTexto(), '📞 Rechazaste una videollamada de WhatsApp');
    await pedir('POST', 'owner/whatsapp/rechazar', owner, { id: 'C2' }, 404);

    // 🎙️ Contestar una llamada de voz desde AsunaChat: el audio va y viene por el servidor
    gestor.emit('incoming', { id: 'C3', isGroup: false, accept: async () => nuevaLlamadaFalsa('C3') });
    falso.ev.emit('call', [{ id: 'C3', from: '573204215813@s.whatsapp.net', status: 'offer', isVideo: false, offline: false }]);
    await pedir('POST', 'owner/whatsapp/llamada/contestar', otro, { id: 'C3' }, 403);
    assert.equal((await pedir('POST', 'owner/whatsapp/llamada/contestar', owner, { id: 'C3' })).id, 'C3');
    llamadaFalsa.emit('stateChange', {}, { status: 'active' });
    const ctrl = new AbortController();
    const voz = await fetch(url('wa-audio/C3'), { headers: { Authorization: 'Bearer ' + owner.token }, signal: ctrl.signal });
    assert.equal(voz.status, 200);
    const lector = voz.body.getReader();
    llamadaFalsa.voz.write(Buffer.from([1, 2, 3, 4]));
    assert.deepEqual([...(await lector.read()).value], [1, 2, 3, 4], 'la voz de la otra persona llega a la app');
    const oido = [];
    micFalso.on('data', (d) => oido.push(...d));
    await fetch(url('wa-audio/C3'), { method: 'POST', body: Buffer.from([9, 8, 7]), headers: { Authorization: 'Bearer ' + owner.token } });
    assert.deepEqual(oido, [9, 8, 7], 'mi micrófono llega a WhatsApp');
    const sinPermiso = await fetch(url('wa-audio/C3'), { headers: { Authorization: 'Bearer ' + otro.token } });
    assert.equal(sinPermiso.status, 403);
    await pedir('POST', 'owner/whatsapp/llamada/silencio', owner, { id: 'C3', silencio: true });
    assert.equal(llamadaFalsa.silencio, true);
    await pedir('POST', 'owner/whatsapp/llamada/colgar', owner, { id: 'C3' });
    ctrl.abort();
    assert.equal(llamadaFalsa.colgada, true);
    assert.match(await ultimoTexto(), /^📞 Llamada de WhatsApp · 0:0\d$/);
    // Llamar desde AsunaChat
    gestor.place = async () => nuevaLlamadaFalsa('C4');
    assert.equal((await pedir('POST', 'owner/whatsapp/llamada/llamar', owner, { chat: mary[0].id })).id, 'C4');
    await pedir('POST', 'owner/whatsapp/llamada/llamar', owner, { chat: mary[0].id }, 409);   // ya hay una
    llamadaFalsa.emit('stateChange', {}, { status: 'ended' });
    assert.equal(await ultimoTexto(), '📞 Llamada de WhatsApp sin contestar');

    // 📹 Videollamada: el video pasa por el servidor sin recodificar (cuadros con largo, giro y clave)
    const cuadro = (datos, giro, clave) => Buffer.concat([Buffer.from([0, 0, 0, datos.length, giro, clave ? 1 : 0]), Buffer.from(datos)]);
    let opcionesLlamada;
    gestor.place = async (_jid, o) => { opcionesLlamada = o; return nuevaLlamadaFalsa('C5'); };
    const vl = await pedir('POST', 'owner/whatsapp/llamada/llamar', owner, { chat: mary[0].id, video: true });
    assert.equal(vl.video, true); assert.deepEqual(opcionesLlamada, { video: true });
    llamadaFalsa.emit('stateChange', {}, { status: 'active' });
    const ctrlV = new AbortController();
    const pant = await fetch(url('wa-video/C5'), { headers: { Authorization: 'Bearer ' + owner.token }, signal: ctrlV.signal });
    assert.equal(pant.status, 200);
    assert.ok(llamadaFalsa.claves >= 1, 'pide un cuadro clave al abrir la pantalla');
    const lectorV = pant.body.getReader();
    llamadaFalsa.videoReceiver.emit('frame', { data: new Uint8Array([7, 7]), keyframe: false, orientation: 0 });   // (sin clave: no sirve aún)
    llamadaFalsa.videoReceiver.emit('frame', { data: new Uint8Array([5, 6, 7]), keyframe: true, orientation: 90 });
    let recibido = [];
    while (recibido.length < 9) recibido.push(...(await lectorV.read()).value);
    assert.deepEqual(recibido, [0, 0, 0, 3, 1, 1, 5, 6, 7], 'el video de la otra persona llega con su giro');
    const camV = [];
    camFalsa.on('data', (d) => camV.push(...d));
    await fetch(url('wa-video/C5'), { method: 'POST', body: Buffer.concat([cuadro([1, 1], 0, false), cuadro([2, 2, 2], 0, true), cuadro([3], 0, false)]), headers: { Authorization: 'Bearer ' + owner.token } });
    assert.deepEqual(camV, [2, 2, 2, 3], 'mi cámara llega a WhatsApp desde el primer cuadro clave');
    assert.equal((await fetch(url('wa-video/C5'), { headers: { Authorization: 'Bearer ' + otro.token } })).status, 403);
    await pedir('POST', 'owner/whatsapp/llamada/camara', owner, { id: 'C5', encendida: false });
    assert.equal(llamadaFalsa.camara, false);
    await pedir('POST', 'owner/whatsapp/llamada/colgar', owner, { id: 'C5' });
    ctrlV.abort();
    assert.match(await ultimoTexto(), /^📹 Videollamada de WhatsApp · 0:0\d$/);
    // Videollamada que entra: se puede contestar con video
    let aceptadaCon;
    gestor.emit('incoming', { id: 'C6', isGroup: false, isVideo: true, accept: async (o) => { aceptadaCon = o; return nuevaLlamadaFalsa('C6'); } });
    falso.ev.emit('call', [{ id: 'C6', from: '573204215813@s.whatsapp.net', status: 'offer', isVideo: true, offline: false }]);
    assert.equal((await pedir('POST', 'owner/whatsapp/llamada/contestar', owner, { id: 'C6' })).video, true);
    assert.deepEqual(aceptadaCon, { video: true });
    await pedir('POST', 'owner/whatsapp/llamada/colgar', owner, { id: 'C6' });

    // 🔌 Desvinculado: no deja mandar (y no guarda el mensaje); los chats quedan como historial
    await pedir('POST', 'owner/whatsapp/desvincular', owner, {});
    assert.equal((await pedir('GET', 'owner/whatsapp', owner)).estado, 'sin_vincular');
    await pedir('POST', `chats/${laura.id}/mensajes`, owner, { texto: 'hola' }, 409);
    assert.equal((await pedir('GET', 'chats', owner)).chats.length, 4, 'los chats se quedan como historial');
    // 🛡️ Máx. 3 códigos por hora (ya se pidió 1)
    for (let i = 0; i < 2; i++) { await pedir('POST', 'owner/whatsapp/vincular', owner, { numero: '573009998877' }); await pedir('POST', 'owner/whatsapp/desvincular', owner, {}); }
    await pedir('POST', 'owner/whatsapp/vincular', owner, { numero: '573009998877' }, 429);

    // 🧹 Borrar los chats de WhatsApp que quedaron: solo esos, con sus fotos; los de AsunaChat siguen
    const propio = (await pedir('POST', 'grupos', owner, { nombre: 'Mío' })).chat;
    await pedir('POST', `chats/${propio.id}/mensajes`, owner, { texto: 'me quedo' });
    const { DatabaseSync } = require('node:sqlite');
    const base = new DatabaseSync(path.join(process.env.DATOS, fs.readdirSync(process.env.DATOS).find(f => f.endsWith('.db'))));
    t.after(() => base.close());
    const uno = (sql, ...p) => base.prepare(sql).get(...p);
    const fotoWa = uno('SELECT m.foto FROM mensajes m JOIN chats c ON c.id = m.chat_id WHERE c.wa_jid IS NOT NULL AND m.foto IS NOT NULL AND COALESCE(m.sticker, 0) = 0').foto;
    const hayFoto = () => fs.existsSync(path.join(process.env.DATOS, 'fotos', fotoWa));
    assert.ok(hayFoto());
    const topeMensaje = uno('SELECT MAX(id) n FROM mensajes').n;
    await pedir('POST', 'owner/whatsapp/borrar-chats', otro, {}, 403);
    assert.equal((await pedir('POST', 'owner/whatsapp/borrar-chats', owner, {})).borrados, 4);
    assert.deepEqual((await pedir('GET', 'chats', owner)).chats.map(c => c.id), [propio.id]);
    assert.equal((await pedir('GET', 'owner/whatsapp', owner)).chats, 0);
    assert.equal(uno('SELECT COUNT(*) n FROM mensajes m LEFT JOIN chats c ON c.id = m.chat_id WHERE c.id IS NULL OR c.wa_jid IS NOT NULL').n, 0);
    assert.equal(uno("SELECT COUNT(*) n FROM wa_ids WHERE jid != 'status@broadcast'").n, 0);
    await pausa(100);
    assert.ok(!hayFoto(), 'la foto se borró del disco');
    assert.ok((await pedir('POST', `chats/${propio.id}/mensajes`, owner, { texto: 'sigo' })).mensaje.id > topeMensaje, 'los números de mensaje no se repiten');

    // 💬 Los chats propios de AsunaChat siguen igual (y no pasan por WhatsApp)
    const antes = enviados.length;
    const g = await pedir('POST', 'grupos', otro, { nombre: 'Amigos' });
    const hola = (await pedir('POST', `chats/${g.chat.id}/mensajes`, otro, { texto: 'hola amigos' })).mensaje;
    assert.equal(enviados.length, antes);

    // 🛡️ Mensaje eliminado en AsunaChat: solo el owner puede ver qué decía
    await pedir('POST', `mensajes/${hola.id}/borrar`, otro, {});
    await pedir('GET', `owner/borrado/${hola.id}`, otro, undefined, 403);
    assert.equal((await pedir('GET', `owner/borrado/${hola.id}`, owner)).texto, 'hola amigos');
});

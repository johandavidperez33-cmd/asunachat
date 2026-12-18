// ==========================================
// 📱 WhatsApp vinculado (solo el Owner) — "una segunda puerta" de AsunaChat
// El Owner vincula SU WhatsApp con un código (WhatsApp › Dispositivos vinculados › Vincular con número de teléfono)
// y cada chat de WhatsApp se vuelve un chat NORMAL de AsunaChat: sale en su lista, con burbujas, fotos, audios,
// videos, stickers, documentos, respuestas, reacciones, borrados y notificaciones, como cualquier otro chat.
//
// Cómo encaja (sin cambiar la app):
// - Cada persona de WhatsApp es una cuenta "de WhatsApp" dentro de AsunaChat (usuarios.wa_jid). Nadie puede
//   entrar con ella, no sale en búsquedas y solo la ve el Owner.
// - Cada chat de WhatsApp (privado o grupo) es un chat de AsunaChat con chats.wa_jid. Lo que el Owner escribe
//   ahí se manda también a WhatsApp; lo que llega de WhatsApp se guarda como un mensaje más.
// - tabla wa_ids: une el id de cada mensaje de WhatsApp con el de AsunaChat (para no repetir, responder,
//   reaccionar, borrar y marcar leído).
//
// - Usa Baileys (paquete "baileys", en servidor/package.json). Si no está instalado, lo demás sigue igual.
// - Se ve como "Chrome (Windows)", igual que un WhatsApp Web. NO trae el historial: solo lo nuevo.
// - 🛡️ Para bajar el riesgo de bloqueo (baja el riesgo, no lo elimina):
//   · Nada responde solo: cada mensaje lo escribe el Owner. Solo se escribe en chats que ya existen (sin escribir a desconocidos).
//   · Se ve como WhatsApp Web (Chrome en Windows) con la versión de WhatsApp Web de hoy, y no marca "en línea".
//   · "escribiendo…" o "grabando…" y una pausa corta antes de mandar; como mucho 20 envíos por minuto.
//   · Sin historial. Fotos de perfil y nombres de grupo: una consulta a la vez, con pausa, y una sola vez.
//   · Una sola sesión: reconexión suave (5 s, 10 s… hasta 5 min, con algo de azar) y máx. 3 códigos por hora.
// ==========================================
const fs = require('fs');
const os = require('os');
const path = require('path');
const crypto = require('crypto');
const { execFile } = require('child_process');

let ctx = null;              // lo que presta servidor.js (ver iniciar)
let baileys = null;          // el paquete, cargado al primer uso
let sock = null;
let generacion = 0;          // cada socket nuevo tiene su número: los eventos de uno viejo se ignoran
let estado = 'sin_vincular'; // sin_vincular · esperando_codigo · conectando · conectado · desconectado
let numeroPropio = null;
let codigoActual = null;
let venceCodigo = 0;
let esperaReconexion = 5000;
const pedidosCodigo = [];   // 🛡️ horas de los últimos códigos pedidos (máx. 3 por hora)
let temporizador = null;
const envios = [];           // horas de los últimos envíos (freno de 20 por minuto)
const POR_MINUTO = 20;
const MAX_MEDIA = 50 * 1024 * 1024;
const carpeta = () => path.join(ctx.DATOS, 'whatsapp', 'sesion');
const q = (sql) => ctx.db.prepare(sql);
const espera = (ms) => new Promise(r => setTimeout(r, ms));
const silencio = { level: 'silent', child() { return this; }, trace() { }, debug() { }, info() { }, warn() { }, error() { }, fatal() { } };

/** Carga Baileys sin romper el servidor si no está instalado. Se puede cambiar en las pruebas. */
let cargar = async () => {
    const m = await import('baileys');
    return { ...m, makeWASocket: m.makeWASocket || m.default };
};
/** Bajar el archivo de un mensaje de WhatsApp (se puede cambiar en las pruebas). */
let bajarMedia = (m) => baileys.downloadMediaMessage(m, 'buffer', {}, { logger: silencio, reuploadRequest: sock?.updateMediaMessage });

function iniciar(c) {
    ctx = c;
    for (const [tabla, col] of [['usuarios', 'wa_jid TEXT'], ['chats', 'wa_jid TEXT']]) {
        try { ctx.db.exec(`ALTER TABLE ${tabla} ADD COLUMN ${col}`); } catch { /* ya existía */ }
    }
    ctx.db.exec(`
CREATE UNIQUE INDEX IF NOT EXISTS usuarios_wa ON usuarios(wa_jid) WHERE wa_jid IS NOT NULL;
CREATE UNIQUE INDEX IF NOT EXISTS chats_wa ON chats(wa_jid) WHERE wa_jid IS NOT NULL;
CREATE TABLE IF NOT EXISTS wa_ids (
  jid TEXT NOT NULL, wa_id TEXT NOT NULL, mensaje_id INTEGER, clave TEXT, texto TEXT,
  yo INTEGER NOT NULL DEFAULT 0, leido INTEGER NOT NULL DEFAULT 0, PRIMARY KEY (jid, wa_id));
CREATE INDEX IF NOT EXISTS idx_wa_ids_mensaje ON wa_ids(mensaje_id);`);
    // Si ya estaba vinculado, se vuelve a conectar solo al arrancar el servidor
    if (fs.existsSync(path.join(carpeta(), 'creds.json'))) conectar().catch(e => console.log('[WhatsApp] No se pudo conectar:', e.message));
}

// ---------- 🔌 Conexión ----------
async function conectar(numeroParaCodigo = null) {
    baileys = baileys || await cargar();
    const { makeWASocket, useMultiFileAuthState, Browsers, DisconnectReason } = baileys;
    const mia = ++generacion;
    try { sock?.end?.(undefined); } catch { }
    fs.mkdirSync(carpeta(), { recursive: true });
    const { state, saveCreds } = await useMultiFileAuthState(carpeta());
    // 🛡️ La versión de WhatsApp Web de hoy (una versión vieja llama la atención). Si no se puede saber, la de Baileys.
    let version;
    try { const v = await Promise.race([baileys.fetchLatestWaWebVersion?.({}), espera(8000)]); if (v?.version) version = v.version; } catch { }
    const s = makeWASocket({
        ...(version ? { version } : {}),
        auth: state,
        browser: Browsers.windows('Chrome'),       // 🖥️ se ve como WhatsApp Web en Chrome
        logger: silencio,
        markOnlineOnConnect: false,                 // 📳 el celular sigue recibiendo notificaciones
        syncFullHistory: false,                     // 🚫 sin historial
        shouldSyncHistoryMessage: () => false,
        getMessage: async (k) => {                  // para reenviar un mensaje si WhatsApp lo pide
            const m = q('SELECT texto FROM wa_ids WHERE wa_id = ? AND yo = 1').get(k.id);
            return m?.texto ? { conversation: m.texto } : undefined;
        },
    });
    sock = s;
    estado = numeroParaCodigo ? 'esperando_codigo' : 'conectando';
    s.ev.on('creds.update', saveCreds);

    let pedido = null;
    const codigo = numeroParaCodigo ? new Promise((ok, mal) => { pedido = { ok, mal }; setTimeout(() => mal(new Error('WhatsApp no respondió, intenta otra vez')), 25000); }) : null;

    s.ev.on('connection.update', async (u) => {
        if (mia !== generacion) return;
        // 🔢 WhatsApp está listo para vincular: se pide el código de 8 letras
        if (u.qr && pedido) {
            const p = pedido; pedido = null;
            try {
                codigoActual = await s.requestPairingCode(numeroParaCodigo);
                venceCodigo = Date.now() + 3 * 60_000;
                p.ok(codigoActual);
            } catch (e) { p.mal(e); }
        }
        if (u.connection === 'open') {
            estado = 'conectado'; esperaReconexion = 5000; codigoActual = null;
            numeroPropio = String(s.user?.id || '').split(':')[0].split('@')[0] || null;
            avisarOwner({ tipo: 'whatsapp_estado', estado });
        }
        if (u.connection === 'close') {
            const motivo = u.lastDisconnect?.error?.output?.statusCode;
            const vinculado = !!state.creds.account;
            if (motivo === DisconnectReason.loggedOut || (!vinculado && motivo !== DisconnectReason.restartRequired)) {
                // Cerraron la sesión desde el celular, o venció el código sin vincular
                borrarSesion();
                estado = 'sin_vincular'; codigoActual = null;
                avisarOwner({ tipo: 'whatsapp_estado', estado });
                return;
            }
            estado = 'desconectado';
            avisarOwner({ tipo: 'whatsapp_estado', estado });
            clearTimeout(temporizador);
            // 🛡️ Reconexión suave: espera creciente (5 s, 10 s… hasta 5 min) y un poco al azar, como un navegador de verdad
            const t = motivo === DisconnectReason.restartRequired ? 500 : esperaReconexion + crypto.randomInt(0, 3000);
            esperaReconexion = Math.min(esperaReconexion * 2, 5 * 60_000);
            temporizador = setTimeout(() => { if (mia === generacion) conectar().catch(e => console.log('[WhatsApp] Reconexión falló:', e.message)); }, t);
        }
    });

    // 📥 Mensajes en orden (uno detrás de otro, aunque bajar una foto tarde)
    let fila = Promise.resolve();
    s.ev.on('messages.upsert', ({ messages }) => {
        if (mia !== generacion) return;
        for (const m of messages || []) fila = fila.then(() => alLlegar(m)).catch(e => console.log('[WhatsApp] Mensaje no guardado:', e.message));
    });
    return codigo;
}

function borrarSesion() {
    try { fs.rmSync(carpeta(), { recursive: true, force: true }); } catch { }
}
function avisarOwner(evento) { const id = ctx.idDueno(); if (id) ctx.avisar(id, evento); }

// ---------- 👤 Personas y chats de WhatsApp dentro de AsunaChat ----------
const esPersona = (j) => /@(s\.whatsapp\.net|lid)$/.test(j || '');
const esGrupo = (j) => /@g\.us$/.test(j || '');
const numeroDe = (j) => (String(j || '').endsWith('@s.whatsapp.net') ? String(j).split('@')[0].split(':')[0] : null);
const normal = (j) => (baileys?.jidNormalizedUser ? baileys.jidNormalizedUser(j) : String(j || '').replace(/:\d+@/, '@'));
/** Con número de teléfono cuando se conoce (así la misma persona no sale dos veces). */
const conNumero = (j, alt) => normal(alt && String(alt).endsWith('@s.whatsapp.net') ? alt : j);

/** La cuenta "de WhatsApp" de una persona (se crea la primera vez). */
function persona(jid, nombre) {
    const u = q('SELECT id, nombre FROM usuarios WHERE wa_jid = ?').get(jid);
    const num = numeroDe(jid);
    if (u) {
        if (nombre && nombre !== u.nombre) q('UPDATE usuarios SET nombre = ? WHERE id = ?').run(String(nombre).slice(0, 60), u.id);
        return u.id;
    }
    let usuario = 'wa' + (num || crypto.createHash('sha1').update(jid).digest('hex').slice(0, 14));
    while (q('SELECT 1 FROM usuarios WHERE usuario = ?').get(usuario)) usuario = usuario.slice(0, 16) + crypto.randomInt(1000, 9999);
    const r = q('INSERT INTO usuarios (usuario, nombre, clave, creado, wa_jid) VALUES (?,?,?,?,?)')
        .run(usuario, String(nombre || (num ? '+' + num : 'WhatsApp')).slice(0, 60), ctx.cifrarClave(crypto.randomBytes(24).toString('hex')), Date.now(), jid);
    fotoDePerfil(jid, (foto) => q('UPDATE usuarios SET foto = ? WHERE id = ?').run(foto, r.lastInsertRowid));
    return Number(r.lastInsertRowid);
}

/** El chat de AsunaChat de un chat de WhatsApp (se crea la primera vez). */
function chatDe(jid, otroId) {
    const c = q('SELECT * FROM chats WHERE wa_jid = ?').get(jid);
    if (c) return c;
    const dueno = ctx.idDueno(), ahora = Date.now();
    let id;
    if (esGrupo(jid)) {
        id = q("INSERT INTO chats (tipo, nombre, creado_por, creado, wa_jid) VALUES ('grupo', ?, ?, ?, ?)").run('Grupo de WhatsApp', dueno, ahora, jid).lastInsertRowid;
        q("INSERT INTO miembros (chat_id, usuario_id, rol, unido) VALUES (?, ?, 'admin', ?)").run(id, dueno, ahora);
        datosDelGrupo(jid, id);
    } else {
        const clave = [dueno, otroId].sort((a, b) => a - b).join('-');
        id = q("INSERT INTO chats (tipo, clave_privado, creado_por, creado, wa_jid) VALUES ('privado', ?, ?, ?, ?)").run(clave, dueno, ahora, jid).lastInsertRowid;
        for (const uid of [dueno, otroId]) q('INSERT INTO miembros (chat_id, usuario_id, unido) VALUES (?,?,?)').run(id, uid, ahora);
    }
    ctx.avisar(dueno, { tipo: 'chat', chat: Number(id) });
    return q('SELECT * FROM chats WHERE id = ?').get(id);
}

function datosDelGrupo(jid, chatId) { enFila(() => datosDelGrupoAhora(jid, chatId)); }
async function datosDelGrupoAhora(jid, chatId) {
    try {
        const g = await sock.groupMetadata(jid);
        if (g?.subject) q('UPDATE chats SET nombre = ?, descripcion = ? WHERE id = ?').run(g.subject.slice(0, 80), String(g.desc || '').slice(0, 500), chatId);
        ctx.avisar(ctx.idDueno(), { tipo: 'chat', chat: chatId });
    } catch { }
    fotoDePerfil(jid, (foto) => { q('UPDATE chats SET foto = ? WHERE id = ?').run(foto, chatId); ctx.avisar(ctx.idDueno(), { tipo: 'chat', chat: chatId }); });
}

// 🛡️ Consultas a WhatsApp (fotos de perfil, nombre de grupos) de a una y con pausa de 3 s: nunca muchas juntas
let filaConsultas = Promise.resolve();
let PAUSA_CONSULTAS = 3000;
const enFila = (f) => (filaConsultas = filaConsultas.then(async () => { try { await f(); } catch { } await espera(PAUSA_CONSULTAS); }));

function fotoDePerfil(jid, poner) { enFila(() => fotoDePerfilAhora(jid, poner)); }
async function fotoDePerfilAhora(jid, poner) {
    try {
        const url = await sock?.profilePictureUrl?.(jid, 'image');
        if (!url) return;
        const r = await fetch(url, { signal: AbortSignal.timeout(15000) });
        if (!r.ok) return;
        poner(ctx.guardarFoto(Buffer.from(await r.arrayBuffer()).toString('base64')));
    } catch { /* sin foto o privada */ }
}

// ---------- 📥 Lo que llega de WhatsApp (o lo que el Owner manda desde su celular) ----------
function desenvolver(msg) {
    if (baileys?.normalizeMessageContent) return baileys.normalizeMessageContent(msg) || {};
    let m = msg || {};
    for (let i = 0; i < 4; i++) {
        const d = m.ephemeralMessage || m.viewOnceMessage || m.viewOnceMessageV2 || m.viewOnceMessageV2Extension || m.documentWithCaptionMessage || m.editedMessage;
        if (!d?.message) break;
        m = d.message;
    }
    return m;
}

async function alLlegar(m) {
    const key = m.key || {};
    const jid = conNumero(key.remoteJid, key.remoteJidAlt);
    if (!esPersona(jid) && !esGrupo(jid)) return;      // sin estados, canales ni listas de difusión
    const c = desenvolver(m.message);
    const yo = !!key.fromMe;
    const grupo = esGrupo(jid);
    const autorJid = yo ? null : (grupo ? conNumero(key.participant, key.participantAlt) : jid);
    const autorId = () => (yo ? ctx.idDueno() : persona(autorJid, m.pushName));

    // 🗑️ "Eliminar para todos"
    if (c.protocolMessage?.type === 0) {
        const fila = q('SELECT mensaje_id FROM wa_ids WHERE jid = ? AND wa_id = ?').get(jid, c.protocolMessage.key?.id);
        const msj = fila?.mensaje_id && q('SELECT * FROM mensajes WHERE id = ?').get(fila.mensaje_id);
        if (msj && !msj.borrado) {
            q('UPDATE mensajes SET borrado = 1, menciones = NULL, texto = NULL, foto = NULL, archivo = NULL WHERE id = ?').run(msj.id);
            ctx.avisarChat(msj.chat_id, { tipo: 'borrado', chat: msj.chat_id, id: msj.id });
        }
        return;
    }
    // ✏️ Editado
    if (c.protocolMessage?.type === 14 && c.protocolMessage.editedMessage) {
        const fila = q('SELECT mensaje_id FROM wa_ids WHERE jid = ? AND wa_id = ?').get(jid, c.protocolMessage.key?.id);
        const nuevo = textoDe(desenvolver(c.protocolMessage.editedMessage));
        if (fila?.mensaje_id && nuevo) {
            q('UPDATE mensajes SET texto = ?, editado = ? WHERE id = ?').run(nuevo, Date.now(), fila.mensaje_id);
            const chatId = q('SELECT chat_id FROM mensajes WHERE id = ?').get(fila.mensaje_id)?.chat_id;
            if (chatId) ctx.avisarChat(chatId, { tipo: 'editado', chat: chatId, mensaje: ctx.mensajeParaApp(q('SELECT * FROM mensajes WHERE id = ?').get(fila.mensaje_id)) });
        }
        return;
    }
    // 😀 Reacción
    if (c.reactionMessage) {
        const fila = q('SELECT mensaje_id FROM wa_ids WHERE jid = ? AND wa_id = ?').get(jid, c.reactionMessage.key?.id);
        const msj = fila?.mensaje_id && q('SELECT chat_id FROM mensajes WHERE id = ?').get(fila.mensaje_id);
        if (!msj) return;
        const uid = autorId();
        if (grupo && !yo) q("INSERT OR IGNORE INTO miembros (chat_id, usuario_id, unido) VALUES (?,?,?)").run(msj.chat_id, uid, Date.now());
        const emoji = String(c.reactionMessage.text || '').slice(0, 16);
        if (emoji) q('INSERT OR REPLACE INTO reacciones (mensaje_id, usuario_id, emoji) VALUES (?,?,?)').run(fila.mensaje_id, uid, emoji);
        else q('DELETE FROM reacciones WHERE mensaje_id = ? AND usuario_id = ?').run(fila.mensaje_id, uid);
        ctx.avisarChat(msj.chat_id, { tipo: 'reaccion', chat: msj.chat_id, id: fila.mensaje_id, reacciones: ctx.reaccionesDe(fila.mensaje_id) });
        return;
    }

    const contenido = await contenidoDe(m, c);
    if (!contenido) return;   // avisos internos, encuestas que no entendemos, etc.
    // Se aparta el id ANTES de guardar: así un mensaje que llega dos veces (o el que yo mismo mandé) no se repite
    const reserva = q('INSERT OR IGNORE INTO wa_ids (jid, wa_id, clave, yo, leido) VALUES (?,?,?,?,?)').run(jid, String(key.id), JSON.stringify(key), yo ? 1 : 0, yo ? 1 : 0);
    if (!reserva.changes) return;

    const uid = autorId();
    const chat = chatDe(jid, grupo ? null : (yo ? persona(jid, null) : uid));
    // Si el Owner había salido del chat o lo vació, vuelve a entrar (como en WhatsApp: llega un mensaje y reaparece)
    q("INSERT OR IGNORE INTO miembros (chat_id, usuario_id, rol, unido) VALUES (?, ?, ?, ?)").run(chat.id, ctx.idDueno(), grupo ? 'admin' : 'miembro', Date.now());
    if (grupo && !yo) q("INSERT OR IGNORE INTO miembros (chat_id, usuario_id, unido) VALUES (?,?,?)").run(chat.id, uid, Date.now());
    const citado = (c.extendedTextMessage || c.imageMessage || c.videoMessage || c.audioMessage || c.documentMessage || c.stickerMessage)?.contextInfo?.stanzaId;
    const respondeA = citado ? q('SELECT mensaje_id FROM wa_ids WHERE jid = ? AND wa_id = ?').get(jid, citado)?.mensaje_id || null : null;
    const msj = ctx.guardarMensaje(chat.id, uid, contenido.texto || '', contenido.foto || null, 0, respondeA, contenido.arch || null, contenido.sticker ? 1 : 0);
    q('UPDATE wa_ids SET mensaje_id = ?, texto = ? WHERE jid = ? AND wa_id = ?').run(msj.id, contenido.texto || null, jid, String(key.id));
    if (yo) {   // lo mandé desde el celular: para AsunaChat también queda leído
        q('UPDATE miembros SET leido = ? WHERE chat_id = ? AND usuario_id = ?').run(msj.id, chat.id, uid);
        q('UPDATE wa_ids SET leido = 1 WHERE jid = ?').run(jid);
    }
}

/** Texto de los tipos que no son archivo. null = no se muestra. */
function textoDe(c) {
    if (c.conversation) return c.conversation;
    if (c.extendedTextMessage?.text) return c.extendedTextMessage.text;
    if (c.locationMessage || c.liveLocationMessage) {
        const l = c.locationMessage || c.liveLocationMessage;
        return `📍 Ubicación${l.name ? ': ' + l.name : ''}\nhttps://maps.google.com/?q=${l.degreesLatitude},${l.degreesLongitude}`;
    }
    if (c.contactMessage) return '👤 Contacto: ' + (c.contactMessage.displayName || '');
    if (c.contactsArrayMessage) return '👥 Contactos: ' + (c.contactsArrayMessage.contacts || []).map(x => x.displayName).join(', ');
    const enc = c.pollCreationMessage || c.pollCreationMessageV2 || c.pollCreationMessageV3;
    if (enc) return '📊 ' + (enc.name || 'Encuesta') + '\n' + (enc.options || []).map(o => '• ' + o.optionName).join('\n');
    return null;
}

/** Lo que se guarda en AsunaChat: texto, foto (también stickers) o archivo (video, audio, nota de voz, documento). */
async function contenidoDe(m, c) {
    const t = textoDe(c);
    if (t != null) return { texto: t };
    const medio = c.imageMessage || c.stickerMessage || c.videoMessage || c.audioMessage || c.documentMessage;
    if (!medio) return null;
    const etiqueta = c.imageMessage ? '📷 Foto' : c.stickerMessage ? '🌟 Sticker' : c.videoMessage ? '🎥 Video' : c.audioMessage ? (c.audioMessage.ptt ? '🎤 Nota de voz' : '🎵 Audio') : '📄 ' + (c.documentMessage.fileName || 'Documento');
    const leyenda = medio.caption || '';
    if (Number(medio.fileLength) > MAX_MEDIA) return { texto: `${etiqueta} (muy pesado para AsunaChat, míralo en WhatsApp)${leyenda ? '\n' + leyenda : ''}` };
    let datos;
    try { datos = await bajarMedia(m); } catch { return { texto: `${etiqueta} (no se pudo bajar)${leyenda ? '\n' + leyenda : ''}` }; }
    if (c.imageMessage || c.stickerMessage) {
        try { return { texto: leyenda, foto: ctx.guardarFoto(datos.toString('base64')), sticker: !!c.stickerMessage }; }
        catch { return { texto: etiqueta + (leyenda ? '\n' + leyenda : '') }; }
    }
    let mime = medio.mimetype || 'application/octet-stream';
    let tipo = c.videoMessage ? 'video' : c.audioMessage ? (c.audioMessage.ptt ? 'voz' : 'audio') : 'documento';
    let nombre = c.documentMessage?.fileName || (tipo === 'video' ? 'video.mp4' : 'audio.ogg');
    // 🎤 Las notas de voz de WhatsApp vienen en OGG: se pasan a M4A, como las graba AsunaChat (suenan en todos los celulares)
    if (c.audioMessage && /ogg|opus/.test(mime)) {
        const m4a = await convertir(datos, ['-c:a', 'aac', '-b:a', '64k', '-f', 'ipod'], 'm4a');
        if (m4a) { datos = m4a; mime = 'audio/mp4'; nombre = tipo === 'voz' ? 'voz.m4a' : 'audio.m4a'; }
    }
    return { texto: leyenda, arch: guardarArchivo(datos, nombre, mime, tipo) };
}

function guardarArchivo(datos, nombre, mime, tipo) {
    const limpio = String(nombre).replace(/[\\/\0]/g, '_').slice(0, 120);
    const ext = (limpio.match(/\.([A-Za-z0-9]{1,8})$/) || [, 'bin'])[1].toLowerCase();
    const url = crypto.randomBytes(18).toString('base64url') + '.' + ext;
    fs.writeFileSync(path.join(ctx.ARCHIVOS, url), datos);
    return { url, nombre: limpio, mime: String(mime).slice(0, 100), tipo, tam: datos.length };
}

/** Convierte audio con ffmpeg (archivo temporal de entrada y salida). null si falla. */
function convertir(datos, args, ext) {
    const base = path.join(os.tmpdir(), 'wa-' + crypto.randomBytes(8).toString('hex'));
    const entrada = base + '.in', salida = base + '.' + ext;
    return new Promise((ok) => {
        try { fs.writeFileSync(entrada, datos); } catch { return ok(null); }
        execFile('ffmpeg', ['-v', 'error', '-y', '-i', entrada, '-vn', '-ac', '1', ...args, salida], { timeout: 60000 }, (e) => {
            let r = null;
            try { if (!e) r = fs.readFileSync(salida); } catch { }
            fs.rm(entrada, { force: true }, () => {}); fs.rm(salida, { force: true }, () => {});
            ok(r && r.length ? r : null);
        });
    });
}

// ---------- 📤 Lo que el Owner escribe en un chat de WhatsApp dentro de AsunaChat ----------
/** Antes de guardar el mensaje: ¿se puede mandar a WhatsApp ahora? (si no, ni se guarda). */
function antesDeEnviar(chat, yo) {
    if (yo.id !== ctx.idDueno()) ctx.falla(403, 'Este chat es del WhatsApp del Owner');
    if (estado !== 'conectado' || !sock) ctx.falla(409, 'WhatsApp no está conectado. Revísalo en el panel 👑 › Mi WhatsApp');
    const ahora = Date.now();
    while (envios.length && ahora - envios[0] > 60_000) envios.shift();
    if (envios.length >= POR_MINUTO) ctx.falla(429, 'Vas muy rápido: espera un minuto (así WhatsApp no bloquea el número)');
    envios.push(ahora);
}

/** Después de guardar: se manda a WhatsApp sin hacer esperar a la app. Si falla, queda un aviso en el chat. */
function reenviar(chat, m) {
    enviarAWhatsApp(chat, m).catch(e => {
        console.log('[WhatsApp] No se pudo enviar:', e.message);
        try { ctx.avisoSistema(chat.id, '⚠️ Ese mensaje no se pudo mandar a WhatsApp: ' + e.message); } catch { }
    });
}

async function enviarAWhatsApp(chat, m) {
    const jid = chat.wa_jid, texto = m.texto || '';
    let contenido;
    if (m.foto) {
        const datos = fs.readFileSync(path.join(ctx.FOTOS, m.foto));
        contenido = m.sticker ? { sticker: datos } : { image: datos, caption: texto || undefined };
    } else if (m.archivo) {
        let datos = fs.readFileSync(path.join(ctx.ARCHIVOS, m.archivo.url));
        const mime = m.archivo.mime || 'application/octet-stream';
        if (m.archivo.tipo === 'voz') {
            // 🎤 WhatsApp quiere las notas de voz en OGG/Opus
            const ogg = await convertir(datos, ['-c:a', 'libopus', '-b:a', '32k', '-f', 'ogg'], 'ogg');
            contenido = ogg ? { audio: ogg, ptt: true, mimetype: 'audio/ogg; codecs=opus' } : { audio: datos, ptt: true, mimetype: mime };
        } else if (m.archivo.tipo === 'audio') contenido = { audio: datos, mimetype: mime };
        else if (m.archivo.tipo === 'video') contenido = { video: datos, caption: texto || undefined, mimetype: mime };
        else contenido = { document: datos, fileName: m.archivo.nombre, mimetype: mime, caption: texto || undefined };
    } else contenido = { text: texto };

    const opciones = {};
    const citado = m.responde?.id && q('SELECT clave, texto FROM wa_ids WHERE mensaje_id = ?').get(m.responde.id);
    if (citado?.clave) opciones.quoted = { key: JSON.parse(citado.clave), message: { conversation: citado.texto || '' } };
    // El id se aparta antes: cuando WhatsApp devuelva este mismo mensaje, no se repite
    const id = baileys.generateMessageIDV2 ? baileys.generateMessageIDV2(sock.user?.id) : crypto.randomBytes(10).toString('hex').toUpperCase();
    opciones.messageId = id;
    q('INSERT OR IGNORE INTO wa_ids (jid, wa_id, mensaje_id, clave, texto, yo, leido) VALUES (?,?,?,?,?,1,1)')
        .run(jid, id, m.id, JSON.stringify({ remoteJid: jid, fromMe: true, id }), texto || null);

    // ✍️ Como una persona: "escribiendo…" y una pausa corta según lo largo del mensaje
    const voz = m.archivo?.tipo === 'voz';
    try { await sock.sendPresenceUpdate(voz ? 'recording' : 'composing', jid); } catch { }
    await espera(Math.min(600 + texto.length * 25, 2500));
    const enviado = await sock.sendMessage(jid, contenido, opciones);
    try { await sock.sendPresenceUpdate('paused', jid); } catch { }
    if (enviado?.key?.id && enviado.key.id !== id)   // por si WhatsApp le puso otro id
        q('INSERT OR IGNORE INTO wa_ids (jid, wa_id, mensaje_id, clave, texto, yo, leido) VALUES (?,?,?,?,?,1,1)').run(jid, enviado.key.id, m.id, JSON.stringify(enviado.key), texto || null);
}

/** 👀 El Owner abrió el chat en AsunaChat: en WhatsApp también queda leído (palomitas azules, como WhatsApp Web). */
function leido(chat) {
    const sinLeer = q('SELECT clave FROM wa_ids WHERE jid = ? AND yo = 0 AND leido = 0 AND clave IS NOT NULL ORDER BY rowid DESC LIMIT 30').all(chat.wa_jid);
    q('UPDATE wa_ids SET leido = 1 WHERE jid = ? AND leido = 0').run(chat.wa_jid);
    if (sinLeer.length && estado === 'conectado') sock.readMessages(sinLeer.map(x => JSON.parse(x.clave))).catch(() => {});
}

/** 😀 Reacción puesta o quitada desde AsunaChat. */
function reaccion(msj, emoji) {
    const chat = q('SELECT wa_jid FROM chats WHERE id = ?').get(msj.chat_id);
    const fila = chat?.wa_jid && q('SELECT clave FROM wa_ids WHERE mensaje_id = ?').get(msj.id);
    if (!fila?.clave || estado !== 'conectado') return;
    sock.sendMessage(chat.wa_jid, { react: { text: emoji && !emoji.startsWith('sticker:') ? emoji : '', key: JSON.parse(fila.clave) } }).catch(() => {});
}

/** 🗑️ Borrado para todos desde AsunaChat (solo mis mensajes: en WhatsApp no se puede borrar el de otro). */
function borrado(msj) {
    const chat = q('SELECT wa_jid FROM chats WHERE id = ?').get(msj.chat_id);
    const fila = chat?.wa_jid && q('SELECT clave, yo FROM wa_ids WHERE mensaje_id = ?').get(msj.id);
    if (!fila?.clave || !fila.yo || estado !== 'conectado') return;
    sock.sendMessage(chat.wa_jid, { delete: JSON.parse(fila.clave) }).catch(() => {});
}

/** ✏️ Editado desde AsunaChat. */
function editado(msj, texto) {
    const chat = q('SELECT wa_jid FROM chats WHERE id = ?').get(msj.chat_id);
    const fila = chat?.wa_jid && q('SELECT clave, yo FROM wa_ids WHERE mensaje_id = ?').get(msj.id);
    if (!fila?.clave || !fila.yo || estado !== 'conectado') return;
    q('UPDATE wa_ids SET texto = ? WHERE mensaje_id = ?').run(texto, msj.id);
    sock.sendMessage(chat.wa_jid, { text: texto, edit: JSON.parse(fila.clave) }).catch(() => {});
}

// ---------- 🌐 Rutas del panel 👑 › Mi WhatsApp (solo el Owner) ----------
function rutas(ruta, soloOwner) {
    ruta('GET', '/api/owner/whatsapp', async ({ yo }) => {
        soloOwner(yo);
        let instalado = !!baileys;
        if (!instalado) { try { baileys = await cargar(); instalado = true; } catch { } }
        if (codigoActual && venceCodigo < Date.now()) codigoActual = null;
        const chats = q('SELECT COUNT(*) n FROM chats WHERE wa_jid IS NOT NULL').get().n;
        return { instalado, estado, numero: numeroPropio ? '+' + numeroPropio : null, codigo: estado === 'esperando_codigo' ? codigoActual : null, chats };
    });

    ruta('POST', '/api/owner/whatsapp/vincular', async ({ yo, cuerpo }) => {
        soloOwner(yo);
        const numero = String(cuerpo.numero ?? '').replace(/\D/g, '');
        if (numero.length < 8 || numero.length > 15) ctx.falla(400, 'Escribe el número completo con el código del país (ej: 573001234567)');
        if (estado === 'conectado') ctx.falla(409, 'Ya hay un WhatsApp vinculado. Desvincúlalo primero.');
        // 🛡️ Pedir muchos códigos seguidos es de lo que más llama la atención de WhatsApp
        while (pedidosCodigo.length && Date.now() - pedidosCodigo[0] > 60 * 60_000) pedidosCodigo.shift();
        if (pedidosCodigo.length >= 3) ctx.falla(429, 'Ya pediste 3 códigos en la última hora. Espera un rato para no arriesgar el número.');
        pedidosCodigo.push(Date.now());
        try { baileys = baileys || await cargar(); } catch { ctx.falla(503, 'Falta instalar WhatsApp en el servidor (vuelve a correr instalar.sh)'); }
        clearTimeout(temporizador);
        borrarSesion();   // vincular empieza de cero (sin historial)
        let codigo;
        try { codigo = await conectar(numero); }
        catch (e) { estado = 'sin_vincular'; generacion++; try { sock?.end?.(undefined); } catch { } ctx.falla(502, 'No se pudo pedir el código: ' + e.message); }
        return { codigo, minutos: 3 };
    });

    // 🔌 Desvincular: se cierra la sesión. Los chats ya guardados se quedan en AsunaChat (como historial).
    ruta('POST', '/api/owner/whatsapp/desvincular', async ({ yo }) => {
        soloOwner(yo);
        clearTimeout(temporizador);
        const s = sock; generacion++; sock = null;
        try { await s?.logout?.(); } catch { }
        try { s?.end?.(undefined); } catch { }
        borrarSesion();
        estado = 'sin_vincular'; numeroPropio = null; codigoActual = null;
        return { ok: true };
    });
}

module.exports = {
    iniciar, rutas, antesDeEnviar, reenviar, leido, reaccion, borrado, editado,
    _pruebas: { cambiarCarga: (f) => { cargar = f; baileys = null; }, cambiarMedia: (f) => { bajarMedia = f; }, sinPausas: () => { PAUSA_CONSULTAS = 0; }, estado: () => estado },
};

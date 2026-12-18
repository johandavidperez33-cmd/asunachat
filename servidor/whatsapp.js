// ==========================================
// 📱 WhatsApp vinculado (solo el Owner)
// El Owner vincula SU WhatsApp con un código (WhatsApp › Dispositivos vinculados › Vincular con número de teléfono)
// y AsunaChat recibe y responde TODOS sus mensajes, como WhatsApp Web.
//
// - Usa Baileys (paquete "baileys", en servidor/package.json). Si no está instalado, todo lo demás de AsunaChat
//   sigue igual y esta sección dice "falta instalar".
// - Aparece en el celular como "Chrome (Windows)", igual que un WhatsApp Web.
// - NO trae el historial: solo llegan los mensajes desde que se vincula.
// - Para bajar el riesgo de bloqueo: no marca "en línea" (el celular sigue recibiendo notificaciones),
//   muestra "escribiendo…" y espera un poquito antes de mandar, y como mucho 20 mensajes por minuto.
//   Esto baja el riesgo, pero no lo elimina: WhatsApp no permite oficialmente estas conexiones.
// - La sesión vive en DATOS/whatsapp/sesion. Desvincular la borra.
// ==========================================
const fs = require('fs');
const path = require('path');

let ctx = null;              // { db, avisar, idDueno, DATOS, falla }
let baileys = null;          // el paquete, cargado al primer uso
let sock = null;
let generacion = 0;          // cada socket nuevo tiene su número: los eventos de uno viejo se ignoran
let estado = 'sin_vincular'; // sin_vincular · esperando_codigo · conectando · conectado · desconectado
let numeroPropio = null;
let codigoActual = null;
let venceCodigo = 0;
let esperaReconexion = 2000;
let temporizador = null;
const nombresGrupo = new Map();
const envios = [];           // horas de los últimos envíos (freno de 20 por minuto)

const MAX_TEXTO = 4000;
const MAX_POR_CHAT = 300;    // mensajes guardados por chat (se borran los más viejos)
const POR_MINUTO = 20;
const carpeta = () => path.join(ctx.DATOS, 'whatsapp', 'sesion');
const q = (sql) => ctx.db.prepare(sql);
const espera = (ms) => new Promise(r => setTimeout(r, ms));

/** Carga Baileys sin romper el servidor si no está instalado. Se puede cambiar en las pruebas. */
let cargar = async () => {
    const m = await import('baileys');
    return { ...m, makeWASocket: m.makeWASocket || m.default };
};

function iniciar(c) {
    ctx = c;
    ctx.db.exec(`
CREATE TABLE IF NOT EXISTS wa_chats (
  jid TEXT PRIMARY KEY, nombre TEXT, numero TEXT, grupo INTEGER NOT NULL DEFAULT 0,
  ultimo TEXT, ultimo_ts INTEGER NOT NULL DEFAULT 0, no_leidos INTEGER NOT NULL DEFAULT 0);
CREATE TABLE IF NOT EXISTS wa_mensajes (
  id INTEGER PRIMARY KEY, jid TEXT NOT NULL, wa_id TEXT NOT NULL, autor TEXT, autor_nombre TEXT,
  texto TEXT, yo INTEGER NOT NULL DEFAULT 0, leido INTEGER NOT NULL DEFAULT 0, clave TEXT, creado INTEGER NOT NULL,
  UNIQUE (jid, wa_id));
CREATE INDEX IF NOT EXISTS idx_wa_mensajes_jid ON wa_mensajes(jid, id);`);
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
    const silencio = { level: 'silent', child() { return this; }, trace() { }, debug() { }, info() { }, warn() { }, error() { }, fatal() { } };
    const s = makeWASocket({
        auth: state,
        browser: Browsers.windows('Chrome'),       // 🖥️ se ve como WhatsApp Web en Chrome
        logger: silencio,
        markOnlineOnConnect: false,                 // 📳 el celular sigue recibiendo notificaciones
        syncFullHistory: false,                     // 🚫 sin historial
        shouldSyncHistoryMessage: () => false,
        getMessage: async (k) => {                  // para reenviar un mensaje si WhatsApp lo pide
            const m = q('SELECT texto FROM wa_mensajes WHERE wa_id = ? AND yo = 1').get(k.id);
            return m ? { conversation: m.texto } : undefined;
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
            estado = 'conectado'; esperaReconexion = 2000; codigoActual = null;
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
            const t = motivo === DisconnectReason.restartRequired ? 500 : esperaReconexion;
            esperaReconexion = Math.min(esperaReconexion * 2, 60_000);
            temporizador = setTimeout(() => { if (mia === generacion) conectar().catch(e => console.log('[WhatsApp] Reconexión falló:', e.message)); }, t);
        }
    });

    s.ev.on('messages.upsert', ({ messages }) => {
        if (mia !== generacion) return;
        for (const m of messages || []) { try { guardarDeWhatsApp(m); } catch (e) { console.log('[WhatsApp] Mensaje no guardado:', e.message); } }
    });
    return codigo;
}

function borrarSesion() {
    try { fs.rmSync(carpeta(), { recursive: true, force: true }); } catch { }
}

function avisarOwner(evento) { const id = ctx.idDueno(); if (id) ctx.avisar(id, evento); }

// ---------- 📥 Mensajes que llegan (o que el Owner manda desde su celular) ----------
const esPersona = (j) => /@(s\.whatsapp\.net|lid)$/.test(j || '');
const esGrupo = (j) => /@g\.us$/.test(j || '');
const numeroDe = (j) => (String(j || '').endsWith('@s.whatsapp.net') ? String(j).split('@')[0].split(':')[0] : null);
const normal = (j) => (baileys?.jidNormalizedUser ? baileys.jidNormalizedUser(j) : String(j || '').replace(/:\d+@/, '@'));

/** El chat de un mensaje: con número de teléfono cuando se conoce (así la misma persona no sale dos veces). */
function chatDe(key) {
    const j = key.remoteJid, alt = key.remoteJidAlt;
    if (alt && String(alt).endsWith('@s.whatsapp.net')) return normal(alt);
    return normal(j);
}

/** Texto para mostrar de cualquier tipo de mensaje (fotos, audios… quedan como etiqueta). null = no se muestra. */
function textoDe(msg) {
    let m = msg || {};
    for (let i = 0; i < 4; i++) {   // mensajes envueltos (temporales, ver una vez, documento con texto, editado)
        const dentro = m.ephemeralMessage || m.viewOnceMessage || m.viewOnceMessageV2 || m.viewOnceMessageV2Extension || m.documentWithCaptionMessage || m.editedMessage;
        if (!dentro?.message) break;
        m = dentro.message;
    }
    if (m.conversation) return m.conversation;
    if (m.extendedTextMessage?.text) return m.extendedTextMessage.text;
    const con = (et, t) => (t ? `${et} ${t}` : et);
    if (m.imageMessage) return con('📷 Foto', m.imageMessage.caption);
    if (m.videoMessage) return con(m.videoMessage.gifPlayback ? '🎞️ GIF' : '🎥 Video', m.videoMessage.caption);
    if (m.audioMessage) return m.audioMessage.ptt ? '🎤 Nota de voz' : '🎵 Audio';
    if (m.stickerMessage) return '🌟 Sticker';
    if (m.documentMessage) return con('📄', m.documentMessage.fileName || 'Documento');
    if (m.locationMessage || m.liveLocationMessage) return '📍 Ubicación';
    if (m.contactMessage || m.contactsArrayMessage) return '👤 Contacto';
    if (m.pollCreationMessage || m.pollCreationMessageV2 || m.pollCreationMessageV3) return '📊 Encuesta: ' + ((m.pollCreationMessage || m.pollCreationMessageV2 || m.pollCreationMessageV3).name || '');
    if (m.protocolMessage?.type === 0) return { borrar: m.protocolMessage.key?.id };   // "eliminar para todos"
    return null;   // reacciones, avisos internos, etc.
}

function guardarDeWhatsApp(m) {
    const key = m.key || {};
    const jid = chatDe(key);
    if (!esPersona(jid) && !esGrupo(jid)) return;      // sin estados, canales ni listas de difusión
    const t = textoDe(m.message);
    if (t == null) return;
    if (typeof t === 'object') {
        if (t.borrar) q("UPDATE wa_mensajes SET texto = '🚫 Se eliminó este mensaje' WHERE jid = ? AND wa_id = ?").run(jid, t.borrar);
        avisarOwner({ tipo: 'whatsapp', chat: jid });
        return;
    }
    const yo = key.fromMe ? 1 : 0;
    const grupo = esGrupo(jid);
    const autor = yo ? null : normal(grupo ? (key.participantAlt?.endsWith('@s.whatsapp.net') ? key.participantAlt : key.participant) : jid);
    const autorNombre = yo ? null : (m.pushName || numeroDe(autor) || null);
    const creado = Number(m.messageTimestamp) ? Number(m.messageTimestamp) * 1000 : Date.now();
    const r = q('INSERT OR IGNORE INTO wa_mensajes (jid, wa_id, autor, autor_nombre, texto, yo, leido, clave, creado) VALUES (?,?,?,?,?,?,?,?,?)')
        .run(jid, String(key.id || Date.now()), autor, autorNombre, String(t).slice(0, MAX_TEXTO), yo, yo, yo ? null : JSON.stringify(key), creado);
    if (!r.changes) return;
    // 💬 El chat: nombre (grupo = su nombre; persona = como se llama en WhatsApp), último mensaje y sin leer
    const antes = q('SELECT nombre FROM wa_chats WHERE jid = ?').get(jid);
    const nombre = grupo ? (nombresGrupo.get(jid) || antes?.nombre || null) : (!yo && m.pushName) || antes?.nombre || null;
    const vista = grupo && !yo ? `${autorNombre || '?'}: ${t}` : (yo ? `Tú: ${t}` : t);
    q(`INSERT INTO wa_chats (jid, nombre, numero, grupo, ultimo, ultimo_ts, no_leidos) VALUES (?,?,?,?,?,?,?)
       ON CONFLICT(jid) DO UPDATE SET nombre = COALESCE(excluded.nombre, nombre), ultimo = excluded.ultimo, ultimo_ts = excluded.ultimo_ts,
       no_leidos = CASE WHEN ? THEN 0 ELSE no_leidos + 1 END`)
        .run(jid, nombre, numeroDe(jid), grupo ? 1 : 0, vista.slice(0, 200), creado, yo ? 0 : 1, yo);
    if (yo) q('UPDATE wa_mensajes SET leido = 1 WHERE jid = ?').run(jid);   // responder desde el celular = leído
    // Solo se guardan los últimos mensajes de cada chat
    q('DELETE FROM wa_mensajes WHERE jid = ? AND id <= (SELECT id FROM wa_mensajes WHERE jid = ? ORDER BY id DESC LIMIT 1 OFFSET ?)').run(jid, jid, MAX_POR_CHAT);
    if (grupo && !nombresGrupo.has(jid)) nombreDelGrupo(jid);
    avisarOwner({ tipo: 'whatsapp', chat: jid, mensaje: mensajeParaApp(q('SELECT * FROM wa_mensajes WHERE id = ?').get(r.lastInsertRowid)) });
}

async function nombreDelGrupo(jid) {
    nombresGrupo.set(jid, null);
    try {
        const g = await sock.groupMetadata(jid);
        if (g?.subject) { nombresGrupo.set(jid, g.subject); q('UPDATE wa_chats SET nombre = ? WHERE jid = ?').run(g.subject, jid); }
    } catch { nombresGrupo.delete(jid); }
}

const mensajeParaApp = (m) => m && { id: m.id, texto: m.texto, yo: !!m.yo, autor: m.autor_nombre || null, creado: m.creado };
const chatParaApp = (c) => ({ jid: c.jid, nombre: c.nombre || (c.numero ? '+' + c.numero : c.grupo ? 'Grupo' : 'Contacto'),
    numero: c.numero ? '+' + c.numero : null, grupo: !!c.grupo, ultimo: c.ultimo || '', ultimoTs: c.ultimo_ts, noLeidos: c.no_leidos });

// ---------- 📤 Responder ----------
async function enviar(jid, texto) {
    if (estado !== 'conectado' || !sock) ctx.falla(409, 'WhatsApp no está conectado');
    const ahora = Date.now();
    while (envios.length && ahora - envios[0] > 60_000) envios.shift();
    if (envios.length >= POR_MINUTO) ctx.falla(429, 'Vas muy rápido: espera un minuto (así WhatsApp no bloquea el número)');
    envios.push(ahora);
    // ✍️ Como una persona: "escribiendo…" y una pausa corta según lo largo del mensaje
    try { await sock.sendPresenceUpdate('composing', jid); } catch { }
    await espera(Math.min(600 + texto.length * 25, 2500));
    const enviado = await sock.sendMessage(jid, { text: texto });
    try { await sock.sendPresenceUpdate('paused', jid); } catch { }
    if (enviado) guardarDeWhatsApp(enviado);
    return mensajeParaApp(q('SELECT * FROM wa_mensajes WHERE jid = ? AND wa_id = ?').get(jid, String(enviado?.key?.id)));
}

// ---------- 🌐 Rutas para la app (solo el Owner) ----------
function rutas(ruta, soloOwner) {
    const jidValido = (j) => { const v = decodeURIComponent(j); if (!esPersona(v) && !esGrupo(v)) ctx.falla(400, 'Chat no válido'); return v; };

    ruta('GET', '/api/owner/whatsapp', async ({ yo }) => {
        soloOwner(yo);
        let instalado = !!baileys;
        if (!instalado) { try { baileys = await cargar(); instalado = true; } catch { } }
        if (codigoActual && venceCodigo < Date.now()) codigoActual = null;
        return { instalado, estado, numero: numeroPropio ? '+' + numeroPropio : null, codigo: estado === 'esperando_codigo' ? codigoActual : null };
    });

    ruta('POST', '/api/owner/whatsapp/vincular', async ({ yo, cuerpo }) => {
        soloOwner(yo);
        const numero = String(cuerpo.numero ?? '').replace(/\D/g, '');
        if (numero.length < 8 || numero.length > 15) ctx.falla(400, 'Escribe el número completo con el código del país (ej: 573001234567)');
        if (estado === 'conectado') ctx.falla(409, 'Ya hay un WhatsApp vinculado. Desvincúlalo primero.');
        try { baileys = baileys || await cargar(); } catch { ctx.falla(503, 'Falta instalar WhatsApp en el servidor (vuelve a correr instalar.sh)'); }
        clearTimeout(temporizador);
        borrarSesion();   // vincular empieza de cero (sin historial)
        let codigo;
        try { codigo = await conectar(numero); }
        catch (e) { estado = 'sin_vincular'; generacion++; try { sock?.end?.(undefined); } catch { } ctx.falla(502, 'No se pudo pedir el código: ' + e.message); }
        return { codigo, minutos: 3 };
    });

    ruta('POST', '/api/owner/whatsapp/desvincular', async ({ yo }) => {
        soloOwner(yo);
        clearTimeout(temporizador);
        const s = sock; generacion++; sock = null;
        try { await s?.logout?.(); } catch { }
        try { s?.end?.(undefined); } catch { }
        borrarSesion();
        estado = 'sin_vincular'; numeroPropio = null; codigoActual = null;
        ctx.db.exec('DELETE FROM wa_mensajes; DELETE FROM wa_chats;');
        return { ok: true };
    });

    ruta('GET', '/api/owner/whatsapp/chats', ({ yo }) => {
        soloOwner(yo);
        return { chats: q('SELECT * FROM wa_chats ORDER BY ultimo_ts DESC LIMIT 300').all().map(chatParaApp) };
    });

    ruta('GET', '/api/owner/whatsapp/chats/([^/]+)/mensajes', ({ yo, params }) => {
        soloOwner(yo);
        const jid = jidValido(params[1]);
        const chat = q('SELECT * FROM wa_chats WHERE jid = ?').get(jid);
        const mensajes = q('SELECT * FROM (SELECT * FROM wa_mensajes WHERE jid = ? ORDER BY id DESC LIMIT 150) ORDER BY id').all(jid).map(mensajeParaApp);
        return { chat: chat ? chatParaApp(chat) : { jid, nombre: numeroDe(jid) ? '+' + numeroDe(jid) : jid, grupo: esGrupo(jid) }, mensajes };
    });

    // 👀 Abrir el chat en la app = leído (en WhatsApp también salen las palomitas azules, como en WhatsApp Web)
    ruta('POST', '/api/owner/whatsapp/chats/([^/]+)/leido', async ({ yo, params }) => {
        soloOwner(yo);
        const jid = jidValido(params[1]);
        const sinLeer = q('SELECT id, clave FROM wa_mensajes WHERE jid = ? AND yo = 0 AND leido = 0 ORDER BY id DESC LIMIT 30').all(jid);
        q('UPDATE wa_mensajes SET leido = 1 WHERE jid = ?').run(jid);
        q('UPDATE wa_chats SET no_leidos = 0 WHERE jid = ?').run(jid);
        if (sinLeer.length && estado === 'conectado') {
            try { await sock.readMessages(sinLeer.map(m => JSON.parse(m.clave)).filter(Boolean)); } catch { }
        }
        return { ok: true };
    });

    ruta('POST', '/api/owner/whatsapp/chats/([^/]+)/mensajes', async ({ yo, params, cuerpo }) => {
        soloOwner(yo);
        const jid = jidValido(params[1]);
        const texto = String(cuerpo.texto ?? '').trim();
        if (!texto) ctx.falla(400, 'Escribe un mensaje');
        if (texto.length > MAX_TEXTO) ctx.falla(400, 'Mensaje muy largo');
        return { mensaje: await enviar(jid, texto) };
    });
}

module.exports = { iniciar, rutas, textoDe, guardarDeWhatsApp, _pruebas: { cambiarCarga: (f) => { cargar = f; baileys = null; }, estado: () => estado } };

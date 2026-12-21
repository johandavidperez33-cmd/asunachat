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

// ---------- 🧩 Compartido por todas las sesiones ----------
const MAX_MEDIA = 50 * 1024 * 1024;
const espera = (ms) => new Promise(r => setTimeout(r, ms));
const silencio = { level: 'silent', child() { return this; }, trace() { }, debug() { }, info() { }, warn() { }, error() { }, fatal() { } };
/** Carga Baileys sin romper el servidor si no está instalado. Se puede cambiar en las pruebas. */
let cargar = async () => {
    const m = await import('baileys');
    return { ...m, makeWASocket: m.makeWASocket || m.default };
};
/** Bajar el archivo de un mensaje de WhatsApp (se puede cambiar en las pruebas). */
let bajarMediaF = (m, b, s) => b.downloadMediaMessage(m, 'buffer', {}, { logger: silencio, reuploadRequest: s?.updateMediaMessage });
let PAUSA_CONSULTAS = 3000;
let voip = null, cargarVoip = () => import('baileys-voip');

// ==========================================
// 👥 Una "sesión" = un WhatsApp vinculado. D = 0 es la del Owner (la de siempre, con sus tablas y su carpeta de
// siempre: wa_ids, wa_contactos, wa_ajustes, datos/whatsapp/sesion). D = id de una cuenta de prueba que el Owner
// permitió: tablas propias (wa_ids_u<D>…), carpeta propia (datos/whatsapp/u<D>/sesion) y sus personas/chats de
// WhatsApp marcados con usuarios.wa_dueno / chats.wa_dueno = D. Nada de una sesión toca las de las otras.
// (El cuerpo de la sesión no va sangrado a propósito: es el mismo código de antes, así se lee y se une fácil.)
// ==========================================
function crearSesion(D = 0) {
let ctx = null;              // lo que presta servidor.js (ver iniciar)
let baileys = null;          // el paquete, cargado al primer uso
let sock = null;
let generacion = 0;          // cada socket nuevo tiene su número: los eventos de uno viejo se ignoran
let estado = 'sin_vincular'; // sin_vincular · esperando_codigo · conectando · conectado · desconectado
let numeroPropio = null;
let numeroPedido = null;     // el número al que se le pidió código (para no vincular el mismo en dos sesiones)
let codigoActual = null;
let venceCodigo = 0;
let esperaReconexion = 2000;
let versionWA = null, versionHasta = 0;   // versión de WhatsApp Web guardada 6 h (así reconectar no espera a preguntarla)
let vigia = null;   // 🐕 si se queda "conectando" mucho rato, se vuelve a intentar
const pedidosCodigo = [];   // 🛡️ horas de los últimos códigos pedidos (máx. 3 por hora)
let temporizador = null;
const envios = [];           // horas de los últimos envíos (freno de 20 por minuto)
const POR_MINUTO = 20;
const carpeta = () => (D ? path.join(ctx.DATOS, 'whatsapp', 'u' + D, 'sesion') : path.join(ctx.DATOS, 'whatsapp', 'sesion'));
// 🧱 Cuenta de prueba: las mismas consultas, pero sobre SUS tablas (wa_ids_u<D>…). La del Owner no cambia nada.
const q = D ? (sql) => ctx.db.prepare(sql.replace(/\bwa_(ids|contactos|ajustes)\b/g, `wa_$1_u${D}`)) : (sql) => ctx.db.prepare(sql);
// 👤 Personas y chats de WhatsApp de ESTA sesión (los del Owner tienen wa_dueno vacío)
const SU = `IFNULL(wa_dueno, 0) = ${D}`, SC = `IFNULL(c.wa_dueno, 0) = ${D}`, DUENO = D || null;
const DONDE = D ? 'Ajustes › Vincular WhatsApp' : 'el panel 👑 › Mi WhatsApp';
const bajarMedia = (m) => bajarMediaF(m, baileys, sock);

function iniciar(c) {
    ctx = D ? { ...c, idDueno: () => D } : c;
    if (D) {   // 🧪 cuenta de prueba: sus propias tablas (vacías al empezar); las del Owner ni se miran
        const T = (n) => `wa_${n}_u${D}`;
        ctx.db.exec(`
CREATE TABLE IF NOT EXISTS ${T('ids')} (
  jid TEXT NOT NULL, wa_id TEXT NOT NULL, mensaje_id INTEGER, clave TEXT, texto TEXT,
  yo INTEGER NOT NULL DEFAULT 0, leido INTEGER NOT NULL DEFAULT 0, envio TEXT, PRIMARY KEY (jid, wa_id));
CREATE INDEX IF NOT EXISTS idx_${T('ids')}_mensaje ON ${T('ids')}(mensaje_id);
CREATE TABLE IF NOT EXISTS ${T('contactos')} (jid TEXT PRIMARY KEY, nombre TEXT, numero TEXT);
CREATE TABLE IF NOT EXISTS ${T('ajustes')} (clave TEXT PRIMARY KEY, valor TEXT);`);
        q("UPDATE wa_ids SET envio = 'error' WHERE envio = 'enviando'").run();
        if (fs.existsSync(path.join(carpeta(), 'creds.json'))) conectar().catch(e => console.log(`[WhatsApp u${D}] No se pudo conectar:`, e.message));
        return;
    }
    // 👥 wa_dueno: de qué cuenta es cada persona/chat de WhatsApp (vacío = del Owner, como siempre).
    //    wa_vincular: el Owner le dio permiso a esa cuenta para vincular su propio WhatsApp.
    for (const [tabla, col] of [['usuarios', 'wa_jid TEXT'], ['chats', 'wa_jid TEXT'], ['usuarios', 'wa_dueno INTEGER'], ['chats', 'wa_dueno INTEGER'], ['usuarios', 'wa_vincular INTEGER NOT NULL DEFAULT 0']]) {
        try { ctx.db.exec(`ALTER TABLE ${tabla} ADD COLUMN ${col}`); } catch { /* ya existía */ }
    }
    ctx.db.exec(`
CREATE UNIQUE INDEX IF NOT EXISTS usuarios_wa_d ON usuarios(wa_jid, IFNULL(wa_dueno, 0)) WHERE wa_jid IS NOT NULL;
CREATE UNIQUE INDEX IF NOT EXISTS chats_wa_d ON chats(wa_jid, IFNULL(wa_dueno, 0)) WHERE wa_jid IS NOT NULL;
DROP INDEX IF EXISTS usuarios_wa;
DROP INDEX IF EXISTS chats_wa;
CREATE TABLE IF NOT EXISTS wa_ids (
  jid TEXT NOT NULL, wa_id TEXT NOT NULL, mensaje_id INTEGER, clave TEXT, texto TEXT,
  yo INTEGER NOT NULL DEFAULT 0, leido INTEGER NOT NULL DEFAULT 0, PRIMARY KEY (jid, wa_id));
CREATE INDEX IF NOT EXISTS idx_wa_ids_mensaje ON wa_ids(mensaje_id);
CREATE TABLE IF NOT EXISTS wa_contactos (jid TEXT PRIMARY KEY, nombre TEXT, numero TEXT);
CREATE TABLE IF NOT EXISTS wa_ajustes (clave TEXT PRIMARY KEY, valor TEXT);`);
    // 📤 Estado real de cada mensaje que el Owner manda a WhatsApp: enviando (🕓) · enviado (WhatsApp lo recibió) · error (⚠️)
    try { ctx.db.exec('ALTER TABLE wa_ids ADD COLUMN envio TEXT'); } catch { /* ya existía */ }
    // Si el servidor se reinició a mitad de un envío, ese mensaje queda con ⚠️ para reintentarlo
    q("UPDATE wa_ids SET envio = 'error' WHERE envio = 'enviando'").run();
    // Los que quedaron con nombre "." o "!" pasan a verse con su número
    for (const u of q(`SELECT id, nombre, wa_jid FROM usuarios WHERE wa_jid IS NOT NULL AND ${SU}`).all()) {
        const n = nombreLegible(u.nombre, u.wa_jid);
        if (n !== u.nombre) q('UPDATE usuarios SET nombre = ? WHERE id = ?').run(n.slice(0, 60), u.id);
    }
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
    let version = Date.now() < versionHasta ? versionWA : null;
    if (!version) { try { const v = await Promise.race([baileys.fetchLatestWaWebVersion?.({}), espera(5000)]); if (v?.version) { version = versionWA = v.version; versionHasta = Date.now() + 6 * 3600_000; } } catch { } }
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
    prepararLlamadas(s, mia);   // 📞 contestar y hacer llamadas de voz (si está instalado baileys-voip)
    estado = numeroParaCodigo ? 'esperando_codigo' : 'conectando';
    s.ev.on('creds.update', saveCreds);
    clearTimeout(vigia);
    if (!numeroParaCodigo && state.creds.account) vigia = setTimeout(() => {
        if (mia === generacion && estado === 'conectando') conectar().catch(() => {});   // se quedó pegado: otra vez
    }, 60_000);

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
            estado = 'conectado'; esperaReconexion = 2000; codigoActual = null; clearTimeout(vigia);
            for (const ok of alAbrir.splice(0)) ok();   // 📤 los envíos que esperaban la conexión siguen
            numeroPropio = String(s.user?.id || '').split(':')[0].split('@')[0] || null;
            if (ctx.enLinea?.(ctx.idDueno())) presenciaOwner(true);
            avisarOwner({ tipo: 'whatsapp_estado', estado });
        }
        if (u.connection === 'close') {
            const motivo = u.lastDisconnect?.error?.output?.statusCode;
            const vinculado = !!state.creds.account;
            if (motivo === DisconnectReason.loggedOut || (!vinculado && motivo !== DisconnectReason.restartRequired)) {
                // Cerraron la sesión desde el celular, o venció el código sin vincular
                borrarSesion();
                estado = 'sin_vincular'; codigoActual = null; numeroPedido = null;
                avisarOwner({ tipo: 'whatsapp_estado', estado });
                return;
            }
            estado = 'desconectado';
            todosFueraDeLinea();
            avisarOwner({ tipo: 'whatsapp_estado', estado });
            clearTimeout(temporizador);
            // 🛡️ Reconexión rápida pero suave: 2 s, 4 s, 8 s… hasta 1 min, con un poco al azar, como un navegador de verdad
            const t = motivo === DisconnectReason.restartRequired ? 500 : esperaReconexion + crypto.randomInt(0, 1500);
            esperaReconexion = Math.min(esperaReconexion * 2, 60_000);
            temporizador = setTimeout(() => { if (mia === generacion) conectar().catch(e => console.log('[WhatsApp] Reconexión falló:', e.message)); }, t);
        }
    });

    // 👥 Contactos de la agenda del celular (los manda WhatsApp al vincular, como a WhatsApp Web)
    const alContactos = (lista) => { if (mia === generacion) for (const c of lista || []) { try { guardarContacto(c); } catch { } } };
    s.ev.on('contacts.upsert', alContactos);
    s.ev.on('contacts.update', alContactos);
    // 🟢 "en línea", "escribiendo…" y "grabando…" de los demás
    s.ev.on('presence.update', (p) => { if (mia === generacion) { try { alPresencia(p); } catch { } } });
    // ✓✓ Le llegó / lo leyó (privados: messages.update · grupos: message-receipt.update)
    s.ev.on('messages.update', (us) => { if (mia === generacion) for (const x of us || []) { try { const st = x?.update?.status; if (x?.key?.fromMe && st >= 2) alAck(x.key.id); if (x?.key?.fromMe && st >= 3) alRecibo(x.key, null, st >= 4 ? 'leido' : 'entregado'); } catch { } } });
    s.ev.on('message-receipt.update', (us) => { if (mia === generacion) for (const x of us || []) { try { if (x?.key?.fromMe && x.receipt?.userJid) alRecibo(x.key, x.receipt.userJid, x.receipt.readTimestamp || x.receipt.playedTimestamp ? 'leido' : 'entregado'); } catch { } } });
    s.ev.on('call', (cs) => { if (mia === generacion) for (const c of cs || []) { try { alLlamar(c); } catch { } } });
    // 📬 El servidor de WhatsApp confirma que recibió cada mensaje (ack): ahí sí quedó enviado
    try { s.ws.on('CB:ack,class:message', (n) => { if (mia === generacion) { try { alAck(n?.attrs?.id, n?.attrs?.error); } catch { } } }); } catch { }
    s.ev.on('lid-mapping.update', (m) => { if (mia === generacion) for (const x of [].concat(m || [])) { try { if (x?.lid && x?.pn) aprenderLid(x.lid, x.pn); } catch { } } });

    // 📥 Mensajes en orden DENTRO de cada chat (aunque bajar una foto tarde), pero cada chat por su lado:
    //    un sticker o GIF pesado en un grupo ya no hace esperar a los mensajes de los demás chats
    const filas = new Map();
    s.ev.on('messages.upsert', ({ messages }) => {
        if (mia !== generacion) return;
        for (const m of messages || []) {
            const k = m.key?.remoteJid || '';
            const sigue = (filas.get(k) || Promise.resolve()).then(() => alLlegar(m)).catch(e => console.log('[WhatsApp] Mensaje no guardado:', e.message));
            filas.set(k, sigue);
            sigue.then(() => { if (filas.get(k) === sigue) filas.delete(k); });
        }
    });
    // 1️⃣ "Ver/oír una vez": WhatsApp NO le manda el contenido a los dispositivos vinculados (solo un
    //    <unavailable type="view_once"/>), y Baileys lo confirma y lo descarta sin avisar por messages.upsert.
    //    Por eso esas notas de voz y fotos llegaban al celular pero en AsunaChat no salía nada.
    //    Se lee el aviso crudo y queda "1️⃣ … de una vez (ábrelo en tu celular)" en el chat.
    try {
        s.ws.on('CB:message', (n) => {
            if (mia !== generacion) return;
            try {
                const m = mensajeDeUnaVez(n, s);
                if (!m) return;
                const k = m.key.remoteJid || '';
                const sigue = (filas.get(k) || Promise.resolve()).then(() => alLlegar(m)).catch(e => console.log('[WhatsApp] Mensaje no guardado:', e.message));
                filas.set(k, sigue);
                sigue.then(() => { if (filas.get(k) === sigue) filas.delete(k); });
            } catch { }
        });
    } catch { }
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
const conNumero = (j, alt) => { const n = normal(alt && String(alt).endsWith('@s.whatsapp.net') ? alt : j); return lidANumero.get(n) || n; };

const lidANumero = new Map();   // persona@lid → número@s.whatsapp.net (lo que se va aprendiendo)
/** Baileys guarda qué número tiene cada lid: se le pregunta cuando un mensaje llega sin número. */
async function numeroDelLid(lid) {
    const n = lidANumero.get(normal(lid));
    if (n) return n;
    try { const pn = await sock?.signalRepository?.lidMapping?.getPNForLID?.(normal(lid)); return pn ? normal(pn) : null; } catch { return null; }
}
/** Se aprendió que [lid] es [pn]: si la persona ya salía dos veces (una con lid y otra con número), se une en una sola. */
function aprenderLid(lid0, pn0) {
    const lid = normal(lid0), pn = normal(String(pn0).replace(/:\d+@/, '@'));
    if (!lid.endsWith('@lid') || !pn.endsWith('@s.whatsapp.net') || lidANumero.get(lid) === pn) return;
    lidANumero.set(lid, pn);
    const dueno = ctx.idDueno();
    const uL = q(`SELECT id FROM usuarios WHERE wa_jid = ? AND ${SU}`).get(lid), uP = q(`SELECT id FROM usuarios WHERE wa_jid = ? AND ${SU}`).get(pn);
    const cL = q(`SELECT id FROM chats WHERE wa_jid = ? AND ${SU}`).get(lid), cP = q(`SELECT id FROM chats WHERE wa_jid = ? AND ${SU}`).get(pn);
    if (!uL && !cL) return;
    const destinoU = uP?.id || uL?.id;
    // 💬 Chats: el del lid se pasa al del número (o se queda con el número si era el único)
    if (cL && cP) {
        q('UPDATE mensajes SET chat_id = ? WHERE chat_id = ?').run(cP.id, cL.id);
        q('DELETE FROM chats WHERE id = ?').run(cL.id);
    } else if (cL) {
        q('UPDATE chats SET wa_jid = ?, clave_privado = CASE WHEN tipo = ? THEN ? ELSE clave_privado END WHERE id = ?')
            .run(pn, 'privado', [dueno, destinoU].sort((a, b) => a - b).join('-'), cL.id);
    }
    // 👤 Personas: la del lid se pasa a la del número
    if (uL && uP) {
        q('UPDATE mensajes SET usuario_id = ? WHERE usuario_id = ?').run(uP.id, uL.id);
        q('UPDATE OR IGNORE reacciones SET usuario_id = ? WHERE usuario_id = ?').run(uP.id, uL.id);
        q('UPDATE OR IGNORE miembros SET usuario_id = ? WHERE usuario_id = ?').run(uP.id, uL.id);
        q('UPDATE estados SET usuario_id = ? WHERE usuario_id = ?').run(uP.id, uL.id);
        q('DELETE FROM usuarios WHERE id = ?').run(uL.id);
    } else if (uL) q('UPDATE usuarios SET wa_jid = ? WHERE id = ?').run(pn, uL.id);
    q('UPDATE OR IGNORE wa_ids SET jid = ? WHERE jid = ?').run(pn, lid);
    q('DELETE FROM wa_ids WHERE jid = ?').run(lid);
    ctx.avisar(dueno, { tipo: 'chat', chat: cP?.id || cL?.id || 0 });
}

/** La cuenta "de WhatsApp" de una persona (se crea la primera vez). */
/** 🏷️ Etiquetas de WhatsApp: el texto trae "@92638753640543" (el número o el lid de la persona).
 *  Se cambia por "@Nombre", como en WhatsApp. Devuelve { texto, etiquetas } (etiquetas = lo que se pinta en azul). */
function nombreDeMencion(num) {
    const lid = num + '@lid', pn = lidANumero.get(lid) || (num + '@s.whatsapp.net');
    const yo = [sock?.user?.id, sock?.user?.lid].filter(Boolean).map(j => String(j).split('@')[0].split(':')[0]);
    if (yo.includes(num)) { const d = ctx.idDueno(); const n = d && q('SELECT nombre FROM usuarios WHERE id = ?').get(d)?.nombre; if (n) return n; }
    for (const j of [pn, lid]) {
        const n = q('SELECT nombre FROM wa_contactos WHERE jid = ? AND nombre IS NOT NULL').get(j)?.nombre
            || q(`SELECT nombre FROM usuarios WHERE wa_jid = ? AND ${SU}`).get(j)?.nombre;
        if (n) return n;
    }
    return lidANumero.has(lid) ? '+' + numeroDe(pn) : null;   // sin nombre guardado: su número (si se sabe)
}
// Usuario de AsunaChat de una persona de WhatsApp ("wa5213318591888") -> su fila
const deUsuarioWa = (usuario) => q(`SELECT nombre, wa_jid FROM usuarios WHERE usuario = ? AND wa_jid IS NOT NULL AND ${SU}`).get(String(usuario).toLowerCase());
// ✉️ Al mandar a WhatsApp: "@wa5213318591888" se vuelve una mención real ("@5213318591888" + su JID)
function mencionesSalientes(texto) {
    const mentions = [];
    if (!texto || !/@wa[0-9a-z]/i.test(texto)) return { texto, mentions };
    const nuevo = String(texto).replace(/(^|[^\p{L}\p{N}_@])@(wa[0-9a-z]+)(?![\p{L}\p{N}_])/giu, (todo, antes, usuario) => {
        const u = deUsuarioWa(usuario);
        if (!u?.wa_jid) return todo;
        if (!mentions.includes(u.wa_jid)) mentions.push(u.wa_jid);
        return antes + '@' + u.wa_jid.split('@')[0].split(':')[0];
    });
    return { texto: nuevo, mentions };
}
function nombrarMenciones(texto) {
    const etiquetas = [];
    if (!texto || !/@(\d{6,}|wa[0-9a-z])/i.test(texto)) return { texto, etiquetas };
    const nuevo = String(texto).replace(/(^|[^\p{L}\p{N}_@])@(\d{6,20}|wa[0-9a-z]+)(?![\p{L}\p{N}_])/giu, (todo, antes, num) => {
        const n = /^wa/i.test(num) ? deUsuarioWa(num)?.nombre : nombreDeMencion(num);
        if (!n) return todo;
        const e = '@' + String(n).trim();
        if (!etiquetas.includes(e)) etiquetas.push(e);
        return antes + e;
    });
    return { texto: nuevo, etiquetas };
}

// 👤 Hay quien se pone de nombre solo "." o "!": así no se sabría quién escribe.
// Como WhatsApp: se muestra su número (y el nombre que se puso al lado, con ~).
function nombreLegible(nombre, jid) {
    const n = String(nombre || '').trim();
    if (/[^\s\p{P}]/u.test(n)) return n;
    const num = numeroDe(lidANumero.get(normal(jid)) || jid);
    return (num ? '+' + num : 'Contacto de WhatsApp') + (n ? ' ~' + n : '');
}
function persona(jid, nombre) {
    // El nombre con que lo tienes guardado en tu agenda gana al que la persona se puso en WhatsApp
    nombre = q('SELECT nombre FROM wa_contactos WHERE jid = ? AND nombre IS NOT NULL').get(jid)?.nombre || nombre;
    if (nombre !== undefined && nombre !== null) nombre = nombreLegible(nombre, jid);
    const u = q(`SELECT id, nombre, foto FROM usuarios WHERE wa_jid = ? AND ${SU}`).get(jid);
    const num = numeroDe(jid);
    if (u) {
        if (nombre && nombre !== u.nombre) q('UPDATE usuarios SET nombre = ? WHERE id = ?').run(String(nombre).slice(0, 60), u.id);
        refrescarFoto(jid, u);
        return u.id;
    }
    let usuario = 'wa' + (num || crypto.createHash('sha1').update(jid).digest('hex').slice(0, 14));
    while (q('SELECT 1 FROM usuarios WHERE usuario = ?').get(usuario)) usuario = usuario.slice(0, 16) + crypto.randomInt(1000, 9999);
    const r = q('INSERT INTO usuarios (usuario, nombre, clave, creado, wa_jid, wa_dueno) VALUES (?,?,?,?,?,?)')
        .run(usuario, String(nombre || (num ? '+' + num : 'WhatsApp')).slice(0, 60), ctx.cifrarClave(crypto.randomBytes(24).toString('hex')), Date.now(), jid, DUENO);
    fotoDePerfil(jid, (foto) => q('UPDATE usuarios SET foto = ? WHERE id = ?').run(foto, r.lastInsertRowid));
    return Number(r.lastInsertRowid);
}

/** El chat de AsunaChat de un chat de WhatsApp (se crea la primera vez). */
function chatDe(jid, otroId) {
    const c = q(`SELECT * FROM chats WHERE wa_jid = ? AND ${SU}`).get(jid);
    if (c) return c;
    const dueno = ctx.idDueno(), ahora = Date.now();
    let id;
    if (esGrupo(jid)) {
        id = q("INSERT INTO chats (tipo, nombre, creado_por, creado, wa_jid, wa_dueno) VALUES ('grupo', ?, ?, ?, ?, ?)").run('Grupo de WhatsApp', dueno, ahora, jid, DUENO).lastInsertRowid;
        q("INSERT INTO miembros (chat_id, usuario_id, rol, unido) VALUES (?, ?, 'admin', ?)").run(id, dueno, ahora);
        datosDelGrupo(jid, id);
    } else {
        const clave = [dueno, otroId].sort((a, b) => a - b).join('-');
        id = q("INSERT INTO chats (tipo, clave_privado, creado_por, creado, wa_jid, wa_dueno) VALUES ('privado', ?, ?, ?, ?, ?)").run(clave, dueno, ahora, jid, DUENO).lastInsertRowid;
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
const enFila = (f) => (filaConsultas = filaConsultas.then(async () => { try { await f(); } catch { } await espera(PAUSA_CONSULTAS); }));

function fotoDePerfil(jid, poner) { enFila(() => fotoDePerfilAhora(jid, poner)); }
async function fotoDePerfilAhora(jid, poner) {
    // Con el número y con el lid, y si la grande no se deja, la pequeña (antes solo se probaba una vez y una forma)
    const jids = [...new Set([lidANumero.get(normal(jid)), normal(jid)].filter(Boolean))];
    for (const j of jids) for (const tipo of ['image', 'preview']) {
        try {
            const url = await sock?.profilePictureUrl?.(j, tipo);
            if (!url) continue;
            const r = await fetch(url, { signal: AbortSignal.timeout(15000) });
            if (!r.ok) continue;
            return poner(ctx.guardarFoto(Buffer.from(await r.arrayBuffer()).toString('base64')));
        } catch { /* sin foto, privada o falló: se prueba lo siguiente */ }
    }
}
// 🖼️ Foto de perfil de quien escribe: se vuelve a pedir si no tiene, si el archivo se perdió o una vez al día
// (antes se pedía solo la primera vez: si fallaba, esa persona quedaba sin foto para siempre)
const fotosPedidas = new Map();
function refrescarFoto(jid, u) {
    if (!sock) return;
    const ok = !!u.foto && (() => { try { return fs.existsSync(path.join(ctx.FOTOS, u.foto)); } catch { return true; } })();
    const espera = ok ? 24 * 3600e3 : 30 * 60e3;
    if (Date.now() - (fotosPedidas.get(jid) || 0) < espera) return;
    fotosPedidas.set(jid, Date.now());
    fotoDePerfil(jid, (foto) => { if (foto && foto !== u.foto) q('UPDATE usuarios SET foto = ? WHERE id = ?').run(foto, u.id); });
}

// ---------- 📥 Lo que llega de WhatsApp (o lo que el Owner manda desde su celular) ----------
/** 1️⃣ Mensaje "de una vez" que WhatsApp no entrega al vinculado: nodo crudo → mensaje vacío de una vez (o null). */
function mensajeDeUnaVez(n, s) {
    const no = n?.attrs?.type ? [].concat(n.content || []) : [];
    const aviso = no.find(x => x?.tag === 'unavailable');
    if (!aviso || !/^view_once/.test(aviso.attrs?.type || '') || no.some(x => x?.tag === 'enc' || x?.tag === 'plaintext')) return null;
    const yoId = s?.user?.id || s?.authState?.creds?.me?.id || '', yoLid = s?.user?.lid || s?.authState?.creds?.me?.lid || '';
    let info = null;
    try { if (baileys?.decodeMessageNode) info = baileys.decodeMessageNode(n, yoId, yoLid)?.fullMessage; } catch { }
    if (!info?.key?.remoteJid) {   // (sin Baileys a mano: se arma la clave con lo básico)
        const a = n.attrs, de = a.participant || a.from;
        const propio = [yoId, yoLid].filter(Boolean).map(normal).includes(normal(de));
        info = { key: { remoteJid: propio && a.recipient ? a.recipient : a.from, fromMe: propio, id: a.id, participant: a.participant,
                        remoteJidAlt: a.sender_pn || a.peer_recipient_pn, participantAlt: a.participant_pn }, messageTimestamp: Number(a.t) || 0, pushName: a.notify };
    }
    if (!info.key.id) return null;
    // "media" = foto, video o nota de voz (no dice cuál); "text" = texto
    return { ...info, message: { viewOnceMessage: {} } };
}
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
    // 🔗 Una persona puede llegar con su "lid" (id oculto) o con su número: se une todo en el número, para que no salga dos veces
    for (const [j, alt] of [[key.remoteJid, key.remoteJidAlt], [key.participant, key.participantAlt]]) {
        if (!j || !String(j).endsWith('@lid')) continue;
        const pn = alt && String(alt).endsWith('@s.whatsapp.net') ? alt : await numeroDelLid(j);
        if (pn) aprenderLid(j, pn);
    }
    // 🏷️ Personas etiquetadas con su lid: se aprende su número para poder poner su nombre
    for (const j of [].concat(Object.values(m.message ? desenvolver(m.message) || {} : {}).map(x => x?.contextInfo?.mentionedJid || []).flat()).slice(0, 20)) {
        if (!String(j).endsWith('@lid') || lidANumero.has(normal(j))) continue;
        const pn = await numeroDelLid(j); if (pn) aprenderLid(j, pn);
    }
    if (key.remoteJid === 'status@broadcast') return estadoDeWhatsApp(m);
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
            ctx.guardarBorrado?.(msj, msj.usuario_id);   // 🛡️ el owner lo puede ver 30 días (ya le había llegado)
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

    const contenido = mencionDeEstado(m, c, yo, grupo) || await contenidoDe(m, c);
    if (!contenido) return;   // avisos internos, encuestas que no entendemos, etc.
    // 🟢 Estado del grupo (lo que se publica como estado dentro del grupo): se marca como en WhatsApp
    if (grupo && (m.isGroupStatus || m.message?.groupStatusMessageV2?.message || m.message?.groupStatusMessage?.message))
        contenido.texto = '🟢 Estado del grupo' + (contenido.texto ? '\n' + contenido.texto : '');
    // Se aparta el id ANTES de guardar: así un mensaje que llega dos veces (o el que yo mismo mandé) no se repite
    const reserva = q('INSERT OR IGNORE INTO wa_ids (jid, wa_id, clave, yo, leido) VALUES (?,?,?,?,?)').run(jid, String(key.id), JSON.stringify(key), yo ? 1 : 0, yo ? 1 : 0);
    if (!reserva.changes) return;

    const uid = autorId();
    const chat = chatDe(jid, grupo ? null : (yo ? persona(jid, null) : uid));
    // Si el Owner había salido del chat o lo vació, vuelve a entrar (como en WhatsApp: llega un mensaje y reaparece)
    q("INSERT OR IGNORE INTO miembros (chat_id, usuario_id, rol, unido) VALUES (?, ?, ?, ?)").run(chat.id, ctx.idDueno(), grupo ? 'admin' : 'miembro', Date.now());
    if (grupo && !yo) q("INSERT OR IGNORE INTO miembros (chat_id, usuario_id, unido) VALUES (?,?,?)").run(chat.id, uid, Date.now());
    const citado = (c.extendedTextMessage || c.imageMessage || c.videoMessage || c.audioMessage || c.documentMessage || c.stickerMessage || c.interactiveMessage || c.buttonsMessage || c.templateMessage?.hydratedTemplate || c.listMessage)?.contextInfo?.stanzaId;
    const respondeA = citado ? q('SELECT mensaje_id FROM wa_ids WHERE jid = ? AND wa_id = ?').get(jid, citado)?.mensaje_id || null : null;
    const msj = ctx.guardarMensaje(chat.id, uid, contenido.texto || '', contenido.foto || null, 0, respondeA, contenido.arch || null, contenido.sticker ? 1 : 0, contenido.unaVez && (contenido.foto || contenido.arch) ? 1 : 0);
    q('UPDATE wa_ids SET mensaje_id = ?, texto = ? WHERE jid = ? AND wa_id = ?').run(msj.id, contenido.texto || null, jid, String(key.id));
    if (!yo) {   // 🕒 Si escribió, estuvo conectado a esa hora: su "últ. vez" no puede ser más vieja que su mensaje
        const t = Number(m.messageTimestamp) * 1000 || Date.now();
        const cambio = q('UPDATE usuarios SET ultima_vez = ? WHERE id = ? AND IFNULL(ultima_vez, 0) < ?').run(t, uid, t);
        if (cambio.changes && !ctx.enLinea(uid)) ctx.avisar(ctx.idDueno(), { tipo: 'presencia', usuario: uid, enLinea: false, ultimaVez: t });
    }
    if (yo) {   // lo mandé desde el celular: para AsunaChat también queda leído
        q('UPDATE miembros SET leido = ? WHERE chat_id = ? AND usuario_id = ?').run(msj.id, chat.id, uid);
        q('UPDATE wa_ids SET leido = 1 WHERE jid = ?').run(jid);
    }
}

// ---------- 📞 Llamadas de WhatsApp ----------
// AsunaChat no puede contestar con audio (WhatsApp no lo deja a los vinculados de forma estable), pero te avisa
// al instante, deja la llamada en el chat (entrante, perdida o rechazada) y la puedes rechazar desde la app.
const llamadas = new Map();   // id → { chatId, de, video, contestada }
function alLlamar(c) {
    if (D || c.isGroup) return;   // (las cuentas de prueba no reciben llamadas en AsunaChat: suenan en su celular)
    const jid = conNumero(c.from, c.callerPn);
    if (!esPersona(jid)) return;
    if (c.status === 'offer') {
        if (c.offline || llamadas.has(c.id)) return;
        const uid = persona(jid, null);
        const chat = chatDe(jid, uid);
        q("INSERT OR IGNORE INTO miembros (chat_id, usuario_id, rol, unido) VALUES (?, ?, 'miembro', ?)").run(chat.id, ctx.idDueno(), Date.now());
        llamadas.set(c.id, { chatId: chat.id, de: c.from, video: !!c.isVideo, contestada: false });
        setTimeout(() => llamadas.delete(c.id), 10 * 60_000).unref?.();
        const nombre = q('SELECT nombre FROM usuarios WHERE id = ?').get(uid)?.nombre || '+' + numeroDe(jid);
        avisarOwner({ tipo: 'wa_llamada', chat: chat.id, id: c.id, nombre, video: !!c.isVideo, puedeContestar: !!calls });
        return;
    }
    const l = llamadas.get(c.id);
    if (!l) return;
    if (c.status === 'accept') l.contestada = true;
    if (c.status === 'reject' || c.status === 'timeout' || c.status === 'terminate') {
        llamadas.delete(c.id);
        const tipo = l.video ? 'videollamada' : 'llamada';
        const aqui = enCurso.get(c.id);
        if (aqui) terminarLlamada(c.id);
        if (l.aqui) return;   // (la de AsunaChat deja su propio registro al colgar)
        ctx.avisoSistema(l.chatId, l.rechazada ? `📞 Rechazaste una ${tipo} de WhatsApp` : l.contestada ? `📞 ${tipo[0].toUpperCase() + tipo.slice(1)} de WhatsApp (contestada en tu celular)` : `📞 ${tipo[0].toUpperCase() + tipo.slice(1)} perdida de WhatsApp`);
        avisarOwner({ tipo: 'wa_llamada_fin', id: c.id });
    }
}
// ---------- 🎙️📹 Contestar y hacer llamadas y videollamadas (baileys-voip, experimental) ----------
// El audio pasa por el servidor: la app manda su micrófono (PCM 16 kHz mono) por un POST largo y
// recibe la voz de la otra persona por un GET largo, en el mismo formato.
// 📹 El video también, pero ya comprimido (H.264 que hace el celular): el servidor solo lo pasa de un
// lado a otro, sin decodificar ni recodificar nada, así casi no gasta CPU ni RAM del VPS.
// Cuadros por /api/wa-video/<id>: [largo 4 bytes][giro 0-3 (cuartos de vuelta)][1 = clave][H.264 Annex-B].
let calls = null;
const ofertas = new Map();   // id → llamada que suena (para contestar)
const enCurso = new Map();   // id → { call, mic, oyentes, chatId, inicio }
async function prepararLlamadas(s, gen) {
    calls = null;
    if (D) return;   // 📞 llamadas solo en la sesión del Owner (menos CPU/RAM en el VPS)
    try { voip = voip || await cargarVoip(); } catch { return; }
    if (gen !== generacion) return;
    try { calls = voip.createCallManager(s); } catch (e) { console.log('[WhatsApp] Llamadas no disponibles:', e.message); return; }
    calls.on('incoming', (offer) => {
        if (offer.isGroup) return;
        ofertas.set(offer.id, offer);
        setTimeout(() => ofertas.delete(offer.id), 120_000).unref?.();
    });
}
const VIDEO_ANCHO = 720, VIDEO_ALTO = 1280, VIDEO_FPS = 24;   // (lo mismo que manda la app; en H.264 directo el tamaño real va dentro del video)
function conectarLlamada(call, chatId, video) {
    const { PassThrough } = require('stream');
    const mic = new PassThrough({ highWaterMark: 64 * 1024 });
    const player = voip.createAudioPlayer({ behaviors: { noSubscriber: 'play' } });
    call.subscribe(player);
    player.play(voip.createAudioResource(mic, { inputType: voip.StreamType.Raw }));
    const sesion = { call, player, mic, oyentes: new Set(), chatId, inicio: 0, video: !!video, cam: null, pantallas: new Set() };
    if (video) prepararVideo(sesion);
    enCurso.set(call.id, sesion);
    const l = llamadas.get(call.id); if (l) l.aqui = true;
    call.on('stateChange', (_a, b) => {
        if (b.status === voip.CallStatus.Active && !sesion.inicio) {
            sesion.inicio = Date.now();
            const audio = call.receiver.subscribe(call.peer, { end: { behavior: 'manual' } });
            audio.on('data', (d) => { for (const r of sesion.oyentes) { try { r.write(d); } catch { } } });
        }
        avisarOwner({ tipo: 'wa_llamada_estado', id: call.id, chat: chatId, estado: b.status });
        if (b.status === voip.CallStatus.Ended) terminarLlamada(call.id);
    });
    return sesion;
}
function terminarLlamada(id) {
    const s = enCurso.get(id);
    if (!s) return;
    enCurso.delete(id);
    try { s.mic.end(); } catch { }
    for (const r of s.oyentes) { try { r.end(); } catch { } }
    try { s.call.hangup().catch(() => {}); } catch { }
    const seg = s.inicio ? Math.round((Date.now() - s.inicio) / 1000) : 0;
    try { s.cam?.end(); } catch { }
    for (const p of s.pantallas) { try { p.res.end(); } catch { } }
    const tipo = s.video ? '📹 Videollamada' : '📞 Llamada';
    ctx.avisoSistema(s.chatId, s.inicio ? `${tipo} de WhatsApp · ${Math.floor(seg / 60)}:${String(seg % 60).padStart(2, '0')}` : `${tipo} de WhatsApp sin contestar`);
    avisarOwner({ tipo: 'wa_llamada_estado', id, chat: s.chatId, estado: 'ended' });
}
async function contestarLlamada(id) {
    const offer = ofertas.get(id);
    const l = llamadas.get(id);
    if (!offer || !l || !calls) return null;
    ofertas.delete(id);
    const call = await offer.accept(l.video ? { video: true } : undefined);
    conectarLlamada(call, l.chatId, l.video);
    return { id: call.id, chat: l.chatId, video: l.video };
}
async function hacerLlamada(chatId, video) {
    const chat = q('SELECT * FROM chats WHERE id = ?').get(chatId);
    if (!chat?.wa_jid || !esPersona(chat.wa_jid)) ctx.falla(400, 'Solo se puede llamar a chats privados de WhatsApp');
    if (estado !== 'conectado' || !calls) ctx.falla(409, 'Las llamadas de WhatsApp no están disponibles ahora');
    if (enCurso.size) ctx.falla(409, 'Ya tienes una llamada de WhatsApp en curso');
    const call = await calls.place(chat.wa_jid, video ? { video: true } : undefined);
    conectarLlamada(call, chat.id, video);
    return { id: call.id, chat: chat.id, video: !!video };
}
/** 📹 Cámara del celular → WhatsApp, y video de la otra persona → celular (sin recodificar). */
function prepararVideo(s) {
    const { PassThrough } = require('stream');
    const cam = new PassThrough({ highWaterMark: 1024 * 1024 });
    s.cam = cam; s.camClave = false;
    try {
        const vp = voip.createVideoPlayer({ behaviors: { noSubscriber: 'play' } });
        s.call.subscribe(vp);
        vp.play(voip.createVideoResource(cam, { inputType: voip.VideoStreamType.H264, width: VIDEO_ANCHO, height: VIDEO_ALTO, fps: VIDEO_FPS }));
    } catch (e) { console.log('[WhatsApp] Sin video para mandar:', e.message); }
    s.call.videoReceiver?.on('frame', (f) => {
        if (!s.pantallas.size) return;
        const datos = Buffer.from(f.data);
        const cab = Buffer.alloc(6);
        cab.writeUInt32BE(datos.length, 0); cab[4] = ((f.orientation || 0) / 90) & 3; cab[5] = f.keyframe ? 1 : 0;
        for (const p of s.pantallas) {
            // Hasta el primer cuadro clave no sirve de nada mandar (la app no lo podría dibujar)
            if (!p.listo) { if (!f.keyframe) { pedirClave(s); continue; } p.listo = true; }
            // Si la red del celular no da abasto, se salta hasta el siguiente cuadro clave (sin acumular retraso)
            if (p.res.writableLength > 1024 * 1024) { p.listo = false; pedirClave(s); continue; }
            try { p.res.write(cab); p.res.write(datos); } catch { }
        }
    });
}
function pedirClave(s) { try { s.call.requestKeyframe(); } catch { } }
/** GET /api/wa-video/<id> (video de la otra persona) y POST /api/wa-video/<id> (tu cámara, mismos cuadros). Solo el owner. */
function videoLlamada(req, res, id) {
    const s = enCurso.get(id);
    if (!s || !s.video) { res.writeHead(404, { 'Content-Type': 'application/json' }); return res.end('{"error":"Esa videollamada ya terminó"}'); }
    if (req.method === 'GET') {
        res.writeHead(200, { 'Content-Type': 'application/octet-stream', 'Cache-Control': 'no-store', 'X-Accel-Buffering': 'no' });
        res.flushHeaders();
        const p = { res, listo: false };
        s.pantallas.add(p);
        pedirClave(s);
        req.on('close', () => s.pantallas.delete(p));
        return;
    }
    let resto = Buffer.alloc(0);
    req.on('data', (d) => {
        resto = resto.length ? Buffer.concat([resto, d]) : d;
        while (resto.length >= 6) {
            const largo = resto.readUInt32BE(0);
            if (largo > 2 * 1024 * 1024) { req.destroy(); return; }
            if (resto.length < 6 + largo) break;
            const clave = resto[5] === 1, cuadro = resto.subarray(6, 6 + largo);
            resto = resto.subarray(6 + largo);
            // Si se atrasa (red lenta), se botan cuadros hasta el siguiente clave: mejor saltar que ir con retraso
            if (s.cam.readableLength > 400 * 1024 && !clave) { s.camClave = false; continue; }
            if (!s.camClave) { if (!clave) continue; s.camClave = true; }
            try { s.cam.write(Buffer.from(cuadro)); } catch { }
        }
    });
    req.on('end', () => { res.writeHead(200, { 'Content-Type': 'application/json' }); res.end('{"ok":true}'); });
}
/** GET /api/wa-audio/<id> (voz de la otra persona) y POST /api/wa-audio/<id> (tu micrófono). Solo el owner. */
function audioLlamada(req, res, id) {
    const s = enCurso.get(id);
    if (!s) { res.writeHead(404, { 'Content-Type': 'application/json' }); return res.end('{"error":"Esa llamada ya terminó"}'); }
    if (req.method === 'GET') {
        res.writeHead(200, { 'Content-Type': 'application/octet-stream', 'Cache-Control': 'no-store', 'X-Accel-Buffering': 'no' });
        res.flushHeaders();   // (que la app empiece a escuchar ya, sin esperar el primer audio)
        s.oyentes.add(res);
        req.on('close', () => s.oyentes.delete(res));
        return;
    }
    req.on('data', (d) => { try { s.mic.write(d); } catch { } });
    req.on('end', () => { res.writeHead(200, { 'Content-Type': 'application/json' }); res.end('{"ok":true}'); });
}

async function rechazarLlamada(id) {
    const l = llamadas.get(id);
    if (!l || estado !== 'conectado' || !sock) return false;
    l.rechazada = true;
    await sock.rejectCall(id, l.de);
    setTimeout(() => { if (llamadas.has(id)) alLlamar({ id, from: l.de, status: 'reject' }); }, 1500).unref?.();
    return true;
}

// ---------- 📸 Mis estados también en WhatsApp ----------
// (prendido siempre, salvo que el owner lo apague en Mi WhatsApp)
const estadosAWhatsApp = () => !D && q("SELECT valor FROM wa_ajustes WHERE clave = 'estados'").get()?.valor !== '0';   // (cuentas de prueba: nunca)
let ultimoEstado = 0;
/** El owner subió un estado en AsunaChat: si lo pidió, sale también como estado de WhatsApp (lo ven tus contactos). */
async function subirEstado(e) {
    if (!estadosAWhatsApp() || estado !== 'conectado' || !sock) return;
    if (Date.now() - ultimoEstado < 20_000) await espera(20_000);   // 🛡️ sin ráfagas
    ultimoEstado = Date.now();
    // Quién lo ve: tus contactos de la agenda (y si no hay, la gente de tus chats privados)
    let lista = q("SELECT jid FROM wa_contactos WHERE jid LIKE '%@s.whatsapp.net' AND nombre IS NOT NULL").all().map(r => r.jid);
    if (!lista.length) lista = q(`SELECT wa_jid jid FROM chats WHERE wa_jid LIKE '%@s.whatsapp.net' AND ${SU}`).all().map(r => r.jid);
    if (!lista.length) return;
    if (sock.user?.id) lista.push(normal(sock.user.id));   // (para que también te salga a ti en tu celular)
    const texto = e.texto || '';
    let contenido;
    if (e.video) contenido = { video: fs.readFileSync(path.join(ctx.ARCHIVOS, e.video)), caption: texto || undefined };
    else if (e.foto) contenido = { image: fs.readFileSync(path.join(ctx.FOTOS, e.foto)), caption: texto || undefined };
    else if (texto) contenido = { text: texto, backgroundColor: e.color || '#1A1A1A', font: 1 };
    else return;
    try { await sock.sendMessage('status@broadcast', contenido, { statusJidList: [...new Set(lista)], broadcast: true }); }
    catch (err) { console.log('[WhatsApp] Estado no subido:', err.message); }
}

/** ✓✓ WhatsApp avisa que un mensaje mío le llegó (gris) o lo leyó (azul): se marca igual en AsunaChat. */
function alRecibo(key, quienJid, nivel) {
    alAck(key?.id);   // si ya le llegó, es que salió
    let jid = conNumero(key.remoteJid, key.remoteJidAlt);
    let mid = q('SELECT mensaje_id FROM wa_ids WHERE jid = ? AND wa_id = ? AND yo = 1').get(jid, String(key.id))?.mensaje_id;
    if (!mid) {   // el recibo vino con el @lid y aún no se sabe su número: el id del mensaje basta para encontrarlo
        const f = q('SELECT jid, mensaje_id FROM wa_ids WHERE wa_id = ? AND yo = 1 AND mensaje_id IS NOT NULL').get(String(key.id));
        if (f) { jid = f.jid; mid = f.mensaje_id; }
    }
    const chat = mid && q(`SELECT id FROM chats WHERE wa_jid = ? AND ${SU}`).get(jid);
    if (!chat) return;
    const u = persAhora(esGrupo(jid) ? quienJid : jid);
    if (!u) return;
    const c1 = q('UPDATE miembros SET entregado = ? WHERE chat_id = ? AND usuario_id = ? AND entregado < ?').run(mid, chat.id, u.id, mid);
    if (nivel === 'leido') {
        const c2 = q('UPDATE miembros SET leido = ? WHERE chat_id = ? AND usuario_id = ? AND leido < ?').run(mid, chat.id, u.id, mid);
        if (c2.changes) return ctx.avisarChat(chat.id, { tipo: 'leido', chat: chat.id, usuario: u.id, hasta: mid });
    }
    if (c1.changes) ctx.avisarChat(chat.id, { tipo: 'entregado', chat: chat.id });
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
    return textoDeBotones(c);
}

/** 🔘 Mensajes con botones (los que mandan los bots, p. ej. el código de #code con "Copiar código").
 * (19 dic 2026) Antes no se guardaban: en el grupo se veía el ⏳ del bot pero el código nunca salía en AsunaChat. */
function textoDeBotones(c) {
    const im = c.interactiveMessage;
    if (im) {
        let t = [im.header?.title, im.body?.text, im.footer?.text].filter(Boolean).join('\n');
        for (const b of im.nativeFlowMessage?.buttons || []) {
            let p = {}; try { p = JSON.parse(b.buttonParamsJson || '{}'); } catch { }
            const codigo = p.copy_code != null ? String(p.copy_code) : '';
            if (codigo && !t.replace(/[-\s*]/g, '').includes(codigo.replace(/[-\s*]/g, ''))) t += (t ? '\n' : '') + '📋 ' + codigo;
            else if (p.url && !t.includes(p.url)) t += (t ? '\n' : '') + '🔗 ' + (p.display_text ? p.display_text + ': ' : '') + p.url;
        }
        return t || null;
    }
    const bm = c.buttonsMessage;
    if (bm) return [bm.text || bm.contentText, bm.footerText].filter(Boolean).join('\n') || null;
    const tm = c.templateMessage?.hydratedTemplate || c.templateMessage?.hydratedFourRowTemplate;
    if (tm) return [tm.hydratedTitleText, tm.hydratedContentText, tm.hydratedFooterText].filter(Boolean).join('\n') || null;
    const lm = c.listMessage;
    if (lm) return [lm.title, lm.description, lm.footerText].filter(Boolean).join('\n') || null;
    const r = c.buttonsResponseMessage?.selectedDisplayText || c.templateButtonReplyMessage?.selectedDisplayText
        || c.listResponseMessage?.title || c.interactiveResponseMessage?.body?.text;
    return r || null;
}

/** Lo que se guarda en AsunaChat: texto, foto (también stickers) o archivo (video, audio, nota de voz, documento). */
/** 📢 "X mencionó este grupo en su estado" / "Te mencionó en su estado": antes no se veía nada.
 * Si el estado ya llegó a AsunaChat, va su foto (o su texto) en la burbuja. */
function mencionDeEstado(m, c, yo, grupo) {
    const enGrupo = m.message?.groupStatusMentionMessage?.message?.protocolMessage || c.groupStatusMentionMessage?.message?.protocolMessage;
    const aMi = m.message?.statusMentionMessage?.message?.protocolMessage || c.statusMentionMessage?.message?.protocolMessage;
    const pm = enGrupo || aMi;
    if (!pm) return null;
    const id = pm.key?.id;
    const fila = id && q("SELECT mensaje_id FROM wa_ids WHERE jid = 'status@broadcast' AND wa_id = ?").get(String(id));
    const est = fila?.mensaje_id && q('SELECT foto, texto FROM estados WHERE id = ?').get(fila.mensaje_id);
    const aviso = grupo || enGrupo
        ? (yo ? '📢 Mencionaste este grupo en tu estado' : '📢 Mencionó este grupo en su estado')
        : (yo ? '📢 Lo mencionaste en tu estado' : '📢 Te mencionó en su estado');
    const texto = aviso + (est?.texto ? '\n“' + String(est.texto).slice(0, 200) + '”' : '');
    return { texto, foto: est?.foto || null };
}
async function contenidoDe(m, c) {
    const t = textoDe(c);
    if (t != null) return { texto: t };
    const medio = c.imageMessage || c.stickerMessage || c.videoMessage || c.audioMessage || c.documentMessage;
    // 1️⃣ "Ver/oír una vez" que WhatsApp manda vacío al dispositivo vinculado (pasa mucho con las notas de voz):
    //    antes no se guardaba nada y el mensaje no salía en AsunaChat; ahora queda el aviso
    if (!medio && (m.message?.viewOnceMessage || m.message?.viewOnceMessageV2 || m.message?.viewOnceMessageV2Extension))
        return { texto: `1️⃣ ${m.message?.viewOnceMessageV2Extension ? '🎤 Nota de voz' : 'Mensaje'} de una vez (ábrelo en tu celular)` };
    if (!medio) return null;
    const etiqueta = c.imageMessage ? '📷 Foto' : c.stickerMessage ? '🌟 Sticker' : c.videoMessage ? '🎥 Video' : c.audioMessage ? (c.audioMessage.ptt ? '🎤 Nota de voz' : '🎵 Audio') : '📄 ' + (c.documentMessage.fileName || 'Documento');
    const leyenda = medio.caption || '';
    // 1️⃣ "Ver una vez": WhatsApp no le da la foto a los dispositivos vinculados, solo al celular
    const unaVez = !!(medio.viewOnce || m.message?.viewOnceMessage || m.message?.viewOnceMessageV2 || m.message?.viewOnceMessageV2Extension);
    if (unaVez && !(c.imageMessage || c.videoMessage || c.audioMessage)) return { texto: `1️⃣ ${etiqueta} de una vez (ábrelo en tu celular)` };
    if (Number(medio.fileLength) > MAX_MEDIA) return { texto: `${etiqueta} (muy pesado para AsunaChat, míralo en WhatsApp)${leyenda ? '\n' + leyenda : ''}` };
    let datos;
    try { datos = await bajarMedia(m); } catch { return { texto: unaVez ? `1️⃣ ${etiqueta} de una vez (ábrelo en tu celular)` : `${etiqueta} (no se pudo bajar)${leyenda ? '\n' + leyenda : ''}` }; }
    if (c.imageMessage || c.stickerMessage) {
        try { return { texto: leyenda, foto: ctx.guardarFoto(datos.toString('base64')), sticker: !!c.stickerMessage, unaVez }; }
        catch { return { texto: etiqueta + (leyenda ? '\n' + leyenda : '') }; }
    }
    // 🎞️ GIF (WhatsApp los manda como video mudo en bucle): se pasa a WebP animado, así se mueve solo en el chat
    if (c.videoMessage?.gifPlayback && !unaVez) {
        const webp = await convertirVideo(datos, ['-vf', 'fps=15,scale=320:-2:flags=lanczos', '-loop', '0', '-c:v', 'libwebp_anim', '-quality', '70', '-an'], 'webp');
        if (webp) { try { return { texto: leyenda, foto: ctx.guardarFoto(webp.toString('base64')) }; } catch { } }
    }
    let mime = medio.mimetype || 'application/octet-stream';
    let tipo = c.videoMessage ? 'video' : c.audioMessage ? (c.audioMessage.ptt ? 'voz' : 'audio') : 'documento';
    let nombre = c.documentMessage?.fileName || (tipo === 'video' ? 'video.mp4' : 'audio.ogg');
    // 🎤 Las notas de voz de WhatsApp vienen en OGG: se pasan a M4A, como las graba AsunaChat (suenan en todos los celulares)
    if (c.audioMessage && /ogg|opus/.test(mime)) {
        const m4a = await convertir(datos, ['-c:a', 'aac', '-b:a', '64k', '-f', 'ipod'], 'm4a');
        if (m4a) { datos = m4a; mime = 'audio/mp4'; nombre = tipo === 'voz' ? 'voz.m4a' : 'audio.m4a'; }
    }
    const arch = guardarArchivo(datos, nombre, mime, tipo);
    // 🎞️ El video llega con su portada (un cuadro), como en WhatsApp
    if (tipo === 'video' && ctx.portadaVideo) { const foto = await ctx.portadaVideo(arch.url); if (foto) return { texto: leyenda, arch, foto, unaVez }; }
    return { texto: leyenda, arch, unaVez };   // 1️⃣ audio/video de una vez: se oye/ve una sola vez
}

function guardarArchivo(datos, nombre, mime, tipo) {
    const limpio = String(nombre).replace(/[\\/\0]/g, '_').slice(0, 120);
    const ext = (limpio.match(/\.([A-Za-z0-9]{1,8})$/) || [, 'bin'])[1].toLowerCase();
    const url = crypto.randomBytes(18).toString('base64url') + '.' + ext;
    fs.writeFileSync(path.join(ctx.ARCHIVOS, url), datos);
    return { url, nombre: limpio, mime: String(mime).slice(0, 100), tipo, tam: datos.length };
}

/** Convierte audio con ffmpeg (archivo temporal de entrada y salida). null si falla. */
function convertir(datos, args, ext) { return ffmpeg(datos, ['-vn', '-ac', '1', ...args], ext); }
/** Igual, para video (GIF → WebP animado). */
function convertirVideo(datos, args, ext) { return ffmpeg(datos, args, ext); }
function ffmpeg(datos, args, ext) {
    const base = path.join(os.tmpdir(), 'wa-' + crypto.randomBytes(8).toString('hex'));
    const entrada = base + '.in', salida = base + '.' + ext;
    return new Promise((ok) => {
        try { fs.writeFileSync(entrada, datos); } catch { return ok(null); }
        execFile('ffmpeg', ['-v', 'error', '-y', '-i', entrada, ...args, salida], { timeout: 60000 }, (e) => {
            let r = null;
            try { if (!e) r = fs.readFileSync(salida); } catch { }
            fs.rm(entrada, { force: true }, () => {}); fs.rm(salida, { force: true }, () => {});
            ok(r && r.length ? r : null);
        });
    });
}

// ---------- 👥 Contactos ----------
function guardarContacto(c) {
    const pn = c.phoneNumber && String(c.phoneNumber).includes('@') ? c.phoneNumber : (c.phoneNumber ? String(c.phoneNumber).replace(/\D/g, '') + '@s.whatsapp.net' : null);
    if (pn && c.id && String(c.id).endsWith('@lid')) aprenderLid(c.id, pn);
    const jid = normal(pn || lidANumero.get(normal(c.id)) || c.id);
    if (!esPersona(jid)) return;
    const nombre = c.name ? String(c.name).slice(0, 60) : null;   // solo el nombre de TU agenda (no el que se pone cada quien)
    if (!nombre) return;
    q('INSERT INTO wa_contactos (jid, nombre, numero) VALUES (?,?,?) ON CONFLICT(jid) DO UPDATE SET nombre = excluded.nombre').run(jid, nombre, numeroDe(jid));
    q(`UPDATE usuarios SET nombre = ? WHERE wa_jid = ? AND ${SU}`).run(nombre, jid);
}

// ---------- 🟢 Presencia ----------
const enLineaWA = new Set();   // cuentas de WhatsApp que ahora salen en línea
/** Todos fuera de línea (WhatsApp se desconectó o el Owner cerró la app: ya no llegan avisos). */
function todosFueraDeLinea() { for (const id of enLineaWA) ctx.cambiarPresencia(id, false); enLineaWA.clear(); }
const persAhora = (j) => { const n = normal(j); return q(`SELECT id, nombre FROM usuarios WHERE wa_jid = ? AND ${SU}`).get(lidANumero.get(n) || n) || q(`SELECT id, nombre FROM usuarios WHERE wa_jid = ? AND ${SU}`).get(n); };
function alPresencia({ id, presences }) {
    const chatJid = normal(lidANumero.get(normal(id)) || id);
    const chat = q(`SELECT id FROM chats WHERE wa_jid = ? AND ${SU}`).get(chatJid);
    for (const [quien, p] of Object.entries(presences || {})) {
        const u = persAhora(esGrupo(chatJid) ? quien : chatJid);
        if (!u) continue;
        const estadoP = p?.lastKnownPresence;
        if (estadoP === 'unavailable') {
            enLineaWA.delete(u.id);
            ctx.cambiarPresencia(u.id, false);
            if (Number(p.lastSeen) > 0) q('UPDATE usuarios SET ultima_vez = ? WHERE id = ?').run(Number(p.lastSeen) * 1000, u.id);
        } else if (estadoP) {
            // WhatsApp avisa cuando la persona se va: hasta entonces sigue "en línea" (máx. 10 min sin noticias)
            enLineaWA.add(u.id);
            ctx.cambiarPresencia(u.id, true, 10 * 60_000);
        }
        if ((estadoP === 'composing' || estadoP === 'recording') && chat)
            ctx.avisar(ctx.idDueno(), { tipo: 'escribiendo', chat: chat.id, usuario: u.id, nombre: (estadoP === 'recording' ? '🎤 ' : '') + u.nombre });
    }
}
/** El Owner abrió o cerró AsunaChat: en WhatsApp sale "en línea" solo mientras la app está abierta (como WhatsApp Web).
 *  Al cerrarla vuelve a "no disponible", así el celular vuelve a sonar con los mensajes. */
function presenciaOwner(activa) {
    if (!activa) todosFueraDeLinea();   // sin la app abierta WhatsApp no manda el "en línea" de nadie
    if (estado !== 'conectado' || !sock) return;
    // Con la app abierta: se pide el "en línea" de tus 15 chats privados más recientes (de a uno, con pausa)
    if (activa) for (const c of q(`SELECT c.id, c.wa_jid FROM chats c WHERE c.wa_jid LIKE '%@s.whatsapp.net' AND ${SC} ORDER BY (SELECT MAX(id) FROM mensajes WHERE chat_id = c.id) DESC LIMIT 15`).all())
        enFila(() => suscribir(c));
    const s = sock; Promise.resolve().then(() => s.sendPresenceUpdate(activa ? 'available' : 'unavailable')).catch(() => {});
}
const suscritos = new Map();   // jid → cuándo se pidió su "en línea" (máx. una vez cada 5 min)
/** Al abrir un chat de WhatsApp en AsunaChat se pide ver si esa persona está en línea (como al abrir un chat en WhatsApp Web). */
function suscribir(chat) {
    if (estado !== 'conectado' || !sock || !esPersona(chat.wa_jid)) return;
    if (Date.now() - (suscritos.get(chat.wa_jid) || 0) < 5 * 60_000) return;
    suscritos.set(chat.wa_jid, Date.now());
    Promise.resolve().then(() => sock.presenceSubscribe(chat.wa_jid)).catch(() => {});
}
// 🔁 WhatsApp deja de mandar el "en línea" de la gente al rato: con la app abierta se vuelve a pedir cada 5½ min
setInterval(() => { try { if (estado === 'conectado' && sock && ctx?.enLinea?.(ctx.idDueno())) presenciaOwner(true); } catch { } }, 330_000).unref();
const escribiendoHace = new Map();
/** El Owner está escribiendo en AsunaChat: en WhatsApp sale "escribiendo…" (máx. cada 4 s). */
function escribiendo(chat) {
    if (estado !== 'conectado' || !sock) return;
    if (Date.now() - (escribiendoHace.get(chat.wa_jid) || 0) < 4000) return;
    escribiendoHace.set(chat.wa_jid, Date.now());
    Promise.resolve().then(() => sock.sendPresenceUpdate('composing', chat.wa_jid)).catch(() => {});
}

// ---------- 📸 Estados de WhatsApp ----------
/** Un estado que subió un contacto: sale en los estados de AsunaChat del Owner (solo él lo ve), dura 24 h. */
async function estadoDeWhatsApp(m) {
    const key = m.key || {};
    if (key.fromMe) return;                       // los míos ya los tengo
    const autor = conNumero(key.participant, key.participantAlt);
    if (!esPersona(autor)) return;
    const c = desenvolver(m.message);
    if (c.protocolMessage?.type === 0) {          // lo borró
        const fila = q("SELECT mensaje_id FROM wa_ids WHERE jid = 'status@broadcast' AND wa_id = ?").get(c.protocolMessage.key?.id);
        if (fila?.mensaje_id) { q('DELETE FROM estados WHERE id = ?').run(fila.mensaje_id); avisarOwner({ tipo: 'estado' }); }
        return;
    }
    if (!(c.imageMessage || c.videoMessage || c.extendedTextMessage || c.conversation)) return;
    const reserva = q("INSERT OR IGNORE INTO wa_ids (jid, wa_id, clave, yo, leido) VALUES ('status@broadcast', ?, ?, 0, 1)").run(String(key.id), JSON.stringify(key));
    if (!reserva.changes) return;
    const uid = persona(autor, m.pushName);
    let foto = null, video = null, texto = '', color = '#1A1A1A';
    if (c.imageMessage || c.videoMessage) {
        if (Number((c.imageMessage || c.videoMessage).fileLength) > MAX_MEDIA) return;
        let datos; try { datos = await bajarMedia(m); } catch { return; }
        texto = (c.imageMessage || c.videoMessage).caption || '';
        if (c.imageMessage) { try { foto = ctx.guardarFoto(datos.toString('base64')); } catch { return; } }
        else video = guardarArchivo(datos, 'estado.mp4', c.videoMessage.mimetype || 'video/mp4', 'video').url;
    } else {
        texto = c.conversation || c.extendedTextMessage.text || '';
        const argb = c.extendedTextMessage?.backgroundArgb;
        if (argb != null) color = '#' + (Number(argb) >>> 0).toString(16).padStart(8, '0').slice(2);
    }
    const creado = Number(m.messageTimestamp) ? Number(m.messageTimestamp) * 1000 : Date.now();
    const r = q('INSERT INTO estados (usuario_id, foto, texto, color, creado, video) VALUES (?,?,?,?,?,?)').run(uid, foto, String(texto).slice(0, 700), color, creado, video);
    q("UPDATE wa_ids SET mensaje_id = ? WHERE jid = 'status@broadcast' AND wa_id = ?").run(r.lastInsertRowid, String(key.id));
    avisarOwner({ tipo: 'estado' });
}

// ---------- 📤 Lo que el Owner escribe en un chat de WhatsApp dentro de AsunaChat ----------
/** Antes de guardar el mensaje: ¿se puede mandar a WhatsApp? (si no, ni se guarda). */
function antesDeEnviar(chat, yo) {
    if (yo.id !== ctx.idDueno()) ctx.falla(403, D ? 'Este chat es del WhatsApp de otra cuenta' : 'Este chat es del WhatsApp del Owner');
    // Reconectando: el mensaje se guarda con 🕓 y sale apenas vuelva la conexión. Sin vincular: no se puede.
    if (!sock || !['conectado', 'conectando', 'desconectado'].includes(estado)) ctx.falla(409, 'WhatsApp no está conectado. Revísalo en ' + DONDE);
    const ahora = Date.now();
    while (envios.length && ahora - envios[0] > 60_000) envios.shift();
    if (envios.length >= POR_MINUTO) ctx.falla(429, 'Vas muy rápido: espera un minuto (así WhatsApp no bloquea el número)');
    envios.push(ahora);
}

// ---------- 📬 Envío confirmado ----------
// Antes el mensaje se daba por enviado apenas salía del servidor. Si la conexión con WhatsApp estaba "muerta"
// sin saberlo (pasa tras un corte de internet), se perdía o salía mucho después. Ahora se espera la confirmación
// de WhatsApp; si no llega, se reconecta y se vuelve a mandar con el MISMO id (WhatsApp no lo repite).
const alAbrir = [];          // quienes esperan a que la conexión abra
const esperandoAck = new Map();   // wa_id → { ok, mal }
const ESPERA_ACK = parseInt(process.env.WA_ESPERA_ACK, 10) || 20_000, INTENTOS = 3;   // (las pruebas lo acortan)

function avisarEnvio(chatId, mid, envio) { try { ctx.avisarChat(chatId, { tipo: 'wa_envio', chat: chatId, id: mid, envio }); } catch { } }
function ponerEnvio(chatId, mid, envio) { q('UPDATE wa_ids SET envio = ? WHERE mensaje_id = ? AND yo = 1').run(envio, mid); avisarEnvio(chatId, mid, envio); }
/** Estado de envío de un mensaje propio de WhatsApp: 'enviando' · 'error' · null (enviado o no es de WhatsApp). */
function estadoEnvio(mid) { try { const e = q("SELECT envio FROM wa_ids WHERE mensaje_id = ? AND yo = 1 AND envio IN ('enviando','error') LIMIT 1").get(mid)?.envio; return e || null; } catch { return null; } }

function alAck(id, error) {
    const p = id && esperandoAck.get(String(id));
    if (!p) return;
    esperandoAck.delete(String(id));
    if (error) p.mal(new Error('WhatsApp lo rechazó (código ' + error + ')')); else p.ok();
}

/** Espera a que haya conexión abierta (si se cayó, se pide reconectar ya). */
async function conexionLista(ms) {
    if (estado === 'conectado' && sock?.ws?.isOpen !== false) return;
    if (estado === 'conectado') { estado = 'desconectado'; try { sock?.end?.(new Error('conexión muerta')); } catch { } }   // abierta solo de nombre
    if (estado === 'desconectado') { clearTimeout(temporizador); conectar().catch(() => {}); }
    await new Promise((ok, mal) => { const t = setTimeout(() => mal(new Error('WhatsApp no se pudo conectar')), ms); alAbrir.push(() => { clearTimeout(t); ok(); }); });
}

/** Después de guardar: se manda a WhatsApp sin hacer esperar a la app (🕓 hasta que WhatsApp lo confirme). */
function reenviar(chat, m) {
    m.envio = 'enviando';   // la app lo muestra con 🕓 desde el primer momento
    enviarConfirmado(chat, m).catch(e => {
        console.log('[WhatsApp] No se pudo enviar:', e.message);
        try { ctx.avisoSistema(chat.id, '⚠️ Ese mensaje no se pudo mandar a WhatsApp: ' + e.message + '. Tócalo para reintentar.'); } catch { }
    });
}

async function enviarConfirmado(chat, m) {
    let ultimo = null;
    for (let intento = 1; intento <= INTENTOS; intento++) {
        try {
            await conexionLista(intento === 1 ? 30_000 : 60_000);
            const id = await enviarAWhatsApp(chat, m, intento > 1);
            await new Promise((ok, mal) => {
                const t = setTimeout(() => { esperandoAck.delete(id); mal(Object.assign(new Error('WhatsApp no confirmó'), { sinAck: true })); }, ESPERA_ACK);
                esperandoAck.set(id, { ok: () => { clearTimeout(t); ok(); }, mal: (e) => { clearTimeout(t); mal(e); } });
            });
            ponerEnvio(chat.id, m.id, 'enviado');
            return;
        } catch (e) {
            ultimo = e;
            if (/rechazó/.test(e.message)) break;   // WhatsApp dijo que no: no sirve repetir
            // Sin confirmación: la conexión estaba muerta. Se reconecta y se vuelve a mandar (mismo id).
            if (e.sinAck && estado === 'conectado') { estado = 'desconectado'; try { sock?.end?.(new Error('sin confirmación')); } catch { } }
            await espera(2000 * intento);
        }
    }
    ponerEnvio(chat.id, m.id, 'error');
    throw ultimo || new Error('no se pudo');
}

/** 🔁 El Owner toca un mensaje con ⚠️: se vuelve a mandar. */
function reintentar(mid) {
    const fila = q(`SELECT m.*, c.wa_jid FROM mensajes m JOIN chats c ON c.id = m.chat_id WHERE m.id = ? AND ${SC}`).get(mid);
    if (!fila?.wa_jid) ctx.falla(404, 'Ese mensaje no es de WhatsApp');
    if (!q("SELECT 1 FROM wa_ids WHERE mensaje_id = ? AND yo = 1 AND envio = 'error'").get(mid)) return { ok: true };
    if (!sock || !['conectado', 'conectando', 'desconectado'].includes(estado)) ctx.falla(409, 'WhatsApp no está conectado. Revísalo en ' + DONDE);
    const chat = q('SELECT * FROM chats WHERE id = ?').get(fila.chat_id);
    ponerEnvio(chat.id, mid, 'enviando');
    reenviar(chat, ctx.mensajeParaApp(fila));
    return { ok: true };
}

async function enviarAWhatsApp(chat, m, repetido = false) {
    const jid = chat.wa_jid, salida = mencionesSalientes(m.texto || ''), texto = salida.texto;
    let contenido;
    const unaVez = m.unaVez ? true : undefined;   // 1️⃣ foto/video/audio "ver una vez" sale igual en WhatsApp
    if (m.foto && m.archivo?.tipo !== 'video') {   // (un video trae su miniatura en foto: se manda el video, no la miniatura)
        const datos = fs.readFileSync(path.join(ctx.FOTOS, m.foto));
        contenido = m.sticker ? { sticker: datos } : { image: datos, caption: texto || undefined, viewOnce: unaVez };
    } else if (m.archivo) {
        let datos = fs.readFileSync(path.join(ctx.ARCHIVOS, m.archivo.url));
        const mime = m.archivo.mime || 'application/octet-stream';
        if (m.archivo.tipo === 'voz') {
            // 🎤 WhatsApp quiere las notas de voz en OGG/Opus
            const ogg = await convertir(datos, ['-c:a', 'libopus', '-b:a', '32k', '-f', 'ogg'], 'ogg');
            contenido = ogg ? { audio: ogg, ptt: true, mimetype: 'audio/ogg; codecs=opus', viewOnce: unaVez } : { audio: datos, ptt: true, mimetype: mime, viewOnce: unaVez };
        } else if (m.archivo.tipo === 'audio') contenido = { audio: datos, mimetype: mime, viewOnce: unaVez };
        else if (m.archivo.tipo === 'video') contenido = { video: datos, caption: texto || undefined, mimetype: mime, viewOnce: unaVez };
        else contenido = { document: datos, fileName: m.archivo.nombre, mimetype: mime, caption: texto || undefined };
    } else contenido = { text: texto };
    if (salida.mentions.length && (contenido.text !== undefined || contenido.caption)) contenido.mentions = salida.mentions;   // 🏷️ etiqueta real

    const opciones = {};
    const citado = m.responde?.id && q('SELECT clave, texto FROM wa_ids WHERE mensaje_id = ?').get(m.responde.id);
    if (citado?.clave) opciones.quoted = { key: JSON.parse(citado.clave), message: { conversation: citado.texto || '' } };
    // El id se aparta antes: cuando WhatsApp devuelva este mismo mensaje, no se repite.
    // 🔁 En un reintento se usa el MISMO id: si el primero sí había llegado, WhatsApp no lo duplica.
    const previo = q('SELECT wa_id FROM wa_ids WHERE mensaje_id = ? AND yo = 1 AND jid = ? ORDER BY rowid LIMIT 1').get(m.id, jid)?.wa_id;
    const id = previo || (baileys.generateMessageIDV2 ? baileys.generateMessageIDV2(sock.user?.id) : crypto.randomBytes(10).toString('hex').toUpperCase());
    opciones.messageId = id;
    q("INSERT OR IGNORE INTO wa_ids (jid, wa_id, mensaje_id, clave, texto, yo, leido, envio) VALUES (?,?,?,?,?,1,1,'enviando')")
        .run(jid, id, m.id, JSON.stringify({ remoteJid: jid, fromMe: true, id }), texto || null);
    if (!previo) avisarEnvio(chat.id, m.id, 'enviando');

    // ✍️ Como una persona: "escribiendo…" y una pausa corta según lo largo del mensaje
    const voz = m.archivo?.tipo === 'voz';
    if (!repetido) {
        try { await sock.sendPresenceUpdate(voz ? 'recording' : 'composing', jid); } catch { }
        await espera(Math.min(300 + texto.length * 12, 1200));   // (corta: lo justo para parecer una persona)
    }
    const enviado = await sock.sendMessage(jid, contenido, opciones);
    try { await sock.sendPresenceUpdate('paused', jid); } catch { }
    if (enviado?.key?.id && enviado.key.id !== id) {   // por si WhatsApp le puso otro id
        q("INSERT OR IGNORE INTO wa_ids (jid, wa_id, mensaje_id, clave, texto, yo, leido, envio) VALUES (?,?,?,?,?,1,1,'enviando')").run(jid, enviado.key.id, m.id, JSON.stringify(enviado.key), texto || null);
        return enviado.key.id;
    }
    return id;
}

/** 👀 El Owner abrió el chat en AsunaChat: en WhatsApp también queda leído (palomitas azules, como WhatsApp Web). */
function leido(chat) {
    const sinLeer = q('SELECT clave FROM wa_ids WHERE jid = ? AND yo = 0 AND leido = 0 AND clave IS NOT NULL ORDER BY rowid DESC LIMIT 30').all(chat.wa_jid);
    q('UPDATE wa_ids SET leido = 1 WHERE jid = ? AND leido = 0').run(chat.wa_jid);
    if (sinLeer.length && estado === 'conectado') sock.readMessages(sinLeer.map(x => JSON.parse(x.clave))).catch(() => {});
}

/** 👁 El dueño vio en AsunaChat un estado que llegó de WhatsApp: allá también queda visto. */
function estadoVisto(estadoId) {
    const fila = q("SELECT clave FROM wa_ids WHERE jid = 'status@broadcast' AND mensaje_id = ? AND clave IS NOT NULL").get(estadoId);
    if (!fila || estado !== 'conectado' || !sock) return;
    try { sock.readMessages([JSON.parse(fila.clave)]).catch(() => {}); } catch { }
}

/** 😀 Reacción puesta o quitada desde AsunaChat. */
function reaccion(msj, emoji) {
    const chat = q(`SELECT wa_jid FROM chats WHERE id = ? AND ${SU}`).get(msj.chat_id);
    const fila = chat?.wa_jid && q('SELECT clave FROM wa_ids WHERE mensaje_id = ?').get(msj.id);
    if (!fila?.clave || estado !== 'conectado') return;
    sock.sendMessage(chat.wa_jid, { react: { text: emoji && !emoji.startsWith('sticker:') ? emoji : '', key: JSON.parse(fila.clave) } }).catch(() => {});
}

/** 🗑️ Borrado para todos desde AsunaChat (solo mis mensajes: en WhatsApp no se puede borrar el de otro). */
function borrado(msj) {
    const chat = q(`SELECT wa_jid FROM chats WHERE id = ? AND ${SU}`).get(msj.chat_id);
    const fila = chat?.wa_jid && q('SELECT clave, yo FROM wa_ids WHERE mensaje_id = ?').get(msj.id);
    if (!fila?.clave || !fila.yo || estado !== 'conectado') return;
    sock.sendMessage(chat.wa_jid, { delete: JSON.parse(fila.clave) }).catch(() => {});
}

/** ✏️ Editado desde AsunaChat. */
function editado(msj, texto) {
    const chat = q(`SELECT wa_jid FROM chats WHERE id = ? AND ${SU}`).get(msj.chat_id);
    const fila = chat?.wa_jid && q('SELECT clave, yo FROM wa_ids WHERE mensaje_id = ?').get(msj.id);
    if (!fila?.clave || !fila.yo || estado !== 'conectado') return;
    q('UPDATE wa_ids SET texto = ? WHERE mensaje_id = ?').run(texto, msj.id);
    sock.sendMessage(chat.wa_jid, { text: texto, edit: JSON.parse(fila.clave) }).catch(() => {});
}

// ---------- 🌐 Rutas del panel 👑 › Mi WhatsApp (solo el Owner) ----------
function rutas(ruta, soloOwner, base = '/api/owner/whatsapp') {
    ruta('POST', base + '/reintentar', ({ yo, cuerpo }) => { soloOwner(yo); return reintentar(parseInt(cuerpo.id, 10) || 0); });
    ruta('GET', base, async ({ yo }) => {
        soloOwner(yo);
        let instalado = !!baileys;
        if (!instalado) { try { baileys = await cargar(); instalado = true; } catch { } }
        if (codigoActual && venceCodigo < Date.now()) codigoActual = null;
        const chats = q(`SELECT COUNT(*) n FROM chats WHERE wa_jid IS NOT NULL AND ${SU}`).get().n;
        const contactos = q('SELECT COUNT(*) n FROM wa_contactos').get().n;
        return { instalado, estado, numero: numeroPropio ? '+' + numeroPropio : null, codigo: estado === 'esperando_codigo' ? codigoActual : null, chats, contactos, estadosAWhatsApp: estadosAWhatsApp(), prueba: !!D };
    });

    // 📞 Rechazar desde AsunaChat una llamada de WhatsApp que está sonando
    ruta('POST', base + '/rechazar', async ({ yo, cuerpo }) => {
        soloOwner(yo);
        if (!(await rechazarLlamada(String(cuerpo.id || '')))) ctx.falla(404, 'Esa llamada ya terminó');
        return { ok: true };
    });

    // 🎙️ Contestar, llamar, silenciar y colgar (voz)
    ruta('POST', base + '/llamada/contestar', async ({ yo, cuerpo }) => {
        soloOwner(yo);
        const r = await contestarLlamada(String(cuerpo.id || ''));
        if (!r) ctx.falla(404, 'Esa llamada ya terminó o no se puede contestar aquí');
        return r;
    });
    ruta('POST', base + '/llamada/llamar', async ({ yo, cuerpo }) => { soloOwner(yo); return hacerLlamada(parseInt(cuerpo.chat, 10) || 0, !!cuerpo.video); });
    ruta('POST', base + '/llamada/camara', async ({ yo, cuerpo }) => {
        soloOwner(yo);
        const s = enCurso.get(String(cuerpo.id || ''));
        if (s?.video) await (cuerpo.encendida ? s.call.resumeVideo() : s.call.stopVideo()).catch(() => {});
        return { ok: !!s };
    });
    ruta('POST', base + '/llamada/silencio', async ({ yo, cuerpo }) => {
        soloOwner(yo);
        const s = enCurso.get(String(cuerpo.id || ''));
        if (s) await s.call.setMuted(!!cuerpo.silencio).catch(() => {});
        return { ok: !!s };
    });
    ruta('POST', base + '/llamada/colgar', ({ yo, cuerpo }) => { soloOwner(yo); terminarLlamada(String(cuerpo.id || '')); return { ok: true }; });

    // 📸 Prender o apagar "mis estados de AsunaChat también salen en WhatsApp"
    ruta('POST', base + '/estados', ({ yo, cuerpo }) => {
        soloOwner(yo);
        if (D) ctx.falla(403, 'En las cuentas de prueba los estados no salen en WhatsApp');
        q('INSERT OR REPLACE INTO wa_ajustes (clave, valor) VALUES (?, ?)').run('estados', cuerpo.activo ? '1' : '0');
        return { estadosAWhatsApp: estadosAWhatsApp() };
    });

    ruta('POST', base + '/vincular', async ({ yo, cuerpo }) => {
        soloOwner(yo);
        const numero = String(cuerpo.numero ?? '').replace(/\D/g, '');
        if (numero.length < 8 || numero.length > 15) ctx.falla(400, 'Escribe el número completo con el código del país (ej: 573001234567)');
        if (estado === 'conectado') ctx.falla(409, 'Ya hay un WhatsApp vinculado. Desvincúlalo primero.');
        if (D && cuerpo.acepto !== true) ctx.falla(400, 'Primero lee y acepta el aviso del riesgo de bloqueo');
        // 🚫 Sin duplicados: el mismo número no puede estar en dos sesiones (saldría todo dos veces)
        if (otrasSesiones(D).some(o => o.numero() === numero)) ctx.falla(409, 'Ese WhatsApp ya está vinculado en otra cuenta de AsunaChat');
        numeroPedido = numero;
        // 🛡️ Pedir muchos códigos seguidos es de lo que más llama la atención de WhatsApp
        while (pedidosCodigo.length && Date.now() - pedidosCodigo[0] > 60 * 60_000) pedidosCodigo.shift();
        if (pedidosCodigo.length >= 3) ctx.falla(429, 'Ya pediste 3 códigos en la última hora. Espera un rato para no arriesgar el número.');
        pedidosCodigo.push(Date.now());
        try { baileys = baileys || await cargar(); } catch { ctx.falla(503, 'Falta instalar WhatsApp en el servidor (vuelve a correr instalar.sh)'); }
        clearTimeout(temporizador);
        borrarSesion();   // vincular empieza de cero (sin historial)
        let codigo;
        try { codigo = await conectar(numero); }
        catch (e) { estado = 'sin_vincular'; numeroPedido = null; generacion++; try { sock?.end?.(undefined); } catch { } ctx.falla(502, 'No se pudo pedir el código: ' + e.message); }
        return { codigo, minutos: 3 };
    });

    // 👥 Mis contactos de WhatsApp (los de la agenda del celular) para empezar un chat
    ruta('GET', base + '/contactos', ({ yo }) => {
        soloOwner(yo);
        return { contactos: q('SELECT jid, nombre, numero FROM wa_contactos ORDER BY nombre COLLATE NOCASE LIMIT 3000').all()
            .map(c => ({ jid: c.jid, nombre: c.nombre, numero: c.numero ? '+' + c.numero : null })) };
    });
    // 💬 Abrir (o crear) el chat de AsunaChat con un contacto de WhatsApp
    ruta('POST', base + '/abrir', ({ yo, cuerpo }) => {
        soloOwner(yo);
        const jid = String(cuerpo.jid || '');
        if (!q('SELECT 1 FROM wa_contactos WHERE jid = ?').get(jid)) ctx.falla(404, 'Ese contacto no está en tu agenda de WhatsApp');
        const chat = chatDe(jid, persona(jid, null));
        q("INSERT OR IGNORE INTO miembros (chat_id, usuario_id, unido) VALUES (?,?,?)").run(chat.id, ctx.idDueno(), Date.now());
        return { chat: { id: chat.id } };
    });

    // 🔌 Desvincular: se cierra la sesión. Los chats ya guardados se quedan en AsunaChat (como historial).
    ruta('POST', base + '/desvincular', async ({ yo }) => {
        soloOwner(yo);
        await apagar();
        return { ok: true };
    });
}

/** 🔌 Cierra la sesión de WhatsApp (sale de "Dispositivos vinculados") y borra sus credenciales. Los chats se quedan. */
async function apagar() {
    clearTimeout(temporizador); clearTimeout(vigia);
    const s = sock; generacion++; sock = null;
    try { await s?.logout?.(); } catch { }
    try { s?.end?.(undefined); } catch { }
    borrarSesion();
    todosFueraDeLinea();
    estado = 'sin_vincular'; numeroPropio = null; numeroPedido = null; codigoActual = null;
}

return {
    D, iniciar, rutas, apagar, subirEstado, estadoEnvio, estadoVisto, audioLlamada, videoLlamada, antesDeEnviar, reenviar, leido, reaccion, borrado, editado,
    presenciaOwner, suscribir, escribiendo, nombrarMenciones, nombreLegible, mencionesSalientes,
    estado: () => estado, numero: () => numeroPropio || numeroPedido,
    _reset: () => { baileys = null; },
};
}

// ==========================================
// 🧪 Cuentas de prueba con su propio WhatsApp (pocas: el VPS es de 1 núcleo y 2 GB)
// - Solo el Owner da o quita el permiso (usuarios.wa_vincular), desde el panel 👑 › Cuentas.
// - Cada cuenta permitida tiene SU sesión: si una se cae, reconecta sola sin tocar las demás.
// - Máximo WA_MAX_SESIONES sesiones contando la del Owner (3 si no se dice otra cosa).
// ==========================================
const owner = crearSesion(0);
const invitadas = new Map();   // id de la cuenta → su sesión
const MAX_SESIONES = Math.max(1, parseInt(process.env.WA_MAX_SESIONES, 10) || 3);
let base = null;               // el ctx de servidor.js
const q0 = (sql) => base.db.prepare(sql);
const otrasSesiones = (D) => [owner, ...invitadas.values()].filter(s => s.D !== D);
const permitido = (uid) => !!uid && !!q0('SELECT 1 FROM usuarios WHERE id = ? AND wa_vincular = 1 AND IFNULL(suspendido, 0) = 0').get(uid);
/** La sesión de una cuenta de prueba (se arma la primera vez que hace falta). */
function invitada(uid) {
    let s = invitadas.get(uid);
    if (s) return s;
    if (!permitido(uid)) return null;
    if (invitadas.size + 1 >= MAX_SESIONES) base.falla(429, 'Ya hay demasiados WhatsApp vinculados en el servidor. Intenta más tarde.');
    s = crearSesion(uid);
    invitadas.set(uid, s);
    s.iniciar(base);
    return s;
}
/** De quién es un chat de WhatsApp: su sesión (o null si la cuenta ya no tiene permiso). */
function sesionDeChat(chat) {
    const d = chat && ('wa_dueno' in chat ? chat.wa_dueno : q0('SELECT wa_dueno FROM chats WHERE id = ?').get(chat.id)?.wa_dueno);
    return d ? invitadas.get(d) || null : owner;
}
const sesionDeMensaje = (msj) => sesionDeChat({ id: msj.chat_id });
/** ¿Es una cuenta "de WhatsApp"? → de quién es (su dueño ve sus estados). null = cuenta normal. */
function duenoDe(uid) {
    const u = q0('SELECT wa_jid, wa_dueno FROM usuarios WHERE id = ?').get(uid);
    return u?.wa_jid ? (u.wa_dueno || base.idDueno()) : null;
}

function iniciar(c) {
    base = c;
    owner.iniciar(c);   // (hace las columnas e índices nuevos)
    // Las cuentas de prueba que ya estaban vinculadas se vuelven a conectar solas
    for (const { id } of q0('SELECT id FROM usuarios WHERE wa_vincular = 1 AND IFNULL(suspendido, 0) = 0 ORDER BY id').all()) {
        if (!fs.existsSync(path.join(c.DATOS, 'whatsapp', 'u' + id, 'sesion', 'creds.json'))) continue;
        try { invitada(id); } catch (e) { console.log('[WhatsApp] Cuenta de prueba sin sesión:', e.message); }
    }
}

function rutas(ruta, soloOwner) {
    owner.rutas(ruta, soloOwner);   // 👑 las de siempre: /api/owner/whatsapp/…

    // 🧪 /api/whatsapp/…: lo mismo, pero para la cuenta de prueba que entra (cada una ve y maneja SOLO su WhatsApp)
    const manejadores = new Map(), rutasDe = new WeakMap();
    const lado = crearSesion(-1);   // (solo para saber qué rutas hay; no se conecta nunca)
    lado.rutas((metodo, camino) => manejadores.set(metodo + ' ' + camino, true), () => { }, '');
    for (const llave of manejadores.keys()) {
        const [metodo, sub] = llave.split(' ');
        ruta(metodo, '/api/whatsapp' + sub, (args) => {
            const { yo } = args;
            if (base.idDueno() === yo.id) base.falla(400, 'Tu WhatsApp está en el panel 👑 › Mi WhatsApp');
            if (!permitido(yo.id)) base.falla(403, 'Tu cuenta no tiene permiso para vincular WhatsApp');
            const s = invitada(yo.id);
            let h = rutasDe.get(s);
            if (!h) {
                h = new Map();
                s.rutas((m, c, f) => h.set(m + ' ' + c, f), (quien) => { if (quien.id !== s.D) base.falla(403, 'No es tu WhatsApp'); }, '');
                rutasDe.set(s, h);
            }
            return h.get(llave)(args);
        });
    }

    // 👑 Dar o quitar el permiso (por id o por @usuario)
    ruta('POST', '/api/owner/whatsapp/permitir', async ({ yo, cuerpo }) => {
        soloOwner(yo);
        const u = cuerpo.usuario_id ? q0('SELECT * FROM usuarios WHERE id = ?').get(parseInt(cuerpo.usuario_id, 10) || 0)
            : q0('SELECT * FROM usuarios WHERE usuario = ?').get(String(cuerpo.usuario || '').trim().replace(/^@/, '').toLowerCase());
        if (!u || u.wa_jid) base.falla(404, 'Esa cuenta no existe');
        if (u.id === base.idDueno()) base.falla(400, 'Tu WhatsApp ya está en 👑 › Mi WhatsApp');
        const dar = cuerpo.permitir !== false;
        if (dar && !u.wa_vincular && q0('SELECT COUNT(*) n FROM usuarios WHERE wa_vincular = 1').get().n + 1 >= MAX_SESIONES)
            base.falla(429, `Máximo ${MAX_SESIONES - 1} cuenta(s) de prueba con WhatsApp (el servidor es pequeño)`);
        q0('UPDATE usuarios SET wa_vincular = ? WHERE id = ?').run(dar ? 1 : 0, u.id);
        if (!dar) { const s = invitadas.get(u.id); invitadas.delete(u.id); if (s) await s.apagar(); }   // se desvincula y se borran sus credenciales
        base.avisar(u.id, { tipo: 'whatsapp_permiso', permitido: dar });
        return { ok: true, usuario: u.usuario, permitido: dar };
    });
    ruta('GET', '/api/owner/whatsapp/permitidos', ({ yo }) => {
        soloOwner(yo);
        return { max: MAX_SESIONES - 1, cuentas: q0('SELECT id, usuario, nombre FROM usuarios WHERE wa_vincular = 1 ORDER BY id').all()
            .map(u => ({ ...u, estado: invitadas.get(u.id)?.estado() || 'sin_vincular' })) };
    });
}

/** Estado de envío de un mensaje propio de WhatsApp (busca en la sesión de cada quien). */
function estadoEnvio(mid) {
    const e = owner.estadoEnvio(mid);
    if (e || !invitadas.size) return e;
    for (const s of invitadas.values()) { const x = s.estadoEnvio(mid); if (x) return x; }
    return null;
}
/** 🟢 Alguien abrió o cerró AsunaChat: si tiene WhatsApp vinculado, sale "en línea" allá también. */
function presencia(uid, activa) {
    if (uid === base?.idDueno()) return owner.presenciaOwner(activa);
    invitadas.get(uid)?.presenciaOwner(activa);
}
function antesDeEnviar(chat, yo) {
    const s = sesionDeChat(chat);
    if (!s) base.falla(409, 'Ese WhatsApp ya no está vinculado');
    return s.antesDeEnviar(chat, yo);
}
const conSesion = (f) => (chat, ...r) => { const s = sesionDeChat(chat); return s ? s[f](chat, ...r) : undefined; };
const conSesionMsj = (f) => (msj, ...r) => { const s = sesionDeMensaje(msj); return s ? s[f](msj, ...r) : undefined; };
/** 🏷️ "@número" → "@Nombre": con los contactos del WhatsApp DUEÑO de ese chat (nunca con los de otro). */
function nombrarMenciones(texto, chatId) {
    if (!chatId || !invitadas.size) return owner.nombrarMenciones(texto);
    const s = sesionDeChat({ id: chatId });
    return s ? s.nombrarMenciones(texto) : { texto, etiquetas: [] };
}

module.exports = {
    nombreLegible: owner.nombreLegible,
    mencionesSalientes: owner.mencionesSalientes,
    iniciar, rutas, estadoEnvio, presencia, antesDeEnviar, nombrarMenciones, duenoDe,
    subirEstado: owner.subirEstado, audioLlamada: owner.audioLlamada, videoLlamada: owner.videoLlamada, presenciaOwner: owner.presenciaOwner,
    reenviar: conSesion('reenviar'), leido: conSesion('leido'), suscribir: conSesion('suscribir'), escribiendo: conSesion('escribiendo'),
    reaccion: conSesionMsj('reaccion'), borrado: conSesionMsj('borrado'), editado: conSesionMsj('editado'),
    esDeWhatsApp: (uid) => !!duenoDe(uid),
    /** 👁 Estado de WhatsApp visto en AsunaChat: lo marca visto en la sesión de WhatsApp de su dueño. */
    estadoVisto: (e) => {
        const u = q0('SELECT wa_jid, wa_dueno FROM usuarios WHERE id = ?').get(e.usuario_id);
        if (!u?.wa_jid) return;
        const s = u.wa_dueno ? invitadas.get(u.wa_dueno) : owner;
        s?.estadoVisto(e.id);
    },
    tieneWhatsApp: (uid) => invitadas.has(uid),
    _pruebas: {
        cambiarCarga: (f) => { cargar = f; for (const s of [owner, ...invitadas.values()]) s._reset(); },
        cambiarMedia: (f) => { bajarMediaF = f; }, sinPausas: () => { PAUSA_CONSULTAS = 0; },
        cambiarVoip: (f) => { cargarVoip = f; voip = null; }, estado: () => owner.estado(),
        sesion: (uid) => invitadas.get(uid), max: () => MAX_SESIONES,
    },
};

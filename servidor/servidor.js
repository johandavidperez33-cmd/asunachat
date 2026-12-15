// ==========================================
// 💬 AsunaChat — servidor (sin paquetes extra: solo Node 22)
// Cuentas, chats privados, grupos con admins, mensajes de texto y fotos.
// Tiempo real con "eventos" (SSE): la app deja una conexión abierta y aquí se le avisa de cada mensaje.
// Todo vive en la carpeta datos/ (base de datos + fotos): para mudarse de servidor basta copiarla.
// ==========================================
const http = require('http');
const fs = require('fs');
const path = require('path');
const crypto = require('crypto');
const { DatabaseSync } = require('node:sqlite');

const PUERTO = parseInt(process.env.PUERTO, 10) || 8200;
const DATOS = process.env.DATOS || path.join(__dirname, 'datos');
const FOTOS = path.join(DATOS, 'fotos');
const MAX_FOTO = 12 * 1024 * 1024;     // 12 MB por foto (alta calidad)
const MAX_TEXTO = 4000;                // letras por mensaje
const MAX_ARCHIVO = 50 * 1024 * 1024;  // 50 MB por video, audio o documento (sin comprimir)
const MAX_SUBIDA_FOTO = 40 * 1024 * 1024;     // 📤 subida directa: fotos 4K
const MAX_SUBIDA_ARCHIVO = 500 * 1024 * 1024; // 📤 subida directa: videos 4K y archivos grandes
const MAX_CUERPO = 75 * 1024 * 1024;   // tamaño máximo de una petición (el archivo llega en base64)
const ARCHIVOS = path.join(DATOS, 'archivos');
fs.mkdirSync(FOTOS, { recursive: true });
fs.mkdirSync(ARCHIVOS, { recursive: true });

// ---------- 🗄️ Base de datos ----------
const db = new DatabaseSync(path.join(DATOS, 'asunachat.db'));
db.exec(`
PRAGMA journal_mode = WAL;
PRAGMA synchronous = NORMAL;
PRAGMA busy_timeout = 5000;
PRAGMA foreign_keys = ON;
CREATE TABLE IF NOT EXISTS usuarios (
  id INTEGER PRIMARY KEY, usuario TEXT UNIQUE NOT NULL COLLATE NOCASE, nombre TEXT NOT NULL,
  clave TEXT NOT NULL, creado INTEGER NOT NULL);
CREATE TABLE IF NOT EXISTS sesiones (
  token TEXT PRIMARY KEY, usuario_id INTEGER NOT NULL REFERENCES usuarios(id) ON DELETE CASCADE, creado INTEGER NOT NULL);
CREATE TABLE IF NOT EXISTS chats (
  id INTEGER PRIMARY KEY, tipo TEXT NOT NULL, nombre TEXT, clave_privado TEXT UNIQUE,
  invitacion TEXT UNIQUE, creado_por INTEGER, creado INTEGER NOT NULL);
CREATE TABLE IF NOT EXISTS miembros (
  chat_id INTEGER NOT NULL REFERENCES chats(id) ON DELETE CASCADE,
  usuario_id INTEGER NOT NULL REFERENCES usuarios(id) ON DELETE CASCADE,
  rol TEXT NOT NULL DEFAULT 'miembro', leido INTEGER NOT NULL DEFAULT 0, unido INTEGER NOT NULL,
  PRIMARY KEY (chat_id, usuario_id));
CREATE TABLE IF NOT EXISTS mensajes (
  id INTEGER PRIMARY KEY, chat_id INTEGER NOT NULL REFERENCES chats(id) ON DELETE CASCADE,
  usuario_id INTEGER, texto TEXT, foto TEXT, sistema INTEGER NOT NULL DEFAULT 0, creado INTEGER NOT NULL);
CREATE INDEX IF NOT EXISTS idx_mensajes_chat ON mensajes(chat_id, id);
CREATE TABLE IF NOT EXISTS reacciones (
  mensaje_id INTEGER NOT NULL REFERENCES mensajes(id) ON DELETE CASCADE, usuario_id INTEGER NOT NULL, emoji TEXT NOT NULL,
  PRIMARY KEY (mensaje_id, usuario_id));
CREATE TABLE IF NOT EXISTS llamadas (
  id INTEGER PRIMARY KEY, de INTEGER NOT NULL, para INTEGER NOT NULL, video INTEGER NOT NULL DEFAULT 0,
  creado INTEGER NOT NULL, estado TEXT NOT NULL DEFAULT 'sonando', duracion INTEGER NOT NULL DEFAULT 0);
CREATE TABLE IF NOT EXISTS reportes (
  id INTEGER PRIMARY KEY, de INTEGER NOT NULL, tipo TEXT NOT NULL, objetivo INTEGER NOT NULL, motivo TEXT, creado INTEGER NOT NULL);
CREATE TABLE IF NOT EXISTS bloqueos (
  usuario_id INTEGER NOT NULL, bloqueado_id INTEGER NOT NULL, PRIMARY KEY (usuario_id, bloqueado_id));
CREATE INDEX IF NOT EXISTS idx_miembros_usuario ON miembros(usuario_id);
CREATE TABLE IF NOT EXISTS estados (
  id INTEGER PRIMARY KEY, usuario_id INTEGER NOT NULL REFERENCES usuarios(id) ON DELETE CASCADE,
  foto TEXT, texto TEXT, color TEXT, creado INTEGER NOT NULL);
CREATE TABLE IF NOT EXISTS contactos (
  usuario_id INTEGER NOT NULL REFERENCES usuarios(id) ON DELETE CASCADE, contacto_id INTEGER NOT NULL REFERENCES usuarios(id) ON DELETE CASCADE,
  nombre TEXT, creado INTEGER NOT NULL, PRIMARY KEY (usuario_id, contacto_id));
CREATE TABLE IF NOT EXISTS priv_estados (
  usuario_id INTEGER NOT NULL REFERENCES usuarios(id) ON DELETE CASCADE, otro_id INTEGER NOT NULL REFERENCES usuarios(id) ON DELETE CASCADE,
  PRIMARY KEY (usuario_id, otro_id));
CREATE TABLE IF NOT EXISTS instantaneas (
  id INTEGER PRIMARY KEY, usuario_id INTEGER NOT NULL REFERENCES usuarios(id) ON DELETE CASCADE,
  foto TEXT NOT NULL, texto TEXT, creado INTEGER NOT NULL);
CREATE TABLE IF NOT EXISTS inst_vistas (
  inst_id INTEGER NOT NULL REFERENCES instantaneas(id) ON DELETE CASCADE,
  usuario_id INTEGER NOT NULL REFERENCES usuarios(id) ON DELETE CASCADE, reaccion TEXT, creado INTEGER NOT NULL,
  PRIMARY KEY (inst_id, usuario_id));
CREATE TABLE IF NOT EXISTS vistas (
  estado_id INTEGER NOT NULL REFERENCES estados(id) ON DELETE CASCADE,
  usuario_id INTEGER NOT NULL REFERENCES usuarios(id) ON DELETE CASCADE, creado INTEGER NOT NULL,
  PRIMARY KEY (estado_id, usuario_id));
`);
// Columnas nuevas (si la base ya existía, se agregan sin borrar nada)
for (const [tabla, col] of [['usuarios', 'foto TEXT'], ['usuarios', 'ultima_vez INTEGER'], ['usuarios', 'info TEXT'], ['usuarios', 'nota TEXT'], ['usuarios', 'nota_creado INTEGER'], ['usuarios', 'instantanea TEXT'], ['usuarios', 'priv_estados TEXT'], ['vistas', 'reaccion TEXT'], ['usuarios', 'instantanea_creado INTEGER'],
    ['chats', 'foto TEXT'], ['mensajes', 'responde_a INTEGER'], ['mensajes', 'una_vez INTEGER NOT NULL DEFAULT 0'], ['mensajes', 'borrado INTEGER NOT NULL DEFAULT 0'],
    ['mensajes', 'editado INTEGER'], ['mensajes', 'menciones TEXT'],
    ['mensajes', 'archivo TEXT'], ['mensajes', 'archivo_nombre TEXT'], ['mensajes', 'archivo_mime TEXT'], ['mensajes', 'archivo_tipo TEXT'], ['mensajes', 'archivo_tam INTEGER'], ['mensajes', 'sticker INTEGER'], ['instantaneas', "audiencia TEXT NOT NULL DEFAULT 'amigos'"], ['usuarios', 'telefono TEXT'],
    // ⚙️ Ajustes del grupo (como WhatsApp): quién envía, quién edita la info, quién agrega gente y si hay que aprobar a los nuevos
    ['chats', "aj_enviar TEXT NOT NULL DEFAULT 'todos'"], ['chats', "aj_editar TEXT NOT NULL DEFAULT 'todos'"],
    ['chats', "aj_agregar TEXT NOT NULL DEFAULT 'admins'"], ['chats', 'aj_aprobar INTEGER NOT NULL DEFAULT 0'], ['chats', 'descripcion TEXT'],
    // 🛡️ Moderación del owner: cuentas suspendidas y estado de cada reporte
    ['usuarios', 'suspendido INTEGER NOT NULL DEFAULT 0'], ['reportes', "estado TEXT NOT NULL DEFAULT 'pendiente'"], ['reportes', 'chat_id INTEGER'],
    // ✓✓ Hasta qué mensaje le LLEGÓ a cada miembro (aunque no lo haya leído)
    ['miembros', 'entregado INTEGER NOT NULL DEFAULT 0'],
    // 🎵 Música de estados y notas (canción elegida: título, artista, portada, enlace del fragmento y desde qué segundo)
    ['estados', 'musica TEXT'], ['usuarios', 'nota_musica TEXT'],
    // 🔒 Estado oculto: solo lo ve su dueño (se puede volver a mostrar)
    ['estados', 'oculto INTEGER NOT NULL DEFAULT 0']]) {
    try { db.exec(`ALTER TABLE ${tabla} ADD COLUMN ${col}`); } catch { /* ya existía */ }
}
const q = (sql) => db.prepare(sql);
// 🙋 Solicitudes para entrar a grupos que piden aprobación
db.exec('CREATE TABLE IF NOT EXISTS solicitudes (chat_id INTEGER NOT NULL REFERENCES chats(id) ON DELETE CASCADE, usuario_id INTEGER NOT NULL REFERENCES usuarios(id) ON DELETE CASCADE, creado INTEGER NOT NULL, PRIMARY KEY (chat_id, usuario_id))');
// 📱 Un número de teléfono = una sola cuenta (como WhatsApp)
db.exec('CREATE UNIQUE INDEX IF NOT EXISTS usuarios_telefono ON usuarios(telefono) WHERE telefono IS NOT NULL');
const ahora = () => Date.now();
const aleatorio = (n = 24) => crypto.randomBytes(n).toString('base64url');
// Código corto para invitar (sin letras que se confunden: 0/o, 1/l/i)
const codigoCorto = () => Array.from(crypto.randomBytes(6), b => 'abcdefghjkmnpqrstuvwxyz23456789'[b % 31]).join('');

// ---------- 🔐 Contraseñas ----------
function cifrarClave(clave) {
    const sal = crypto.randomBytes(16);
    return sal.toString('hex') + ':' + crypto.scryptSync(clave, sal, 32).toString('hex');
}
function claveCorrecta(clave, guardada) {
    const [sal, hash] = String(guardada).split(':');
    const calc = crypto.scryptSync(clave, Buffer.from(sal, 'hex'), 32);
    return crypto.timingSafeEqual(calc, Buffer.from(hash, 'hex'));
}

// Freno a quien prueba muchas contraseñas (por IP): 10 intentos cada 10 min
const intentos = new Map();
function frenado(ip) {
    const t = ahora(), lista = (intentos.get(ip) || []).filter(x => t - x < 10 * 60 * 1000);
    intentos.set(ip, lista);
    return lista.length >= 10;
}
function anotarIntento(ip) { (intentos.get(ip) || intentos.set(ip, []).get(ip)).push(ahora()); }

// ---------- 📡 Tiempo real ----------
const conexiones = new Map(); // usuario_id -> Set(res)
function avisar(usuarioId, evento) {
    for (const res of conexiones.get(usuarioId) || []) res.write(`data: ${JSON.stringify(evento)}\n\n`);
}
function avisarChat(chatId, evento) {
    for (const { usuario_id } of q('SELECT usuario_id FROM miembros WHERE chat_id = ?').all(chatId)) avisar(usuario_id, evento);
}
setInterval(() => { for (const s of conexiones.values()) for (const res of s) res.write(': latido\n\n'); }, 10000).unref();

// ---------- 🧩 Ayudantes ----------
const presenciaActiva = new Map();
const enLinea = (uid) => (presenciaActiva.get(uid) || 0) > Date.now() || uid === IA_ID;
function cambiarPresencia(uid, activa) {
    const antes = presenciaActiva.has(uid);
    if (activa) presenciaActiva.set(uid, Date.now() + 35000);
    else presenciaActiva.delete(uid);
    if (antes === activa) return;
    const t = ahora();
    if (!activa) q('UPDATE usuarios SET ultima_vez = ? WHERE id = ?').run(t, uid);
    for (const contacto of contactosDe(uid)) avisar(contacto, { tipo: 'presencia', usuario: uid, enLinea: activa, ultimaVez: t });
}
setInterval(() => { for (const [uid, vence] of presenciaActiva) if (vence <= Date.now()) cambiarPresencia(uid, false); }, 3000).unref();
// ✔️ El creador de AsunaChat (la primera cuenta que se creó, sin contar a Asuna IA): chulito azul y etiqueta "Creador"
// 👑 Quién es el dueño: 1) el que dejó guardado el bot (su número de Owner), 2) el número de OWNER_TELEFONO,
//    3) la primera cuenta creada. Se recuerda en "ajustes" para que no cambie solo.
db.exec('CREATE TABLE IF NOT EXISTS ajustes (clave TEXT PRIMARY KEY, valor TEXT)');
const ajuste = (k) => q('SELECT valor FROM ajustes WHERE clave = ?').get(k)?.valor;
const guardarAjuste = (k, v) => q('INSERT INTO ajustes (clave, valor) VALUES (?, ?) ON CONFLICT(clave) DO UPDATE SET valor = excluded.valor').run(k, String(v));
let idCreador;
function idDueno() {
    if (idCreador) return idCreador;
    const valido = (id) => id && q("SELECT id FROM usuarios WHERE id = ? AND id <> ? AND usuario <> 'asunaia' AND usuario NOT LIKE 'eliminada_%'").get(id, idBot())?.id;
    const tel = String(process.env.OWNER_TELEFONO || '').replace(/\D/g, '');
    idCreador = valido(parseInt(ajuste('owner_id'), 10))
        || (tel && q('SELECT id FROM usuarios WHERE telefono = ?').get(tel)?.id)
        || q("SELECT MIN(id) id FROM usuarios WHERE id <> ? AND usuario <> 'asunaia' AND usuario NOT LIKE 'eliminada_%'").get(idBot())?.id;
    return idCreador;
}
function esCreador(id) { return !!id && id === idDueno(); }
const insignias = (id) => ({ ...(esCreador(id) ? { verificado: true, creador: true } : { verificado: false, creador: false }), ...(id && id === idBot() ? { bot: true } : {}) });
const idBot = () => BOT_ID;   // (BOT_ID se crea más abajo; esto solo se usa al atender pedidos)
const publico = (u) => u && { id: u.id, usuario: u.usuario, nombre: u.nombre, foto: u.foto || null, info: u.info || '', ...insignias(u.id),
    enLinea: enLinea(u.id), ultimaVez: u.ultima_vez || null,
    // 💭 Nota (como Instagram): dura 24 h, sale encima de la foto en la lista de chats
    nota: u.nota && u.nota_creado > Date.now() - DIA ? u.nota : null,
    notaMusica: u.nota_musica && u.nota_creado > Date.now() - DIA ? leerMusica(u.nota_musica) : null,
    instantanea: null };   // (el sistema viejo de instantáneas se reemplazó por /api/instantaneas)
const DIA = 24 * 60 * 60 * 1000;
// 📱 Mis datos (incluye MI teléfono; a los demás nunca se les muestra el número de nadie)
const mio = (u) => u && { ...publico(u), telefono: u.telefono || null };
/** Deja el número solo con dígitos y con código de país: "+57 300 123 4567" → "573001234567". */
function telefonoValido(v) {
    const t = String(v ?? '').replace(/[\s\-().]/g, '').replace(/^\+/, '').replace(/^00/, '');
    if (!/^[1-9]\d{7,14}$/.test(t)) falla(400, 'Teléfono: escríbelo con el código de país, ej. +57 300 123 4567');
    return t;
}
const pareceTelefono = (v) => /^\+?[\d\s\-().]{8,20}$/.test(String(v ?? '').trim());

// 🖼️ Guarda una foto que llega en base64 (JPG o PNG, máx. 3 MB) y devuelve su nombre
function guardarFoto(b64) {
    const datos = Buffer.from(String(b64), 'base64');
    if (!datos.length || datos.length > MAX_FOTO) falla(400, 'La foto es muy pesada (máximo 12 MB)');
    const jpg = datos[0] === 0xff && datos[1] === 0xd8, png = datos[0] === 0x89 && datos[1] === 0x50;
    // WEBP (los stickers del bot vienen así)
    const webp = datos.length > 12 && datos.toString('ascii', 0, 4) === 'RIFF' && datos.toString('ascii', 8, 12) === 'WEBP';
    if (!jpg && !png && !webp) falla(400, 'Solo fotos JPG, PNG o WEBP');
    const nombre = aleatorio(18) + (jpg ? '.jpg' : png ? '.png' : '.webp');
    fs.writeFileSync(path.join(FOTOS, nombre), datos);
    return nombre;
}
const borrarFoto = (n) => { if (n) fs.rm(path.join(FOTOS, n), { force: true }, () => {}); };
// Personas que comparten algún chat conmigo (las que ven mis estados y mi "en línea")
const contactosDe = (uid) => q('SELECT DISTINCT m2.usuario_id id FROM miembros m1 JOIN miembros m2 ON m2.chat_id = m1.chat_id WHERE m1.usuario_id = ? AND m2.usuario_id != ?')
    .all(uid, uid).map(r => r.id);
// 🔒 ¿Puede [quien] ver los estados de [dueno]? todos = mis chats · contactos = solo mis contactos guardados
//    excepto = mis chats menos los elegidos · solo = solo los elegidos
// 📸 ¿Puede [quien] ver esta instantánea? amigos = según privacidad de estados · contactos = solo mis contactos guardados
function puedeVerInst(i, quien) {
    if (i.audiencia === 'contactos') return i.usuario_id === quien || !!q('SELECT 1 FROM contactos WHERE usuario_id = ? AND contacto_id = ?').get(i.usuario_id, quien);
    return puedeVerEstados(i.usuario_id, quien);
}
function puedeVerEstados(dueno, quien) {
    if (dueno === quien) return true;
    const modo = q('SELECT priv_estados p FROM usuarios WHERE id = ?').get(dueno)?.p || 'todos';
    const enLista = !!q('SELECT 1 FROM priv_estados WHERE usuario_id = ? AND otro_id = ?').get(dueno, quien);
    if (modo === 'contactos') return !!q('SELECT 1 FROM contactos WHERE usuario_id = ? AND contacto_id = ?').get(dueno, quien);
    if (modo === 'solo') return enLista;
    // todos / excepto: solo gente con la que comparto algún chat
    const comparten = !!q('SELECT 1 FROM miembros m1 JOIN miembros m2 ON m2.chat_id = m1.chat_id WHERE m1.usuario_id = ? AND m2.usuario_id = ? LIMIT 1').get(dueno, quien);
    return comparten && (modo !== 'excepto' || !enLista);
}
// Chat privado entre dos personas (lo crea si no existe)
function privadoEntre(a, b) {
    const clave = [a, b].sort((x, y) => x - y).join('-');
    let chat = q('SELECT * FROM chats WHERE clave_privado = ?').get(clave);
    if (!chat) {
        const r = q('INSERT INTO chats (tipo, clave_privado, creado_por, creado) VALUES (?,?,?,?)').run('privado', clave, a, ahora());
        for (const uid of [a, b]) q('INSERT INTO miembros (chat_id, usuario_id, unido) VALUES (?,?,?)').run(r.lastInsertRowid, uid, ahora());
        chat = q('SELECT * FROM chats WHERE id = ?').get(r.lastInsertRowid);
    }
    return chat;
}
const miembro = (chatId, uid) => q('SELECT * FROM miembros WHERE chat_id = ? AND usuario_id = ?').get(chatId, uid);
// 👑 El owner tiene poderes de admin en cualquier grupo donde esté (y se muestra como "Owner")
const esAdmin = (chatId, uid) => { const m = miembro(chatId, uid); return m?.rol === 'admin' || (!!m && esCreador(uid)); };

// Los identificadores se fijan al enviar, aunque después se cambie el @usuario.
function menciones(chat, autor, contenido) {
    if (!contenido || !contenido.includes('@')) return null;
    const nombres = new Set(Array.from(contenido.toLowerCase().matchAll(/(?:^|[^\p{L}\p{N}_.@])@([a-z0-9_.]+)(?![\p{L}\p{N}_])/gu),
        m => m[1].replace(/\.+$/, '')));
    if (!nombres.size || q('SELECT tipo FROM chats WHERE id = ?').get(chat)?.tipo !== 'grupo') return null;
    if (nombres.has('todos')) return '["todos"]';
    const ids = q('SELECT u.id, u.usuario FROM miembros m JOIN usuarios u ON u.id=m.usuario_id WHERE m.chat_id=? AND u.id<>?')
        .all(chat, autor).filter(u => nombres.has(u.usuario)).map(u => u.id);
    return ids.length ? JSON.stringify(ids) : null;
}
function mensajeParaApp(m) {
    if (!m) return null;
    const u = m.usuario_id ? q('SELECT * FROM usuarios WHERE id = ?').get(m.usuario_id) : null;
    let resp = null;
    if (m.responde_a) {
        const r = q('SELECT m.*, u.nombre FROM mensajes m LEFT JOIN usuarios u ON u.id = m.usuario_id WHERE m.id = ?').get(m.responde_a);
        if (r) resp = { id: r.id, usuario: r.usuario_id || null, nombre: r.nombre || '', texto: r.borrado ? '🚫 Mensaje eliminado' : (r.texto || (r.foto ? '📷 Foto' : r.archivo ? (r.archivo_tipo === 'voz' ? '🎤 Nota de voz' : '📎 ' + (r.archivo_nombre || 'Archivo')) : '')) };
    }
    return { id: m.id, chat: m.chat_id, de: u && { id: u.id, usuario: u.usuario, nombre: u.nombre, foto: u.foto || null, ...insignias(u.id) },
        editado: m.borrado ? 0 : (m.editado || 0), menciones: !m.borrado && m.menciones ? JSON.parse(m.menciones) : [],
        texto: m.borrado ? '' : (m.texto || ''), foto: m.borrado ? null : (m.foto || null), borrado: !!m.borrado,
        archivo: (m.archivo && !m.borrado) ? { url: m.archivo, nombre: m.archivo_nombre || 'archivo', mime: m.archivo_mime || '', tipo: m.archivo_tipo || 'documento', tam: m.archivo_tam || 0 } : null,
        responde: resp, sistema: !!m.sistema, sticker: !!m.sticker && !m.borrado, unaVez: !!m.una_vez && !m.borrado, veces: m.borrado ? 0 : (m.una_vez || 0), creado: m.creado, reacciones: reaccionesDe(m.id) };
}
const reaccionesDe = (id) => q('SELECT usuario_id AS usuario, emoji FROM reacciones WHERE mensaje_id = ? ORDER BY rowid').all(id);
function guardarMensaje(chatId, usuarioId, texto, foto, sistema = 0, respondeA = null, arch = null, sticker = 0, unaVez = 0) {
    const r = q('INSERT INTO mensajes (chat_id, usuario_id, texto, foto, sistema, responde_a, archivo, archivo_nombre, archivo_mime, archivo_tipo, archivo_tam, sticker, una_vez, creado, menciones) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)')
        .run(chatId, usuarioId, texto, foto, sistema, respondeA, arch?.url ?? null, arch?.nombre ?? null, arch?.mime ?? null, arch?.tipo ?? null, arch?.tam ?? null, sticker, unaVez, ahora(), sistema ? null : menciones(chatId, usuarioId, texto));
    const m = mensajeParaApp(q('SELECT * FROM mensajes WHERE id = ?').get(r.lastInsertRowid));
    avisarChat(chatId, { tipo: 'mensaje', mensaje: m });
    // ✓✓ A quien tiene la app conectada el mensaje le llegó en este instante: queda "entregado"
    if (!sistema) {
        const llegaron = q('SELECT usuario_id FROM miembros WHERE chat_id = ? AND usuario_id != ?').all(chatId, usuarioId ?? 0).filter(x => conexiones.has(x.usuario_id));
        for (const x of llegaron) q('UPDATE miembros SET entregado = MAX(entregado, ?) WHERE chat_id = ? AND usuario_id = ?').run(m.id, chatId, x.usuario_id);
        if (llegaron.length) avisarChat(chatId, { tipo: 'entregado', chat: chatId });
    }
    return m;
}
/** ✓✓ La persona se conectó (abrió la app o volvió el internet): todo lo pendiente de sus chats ya le llegó. */
function marcarEntregado(uid) {
    for (const c of q(`SELECT mi.chat_id, (SELECT MAX(id) FROM mensajes WHERE chat_id = mi.chat_id) ultimo FROM miembros mi
        WHERE mi.usuario_id = ? AND mi.entregado < (SELECT IFNULL(MAX(id), 0) FROM mensajes WHERE chat_id = mi.chat_id)`).all(uid)) {
        q('UPDATE miembros SET entregado = ? WHERE chat_id = ? AND usuario_id = ?').run(c.ultimo, c.chat_id, uid);
        avisarChat(c.chat_id, { tipo: 'entregado', chat: c.chat_id });
    }
}
const avisoSistema = (chatId, texto) => guardarMensaje(chatId, null, texto, null, 1);

function chatParaApp(chat, uid) {
    const yo = miembro(chat.id, uid);
    const ultimo = mensajeParaApp(q('SELECT * FROM mensajes WHERE chat_id = ? ORDER BY id DESC LIMIT 1').get(chat.id));
    const sinLeer = q('SELECT COUNT(*) n FROM mensajes WHERE chat_id = ? AND id > ? AND (usuario_id IS NULL OR usuario_id != ?)')
        .get(chat.id, yo?.leido || 0, uid).n;
    let nombre = chat.nombre, otro = null;
    if (chat.tipo === 'privado') {
        otro = publico(q('SELECT u.* FROM miembros m JOIN usuarios u ON u.id = m.usuario_id WHERE m.chat_id = ? AND m.usuario_id != ?').get(chat.id, uid));
        nombre = otro?.nombre || 'Chat';
        if (otro) otro.bloqueado = !!q('SELECT 1 FROM bloqueos WHERE usuario_id = ? AND bloqueado_id = ?').get(uid, otro.id);
    }
    const n = q('SELECT COUNT(*) n FROM miembros WHERE chat_id = ?').get(chat.id).n;
    // ✓✓ Hasta qué mensaje lo leyeron TODOS los demás (mis mensajes con id <= esto salen en azul)
    const leidoPorTodos = q('SELECT MIN(leido) l FROM miembros WHERE chat_id = ? AND usuario_id != ?').get(chat.id, uid).l || 0;
    // ✓✓ gris: hasta qué mensaje les llegó a TODOS los demás (leer también cuenta como llegar)
    const entregadoPorTodos = q('SELECT MIN(MAX(entregado, leido)) e FROM miembros WHERE chat_id = ? AND usuario_id != ?').get(chat.id, uid).e || 0;
    const grupo = chat.tipo === 'grupo';
    const ajustes = grupo ? { enviar: chat.aj_enviar || 'todos', editar: chat.aj_editar || 'todos', agregar: chat.aj_agregar || 'admins', aprobar: !!chat.aj_aprobar } : null;
    const solicitudes = grupo && yo?.rol === 'admin' ? q('SELECT COUNT(*) n FROM solicitudes WHERE chat_id = ?').get(chat.id).n : 0;
    return { id: chat.id, tipo: chat.tipo, nombre, foto: chat.tipo === 'privado' ? otro?.foto || null : chat.foto || null,
        otro, miembros: n, rol: yo ? (esAdmin(chat.id, uid) ? 'admin' : yo.rol) : null, ultimo, sinLeer, leidoPorTodos, entregadoPorTodos,
        descripcion: grupo ? chat.descripcion || '' : '', ajustes, solicitudes };
}

class Problema extends Error { constructor(codigo, msg) { super(msg); this.codigo = codigo; } }
const falla = (codigo, msg) => { throw new Problema(codigo, msg); };
function texto(v, min, max, que) {
    const s = String(v ?? '').trim();
    if (s.length < min) falla(400, `${que}: muy corto (mínimo ${min})`);
    if (s.length > max) falla(400, `${que}: muy largo (máximo ${max})`);
    return s;
}

// ---------- 🛣️ Rutas ----------
const rutas = [];
const ruta = (metodo, patron, fn, publica = false) => rutas.push({ metodo, patron: new RegExp('^' + patron + '

ruta('GET', '/api/salud', () => ({ ok: true, nombre: 'AsunaChat' }), true);

ruta('POST', '/api/registro', ({ cuerpo, ip }) => {
    if (frenado(ip)) falla(429, 'Demasiados intentos. Espera unos minutos.');
    anotarIntento(ip);
    const usuario = texto(cuerpo.usuario, 3, 20, 'Usuario').toLowerCase();
    if (!/^[a-z0-9_.]+$/.test(usuario)) falla(400, 'Usuario: solo letras, números, punto y guion bajo');
    if (usuario === 'todos' || usuario.startsWith('eliminada_') || pareceTelefono(usuario) || usuario.endsWith('.')) falla(400, 'Usuario reservado');
    const nombre = texto(cuerpo.nombre || usuario, 1, 40, 'Nombre');
    const clave = String(cuerpo.clave ?? '');
    if (clave.length < 6) falla(400, 'Contraseña: mínimo 6 caracteres');
    const telefono = telefonoValido(cuerpo.telefono);
    if (q('SELECT 1 FROM usuarios WHERE usuario = ?').get(usuario)) falla(409, 'Ese usuario ya existe');
    if (q('SELECT 1 FROM usuarios WHERE telefono = ?').get(telefono)) falla(409, 'Ese número ya tiene una cuenta. Entra con tu número y contraseña');
    const r = q('INSERT INTO usuarios (usuario, nombre, clave, creado, telefono) VALUES (?,?,?,?,?)').run(usuario, nombre, cifrarClave(clave), ahora(), telefono);
    const token = aleatorio();
    q('INSERT INTO sesiones (token, usuario_id, creado) VALUES (?,?,?)').run(token, r.lastInsertRowid, ahora());
    return { token, yo: mio(q('SELECT * FROM usuarios WHERE id = ?').get(r.lastInsertRowid)) };
}, true);

ruta('POST', '/api/entrar', ({ cuerpo, ip }) => {
    if (frenado(ip)) falla(429, 'Demasiados intentos. Espera unos minutos.');
    // Se entra con el usuario o con el número de teléfono
    const dato = String(cuerpo.usuario ?? '').trim();
    const u = pareceTelefono(dato)
        ? q('SELECT * FROM usuarios WHERE telefono = ?').get(dato.replace(/\D/g, '').replace(/^00/, ''))
        : q('SELECT * FROM usuarios WHERE usuario = ?').get(dato.toLowerCase());
    if (!u || !claveCorrecta(String(cuerpo.clave ?? ''), u.clave)) { anotarIntento(ip); falla(401, 'Usuario, número o contraseña incorrectos'); }
    if (u.suspendido) falla(403, '🚫 Tu cuenta está suspendida por incumplir las normas de AsunaChat');
    const token = aleatorio();
    q('INSERT INTO sesiones (token, usuario_id, creado) VALUES (?,?,?)').run(token, u.id, ahora());
    return { token, yo: mio(u) };
}, true);

ruta('POST', '/api/salir', ({ token }) => { q('DELETE FROM sesiones WHERE token = ?').run(token); return { ok: true }; });
ruta('GET', '/api/yo', ({ yo }) => ({ yo: mio(yo) }));
// 📱 Poner o cambiar mi número (las cuentas viejas lo ponen al abrir la app)
ruta('POST', '/api/yo/telefono', ({ yo, cuerpo }) => {
    const telefono = telefonoValido(cuerpo.telefono);
    const otro = q('SELECT id FROM usuarios WHERE telefono = ?').get(telefono);
    if (otro && otro.id !== yo.id) falla(409, 'Ese número ya lo usa otra cuenta');
    q('UPDATE usuarios SET telefono = ? WHERE id = ?').run(telefono, yo.id);
    return { yo: mio({ ...yo, telefono }) };
});
ruta('POST', '/api/yo', ({ yo, cuerpo }) => {
    const nombre = texto(cuerpo.nombre, 1, 40, 'Nombre');
    q('UPDATE usuarios SET nombre = ? WHERE id = ?').run(nombre, yo.id);
    return { yo: { ...publico(yo), nombre } };
});

ruta('POST', '/api/yo/perfil', ({ yo, cuerpo }) => {
    const nombre = texto(cuerpo.nombre, 1, 40, 'Nombre');
    const usuario = texto(cuerpo.usuario, 3, 20, 'Usuario').toLowerCase();
    const info = String(cuerpo.info ?? '').trim();
    if (info.length > 140) falla(400, 'La información admite hasta 140 caracteres');
    if (usuario !== yo.usuario) {
        if (yo.id === idBot() || yo.id === IA_ID) falla(403, 'Cuenta del sistema');
        if (!/^[a-z0-9_.]+$/.test(usuario) || usuario === 'todos' || usuario.startsWith('eliminada_') || pareceTelefono(usuario) || usuario.endsWith('.'))
            falla(400, 'Usuario reservado o inválido');
        if (q('SELECT 1 FROM usuarios WHERE usuario = ?').get(usuario)) falla(409, 'Ese usuario ya existe');
    }
    q('UPDATE usuarios SET nombre=?, usuario=?, info=? WHERE id=?').run(nombre, usuario, info, yo.id);
    return { yo: mio(q('SELECT * FROM usuarios WHERE id=?').get(yo.id)) };
});

ruta('GET', '/api/buscar', ({ yo, url }) => {
    const t = String(url.searchParams.get('q') || '').trim().toLowerCase().replace(/[%_]/g, '');
    // 🔒 Privacidad: a una persona solo se la encuentra escribiendo su usuario COMPLETO (sin listas ni pistas)
    if (t.length < 2) return { usuarios: [], mensajes: [] };
    // 📱 …o su número de teléfono completo (con código de país)
    const exacto = pareceTelefono(t)
        ? q('SELECT * FROM usuarios WHERE telefono = ? AND id != ?').get(t.replace(/\D/g, '').replace(/^00/, ''), yo.id)
        : q('SELECT * FROM usuarios WHERE usuario = ? AND id != ?').get(t.replace(/^@/, ''), yo.id);
    // 🔎 También busca en los mensajes de mis chats (para el buscador de la app)
    const mensajes = q(`SELECT m.* FROM mensajes m JOIN miembros mi ON mi.chat_id = m.chat_id AND mi.usuario_id = ?
        WHERE m.borrado = 0 AND m.texto LIKE ? ORDER BY m.id DESC LIMIT 30`).all(yo.id, `%${t}%`).map(mensajeParaApp);
    return { usuarios: exacto ? [publico(exacto)] : [], mensajes };
});

ruta('GET', '/api/chats', ({ yo }) => {
    const chats = q('SELECT c.* FROM chats c JOIN miembros m ON m.chat_id = c.id WHERE m.usuario_id = ?').all(yo.id)
        .map(c => chatParaApp(c, yo.id));
    chats.sort((a, b) => (b.ultimo?.creado || 0) - (a.ultimo?.creado || 0));
    return { chats };
});

ruta('POST', '/api/privado', ({ yo, cuerpo }) => {
    const otro = q('SELECT * FROM usuarios WHERE usuario = ?').get(String(cuerpo.usuario ?? '').trim().toLowerCase());
    if (cuerpo.grupo_id != null) {
        if (!Number.isSafeInteger(cuerpo.grupo_id) || !Number.isSafeInteger(cuerpo.usuario_id) ||
            q('SELECT tipo FROM chats WHERE id=?').get(cuerpo.grupo_id)?.tipo !== 'grupo' ||
            !miembro(cuerpo.grupo_id, yo.id) || !miembro(cuerpo.grupo_id, cuerpo.usuario_id))
            falla(403, 'El contacto ya no está en el grupo');
        if (otro?.id !== cuerpo.usuario_id) falla(409, 'El usuario cambió. Actualiza el grupo');
    }
    if (!otro) falla(404, 'No existe ese usuario');
    if (otro.id === yo.id) falla(400, 'No puedes abrir un chat contigo mismo');
    const clave = [yo.id, otro.id].sort((a, b) => a - b).join('-');
    let chat = q('SELECT * FROM chats WHERE clave_privado = ?').get(clave);
    if (!chat) {
        const r = q('INSERT INTO chats (tipo, clave_privado, creado_por, creado) VALUES (?,?,?,?)').run('privado', clave, yo.id, ahora());
        for (const uid of [yo.id, otro.id]) q('INSERT INTO miembros (chat_id, usuario_id, unido) VALUES (?,?,?)').run(r.lastInsertRowid, uid, ahora());
        chat = q('SELECT * FROM chats WHERE id = ?').get(r.lastInsertRowid);
    }
    return { chat: chatParaApp(chat, yo.id) };
});

ruta('POST', '/api/grupos', ({ yo, cuerpo }) => {
    const nombre = texto(cuerpo.nombre, 1, 50, 'Nombre del grupo');
    const r = q('INSERT INTO chats (tipo, nombre, invitacion, creado_por, creado) VALUES (?,?,?,?,?)')
        .run('grupo', nombre, codigoCorto(), yo.id, ahora());
    q('INSERT INTO miembros (chat_id, usuario_id, rol, unido) VALUES (?,?,?,?)').run(r.lastInsertRowid, yo.id, 'admin', ahora());
    avisoSistema(r.lastInsertRowid, `${yo.nombre} creó el grupo "${nombre}"`);
    return { chat: chatParaApp(q('SELECT * FROM chats WHERE id = ?').get(r.lastInsertRowid), yo.id) };
});

ruta('POST', '/api/unirse', ({ yo, cuerpo }) => {
    const codigo = String(cuerpo.codigo ?? '').trim().split('/').pop();
    const chat = codigo && q('SELECT * FROM chats WHERE invitacion = ? COLLATE NOCASE AND tipo = ?').get(codigo, 'grupo');
    if (!chat) falla(404, 'Ese enlace de invitación no existe o ya cambió');
    if (!miembro(chat.id, yo.id)) {
        if (chat.aj_aprobar) {
            // 🙋 El grupo pide aprobación: queda en espera hasta que un admin la acepte
            q('INSERT OR IGNORE INTO solicitudes (chat_id, usuario_id, creado) VALUES (?,?,?)').run(chat.id, yo.id, ahora());
            for (const a of q("SELECT usuario_id FROM miembros WHERE chat_id = ? AND rol = 'admin'").all(chat.id))
                avisar(a.usuario_id, { tipo: 'solicitud', chat: chat.id, nombre: chat.nombre, de: publico(yo) });
            return { pendiente: true, nombre: chat.nombre };
        }
        q('INSERT INTO miembros (chat_id, usuario_id, unido) VALUES (?,?,?)').run(chat.id, yo.id, ahora());
        avisoSistema(chat.id, `${yo.nombre} se unió con el enlace`);
    }
    return { chat: chatParaApp(chat, yo.id) };
});

// Lo que sigue necesita ser miembro del chat
function chatDe(params, yo) {
    const chat = q('SELECT * FROM chats WHERE id = ?').get(parseInt(params[1], 10) || 0);
    if (!chat || !miembro(chat.id, yo.id)) falla(404, 'Ese chat no existe o ya no estás en él');
    return chat;
}
function soloAdmin(chat, yo) {
    if (chat.tipo !== 'grupo') falla(400, 'Eso es solo para grupos');
    if (!esAdmin(chat.id, yo.id)) falla(403, 'Solo los admins del grupo pueden hacer eso');
}
/** ⚙️ ¿Puede [yo] hacer [que] ('editar' | 'agregar') en el grupo? Depende de los ajustes que pusieron los admins. */
function permiso(chat, yo, que) {
    if (chat.tipo !== 'grupo') falla(400, 'Eso es solo para grupos');
    if ((chat['aj_' + que] || (que === 'agregar' ? 'admins' : 'todos')) === 'admins' && !esAdmin(chat.id, yo.id))
        falla(403, que === 'editar' ? 'Solo los admins pueden cambiar la info del grupo' : 'Solo los admins pueden agregar personas');
}
function otroMiembro(chat, cuerpo) {
    const uid = parseInt(cuerpo.usuario_id, 10) || 0;
    const u = q('SELECT * FROM usuarios WHERE id = ?').get(uid);
    if (!u || !miembro(chat.id, uid)) falla(404, 'Esa persona no está en el grupo');
    return u;
}

ruta('GET', '/api/chats/(\\d+)', ({ yo, params }) => {
    const chat = chatDe(params, yo);
    const gente = q('SELECT u.id, u.usuario, u.nombre, m.rol FROM miembros m JOIN usuarios u ON u.id = m.usuario_id WHERE m.chat_id = ? ORDER BY m.rol, u.nombre')
        .all(chat.id).map(u => ({ ...publico(u), rol: esCreador(u.id) ? 'owner' : u.rol }));
    return { chat: chatParaApp(chat, yo.id), miembros: gente, invitacion: chat.invitacion };
});

ruta('GET', '/api/chats/(\\d+)/mensajes', ({ yo, params, url }) => {
    const chat = chatDe(params, yo);
    const antes = parseInt(url.searchParams.get('antes'), 10) || 0;
    const despues = parseInt(url.searchParams.get('despues'), 10) || 0;
    let filas;
    if (despues) filas = q('SELECT * FROM mensajes WHERE chat_id = ? AND id > ? ORDER BY id LIMIT 200').all(chat.id, despues);
    else filas = q(`SELECT * FROM mensajes WHERE chat_id = ? ${antes ? 'AND id < ?' : ''} ORDER BY id DESC LIMIT 50`)
        .all(...(antes ? [chat.id, antes] : [chat.id])).reverse();
    return { mensajes: filas.map(mensajeParaApp) };
});

ruta('POST', '/api/chats/(\\d+)/mensajes', ({ yo, params, cuerpo }) => {
    const chat = chatDe(params, yo);
    comprobarEnvio(chat, yo);
    const t = String(cuerpo.texto ?? '').trim().slice(0, MAX_TEXTO);
    if (!t && !cuerpo.foto && !cuerpo.archivo && !cuerpo.foto_subida && !cuerpo.archivo_subida) falla(400, 'El mensaje está vacío');
    // 📤 Fotos y archivos que ya se subieron por /api/subir (sin base64: rápido y sin gastar memoria)
    const fotoSub = cuerpo.foto_subida ? tomarSubida(cuerpo.foto_subida, yo, 'foto') : null;
    const archSub = cuerpo.archivo_subida ? tomarSubida(cuerpo.archivo_subida, yo, 'archivo') : null;
    const foto = fotoSub ? fotoSub.url : (cuerpo.foto ? guardarFoto(cuerpo.foto) : null);
    // 📎 Video, audio o documento
    let arch = null;
    if (archSub) {
        const tipo = ['video', 'audio', 'voz', 'documento'].includes(cuerpo.tipo) ? cuerpo.tipo : 'documento';
        arch = { url: archSub.url, nombre: archSub.nombre, mime: archSub.mime, tipo, tam: archSub.tam };
    } else if (cuerpo.archivo) {
        const datos = Buffer.from(String(cuerpo.archivo), 'base64');
        if (!datos.length) falla(400, 'El archivo está vacío');
        if (datos.length > MAX_ARCHIVO) falla(400, 'El archivo es muy pesado (máximo 50 MB)');
        const nombre = String(cuerpo.nombre || 'archivo').replace(/[\\/\0]/g, '_').slice(0, 120);
        const ext = (nombre.match(/\.([A-Za-z0-9]{1,8})$/) || [, 'bin'])[1].toLowerCase();
        const tipo = ['video', 'audio', 'voz', 'documento'].includes(cuerpo.tipo) ? cuerpo.tipo : 'documento';
        arch = { url: aleatorio(18) + '.' + ext, nombre, mime: String(cuerpo.mime || '').slice(0, 100), tipo, tam: datos.length };
        fs.writeFileSync(path.join(ARCHIVOS, arch.url), datos);
    }
    const resp = parseInt(cuerpo.responde_a, 10) || 0;
    const respondeA = resp && q('SELECT id FROM mensajes WHERE id = ? AND chat_id = ?').get(resp, chat.id) ? resp : null;
    const m0 = guardarMensaje(chat.id, yo.id, t, foto, 0, respondeA, arch, cuerpo.sticker && foto ? 1 : 0, foto ? Math.min(2, Math.max(0, cuerpo.una_vez === true ? 1 : parseInt(cuerpo.una_vez, 10) || 0)) : 0);
    const m = m0;
    q('UPDATE miembros SET leido = ? WHERE chat_id = ? AND usuario_id = ?').run(m.id, chat.id, yo.id);
    if (chat.tipo === 'privado' && q('SELECT 1 FROM miembros WHERE chat_id = ? AND usuario_id = ?').get(chat.id, IA_ID)) responderIA(chat.id);
    return { mensaje: m };
});

// ---------- ✨ Asuna IA: un usuario más; su chat privado contesta con inteligencia artificial ----------
// Claves (opcionales) en /etc/asunachat.env: OPENAI_API_KEY (y OPENAI_MODELO), GROQ_API_KEY, GEMINI_API_KEY, OPENROUTER_API_KEY.
// Sin ninguna, usa Pollinations (gratis y sin clave, más lento).
const IA_ID = (() => {
    const u = q("SELECT id FROM usuarios WHERE usuario = 'asunaia'").get();
    if (u) return u.id;
    return Number(q('INSERT INTO usuarios (usuario, nombre, clave, creado, info) VALUES (?,?,?,?,?)')
        .run('asunaia', 'Asuna IA ✨', cifrarClave(aleatorio(24)), ahora(), 'Tu asistente con inteligencia artificial').lastInsertRowid);
})();
// ---------- 🤖 Bot Camaleón: el bot de WhatsApp también vive aquí como un contacto más ----------
// El owner pide un código en su panel 👑 y en WhatsApp le escribe al bot: #asunachat vincular <dirección> <código>.
// La cuenta del bot se guarda por su número (ajuste "bot_id"), NO por el nombre de usuario: si una persona ya
// se llamaba @asunabot, esa cuenta es de la persona y el bot recibe otra (@botcamaleon).
const BOT_ID = (() => {
    const guardado = parseInt(ajuste('bot_id'), 10);
    if (guardado && q('SELECT 1 FROM usuarios WHERE id = ?').get(guardado)) return guardado;
    const viejo = q("SELECT id, nombre, telefono FROM usuarios WHERE usuario = 'asunabot'").get();
    if (viejo && viejo.nombre === 'Bot Camaleón 🤖' && !viejo.telefono) { guardarAjuste('bot_id', viejo.id); return viejo.id; }
    // 🩹 Una persona tenía @asunabot y el bot usaba su cuenta: se le cierran las sesiones (el bot tenía una) para que entre de nuevo
    if (viejo) q('DELETE FROM sesiones WHERE usuario_id = ?').run(viejo.id);
    let nombre = viejo ? 'botcamaleon' : 'asunabot';
    for (let i = 2; q('SELECT 1 FROM usuarios WHERE usuario = ?').get(nombre); i++) nombre = 'botcamaleon' + i;
    const id = Number(q('INSERT INTO usuarios (usuario, nombre, clave, creado, info) VALUES (?,?,?,?,?)')
        .run(nombre, 'Asuna Bot 🤖', cifrarClave(aleatorio(24)), ahora(), 'Escribe #menu para ver todo lo que sé hacer').lastInsertRowid);
    guardarAjuste('bot_id', id);
    return id;
})();
const BOT_USUARIO = q('SELECT usuario FROM usuarios WHERE id = ?').get(BOT_ID).usuario;
// El bot se llama "Asuna Bot" (antes salía "Bot Camaleón"); el owner lo puede cambiar en el panel 👑
q("UPDATE usuarios SET nombre = 'Asuna Bot 🤖' WHERE id = ? AND nombre = 'Bot Camaleón 🤖'").run(BOT_ID);
ruta('POST', '/api/owner/bot/nombre', ({ yo, cuerpo }) => {
    soloOwner(yo);
    const nombre = texto(cuerpo.nombre, 1, 40, 'Nombre');
    q('UPDATE usuarios SET nombre = ? WHERE id = ?').run(nombre, BOT_ID);
    return { ok: true, nombre };
});
const codigosBot = new Map();   // código → vence (ms)
ruta('POST', '/api/owner/bot/codigo', ({ yo }) => {
    soloOwner(yo);
    const codigo = crypto.randomInt(100000, 1000000).toString();
    codigosBot.clear(); codigosBot.set(codigo, Date.now() + 10 * 60_000);
    return { codigo, minutos: 10 };
});
ruta('GET', '/api/owner/bot', ({ yo }) => {
    soloOwner(yo);
    return { vinculado: !!q('SELECT 1 FROM sesiones WHERE usuario_id = ?').get(BOT_ID), conectado: conexiones.has(BOT_ID), usuario: BOT_USUARIO,
        nombre: q('SELECT nombre FROM usuarios WHERE id = ?').get(BOT_ID)?.nombre };
});
ruta('POST', '/api/owner/bot/desvincular', ({ yo }) => {
    soloOwner(yo);
    q('DELETE FROM sesiones WHERE usuario_id = ?').run(BOT_ID);
    for (const r of conexiones.get(BOT_ID) || []) { try { r.end(); } catch { } }
    return { ok: true };
});
ruta('POST', '/api/bot/vincular', ({ cuerpo, ip }) => {
    const c = String(cuerpo.codigo ?? '').trim(), vence = codigosBot.get(c);
    if (!vence || vence < Date.now()) { if (frenado(ip)) falla(429, 'Demasiados intentos. Espera unos minutos.'); anotarIntento(ip); falla(401, 'Código incorrecto o vencido. Pide otro en el panel 👑'); }
    codigosBot.delete(c);
    q('DELETE FROM sesiones WHERE usuario_id = ?').run(BOT_ID);   // solo un bot vinculado a la vez
    const token = aleatorio();
    q('INSERT INTO sesiones (token, usuario_id, creado) VALUES (?,?,?)').run(token, BOT_ID, ahora());
    return { token, bot: { id: BOT_ID, usuario: BOT_USUARIO } };
}, true);
function soloBot(yo) { if (yo.id !== BOT_ID) falla(403, 'Solo para el bot'); }
// 👑 El bot avisa cuál cuenta es la del Owner (por su número de WhatsApp): esa queda con la corona y el chulito
ruta('POST', '/api/bot/owner', ({ yo, cuerpo }) => {
    soloBot(yo);
    const id = parseInt(cuerpo.usuario_id, 10) || 0;
    const u = q("SELECT id FROM usuarios WHERE id = ? AND id <> ? AND usuario <> 'asunaia'").get(id, BOT_ID);
    if (!u) falla(404, 'Esa cuenta no existe');
    guardarAjuste('owner_id', id); idCreador = id;
    return { ok: true };
});
// El bot necesita el número de cada persona: así su dinero y permisos son los mismos que en WhatsApp
ruta('GET', '/api/bot/usuario/(\\d+)', ({ yo, params }) => {
    soloBot(yo);
    const u = q('SELECT * FROM usuarios WHERE id = ?').get(parseInt(params[1], 10) || 0);
    if (!u) falla(404, 'No existe');
    return { id: u.id, usuario: u.usuario, nombre: u.nombre, telefono: u.telefono || null, foto: u.foto || null, creador: esCreador(u.id) };
});
ruta('GET', '/api/bot/grupo/(\\d+)', ({ yo, params }) => {
    soloBot(yo);
    const chat = chatDe(params, yo);
    const miembros = q('SELECT u.id, u.nombre, u.telefono, mi.rol FROM miembros mi JOIN usuarios u ON u.id = mi.usuario_id WHERE mi.chat_id = ?').all(chat.id)
        .map(x => ({ id: x.id, nombre: x.nombre, telefono: x.telefono || null, admin: x.rol === 'admin' || esCreador(x.id), creador: esCreador(x.id) }));
    return { id: chat.id, tipo: chat.tipo, nombre: chat.nombre || '', descripcion: chat.descripcion || '', creado: chat.creado, miembros };
});
const instruccionesIA = () => 'Eres "Asuna IA", la asistente de AsunaChat. Hoy es ' +
    new Intl.DateTimeFormat('es-CO', { dateStyle: 'full', timeZone: 'America/Bogota' }).format(new Date()) + '. ' +
    'Responde en el idioma del usuario (normalmente español), de forma correcta, clara, amable y directa. ' +
    'Si no sabes algo, dilo en vez de inventar. Sé breve salvo que pidan algo largo. No uses tablas ni encabezados con #.';
const PROVEEDORES_IA = [
    // OpenAI (cuenta de pago en platform.openai.com). El modelo se cambia con OPENAI_MODELO.
    { clave: 'OPENAI_API_KEY', url: 'https://api.openai.com/v1/chat/completions', modelo: process.env.OPENAI_MODELO || 'gpt-4.1-mini', openai: true },
    { clave: 'GROQ_API_KEY', url: 'https://api.groq.com/openai/v1/chat/completions', modelo: 'llama-3.3-70b-versatile' },
    { clave: 'GEMINI_API_KEY', gemini: true, modelo: 'gemini-2.0-flash' },
    { clave: 'OPENROUTER_API_KEY', url: 'https://openrouter.ai/api/v1/chat/completions', modelo: 'meta-llama/llama-3.3-70b-instruct:free' },
    { url: 'https://text.pollinations.ai/openai', modelo: 'openai' },
];
async function preguntarIA(historial) {
    const mensajes = [{ role: 'system', content: instruccionesIA() }, ...historial];
    // Una pregunta a un proveedor (con tiempo límite corto para no hacer esperar)
    const uno = async (p, clave, espera) => {
        if (p.gemini) {
            const r = await fetch(`https://generativelanguage.googleapis.com/v1beta/models/${p.modelo}:generateContent?key=${clave}`, {
                method: 'POST', headers: { 'Content-Type': 'application/json' }, signal: AbortSignal.timeout(espera),
                body: JSON.stringify({ systemInstruction: { parts: [{ text: instruccionesIA() }] },
                    contents: historial.map(m => ({ role: m.role === 'assistant' ? 'model' : 'user', parts: [{ text: m.content }] })) }) });
            const t = (await r.json())?.candidates?.[0]?.content?.parts?.map(x => x.text).join('').trim();
            if (r.ok && t) return t; throw new Error('sin respuesta');
        }
        const r = await fetch(p.url, { method: 'POST', signal: AbortSignal.timeout(espera),
            headers: { 'Content-Type': 'application/json', ...(clave ? { Authorization: `Bearer ${clave}` } : {}) },
            body: JSON.stringify({ model: p.modelo, messages: mensajes, ...(p.openai ? { max_completion_tokens: 900 } : { max_tokens: 900 }) }) });
        const t = (await r.json().catch(() => null))?.choices?.[0]?.message?.content?.trim();
        if (r.ok && t) return t; throw new Error('sin respuesta');
    };
    // ⚡ Todos los que tienen clave a la vez: gana el primero que conteste (antes iban de uno en uno)
    const conClave = PROVEEDORES_IA.filter(p => p.clave && process.env[p.clave]);
    if (conClave.length) try { return await Promise.any(conClave.map(p => uno(p, process.env[p.clave], 25000))); } catch { /* todos fallaron */ }
    // Respaldo gratis sin clave (lento): un intento y un reintento corto
    const gratis = PROVEEDORES_IA.find(p => !p.clave);
    for (let i = 0; i < 2; i++) { try { return await uno(gratis, null, 30000); } catch { if (i === 0) await new Promise(r => setTimeout(r, 5000)); } }
    return null;
}

// 🎤 Notas de voz → texto (Groq Whisper o Gemini). Se recuerda para no transcribir dos veces.
const transcripciones = new Map();
function aMp3(origen) {
    return new Promise(listo => {
        try {
            require('child_process').execFile('ffmpeg', ['-v', 'error', '-i', origen, '-ac', '1', '-ar', '16000', '-b:a', '48k', '-f', 'mp3', 'pipe:1'],
                { encoding: 'buffer', maxBuffer: 30 * 1024 * 1024, timeout: 60000 }, (e, salida) => listo(!e && salida?.length ? salida : null));
        } catch { listo(null); }
    });
}
async function transcribir(f) {
    if (transcripciones.has(f.id)) return transcripciones.get(f.id);
    let t = null;
    let datos = fs.readFileSync(path.join(ARCHIVOS, f.archivo));
    let mime = f.archivo_mime || 'audio/mp4', nombre = f.archivo_nombre || 'voz.m4a';
    // 🎧 Se pasa a MP3 (lo entienden todas las IA). Si no hay ffmpeg, se manda tal cual.
    const mp3 = await aMp3(path.join(ARCHIVOS, f.archivo));
    if (mp3) { datos = mp3; mime = 'audio/mpeg'; nombre = 'voz.mp3'; }
    try {
        if (process.env.OPENAI_API_KEY) {
            const fd = new FormData();
            fd.append('file', new Blob([datos], { type: mime }), nombre);
            fd.append('model', 'whisper-1');
            const r = await fetch('https://api.openai.com/v1/audio/transcriptions', { method: 'POST', body: fd,
                headers: { Authorization: `Bearer ${process.env.OPENAI_API_KEY}` }, signal: AbortSignal.timeout(60000) });
            t = (await r.json().catch(() => null))?.text?.trim() || null;
        }
        if (!t && process.env.GROQ_API_KEY) {
            const fd = new FormData();
            fd.append('file', new Blob([datos], { type: mime }), nombre);
            fd.append('model', 'whisper-large-v3-turbo');
            const r = await fetch('https://api.groq.com/openai/v1/audio/transcriptions', { method: 'POST', body: fd,
                headers: { Authorization: `Bearer ${process.env.GROQ_API_KEY}` }, signal: AbortSignal.timeout(60000) });
            t = (await r.json().catch(() => null))?.text?.trim() || null;
        }
        if (!t && process.env.GEMINI_API_KEY) {
            const r = await fetch(`https://generativelanguage.googleapis.com/v1beta/models/gemini-2.0-flash:generateContent?key=${process.env.GEMINI_API_KEY}`, {
                method: 'POST', headers: { 'Content-Type': 'application/json' }, signal: AbortSignal.timeout(60000),
                body: JSON.stringify({ contents: [{ parts: [{ text: 'Transcribe exactamente este audio. Responde solo con el texto dicho.' },
                    { inline_data: { mime_type: mime, data: datos.toString('base64') } }] }] }) });
            t = (await r.json().catch(() => null))?.candidates?.[0]?.content?.parts?.map(x => x.text).join('').trim() || null;
        }
        // Gratis y sin clave: Pollinations (modelo con oído). Necesita el audio en MP3.
        for (let i = 0; !t && mp3 && i < 2; i++) {
            const r = await fetch('https://text.pollinations.ai/openai', { method: 'POST', headers: { 'Content-Type': 'application/json' }, signal: AbortSignal.timeout(90000),
                body: JSON.stringify({ model: 'openai-audio', messages: [{ role: 'user', content: [
                    { type: 'text', text: 'Transcribe exactamente lo que se dice en este audio, en su idioma. Responde solo con el texto dicho, sin comentarios.' },
                    { type: 'input_audio', input_audio: { data: datos.toString('base64'), format: 'mp3' } }] }] }) }).catch(() => null);
            t = (await r?.json().catch(() => null))?.choices?.[0]?.message?.content?.trim() || null;
            if (!t) await new Promise(r => setTimeout(r, 8000));
        }
    } catch { /* sin transcripción */ }
    if (t) transcripciones.set(f.id, t);
    return t;
}
const iaOcupada = new Set();
async function responderIA(chatId) {
    if (iaOcupada.has(chatId)) return;
    iaOcupada.add(chatId);
    const escribiendo = setInterval(() => avisarChat(chatId, { tipo: 'escribiendo', chat: chatId, usuario: IA_ID, nombre: 'Asuna IA ✨' }), 3000);
    avisarChat(chatId, { tipo: 'escribiendo', chat: chatId, usuario: IA_ID, nombre: 'Asuna IA ✨' });
    try {
        await new Promise(r => setTimeout(r, 400));
        const ult = q('SELECT MAX(id) m FROM mensajes WHERE chat_id = ?').get(chatId).m || 0;
        q('UPDATE miembros SET leido = ? WHERE chat_id = ? AND usuario_id = ?').run(ult, chatId, IA_ID);
        avisarChat(chatId, { tipo: 'leido', chat: chatId, usuario: IA_ID, hasta: ult });
        const filas = q('SELECT * FROM mensajes WHERE chat_id = ? AND borrado = 0 ORDER BY id DESC LIMIT 16').all(chatId).reverse();
        const historial = [];
        for (const f of filas) {
            let c = f.texto || '';
            if (f.archivo && ['voz', 'audio'].includes(f.archivo_tipo)) {
                const dicho = await transcribir(f);
                c = dicho ? `[Nota de voz] ${dicho}` + (c ? `\n${c}` : '') : (c || '[Mandó una nota de voz que no se pudo escuchar]');
            } else if (!c) c = f.foto ? '[Mandó una foto]' : f.archivo ? '[Mandó un archivo]' : '';
            if (c) historial.push({ role: f.usuario_id === IA_ID ? 'assistant' : 'user', content: c });
        }
        const ultimo = filas.at(-1);
        if (ultimo && ultimo.usuario_id !== IA_ID && ultimo.archivo && ['voz', 'audio'].includes(ultimo.archivo_tipo) && !transcripciones.has(ultimo.id)) {
            guardarMensaje(chatId, IA_ID, '🎤 Todavía no puedo escuchar audios: falta poner una clave de Groq o Gemini en el servidor. Mientras tanto, escríbeme 😊', null);
            return;
        }
        const t = await preguntarIA(historial);
        guardarMensaje(chatId, IA_ID, (t || 'Uy, ahora mismo no puedo pensar 😵‍💫 Inténtalo en un momento.').slice(0, MAX_TEXTO), null);
    } catch (e) { console.log('Asuna IA:', e.message); }
    finally { clearInterval(escribiendo); iaOcupada.delete(chatId); }
}

// ---------- 📞 Llamadas y videollamadas (WebRTC): el servidor solo pasa las señales entre los dos celulares ----------
// TURN (coturn) para que conecten aunque estén con datos móviles: TURN_HOST y TURN_SECRETO en /etc/asunachat.env
function servidoresICE(uid) {
    const l = [{ urls: ['stun:stun.l.google.com:19302', 'stun:stun1.l.google.com:19302'] }];
    if (process.env.TURN_HOST && process.env.TURN_SECRETO) {
        const usuario = `${Math.floor(Date.now() / 1000) + 12 * 3600}:${uid}`;
        const clave = crypto.createHmac('sha1', process.env.TURN_SECRETO).update(usuario).digest('base64');
        l.push({ urls: [`turn:${process.env.TURN_HOST}:3478?transport=udp`, `turn:${process.env.TURN_HOST}:3478?transport=tcp`], username: usuario, credential: clave });
    }
    return l;
}
// Group call signaling, isolated from private calls. Rooms expire without heartbeats.
const salasGrupo = new Map();
function salaGrupo(chatId, uid) {
    const chat = q("SELECT * FROM chats WHERE id=? AND tipo='grupo'").get(chatId);
    if (!chat || !miembro(chatId, uid)) falla(403, 'No perteneces al grupo');
    let sala = salasGrupo.get(chatId);
    if (sala) {
        for (const [id, t] of sala.gente) if (Date.now()-t > 60000 || !miembro(chatId,id)) sala.gente.delete(id);
        if (!sala.gente.size) { salasGrupo.delete(chatId); sala = null; }
    }
    return sala;
}
ruta('POST', '/api/grupollamada/unir', ({yo,cuerpo}) => {
    const chatId = Number(cuerpo.chat);
    let sala = salaGrupo(chatId,yo.id);
    if (!sala) { sala = {video: !!cuerpo.video, gente: new Map(), id: crypto.randomUUID()}; salasGrupo.set(chatId,sala); }
    if (!sala.gente.has(yo.id) && sala.gente.size >= 8) falla(409,'Llamada llena');
    sala.gente.set(yo.id,Date.now());
    return {id:sala.id, video:sala.video, participantes:[...sala.gente.keys()], ice:servidoresICE(yo.id)};
});
ruta('POST', '/api/grupollamada/estado', ({yo,cuerpo}) => {
    const sala = salaGrupo(Number(cuerpo.chat),yo.id);
    if (!sala) return {activa:false};
    if (sala.gente.has(yo.id) && cuerpo.id === sala.id) sala.gente.set(yo.id,Date.now());
    return {activa:true,id:sala.id,video:sala.video,participantes:[...sala.gente.keys()]};
});
ruta('POST', '/api/grupollamada/senal', ({yo,cuerpo}) => {
    const chat = Number(cuerpo.chat), para = Number(cuerpo.para), sala = salaGrupo(chat,yo.id);
    if (!sala || sala.id !== cuerpo.id || !sala.gente.has(yo.id) || !sala.gente.has(para) || para === yo.id) falla(403,'Participante no disponible');
    if (!cuerpo.datos || JSON.stringify(cuerpo.datos).length > 100000) falla(400,'Señal inválida');
    avisar(para,{tipo:'senal_grupo',chat,sala:sala.id,de:yo.id,datos:cuerpo.datos});
    return {ok:true};
});
ruta('POST', '/api/grupollamada/salir', ({yo,cuerpo}) => {
    const chat = Number(cuerpo.chat), sala = salaGrupo(chat,yo.id);
    if (sala && sala.id === cuerpo.id) {
        sala.gente.delete(yo.id);
        if (!sala.gente.size) salasGrupo.delete(chat);
    }
    return {ok:true};
});
const llamadaMia = (params, yo) => {
    const l = q('SELECT * FROM llamadas WHERE id = ?').get(parseInt(params[1], 10) || 0);
    if (!l || (l.de !== yo.id && l.para !== yo.id)) falla(404, 'Esa llamada no existe');
    return { l, otro: l.de === yo.id ? l.para : l.de };
};
ruta('POST', '/api/llamadas', ({ yo, cuerpo }) => {
    const para = q('SELECT * FROM usuarios WHERE id = ?').get(parseInt(cuerpo.para, 10) || 0);
    if (!para || para.id === yo.id) falla(404, 'No encontré a quién llamar');
    if (para.id === IA_ID) falla(400, 'Asuna IA todavía no contesta llamadas');
    if (q('SELECT 1 FROM bloqueos WHERE (usuario_id = ? AND bloqueado_id = ?) OR (usuario_id = ? AND bloqueado_id = ?)').get(yo.id, para.id, para.id, yo.id))
        falla(403, 'No se puede llamar: hay un bloqueo');
    const video = cuerpo.video ? 1 : 0;
    const id = Number(q('INSERT INTO llamadas (de, para, video, creado) VALUES (?,?,?,?)').run(yo.id, para.id, video, ahora()).lastInsertRowid);
    if (!conexiones.has(para.id) && para.id !== IA_ID) q("UPDATE llamadas SET estado = 'perdida' WHERE id = ?").run(id);
    else avisar(para.id, { tipo: 'llamada_entrante', llamada: id, video: !!video, de: publico(yo) });
    return { llamada: { id, video: !!video, enLinea: conexiones.has(para.id) || para.id === IA_ID }, ice: servidoresICE(yo.id) };
});
ruta('POST', '/api/llamadas/(\\d+)/contestar', ({ yo, params }) => {
    const { l, otro } = llamadaMia(params, yo);
    if (l.para !== yo.id || l.estado !== 'sonando') falla(409, 'La llamada ya terminó');
    q("UPDATE llamadas SET estado = 'contestada' WHERE id = ?").run(l.id);
    avisar(otro, { tipo: 'llamada_contestada', llamada: l.id });
    return { ice: servidoresICE(yo.id) };
});
ruta('POST', '/api/llamadas/(\\d+)/senal', ({ yo, params, cuerpo }) => {
    const { l, otro } = llamadaMia(params, yo);
    avisar(otro, { tipo: 'senal', llamada: l.id, datos: cuerpo.datos ?? null });
    return { ok: true };
});
ruta('POST', '/api/llamadas/(\\d+)/fin', ({ yo, params, cuerpo }) => {
    const { l, otro } = llamadaMia(params, yo);
    const estado = l.estado === 'contestada' ? 'contestada' : (l.para === yo.id ? 'rechazada' : 'perdida');
    q('UPDATE llamadas SET estado = ?, duracion = ? WHERE id = ?').run(estado, Math.max(0, Math.min(86400, parseInt(cuerpo.duracion, 10) || 0)), l.id);
    avisar(otro, { tipo: 'llamada_fin', llamada: l.id, estado });
    return { ok: true };
});
ruta('GET', '/api/llamadas', ({ yo }) => ({
    llamadas: q('SELECT * FROM llamadas WHERE de = ? OR para = ? ORDER BY id DESC LIMIT 60').all(yo.id, yo.id).map(l => ({
        id: l.id, video: !!l.video, creado: l.creado, estado: l.estado, duracion: l.duracion, saliente: l.de === yo.id,
        otro: publico(q('SELECT * FROM usuarios WHERE id = ?').get(l.de === yo.id ? l.para : l.de)) })),
}));

// 🚩 Reportar a una persona o un grupo (queda guardado para revisarlo)
ruta('POST', '/api/reportar', ({ yo, cuerpo }) => {
    const tipo = ['grupo', 'mensaje'].includes(cuerpo.tipo) ? cuerpo.tipo : 'usuario';
    const id = parseInt(cuerpo.id, 10) || 0;
    let chatId = parseInt(cuerpo.chat_id, 10) || null;
    let existe;
    if (tipo === 'grupo') existe = q("SELECT 1 FROM chats WHERE id = ? AND tipo = 'grupo'").get(id);
    else if (tipo === 'mensaje') {
        // Solo se puede reportar un mensaje que uno mismo puede ver (de un chat donde está)
        const m = q('SELECT chat_id FROM mensajes WHERE id = ?').get(id);
        existe = m && miembro(m.chat_id, yo.id); if (m) chatId = m.chat_id;
    } else existe = q('SELECT 1 FROM usuarios WHERE id = ?').get(id);
    if (!existe) falla(404, 'No encontré qué reportar');
    q('INSERT INTO reportes (de, tipo, objetivo, motivo, creado, chat_id) VALUES (?,?,?,?,?,?)').run(yo.id, tipo, id, String(cuerpo.motivo ?? '').slice(0, 200), ahora(), chatId);
    const owner = idDueno();
    if (owner) avisar(owner, { tipo: 'reporte', de: publico(yo), que: tipo });
    return { ok: true };
});

// ---------- 👑 Panel del owner (solo la cuenta del creador) ----------
function soloOwner(yo) { if (!esCreador(yo.id)) falla(403, 'Solo el owner de AsunaChat puede hacer eso'); }
/** Pruebas de un reporte: SOLO lo que la persona que reportó ya podía ver (mensajes de chats donde está). */
function pruebas(r) {
    const conDe = (m) => mensajeParaApp(m);
    if (r.tipo === 'mensaje') { const m = q('SELECT * FROM mensajes WHERE id = ?').get(r.objetivo); return m ? [conDe(m)] : []; }
    if (r.tipo === 'grupo') return q('SELECT * FROM mensajes WHERE chat_id = ? AND sistema = 0 AND id IN (SELECT id FROM mensajes WHERE chat_id = ? ORDER BY id DESC LIMIT 15) ORDER BY id')
        .all(r.objetivo, r.objetivo).filter(() => miembro(r.objetivo, r.de)).map(conDe);
    // Persona: sus últimos mensajes en chats que comparte con quien reportó
    return q(`SELECT m.* FROM mensajes m WHERE m.usuario_id = ? AND m.chat_id IN (SELECT chat_id FROM miembros WHERE usuario_id = ?)
        ORDER BY m.id DESC LIMIT 15`).all(r.objetivo, r.de).reverse().map(conDe);
}
ruta('GET', '/api/owner/resumen', ({ yo }) => {
    soloOwner(yo);
    const dia = ahora() - DIA;
    return {
        usuarios: q('SELECT COUNT(*) n FROM usuarios').get().n,
        enLinea: q('SELECT id FROM usuarios').all().filter(u => enLinea(u.id)).length,
        nuevosHoy: q('SELECT COUNT(*) n FROM usuarios WHERE creado > ?').get(dia).n,
        grupos: q("SELECT COUNT(*) n FROM chats WHERE tipo = 'grupo'").get().n,
        mensajesHoy: q('SELECT COUNT(*) n FROM mensajes WHERE creado > ? AND sistema = 0').get(dia).n,
        reportesPendientes: q("SELECT COUNT(*) n FROM reportes WHERE estado = 'pendiente'").get().n,
        suspendidos: q('SELECT COUNT(*) n FROM usuarios WHERE suspendido = 1').get().n,
    };
});
ruta('GET', '/api/owner/reportes', ({ yo, url }) => {
    soloOwner(yo);
    const estado = url.searchParams.get('estado') === 'resueltos' ? "estado != 'pendiente'" : "estado = 'pendiente'";
    return { reportes: q(`SELECT * FROM reportes WHERE ${estado} ORDER BY id DESC LIMIT 100`).all().map(r => {
        const quien = publico(q('SELECT * FROM usuarios WHERE id = ?').get(r.de));
        const u = r.tipo === 'usuario' ? q('SELECT * FROM usuarios WHERE id = ?').get(r.objetivo) : null;
        const g = r.tipo === 'grupo' ? q('SELECT * FROM chats WHERE id = ?').get(r.objetivo) : null;
        const m = r.tipo === 'mensaje' ? q('SELECT * FROM mensajes WHERE id = ?').get(r.objetivo) : null;
        const autor = m?.usuario_id ? q('SELECT * FROM usuarios WHERE id = ?').get(m.usuario_id) : null;
        return { id: r.id, objetivo: r.objetivo, tipo: r.tipo, motivo: r.motivo || '', creado: r.creado, estado: r.estado, de: quien,
            usuario: u ? { ...publico(u), suspendido: !!u.suspendido } : autor ? { ...publico(autor), suspendido: !!autor.suspendido } : null,
            grupo: g ? { id: g.id, nombre: g.nombre, miembros: q('SELECT COUNT(*) n FROM miembros WHERE chat_id = ?').get(g.id).n } : null,
            pruebas: pruebas(r) };
    }) };
});
ruta('POST', '/api/owner/reportes/(\\d+)', ({ yo, params, cuerpo }) => {
    soloOwner(yo);
    const estado = ['resuelto', 'descartado', 'pendiente'].includes(cuerpo.estado) ? cuerpo.estado : 'resuelto';
    q('UPDATE reportes SET estado = ? WHERE id = ?').run(estado, parseInt(params[1], 10));
    return { ok: true };
});
ruta('GET', '/api/owner/usuarios', ({ yo, url }) => {
    soloOwner(yo);
    const t = String(url.searchParams.get('q') || '').trim().toLowerCase().replace(/[%_]/g, '');
    const filas = t ? q('SELECT * FROM usuarios WHERE usuario LIKE ? OR nombre LIKE ? ORDER BY id DESC LIMIT 50').all(`%${t}%`, `%${t}%`)
        : q('SELECT * FROM usuarios ORDER BY id DESC LIMIT 50').all();
    return { usuarios: filas.map(u => ({ ...publico(u), suspendido: !!u.suspendido, creado: u.creado,
        reportes: q("SELECT COUNT(*) n FROM reportes WHERE tipo = 'usuario' AND objetivo = ?").get(u.id).n })) };
});
ruta('POST', '/api/owner/suspender', ({ yo, cuerpo }) => {
    soloOwner(yo);
    const id = parseInt(cuerpo.usuario_id, 10) || 0;
    if (id === yo.id) falla(400, 'No puedes suspender tu propia cuenta');
    const u = q('SELECT * FROM usuarios WHERE id = ?').get(id);
    if (!u) falla(404, 'Esa cuenta no existe');
    const s = cuerpo.suspender === false ? 0 : 1;
    q('UPDATE usuarios SET suspendido = ? WHERE id = ?').run(s, id);
    if (s) { q('DELETE FROM sesiones WHERE usuario_id = ?').run(id); for (const r of conexiones.get(id) || []) { try { r.end(); } catch { } } }
    return { ok: true, suspendido: !!s };
});
// 🗑️ Eliminar una cuenta (solo el owner): queda como "Cuenta eliminada", sin datos personales, y no puede volver a entrar.
// Sus mensajes viejos siguen en los chats de los demás (como en WhatsApp), pero sin nombre, foto ni número.
ruta('POST', '/api/owner/eliminar-cuenta', ({ yo, cuerpo }) => {
    soloOwner(yo);
    const id = parseInt(cuerpo.usuario_id, 10) || 0;
    if (id === yo.id) falla(400, 'No puedes eliminar tu propia cuenta');
    const u = q('SELECT * FROM usuarios WHERE id = ?').get(id);
    if (!u) falla(404, 'Esa cuenta no existe');
    if (u.usuario === 'asunaia') falla(400, 'Asuna IA no se puede eliminar');
    q(`UPDATE usuarios SET usuario = ?, nombre = 'Cuenta eliminada', clave = ?, foto = NULL, info = NULL, telefono = NULL, suspendido = 1 WHERE id = ?`)
        .run('eliminada_' + id, crypto.randomBytes(24).toString('hex'), id);
    for (const t of ['sesiones', 'contactos', 'estados', 'solicitudes']) try { q(`DELETE FROM ${t} WHERE usuario_id = ?`).run(id); } catch { }
    try { q('DELETE FROM contactos WHERE contacto_id = ?').run(id); } catch { }
    // Sale de los grupos; los chats privados quedan para que la otra persona conserve su historial
    for (const c of q(`SELECT mi.chat_id FROM miembros mi JOIN chats c ON c.id = mi.chat_id WHERE mi.usuario_id = ? AND c.tipo = 'grupo'`).all(id)) {
        q('DELETE FROM miembros WHERE chat_id = ? AND usuario_id = ?').run(c.chat_id, id);
        avisarChat(c.chat_id, { tipo: 'chat', chat: c.chat_id });
    }
    for (const r of conexiones.get(id) || []) { try { r.end(); } catch { } }
    return { ok: true };
});
ruta('POST', '/api/owner/borrar-mensaje', ({ yo, cuerpo }) => {
    soloOwner(yo);
    const m = q('SELECT * FROM mensajes WHERE id = ?').get(parseInt(cuerpo.id, 10) || 0);
    if (!m) falla(404, 'Ese mensaje ya no existe');
    q("UPDATE mensajes SET borrado = 1, texto = '', foto = NULL, archivo = NULL WHERE id = ?").run(m.id);
    avisarChat(m.chat_id, { tipo: 'borrado', chat: m.chat_id, id: m.id });
    return { ok: true };
});
ruta('POST', '/api/owner/cerrar-grupo', ({ yo, cuerpo }) => {
    soloOwner(yo);
    const g = q("SELECT * FROM chats WHERE id = ? AND tipo = 'grupo'").get(parseInt(cuerpo.chat_id, 10) || 0);
    if (!g) falla(404, 'Ese grupo ya no existe');
    for (const m of q('SELECT usuario_id FROM miembros WHERE chat_id = ?').all(g.id)) avisar(m.usuario_id, { tipo: 'fuera', chat: g.id });
    q('DELETE FROM chats WHERE id = ?').run(g.id);
    return { ok: true };
});
// 📢 Aviso del owner a todas las personas conectadas (les sale como notificación)
ruta('POST', '/api/owner/anuncio', ({ yo, cuerpo }) => {
    soloOwner(yo);
    const t = texto(cuerpo.texto, 1, 500, 'Anuncio');
    let n = 0;
    for (const [uid] of conexiones) { avisar(uid, { tipo: 'anuncio', texto: t, de: publico(yo) }); n++; }
    return { ok: true, enviados: n };
});

// 🚫 Bloquear / desbloquear a alguien
ruta('POST', '/api/bloquear', ({ yo, cuerpo }) => {
    const id = parseInt(cuerpo.usuario_id, 10) || 0;
    if (!id || id === yo.id || !q('SELECT 1 FROM usuarios WHERE id = ?').get(id)) falla(400, 'Persona inválida');
    if (cuerpo.bloquear === false) q('DELETE FROM bloqueos WHERE usuario_id = ? AND bloqueado_id = ?').run(yo.id, id);
    else q('INSERT OR IGNORE INTO bloqueos (usuario_id, bloqueado_id) VALUES (?, ?)').run(yo.id, id);
    return { bloqueado: cuerpo.bloquear !== false };
});

ruta('POST', '/api/chats/(\\d+)/leido', ({ yo, params }) => {
    const chat = chatDe(params, yo);
    const ultimo = q('SELECT MAX(id) id FROM mensajes WHERE chat_id = ?').get(chat.id).id || 0;
    q('UPDATE miembros SET leido = ? WHERE chat_id = ? AND usuario_id = ?').run(ultimo, chat.id, yo.id);
    avisarChat(chat.id, { tipo: 'leido', chat: chat.id, usuario: yo.id, hasta: ultimo });
    return { ok: true };
});

ruta('POST', '/api/chats/(\\d+)/nombre', ({ yo, params, cuerpo }) => {
    const chat = chatDe(params, yo); permiso(chat, yo, 'editar');
    const nombre = texto(cuerpo.nombre, 1, 50, 'Nombre del grupo');
    q('UPDATE chats SET nombre = ? WHERE id = ?').run(nombre, chat.id);
    avisoSistema(chat.id, `${yo.nombre} cambió el nombre del grupo a "${nombre}"`);
    return { ok: true };
});

// 📝 Descripción del grupo
ruta('POST', '/api/chats/(\\d+)/descripcion', ({ yo, params, cuerpo }) => {
    const chat = chatDe(params, yo); permiso(chat, yo, 'editar');
    const d = String(cuerpo.descripcion ?? '').trim().slice(0, 500);
    q('UPDATE chats SET descripcion = ? WHERE id = ?').run(d || null, chat.id);
    avisoSistema(chat.id, `${yo.nombre} cambió la descripción del grupo`);
    return { ok: true };
});

// ⚙️ Ajustes del grupo (solo admins), como en WhatsApp
ruta('POST', '/api/chats/(\\d+)/ajustes', ({ yo, params, cuerpo }) => {
    const chat = chatDe(params, yo); soloAdmin(chat, yo);
    const quien = (v, antes) => v === 'admins' || v === 'todos' ? v : antes;
    const enviar = quien(cuerpo.enviar, chat.aj_enviar), editar = quien(cuerpo.editar, chat.aj_editar), agregar = quien(cuerpo.agregar, chat.aj_agregar);
    const aprobar = cuerpo.aprobar === undefined ? chat.aj_aprobar : (cuerpo.aprobar ? 1 : 0);
    q('UPDATE chats SET aj_enviar = ?, aj_editar = ?, aj_agregar = ?, aj_aprobar = ? WHERE id = ?').run(enviar, editar, agregar, aprobar, chat.id);
    if (enviar !== chat.aj_enviar) avisoSistema(chat.id, enviar === 'admins' ? `${yo.nombre} cambió los ajustes: solo los admins pueden enviar mensajes` : `${yo.nombre} cambió los ajustes: todos pueden enviar mensajes`);
    if (editar !== chat.aj_editar) avisoSistema(chat.id, editar === 'admins' ? `${yo.nombre} cambió los ajustes: solo los admins pueden editar la info del grupo` : `${yo.nombre} cambió los ajustes: todos pueden editar la info del grupo`);
    if (agregar !== chat.aj_agregar) avisoSistema(chat.id, agregar === 'admins' ? `${yo.nombre} cambió los ajustes: solo los admins pueden agregar personas` : `${yo.nombre} cambió los ajustes: todos pueden agregar personas`);
    if (aprobar !== chat.aj_aprobar) {
        avisoSistema(chat.id, aprobar ? `${yo.nombre} activó la aprobación de nuevos miembros` : `${yo.nombre} desactivó la aprobación de nuevos miembros`);
        // Al apagar la aprobación, los que esperaban entran
        if (!aprobar) for (const s of q('SELECT s.usuario_id, u.nombre FROM solicitudes s JOIN usuarios u ON u.id = s.usuario_id WHERE s.chat_id = ?').all(chat.id)) {
            q('INSERT OR IGNORE INTO miembros (chat_id, usuario_id, unido) VALUES (?,?,?)').run(chat.id, s.usuario_id, ahora());
            avisoSistema(chat.id, `${s.nombre} se unió al grupo`);
        }
        if (!aprobar) q('DELETE FROM solicitudes WHERE chat_id = ?').run(chat.id);
    }
    return { chat: chatParaApp(q('SELECT * FROM chats WHERE id = ?').get(chat.id), yo.id) };
});

// 🙋 Solicitudes pendientes (solo admins): ver, aceptar o rechazar
ruta('GET', '/api/chats/(\\d+)/solicitudes', ({ yo, params }) => {
    const chat = chatDe(params, yo); soloAdmin(chat, yo);
    return { solicitudes: q('SELECT u.*, s.creado pedido FROM solicitudes s JOIN usuarios u ON u.id = s.usuario_id WHERE s.chat_id = ? ORDER BY s.creado').all(chat.id)
        .map(u => ({ ...publico(u), pedido: u.pedido })) };
});
ruta('POST', '/api/chats/(\\d+)/solicitudes', ({ yo, params, cuerpo }) => {
    const chat = chatDe(params, yo); soloAdmin(chat, yo);
    const uid = parseInt(cuerpo.usuario_id, 10) || 0;
    const u = q('SELECT u.* FROM solicitudes s JOIN usuarios u ON u.id = s.usuario_id WHERE s.chat_id = ? AND s.usuario_id = ?').get(chat.id, uid);
    if (!u) falla(404, 'Esa solicitud ya no existe');
    q('DELETE FROM solicitudes WHERE chat_id = ? AND usuario_id = ?').run(chat.id, uid);
    if (cuerpo.aceptar) {
        q('INSERT OR IGNORE INTO miembros (chat_id, usuario_id, unido) VALUES (?,?,?)').run(chat.id, uid, ahora());
        avisoSistema(chat.id, `${yo.nombre} aprobó a ${u.nombre}`);
        avisar(uid, { tipo: 'aprobado', chat: chat.id, nombre: chat.nombre });
    }
    return { ok: true };
});

ruta('POST', '/api/chats/(\\d+)/invitacion', ({ yo, params }) => {
    const chat = chatDe(params, yo); soloAdmin(chat, yo);
    const codigo = codigoCorto();
    q('UPDATE chats SET invitacion = ? WHERE id = ?').run(codigo, chat.id);
    return { invitacion: codigo };
});

ruta('POST', '/api/chats/(\\d+)/agregar', ({ yo, params, cuerpo }) => {
    const chat = chatDe(params, yo); permiso(chat, yo, 'agregar');
    const dato = String(cuerpo.usuario ?? '').trim();
    const u = pareceTelefono(dato)   // 📱 por @usuario o por número
        ? q('SELECT * FROM usuarios WHERE telefono = ?').get(dato.replace(/\D/g, '').replace(/^00/, ''))
        : q('SELECT * FROM usuarios WHERE usuario = ?').get(dato.toLowerCase().replace(/^@/, ''));
    if (!u) falla(404, 'No existe ese usuario');
    q('DELETE FROM solicitudes WHERE chat_id = ? AND usuario_id = ?').run(chat.id, u.id);
    if (miembro(chat.id, u.id)) falla(409, `${u.nombre} ya está en el grupo`);
    q('INSERT INTO miembros (chat_id, usuario_id, unido) VALUES (?,?,?)').run(chat.id, u.id, ahora());
    avisoSistema(chat.id, `${yo.nombre} agregó a ${u.nombre}`);
    return { ok: true };
});

ruta('POST', '/api/chats/(\\d+)/expulsar', ({ yo, params, cuerpo }) => {
    const chat = chatDe(params, yo); soloAdmin(chat, yo);
    const u = otroMiembro(chat, cuerpo);
    if (u.id === yo.id) falla(400, 'Para irte usa "Salir del grupo"');
    avisoSistema(chat.id, `${yo.nombre} expulsó a ${u.nombre}`);
    q('DELETE FROM miembros WHERE chat_id = ? AND usuario_id = ?').run(chat.id, u.id);
    avisar(u.id, { tipo: 'fuera', chat: chat.id });
    return { ok: true };
});

ruta('POST', '/api/chats/(\\d+)/admin', ({ yo, params, cuerpo }) => {
    const chat = chatDe(params, yo); soloAdmin(chat, yo);
    const u = otroMiembro(chat, cuerpo);
    const hacer = !!cuerpo.admin;
    if (!hacer && q("SELECT COUNT(*) n FROM miembros WHERE chat_id = ? AND rol = 'admin'").get(chat.id).n <= 1 && esAdmin(chat.id, u.id))
        falla(400, 'El grupo necesita al menos un admin');
    q('UPDATE miembros SET rol = ? WHERE chat_id = ? AND usuario_id = ?').run(hacer ? 'admin' : 'miembro', chat.id, u.id);
    avisoSistema(chat.id, hacer ? `${u.nombre} ahora es admin` : `${u.nombre} ya no es admin`);
    return { ok: true };
});

ruta('POST', '/api/chats/(\\d+)/salir', ({ yo, params }) => {
    const chat = chatDe(params, yo);
    if (chat.tipo !== 'grupo') falla(400, 'Solo se puede salir de grupos');
    const eraAdmin = esAdmin(chat.id, yo.id);
    avisoSistema(chat.id, `${yo.nombre} salió del grupo`);
    q('DELETE FROM miembros WHERE chat_id = ? AND usuario_id = ?').run(chat.id, yo.id);
    const quedan = q('SELECT * FROM miembros WHERE chat_id = ? ORDER BY unido').all(chat.id);
    if (!quedan.length) q('DELETE FROM chats WHERE id = ?').run(chat.id);
    else if (eraAdmin && !quedan.some(m => m.rol === 'admin')) {
        q("UPDATE miembros SET rol = 'admin' WHERE chat_id = ? AND usuario_id = ?").run(chat.id, quedan[0].usuario_id);
        const u = q('SELECT nombre FROM usuarios WHERE id = ?').get(quedan[0].usuario_id);
        avisoSistema(chat.id, `${u.nombre} ahora es admin`);
    }
    return { ok: true };
});

// ✍️ "escribiendo…"
ruta('POST', '/api/chats/(\\d+)/escribiendo', ({ yo, params }) => {
    const chat = chatDe(params, yo);
    for (const { usuario_id } of q('SELECT usuario_id FROM miembros WHERE chat_id = ? AND usuario_id != ?').all(chat.id, yo.id))
        avisar(usuario_id, { tipo: 'escribiendo', chat: chat.id, usuario: yo.id, nombre: yo.nombre });
    return { ok: true };
});

// Al editar se aplican las mismas restricciones que al enviar.
function comprobarEnvio(chat, yo) {
    if (chat.tipo === 'privado') {
        const otro = q('SELECT usuario_id u FROM miembros WHERE chat_id = ? AND usuario_id != ?').get(chat.id, yo.id);
        if (otro && q('SELECT 1 FROM bloqueos WHERE (usuario_id = ? AND bloqueado_id = ?) OR (usuario_id = ? AND bloqueado_id = ?)').get(yo.id, otro.u, otro.u, yo.id))
            falla(403, 'No se puede enviar: hay un bloqueo en este chat');
    }
    if (chat.tipo === 'grupo' && chat.aj_enviar === 'admins' && !esAdmin(chat.id, yo.id)) falla(403, 'Solo los admins pueden enviar mensajes en este grupo');
}

ruta('POST', '/api/mensajes/(\\d+)/editar', ({ yo, params, cuerpo }) => {
    const m = q('SELECT * FROM mensajes WHERE id=?').get(Number(params[1]));
    if (!m || !miembro(m.chat_id, yo.id) || m.borrado || m.sistema) falla(404, 'Mensaje no disponible');
    if (m.usuario_id !== yo.id) falla(403, 'Solo puedes editar tus mensajes');
    if (m.sticker || m.una_vez) falla(400, 'Este mensaje no se puede editar');
    comprobarEnvio(q('SELECT * FROM chats WHERE id=?').get(m.chat_id), yo);
    const nuevo = texto(cuerpo.texto, 1, MAX_TEXTO, 'Mensaje');
    q('UPDATE mensajes SET texto=?, editado=?, menciones=? WHERE id=?')
        .run(nuevo, Math.max(ahora(), (m.editado || 0) + 1), menciones(m.chat_id, yo.id, nuevo), m.id);
    const mensaje = mensajeParaApp(q('SELECT * FROM mensajes WHERE id=?').get(m.id));
    avisarChat(m.chat_id, { tipo: 'editado', chat: m.chat_id, mensaje });
    return { mensaje };
});

ruta('POST', '/api/mensajes/(\\d+)/borrar', ({ yo, params }) => {
    const m = q('SELECT * FROM mensajes WHERE id = ?').get(parseInt(params[1], 10) || 0);
    if (!m || !miembro(m.chat_id, yo.id) || m.sistema) falla(404, 'Ese mensaje no existe');
    if (m.usuario_id !== yo.id) {
        const grupo = q('SELECT tipo FROM chats WHERE id=?').get(m.chat_id).tipo === 'grupo';
        if (!grupo || !esAdmin(m.chat_id, yo.id)) falla(403, 'Solo puedes borrar tus mensajes');
    }
    q('UPDATE mensajes SET borrado = 1, menciones = NULL, texto = NULL, foto = NULL, archivo = NULL WHERE id = ?').run(m.id);
    borrarFoto(m.foto);
    if (m.archivo) fs.rm(path.join(ARCHIVOS, m.archivo), { force: true }, () => {});
    avisarChat(m.chat_id, { tipo: 'borrado', chat: m.chat_id, id: m.id });
    return { ok: true };
});

// 😍 Reaccionar a un mensaje (el mismo emoji otra vez la quita; uno por persona)
ruta('POST', '/api/mensajes/(\\d+)/reaccion', ({ yo, params, cuerpo }) => {
    const m = q('SELECT * FROM mensajes WHERE id = ?').get(parseInt(params[1], 10) || 0);
    if (!m || !miembro(m.chat_id, yo.id) || m.sistema || m.borrado) falla(404, 'Ese mensaje no existe');
    const emoji = String(cuerpo.emoji ?? '').trim().slice(0, 16);
    const ya = q('SELECT emoji FROM reacciones WHERE mensaje_id = ? AND usuario_id = ?').get(m.id, yo.id);
    if (!emoji || ya?.emoji === emoji) q('DELETE FROM reacciones WHERE mensaje_id = ? AND usuario_id = ?').run(m.id, yo.id);
    else q('INSERT OR REPLACE INTO reacciones (mensaje_id, usuario_id, emoji) VALUES (?,?,?)').run(m.id, yo.id, emoji);
    const reacciones = reaccionesDe(m.id);
    avisarChat(m.chat_id, { tipo: 'reaccion', chat: m.chat_id, id: m.id, reacciones });
    return { reacciones };
});

// 👤 Foto e info del perfil
ruta('POST', '/api/yo/foto', ({ yo, cuerpo }) => {
    const foto = cuerpo.foto ? guardarFoto(cuerpo.foto) : null;
    q('UPDATE usuarios SET foto = ? WHERE id = ?').run(foto, yo.id);
    borrarFoto(yo.foto);
    return { yo: publico(q('SELECT * FROM usuarios WHERE id = ?').get(yo.id)) };
});
ruta('POST', '/api/yo/info', ({ yo, cuerpo }) => {
    q('UPDATE usuarios SET info = ? WHERE id = ?').run(String(cuerpo.info ?? '').trim().slice(0, 140), yo.id);
    return { yo: publico(q('SELECT * FROM usuarios WHERE id = ?').get(yo.id)) };
});
/** 🎵 Limpia la canción que manda la app: solo texto corto y enlaces https (nada raro se guarda). */
function musicaValida(m) {
    if (!m || typeof m !== 'object') return null;
    const url = (x) => typeof x === 'string' && /^https:\/\/[^\s]{1,400}$/.test(x) ? x : null;
    const audio = url(m.audio); if (!audio) return null;
    return JSON.stringify({ titulo: String(m.titulo ?? '').slice(0, 120), artista: String(m.artista ?? '').slice(0, 120),
        ...(Number.isFinite(m.x) && Number.isFinite(m.y) ?
            { x: Math.max(0, Math.min(1, m.x)), y: Math.max(0, Math.min(1, m.y)) } : {}),
        portada: url(m.portada), audio, duracion: Math.max(0, Math.min(3600, parseInt(m.duracion, 10) || 0)),
        inicio: Math.max(0, Math.min(3600, parseInt(m.inicio, 10) || 0)) });
}
function leerMusica(t) { try { return t ? JSON.parse(t) : null; } catch { return null; } }
ruta('POST', '/api/yo/nota', ({ yo, cuerpo }) => {
    const nota = String(cuerpo.nota ?? '').trim().slice(0, 60);
    const musica = musicaValida(cuerpo.musica);
    if (!nota && musica) { q('UPDATE usuarios SET nota = ?, nota_musica = ?, nota_creado = ? WHERE id = ?').run('🎵', musica, ahora(), yo.id); return { yo: publico(q('SELECT * FROM usuarios WHERE id = ?').get(yo.id)) }; }
    q('UPDATE usuarios SET nota = ?, nota_musica = ?, nota_creado = ? WHERE id = ?').run(nota || null, nota ? musica : null, ahora(), yo.id);
    return { yo: publico(q('SELECT * FROM usuarios WHERE id = ?').get(yo.id)) };
});
ruta('POST', '/api/yo/instantanea', ({ yo, cuerpo }) => {
    const vieja = q('SELECT instantanea FROM usuarios WHERE id = ?').get(yo.id)?.instantanea;
    const foto = cuerpo.foto ? guardarFoto(cuerpo.foto) : null;
    q('UPDATE usuarios SET instantanea = ?, instantanea_creado = ? WHERE id = ?').run(foto, ahora(), yo.id);
    if (vieja) borrarFoto(vieja);
    return { yo: publico(q('SELECT * FROM usuarios WHERE id = ?').get(yo.id)) };
});
ruta('POST', '/api/chats/(\\d+)/foto', ({ yo, params, cuerpo }) => {
    const chat = chatDe(params, yo); permiso(chat, yo, 'editar');
    const foto = cuerpo.foto ? guardarFoto(cuerpo.foto) : null;
    q('UPDATE chats SET foto = ? WHERE id = ?').run(foto, chat.id);
    borrarFoto(chat.foto);
    avisoSistema(chat.id, `${yo.nombre} cambió la foto del grupo`);
    return { ok: true };
});

// 📸 Estados / instantáneas (duran 24 horas, los ven las personas con las que compartes un chat)
ruta('POST', '/api/estados', ({ yo, cuerpo }) => {
    const t = String(cuerpo.texto ?? '').trim().slice(0, 300);
    const musica = musicaValida(cuerpo.musica);
    if (!t && !cuerpo.foto && !musica) falla(400, 'El estado está vacío');
    const color = /^#[0-9a-fA-F]{6}$/.test(cuerpo.color || '') ? cuerpo.color : '#1A1A1A';
    const foto = cuerpo.foto ? guardarFoto(cuerpo.foto) : null;
    const r = q('INSERT INTO estados (usuario_id, foto, texto, color, creado, musica) VALUES (?,?,?,?,?,?)').run(yo.id, foto, t, color, ahora(), musica);
    for (const uid of contactosDe(yo.id)) avisar(uid, { tipo: 'estado', usuario: yo.id });
    return { id: Number(r.lastInsertRowid) };
});
ruta('GET', '/api/estados', ({ yo }) => {
    const desde = ahora() - DIA, gente = [yo.id, ...contactosDe(yo.id).filter(uid => puedeVerEstados(uid, yo.id))];
    const lista = [];
    for (const uid of gente) {
        const est = q('SELECT * FROM estados WHERE usuario_id = ? AND creado > ? ' + (uid === yo.id ? '' : 'AND oculto = 0 ') + 'ORDER BY id').all(uid, desde);
        if (!est.length) continue;
        const u = q('SELECT * FROM usuarios WHERE id = ?').get(uid);
        lista.push({ usuario: publico(u), mio: uid === yo.id, estados: est.map(e => ({
            id: e.id, foto: e.foto, texto: e.texto || '', color: e.color, creado: e.creado, musica: leerMusica(e.musica), oculto: !!e.oculto,
            visto: !!q('SELECT 1 FROM vistas WHERE estado_id = ? AND usuario_id = ?').get(e.id, yo.id),
            vistas: uid === yo.id ? q('SELECT u.nombre FROM vistas v JOIN usuarios u ON u.id = v.usuario_id WHERE v.estado_id = ? ORDER BY v.creado DESC').all(e.id).map(v => v.nombre) : undefined,
            // 👁 Quién lo vio, con foto, hora y su reacción (solo para el dueño)
            vistos: uid === yo.id ? q('SELECT u.id, u.nombre, u.foto, v.creado, v.reaccion FROM vistas v JOIN usuarios u ON u.id = v.usuario_id WHERE v.estado_id = ? ORDER BY v.creado DESC').all(e.id)
                .map(v => ({ id: v.id, nombre: v.nombre, foto: v.foto || null, hora: v.creado, reaccion: v.reaccion || null })) : undefined,
            miReaccion: uid !== yo.id ? (q('SELECT reaccion FROM vistas WHERE estado_id = ? AND usuario_id = ?').get(e.id, yo.id)?.reaccion || null) : undefined,
        })) });
    }
    // Primero los míos, luego los que tienen algo sin ver, luego el resto (lo más nuevo arriba)
    lista.sort((a, b) => (b.mio - a.mio) || (b.estados.some(e => !e.visto) - a.estados.some(e => !e.visto))
        || (b.estados.at(-1).creado - a.estados.at(-1).creado));
    return { estados: lista };
});
ruta('POST', '/api/estados/(\\d+)/visto', ({ yo, params }) => {
    const e = q('SELECT * FROM estados WHERE id = ?').get(parseInt(params[1], 10) || 0);
    if (!e || (e.usuario_id !== yo.id && !contactosDe(yo.id).includes(e.usuario_id))) falla(404, 'Ese estado ya no existe');
    if (e.usuario_id !== yo.id) q('INSERT OR IGNORE INTO vistas (estado_id, usuario_id, creado) VALUES (?,?,?)').run(e.id, yo.id, ahora());
    return { ok: true };
});
function estadoAjeno(params, yo) {
    const e = q('SELECT * FROM estados WHERE id = ?').get(parseInt(params[1], 10) || 0);
    if (!e || e.creado < ahora() - DIA || !puedeVerEstados(e.usuario_id, yo.id)) falla(404, 'Ese estado ya no está');
    if (e.usuario_id === yo.id) falla(400, 'Es tu propio estado');
    return e;
}
const resumenEstado = (e) => e.texto ? `"${e.texto.slice(0, 60)}"` : (e.foto ? '📷 Foto' : '');
// ❤️ Reaccionar a un estado: queda en "quién lo vio" y le llega al dueño por chat
ruta('POST', '/api/estados/(\\d+)/reaccion', ({ yo, params, cuerpo }) => {
    const e = estadoAjeno(params, yo);
    const emoji = String(cuerpo.emoji ?? '').slice(0, 8);
    if (!emoji) falla(400, 'Falta el emoji');
    q('INSERT INTO vistas (estado_id, usuario_id, creado, reaccion) VALUES (?,?,?,?) ON CONFLICT(estado_id, usuario_id) DO UPDATE SET reaccion = excluded.reaccion').run(e.id, yo.id, ahora(), emoji);
    avisar(e.usuario_id, { tipo: 'estado', de: yo.id });   // queda en "👁 quién lo vio" del estado, no como mensaje
    return { ok: true };
});
// 💬 Responder a un estado: llega como mensaje en el chat privado
ruta('POST', '/api/estados/(\\d+)/responder', ({ yo, params, cuerpo }) => {
    const e = estadoAjeno(params, yo);
    const t = texto(cuerpo.texto, 1, 2000, 'Respuesta');
    const chat = privadoEntre(yo.id, e.usuario_id);
    const m = guardarMensaje(chat.id, yo.id, `↩️ Respondió a tu estado ${resumenEstado(e)}\n${t}`, null);
    return { mensaje: m, chat: chat.id };
});
// 🔒 Privacidad de mis estados
ruta('GET', '/api/yo/privacidad', ({ yo }) => ({
    modo: q('SELECT priv_estados p FROM usuarios WHERE id = ?').get(yo.id)?.p || 'todos',
    lista: q('SELECT u.* FROM priv_estados p JOIN usuarios u ON u.id = p.otro_id WHERE p.usuario_id = ?').all(yo.id).map(publico) }));
ruta('POST', '/api/yo/privacidad', ({ yo, cuerpo }) => {
    const modo = ['todos', 'contactos', 'excepto', 'solo'].includes(cuerpo.modo) ? cuerpo.modo : 'todos';
    q('UPDATE usuarios SET priv_estados = ? WHERE id = ?').run(modo, yo.id);
    if (Array.isArray(cuerpo.lista)) {
        q('DELETE FROM priv_estados WHERE usuario_id = ?').run(yo.id);
        for (const id of cuerpo.lista.slice(0, 500)) { const n = parseInt(id, 10) || 0;
            if (n && n !== yo.id && q('SELECT 1 FROM usuarios WHERE id = ?').get(n)) q('INSERT OR IGNORE INTO priv_estados (usuario_id, otro_id) VALUES (?,?)').run(yo.id, n); }
    }
    return { ok: true, modo };
});
// 📇 Contactos guardados en la app
ruta('GET', '/api/contactos', ({ yo }) => ({ contactos: q('SELECT c.nombre alias, u.* FROM contactos c JOIN usuarios u ON u.id = c.contacto_id WHERE c.usuario_id = ? ORDER BY COALESCE(c.nombre, u.nombre) COLLATE NOCASE').all(yo.id)
    .map(u => ({ ...publico(u), alias: u.alias || null })) }));
ruta('POST', '/api/contactos', ({ yo, cuerpo }) => {
    const dato = String(cuerpo.usuario ?? '').trim();
    const otro = pareceTelefono(dato)   // 📱 se agrega por @usuario o por número (como WhatsApp)
        ? q('SELECT * FROM usuarios WHERE telefono = ?').get(dato.replace(/\D/g, '').replace(/^00/, ''))
        : q('SELECT * FROM usuarios WHERE usuario = ?').get(dato.toLowerCase().replace(/^@/, ''));
    if (!otro) falla(404, pareceTelefono(dato) ? 'Ese número no tiene AsunaChat todavía' : 'No existe ese usuario');
    if (otro.id === yo.id) falla(400, 'No puedes agregarte a ti mismo');
    const alias = String(cuerpo.nombre ?? '').trim().slice(0, 50) || null;
    q('INSERT INTO contactos (usuario_id, contacto_id, nombre, creado) VALUES (?,?,?,?) ON CONFLICT(usuario_id, contacto_id) DO UPDATE SET nombre = excluded.nombre').run(yo.id, otro.id, alias, ahora());
    return { contacto: { ...publico(otro), alias } };
});
ruta('POST', '/api/contactos/(\\d+)/borrar', ({ yo, params }) => {
    q('DELETE FROM contactos WHERE usuario_id = ? AND contacto_id = ?').run(yo.id, parseInt(params[1], 10) || 0);
    return { ok: true };
});
// ✏️ Editar mi estado: cambiar el texto u ocultarlo (privado: solo yo lo veo)
ruta('POST', '/api/estados/(\\d+)/editar', ({ yo, params, cuerpo }) => {
    const e = q('SELECT * FROM estados WHERE id = ? AND usuario_id = ?').get(parseInt(params[1], 10) || 0, yo.id);
    if (!e) falla(404, 'Ese estado no existe');
    const texto = cuerpo.texto === undefined ? e.texto : String(cuerpo.texto).trim().slice(0, 300);
    if (!texto && !e.foto && !e.musica) falla(400, 'El estado quedaría vacío');
    const oculto = cuerpo.oculto === undefined ? e.oculto : (cuerpo.oculto ? 1 : 0);
    q('UPDATE estados SET texto = ?, oculto = ? WHERE id = ?').run(texto, oculto, e.id);
    return { ok: true, texto, oculto: !!oculto };
});
ruta('POST', '/api/estados/(\\d+)/borrar', ({ yo, params }) => {
    const e = q('SELECT * FROM estados WHERE id = ? AND usuario_id = ?').get(parseInt(params[1], 10) || 0, yo.id);
    if (!e) falla(404, 'Ese estado no existe');
    q('DELETE FROM estados WHERE id = ?').run(e.id); borrarFoto(e.foto);
    return { ok: true };
});
// ---------- 📸 Instantáneas (como Instagram): foto rápida, sin editar, se borra al verla y dura 24 h ----------
const instParaApp = (i) => ({ id: i.id, foto: i.foto, texto: i.texto || '', creado: i.creado, audiencia: i.audiencia || 'amigos' });
ruta('POST', '/api/instantaneas', ({ yo, cuerpo }) => {
    const foto = cuerpo.foto_subida ? tomarSubida(cuerpo.foto_subida, yo, 'foto').url : guardarFoto(cuerpo.foto);
    const audiencia = cuerpo.audiencia === 'contactos' ? 'contactos' : 'amigos';
    const r = q('INSERT INTO instantaneas (usuario_id, foto, texto, creado, audiencia) VALUES (?,?,?,?,?)').run(yo.id, foto, String(cuerpo.texto ?? '').trim().slice(0, 80) || null, ahora(), audiencia);
    const nueva = q('SELECT * FROM instantaneas WHERE id = ?').get(r.lastInsertRowid);
    for (const uid of contactosDe(yo.id)) if (puedeVerInst(nueva, uid)) avisar(uid, { tipo: 'instantanea', de: yo.id });
    return { instantanea: instParaApp(q('SELECT * FROM instantaneas WHERE id = ?').get(r.lastInsertRowid)) };
});
ruta('GET', '/api/instantaneas', ({ yo }) => {
    // Las que me mandaron y todavía no he visto (de más vieja a más nueva, como una pila)
    const recibidas = q(`SELECT i.* FROM instantaneas i WHERE i.usuario_id != ? AND i.creado > ?
        AND NOT EXISTS (SELECT 1 FROM inst_vistas v WHERE v.inst_id = i.id AND v.usuario_id = ?) ORDER BY i.id`).all(yo.id, ahora() - DIA, yo.id)
        .filter(i => puedeVerInst(i, yo.id))
        .map(i => ({ ...instParaApp(i), de: publico(q('SELECT * FROM usuarios WHERE id = ?').get(i.usuario_id)) }));
    const mias = q('SELECT * FROM instantaneas WHERE usuario_id = ? AND creado > ? ORDER BY id DESC').all(yo.id, ahora() - DIA).map(i => ({ ...instParaApp(i),
        vistos: q('SELECT v.reaccion, v.creado, u.* FROM inst_vistas v JOIN usuarios u ON u.id = v.usuario_id WHERE v.inst_id = ? ORDER BY v.creado DESC').all(i.id)
            .map(v => ({ usuario: publico(v), reaccion: v.reaccion || null, creado: v.creado })) }));
    return { recibidas, mias };
});
function instAjena(yo, id) {
    const i = q('SELECT * FROM instantaneas WHERE id = ?').get(parseInt(id, 10) || 0);
    if (!i || i.creado < ahora() - DIA || i.usuario_id === yo.id || !puedeVerInst(i, yo.id)) falla(404, 'Esa instantánea ya no existe');
    return i;
}
ruta('POST', '/api/instantaneas/(\\d+)/visto', ({ yo, params, cuerpo }) => {
    const i = instAjena(yo, params[1]);
    const reaccion = String(cuerpo.reaccion ?? '').trim().slice(0, 16) || null;
    q('INSERT OR REPLACE INTO inst_vistas (inst_id, usuario_id, reaccion, creado) VALUES (?,?,?,?)').run(i.id, yo.id, reaccion, ahora());
    avisar(i.usuario_id, { tipo: 'instantanea', de: yo.id });
    return { ok: true };
});
ruta('POST', '/api/instantaneas/(\\d+)/responder', ({ yo, params, cuerpo }) => {
    const i = instAjena(yo, params[1]);
    const t = String(cuerpo.texto ?? '').trim().slice(0, 2000);
    if (!t) falla(400, 'Escribe una respuesta');
    q('INSERT OR IGNORE INTO inst_vistas (inst_id, usuario_id, creado) VALUES (?,?,?)').run(i.id, yo.id, ahora());
    return { mensaje: guardarMensaje(privadoEntre(yo.id, i.usuario_id).id, yo.id, `↩️ Respondió a tu instantánea 📸\n${t}`, null) };
});
ruta('POST', '/api/instantaneas/(\\d+)/borrar', ({ yo, params }) => {
    const i = q('SELECT * FROM instantaneas WHERE id = ? AND usuario_id = ?').get(parseInt(params[1], 10) || 0, yo.id);
    if (!i) falla(404, 'Esa instantánea no existe');
    q('DELETE FROM instantaneas WHERE id = ?').run(i.id); borrarFoto(i.foto);
    return { ok: true };
});

// Cada hora se borran los estados de más de 24 h (y sus fotos)
setInterval(() => {
    for (const e of q('SELECT * FROM estados WHERE creado < ?').all(ahora() - DIA)) { q('DELETE FROM estados WHERE id = ?').run(e.id); borrarFoto(e.foto); }
    for (const u of q('SELECT id, instantanea FROM usuarios WHERE instantanea IS NOT NULL AND instantanea_creado < ?').all(ahora() - DIA)) {
        q('UPDATE usuarios SET instantanea = NULL WHERE id = ?').run(u.id); borrarFoto(u.instantanea); }
    for (const i of q('SELECT * FROM instantaneas WHERE creado < ?').all(ahora() - DIA)) { q('DELETE FROM instantaneas WHERE id = ?').run(i.id); borrarFoto(i.foto); }
}, 60 * 60 * 1000).unref();

// ---------- 🌐 Servidor HTTP ----------
function responder(res, codigo, datos) {
    res.writeHead(codigo, { 'Content-Type': 'application/json; charset=utf-8' });
    res.end(JSON.stringify(datos));
}
// 📤 Subidas directas: el archivo llega tal cual (sin base64) y se va guardando en el disco mientras llega
const subidas = new Map();   // id → { uid, tipo, url, nombre, mime, tam, creado }
function tomarSubida(id, yo, tipo) {
    const s = subidas.get(String(id));
    if (!s || s.uid !== yo.id || s.tipo !== tipo) falla(400, 'Esa subida no existe o ya se usó');
    subidas.delete(String(id));
    return s;
}
setInterval(() => {   // subidas que nadie usó en 2 h: se borran
    for (const [id, s] of subidas) if (s.creado < ahora() - 2 * 60 * 60 * 1000) {
        subidas.delete(id); fs.rm(path.join(s.tipo === 'foto' ? FOTOS : ARCHIVOS, s.url), { force: true }, () => {}); }
}, 10 * 60 * 1000).unref();
function recibirSubida(req, res, url, yo) {
    const tipo = url.searchParams.get('tipo') === 'foto' ? 'foto' : 'archivo';
    const limite = tipo === 'foto' ? MAX_SUBIDA_FOTO : MAX_SUBIDA_ARCHIVO;
    const nombre = String(url.searchParams.get('nombre') || 'archivo').replace(/[\\/\0]/g, '_').slice(0, 120);
    const ext = tipo === 'foto' ? 'tmp' : (nombre.match(/\.([A-Za-z0-9]{1,8})$/) || [, 'bin'])[1].toLowerCase();
    const dir = tipo === 'foto' ? FOTOS : ARCHIVOS;
    const temporal = aleatorio(18) + '.' + ext;
    const destino = path.join(dir, temporal);
    const salida = fs.createWriteStream(destino);
    let total = 0, roto = false, primeros = null;
    const fallar = (cod, msg) => { if (roto) return; roto = true; salida.destroy(); fs.rm(destino, { force: true }, () => {}); responder(res, cod, { error: msg }); req.destroy(); };
    req.on('data', (c) => {
        if (roto) return;
        if (!primeros) primeros = c.subarray(0, 4);
        total += c.length;
        if (total > limite) return fallar(413, tipo === 'foto' ? 'La foto pesa más de 40 MB' : 'El archivo pesa más de 500 MB');
        if (!salida.write(c)) { req.pause(); salida.once('drain', () => req.resume()); }
    });
    req.on('error', () => fallar(400, 'Se cortó la subida'));
    req.on('end', () => {
        if (roto) return;
        salida.end(() => {
            if (!total) return fallar(400, 'Llegó vacío');
            let final = temporal;
            if (tipo === 'foto') {
                const jpg = primeros[0] === 0xff && primeros[1] === 0xd8, png = primeros[0] === 0x89 && primeros[1] === 0x50;
                if (!jpg && !png) { fs.rm(destino, { force: true }, () => {}); return responder(res, 400, { error: 'Solo fotos JPG o PNG' }); }
                final = temporal.replace(/\.tmp$/, jpg ? '.jpg' : '.png');
                fs.renameSync(destino, path.join(dir, final));
            }
            const id = aleatorio(24);
            subidas.set(id, { uid: yo.id, tipo, url: final, nombre, mime: String(url.searchParams.get('mime') || '').slice(0, 100), tam: total, creado: ahora() });
            responder(res, 200, { subida: id, tam: total });
        });
    });
}
function leerCuerpo(req) {
    return new Promise((ok, mal) => {
        let total = 0; const partes = [];
        req.on('data', (c) => { total += c.length; if (total > MAX_CUERPO) { mal(new Problema(413, 'Mensaje demasiado grande')); req.destroy(); } else partes.push(c); });
        req.on('end', () => { try { ok(partes.length ? JSON.parse(Buffer.concat(partes).toString('utf8')) : {}); } catch { mal(new Problema(400, 'Datos mal formados')); } });
        req.on('error', mal);
    });
}
function usuarioDelToken(token) {
    if (!token) return null;
    const u = q('SELECT u.* FROM sesiones s JOIN usuarios u ON u.id = s.usuario_id WHERE s.token = ?').get(token) || null;
    return u && u.suspendido ? null : u;   // 🚫 cuenta suspendida por el owner: no puede usar la app
}

const servidor = http.createServer(async (req, res) => {
    const url = new URL(req.url, 'http://x');
    const ip = req.socket.remoteAddress || '';
    try {
        // 🖼️ Fotos: nombre aleatorio largo (imposible de adivinar)
        const foto = url.pathname.match(/^\/fotos\/([A-Za-z0-9_-]+\.(jpg|png|webp))$/);
        if (req.method === 'GET' && foto) {
            const archivo = path.join(FOTOS, foto[1]);
            if (!fs.existsSync(archivo)) return responder(res, 404, { error: 'No existe' });
            res.writeHead(200, { 'Content-Type': foto[2] === 'png' ? 'image/png' : foto[2] === 'webp' ? 'image/webp' : 'image/jpeg', 'Cache-Control': 'public, max-age=31536000' });
            return fs.createReadStream(archivo).pipe(res);
        }
        // 📎 Archivos (videos, audios, documentos): también con nombre aleatorio imposible de adivinar
        const arch = url.pathname.match(/^\/archivos\/([A-Za-z0-9_-]+\.[a-z0-9]{1,8})$/);
        if (req.method === 'GET' && arch) {
            const archivo = path.join(ARCHIVOS, arch[1]);
            if (!fs.existsSync(archivo)) return responder(res, 404, { error: 'No existe' });
            const fila = q('SELECT archivo_mime FROM mensajes WHERE archivo = ?').get(arch[1]);
            res.writeHead(200, { 'Content-Type': fila?.archivo_mime || 'application/octet-stream', 'Content-Length': fs.statSync(archivo).size, 'Cache-Control': 'public, max-age=31536000' });
            return fs.createReadStream(archivo).pipe(res);
        }
        const token = (req.headers.authorization || '').replace(/^Bearer\s+/i, '') || url.searchParams.get('token') || '';
        if (req.method === 'POST' && url.pathname === '/api/subir') {
            const yo = usuarioDelToken(token);
            if (!yo) return responder(res, 401, { error: 'Sesión vencida, vuelve a entrar' });
            return recibirSubida(req, res, url, yo);
        }
        // 📡 Eventos en tiempo real
        if (req.method === 'GET' && url.pathname === '/eventos') {
            const yo = usuarioDelToken(token);
            if (!yo) return responder(res, 401, { error: 'Sesión vencida, vuelve a entrar' });
            // ⚡ Sin esperas: sin retraso de Nagle y sin que el proxy guarde los eventos
            req.socket.setNoDelay(true); req.socket.setKeepAlive(true, 10000);
            res.writeHead(200, { 'Content-Type': 'text/event-stream', 'Cache-Control': 'no-cache, no-transform', Connection: 'keep-alive', 'X-Accel-Buffering': 'no' });
            res.flushHeaders();
            res.write(`data: ${JSON.stringify({ tipo: 'hola' })}\n\n`);
            const llega = !conexiones.has(yo.id);
            if (llega) conexiones.set(yo.id, new Set());
            conexiones.get(yo.id).add(res);

            marcarEntregado(yo.id);
            req.on('close', () => {
                const s = conexiones.get(yo.id); s?.delete(res);
                if (s && !s.size) {
                    conexiones.delete(yo.id);
                    cambiarPresencia(yo.id, false);
                }
            });
            return;
        }
        for (const r of rutas) {
            if (r.metodo !== req.method) continue;
            const params = url.pathname.match(r.patron);
            if (!params) continue;
            const yo = r.publica ? null : usuarioDelToken(token);
            if (!r.publica && !yo) return responder(res, 401, { error: 'Sesión vencida, vuelve a entrar' });
            const cuerpo = req.method === 'POST' ? await leerCuerpo(req) : {};
            return responder(res, 200, await r.fn({ yo, cuerpo, params, url, ip, token }));
        }
        responder(res, 404, { error: 'No existe' });
    } catch (e) {
        if (e instanceof Problema) return responder(res, e.codigo, { error: e.message });
        console.error('[AsunaChat] Error:', e);
        responder(res, 500, { error: 'Error del servidor' });
    }
});

if (require.main === module) {
    servidor.requestTimeout = 30 * 60 * 1000;   // subidas grandes (videos 4K) con internet lento
    servidor.listen(PUERTO, () => console.log(`💬 AsunaChat escuchando en el puerto ${PUERTO} (datos en ${DATOS})`));
    const apagar = () => { servidor.close(); try { db.close(); } catch {} process.exit(0); };
    process.on('SIGTERM', apagar); process.on('SIGINT', apagar);
}
module.exports = { servidor };

// 🛡️ Estabilidad: un error raro se anota y el servidor sigue vivo (no se cae para todos)
process.on('uncaughtException', e => console.error('⚠️ Error sin atrapar:', e));
process.on('unhandledRejection', e => console.error('⚠️ Promesa sin atrapar:', e));
), fn, publica });
ruta('POST', '/api/presencia', ({yo, cuerpo}) => { cambiarPresencia(yo.id, cuerpo.activa === true); return { ok: true }; });

ruta('GET', '/api/salud', () => ({ ok: true, nombre: 'AsunaChat' }), true);

ruta('POST', '/api/registro', ({ cuerpo, ip }) => {
    if (frenado(ip)) falla(429, 'Demasiados intentos. Espera unos minutos.');
    anotarIntento(ip);
    const usuario = texto(cuerpo.usuario, 3, 20, 'Usuario').toLowerCase();
    if (!/^[a-z0-9_.]+$/.test(usuario)) falla(400, 'Usuario: solo letras, números, punto y guion bajo');
    if (usuario === 'todos' || usuario.startsWith('eliminada_') || pareceTelefono(usuario) || usuario.endsWith('.')) falla(400, 'Usuario reservado');
    const nombre = texto(cuerpo.nombre || usuario, 1, 40, 'Nombre');
    const clave = String(cuerpo.clave ?? '');
    if (clave.length < 6) falla(400, 'Contraseña: mínimo 6 caracteres');
    const telefono = telefonoValido(cuerpo.telefono);
    if (q('SELECT 1 FROM usuarios WHERE usuario = ?').get(usuario)) falla(409, 'Ese usuario ya existe');
    if (q('SELECT 1 FROM usuarios WHERE telefono = ?').get(telefono)) falla(409, 'Ese número ya tiene una cuenta. Entra con tu número y contraseña');
    const r = q('INSERT INTO usuarios (usuario, nombre, clave, creado, telefono) VALUES (?,?,?,?,?)').run(usuario, nombre, cifrarClave(clave), ahora(), telefono);
    const token = aleatorio();
    q('INSERT INTO sesiones (token, usuario_id, creado) VALUES (?,?,?)').run(token, r.lastInsertRowid, ahora());
    return { token, yo: mio(q('SELECT * FROM usuarios WHERE id = ?').get(r.lastInsertRowid)) };
}, true);

ruta('POST', '/api/entrar', ({ cuerpo, ip }) => {
    if (frenado(ip)) falla(429, 'Demasiados intentos. Espera unos minutos.');
    // Se entra con el usuario o con el número de teléfono
    const dato = String(cuerpo.usuario ?? '').trim();
    const u = pareceTelefono(dato)
        ? q('SELECT * FROM usuarios WHERE telefono = ?').get(dato.replace(/\D/g, '').replace(/^00/, ''))
        : q('SELECT * FROM usuarios WHERE usuario = ?').get(dato.toLowerCase());
    if (!u || !claveCorrecta(String(cuerpo.clave ?? ''), u.clave)) { anotarIntento(ip); falla(401, 'Usuario, número o contraseña incorrectos'); }
    if (u.suspendido) falla(403, '🚫 Tu cuenta está suspendida por incumplir las normas de AsunaChat');
    const token = aleatorio();
    q('INSERT INTO sesiones (token, usuario_id, creado) VALUES (?,?,?)').run(token, u.id, ahora());
    return { token, yo: mio(u) };
}, true);

ruta('POST', '/api/salir', ({ token }) => { q('DELETE FROM sesiones WHERE token = ?').run(token); return { ok: true }; });
ruta('GET', '/api/yo', ({ yo }) => ({ yo: mio(yo) }));
// 📱 Poner o cambiar mi número (las cuentas viejas lo ponen al abrir la app)
ruta('POST', '/api/yo/telefono', ({ yo, cuerpo }) => {
    const telefono = telefonoValido(cuerpo.telefono);
    const otro = q('SELECT id FROM usuarios WHERE telefono = ?').get(telefono);
    if (otro && otro.id !== yo.id) falla(409, 'Ese número ya lo usa otra cuenta');
    q('UPDATE usuarios SET telefono = ? WHERE id = ?').run(telefono, yo.id);
    return { yo: mio({ ...yo, telefono }) };
});
ruta('POST', '/api/yo', ({ yo, cuerpo }) => {
    const nombre = texto(cuerpo.nombre, 1, 40, 'Nombre');
    q('UPDATE usuarios SET nombre = ? WHERE id = ?').run(nombre, yo.id);
    return { yo: { ...publico(yo), nombre } };
});

ruta('POST', '/api/yo/perfil', ({ yo, cuerpo }) => {
    const nombre = texto(cuerpo.nombre, 1, 40, 'Nombre');
    const usuario = texto(cuerpo.usuario, 3, 20, 'Usuario').toLowerCase();
    const info = String(cuerpo.info ?? '').trim();
    if (info.length > 140) falla(400, 'La información admite hasta 140 caracteres');
    if (usuario !== yo.usuario) {
        if (yo.id === idBot() || yo.id === IA_ID) falla(403, 'Cuenta del sistema');
        if (!/^[a-z0-9_.]+$/.test(usuario) || usuario === 'todos' || usuario.startsWith('eliminada_') || pareceTelefono(usuario) || usuario.endsWith('.'))
            falla(400, 'Usuario reservado o inválido');
        if (q('SELECT 1 FROM usuarios WHERE usuario = ?').get(usuario)) falla(409, 'Ese usuario ya existe');
    }
    q('UPDATE usuarios SET nombre=?, usuario=?, info=? WHERE id=?').run(nombre, usuario, info, yo.id);
    return { yo: mio(q('SELECT * FROM usuarios WHERE id=?').get(yo.id)) };
});

ruta('GET', '/api/buscar', ({ yo, url }) => {
    const t = String(url.searchParams.get('q') || '').trim().toLowerCase().replace(/[%_]/g, '');
    // 🔒 Privacidad: a una persona solo se la encuentra escribiendo su usuario COMPLETO (sin listas ni pistas)
    if (t.length < 2) return { usuarios: [], mensajes: [] };
    // 📱 …o su número de teléfono completo (con código de país)
    const exacto = pareceTelefono(t)
        ? q('SELECT * FROM usuarios WHERE telefono = ? AND id != ?').get(t.replace(/\D/g, '').replace(/^00/, ''), yo.id)
        : q('SELECT * FROM usuarios WHERE usuario = ? AND id != ?').get(t.replace(/^@/, ''), yo.id);
    // 🔎 También busca en los mensajes de mis chats (para el buscador de la app)
    const mensajes = q(`SELECT m.* FROM mensajes m JOIN miembros mi ON mi.chat_id = m.chat_id AND mi.usuario_id = ?
        WHERE m.borrado = 0 AND m.texto LIKE ? ORDER BY m.id DESC LIMIT 30`).all(yo.id, `%${t}%`).map(mensajeParaApp);
    return { usuarios: exacto ? [publico(exacto)] : [], mensajes };
});

ruta('GET', '/api/chats', ({ yo }) => {
    const chats = q('SELECT c.* FROM chats c JOIN miembros m ON m.chat_id = c.id WHERE m.usuario_id = ?').all(yo.id)
        .map(c => chatParaApp(c, yo.id));
    chats.sort((a, b) => (b.ultimo?.creado || 0) - (a.ultimo?.creado || 0));
    return { chats };
});

ruta('POST', '/api/privado', ({ yo, cuerpo }) => {
    const otro = q('SELECT * FROM usuarios WHERE usuario = ?').get(String(cuerpo.usuario ?? '').trim().toLowerCase());
    if (cuerpo.grupo_id != null) {
        if (!Number.isSafeInteger(cuerpo.grupo_id) || !Number.isSafeInteger(cuerpo.usuario_id) ||
            q('SELECT tipo FROM chats WHERE id=?').get(cuerpo.grupo_id)?.tipo !== 'grupo' ||
            !miembro(cuerpo.grupo_id, yo.id) || !miembro(cuerpo.grupo_id, cuerpo.usuario_id))
            falla(403, 'El contacto ya no está en el grupo');
        if (otro?.id !== cuerpo.usuario_id) falla(409, 'El usuario cambió. Actualiza el grupo');
    }
    if (!otro) falla(404, 'No existe ese usuario');
    if (otro.id === yo.id) falla(400, 'No puedes abrir un chat contigo mismo');
    const clave = [yo.id, otro.id].sort((a, b) => a - b).join('-');
    let chat = q('SELECT * FROM chats WHERE clave_privado = ?').get(clave);
    if (!chat) {
        const r = q('INSERT INTO chats (tipo, clave_privado, creado_por, creado) VALUES (?,?,?,?)').run('privado', clave, yo.id, ahora());
        for (const uid of [yo.id, otro.id]) q('INSERT INTO miembros (chat_id, usuario_id, unido) VALUES (?,?,?)').run(r.lastInsertRowid, uid, ahora());
        chat = q('SELECT * FROM chats WHERE id = ?').get(r.lastInsertRowid);
    }
    return { chat: chatParaApp(chat, yo.id) };
});

ruta('POST', '/api/grupos', ({ yo, cuerpo }) => {
    const nombre = texto(cuerpo.nombre, 1, 50, 'Nombre del grupo');
    const r = q('INSERT INTO chats (tipo, nombre, invitacion, creado_por, creado) VALUES (?,?,?,?,?)')
        .run('grupo', nombre, codigoCorto(), yo.id, ahora());
    q('INSERT INTO miembros (chat_id, usuario_id, rol, unido) VALUES (?,?,?,?)').run(r.lastInsertRowid, yo.id, 'admin', ahora());
    avisoSistema(r.lastInsertRowid, `${yo.nombre} creó el grupo "${nombre}"`);
    return { chat: chatParaApp(q('SELECT * FROM chats WHERE id = ?').get(r.lastInsertRowid), yo.id) };
});

ruta('POST', '/api/unirse', ({ yo, cuerpo }) => {
    const codigo = String(cuerpo.codigo ?? '').trim().split('/').pop();
    const chat = codigo && q('SELECT * FROM chats WHERE invitacion = ? COLLATE NOCASE AND tipo = ?').get(codigo, 'grupo');
    if (!chat) falla(404, 'Ese enlace de invitación no existe o ya cambió');
    if (!miembro(chat.id, yo.id)) {
        if (chat.aj_aprobar) {
            // 🙋 El grupo pide aprobación: queda en espera hasta que un admin la acepte
            q('INSERT OR IGNORE INTO solicitudes (chat_id, usuario_id, creado) VALUES (?,?,?)').run(chat.id, yo.id, ahora());
            for (const a of q("SELECT usuario_id FROM miembros WHERE chat_id = ? AND rol = 'admin'").all(chat.id))
                avisar(a.usuario_id, { tipo: 'solicitud', chat: chat.id, nombre: chat.nombre, de: publico(yo) });
            return { pendiente: true, nombre: chat.nombre };
        }
        q('INSERT INTO miembros (chat_id, usuario_id, unido) VALUES (?,?,?)').run(chat.id, yo.id, ahora());
        avisoSistema(chat.id, `${yo.nombre} se unió con el enlace`);
    }
    return { chat: chatParaApp(chat, yo.id) };
});

// Lo que sigue necesita ser miembro del chat
function chatDe(params, yo) {
    const chat = q('SELECT * FROM chats WHERE id = ?').get(parseInt(params[1], 10) || 0);
    if (!chat || !miembro(chat.id, yo.id)) falla(404, 'Ese chat no existe o ya no estás en él');
    return chat;
}
function soloAdmin(chat, yo) {
    if (chat.tipo !== 'grupo') falla(400, 'Eso es solo para grupos');
    if (!esAdmin(chat.id, yo.id)) falla(403, 'Solo los admins del grupo pueden hacer eso');
}
/** ⚙️ ¿Puede [yo] hacer [que] ('editar' | 'agregar') en el grupo? Depende de los ajustes que pusieron los admins. */
function permiso(chat, yo, que) {
    if (chat.tipo !== 'grupo') falla(400, 'Eso es solo para grupos');
    if ((chat['aj_' + que] || (que === 'agregar' ? 'admins' : 'todos')) === 'admins' && !esAdmin(chat.id, yo.id))
        falla(403, que === 'editar' ? 'Solo los admins pueden cambiar la info del grupo' : 'Solo los admins pueden agregar personas');
}
function otroMiembro(chat, cuerpo) {
    const uid = parseInt(cuerpo.usuario_id, 10) || 0;
    const u = q('SELECT * FROM usuarios WHERE id = ?').get(uid);
    if (!u || !miembro(chat.id, uid)) falla(404, 'Esa persona no está en el grupo');
    return u;
}

ruta('GET', '/api/chats/(\\d+)', ({ yo, params }) => {
    const chat = chatDe(params, yo);
    const gente = q('SELECT u.id, u.usuario, u.nombre, m.rol FROM miembros m JOIN usuarios u ON u.id = m.usuario_id WHERE m.chat_id = ? ORDER BY m.rol, u.nombre')
        .all(chat.id).map(u => ({ ...publico(u), rol: esCreador(u.id) ? 'owner' : u.rol }));
    return { chat: chatParaApp(chat, yo.id), miembros: gente, invitacion: chat.invitacion };
});

ruta('GET', '/api/chats/(\\d+)/mensajes', ({ yo, params, url }) => {
    const chat = chatDe(params, yo);
    const antes = parseInt(url.searchParams.get('antes'), 10) || 0;
    const despues = parseInt(url.searchParams.get('despues'), 10) || 0;
    let filas;
    if (despues) filas = q('SELECT * FROM mensajes WHERE chat_id = ? AND id > ? ORDER BY id LIMIT 200').all(chat.id, despues);
    else filas = q(`SELECT * FROM mensajes WHERE chat_id = ? ${antes ? 'AND id < ?' : ''} ORDER BY id DESC LIMIT 50`)
        .all(...(antes ? [chat.id, antes] : [chat.id])).reverse();
    return { mensajes: filas.map(mensajeParaApp) };
});

ruta('POST', '/api/chats/(\\d+)/mensajes', ({ yo, params, cuerpo }) => {
    const chat = chatDe(params, yo);
    comprobarEnvio(chat, yo);
    const t = String(cuerpo.texto ?? '').trim().slice(0, MAX_TEXTO);
    if (!t && !cuerpo.foto && !cuerpo.archivo && !cuerpo.foto_subida && !cuerpo.archivo_subida) falla(400, 'El mensaje está vacío');
    // 📤 Fotos y archivos que ya se subieron por /api/subir (sin base64: rápido y sin gastar memoria)
    const fotoSub = cuerpo.foto_subida ? tomarSubida(cuerpo.foto_subida, yo, 'foto') : null;
    const archSub = cuerpo.archivo_subida ? tomarSubida(cuerpo.archivo_subida, yo, 'archivo') : null;
    const foto = fotoSub ? fotoSub.url : (cuerpo.foto ? guardarFoto(cuerpo.foto) : null);
    // 📎 Video, audio o documento
    let arch = null;
    if (archSub) {
        const tipo = ['video', 'audio', 'voz', 'documento'].includes(cuerpo.tipo) ? cuerpo.tipo : 'documento';
        arch = { url: archSub.url, nombre: archSub.nombre, mime: archSub.mime, tipo, tam: archSub.tam };
    } else if (cuerpo.archivo) {
        const datos = Buffer.from(String(cuerpo.archivo), 'base64');
        if (!datos.length) falla(400, 'El archivo está vacío');
        if (datos.length > MAX_ARCHIVO) falla(400, 'El archivo es muy pesado (máximo 50 MB)');
        const nombre = String(cuerpo.nombre || 'archivo').replace(/[\\/\0]/g, '_').slice(0, 120);
        const ext = (nombre.match(/\.([A-Za-z0-9]{1,8})$/) || [, 'bin'])[1].toLowerCase();
        const tipo = ['video', 'audio', 'voz', 'documento'].includes(cuerpo.tipo) ? cuerpo.tipo : 'documento';
        arch = { url: aleatorio(18) + '.' + ext, nombre, mime: String(cuerpo.mime || '').slice(0, 100), tipo, tam: datos.length };
        fs.writeFileSync(path.join(ARCHIVOS, arch.url), datos);
    }
    const resp = parseInt(cuerpo.responde_a, 10) || 0;
    const respondeA = resp && q('SELECT id FROM mensajes WHERE id = ? AND chat_id = ?').get(resp, chat.id) ? resp : null;
    const m0 = guardarMensaje(chat.id, yo.id, t, foto, 0, respondeA, arch, cuerpo.sticker && foto ? 1 : 0, foto ? Math.min(2, Math.max(0, cuerpo.una_vez === true ? 1 : parseInt(cuerpo.una_vez, 10) || 0)) : 0);
    const m = m0;
    q('UPDATE miembros SET leido = ? WHERE chat_id = ? AND usuario_id = ?').run(m.id, chat.id, yo.id);
    if (chat.tipo === 'privado' && q('SELECT 1 FROM miembros WHERE chat_id = ? AND usuario_id = ?').get(chat.id, IA_ID)) responderIA(chat.id);
    return { mensaje: m };
});

// ---------- ✨ Asuna IA: un usuario más; su chat privado contesta con inteligencia artificial ----------
// Claves (opcionales) en /etc/asunachat.env: OPENAI_API_KEY (y OPENAI_MODELO), GROQ_API_KEY, GEMINI_API_KEY, OPENROUTER_API_KEY.
// Sin ninguna, usa Pollinations (gratis y sin clave, más lento).
const IA_ID = (() => {
    const u = q("SELECT id FROM usuarios WHERE usuario = 'asunaia'").get();
    if (u) return u.id;
    return Number(q('INSERT INTO usuarios (usuario, nombre, clave, creado, info) VALUES (?,?,?,?,?)')
        .run('asunaia', 'Asuna IA ✨', cifrarClave(aleatorio(24)), ahora(), 'Tu asistente con inteligencia artificial').lastInsertRowid);
})();
// ---------- 🤖 Bot Camaleón: el bot de WhatsApp también vive aquí como un contacto más ----------
// El owner pide un código en su panel 👑 y en WhatsApp le escribe al bot: #asunachat vincular <dirección> <código>.
// La cuenta del bot se guarda por su número (ajuste "bot_id"), NO por el nombre de usuario: si una persona ya
// se llamaba @asunabot, esa cuenta es de la persona y el bot recibe otra (@botcamaleon).
const BOT_ID = (() => {
    const guardado = parseInt(ajuste('bot_id'), 10);
    if (guardado && q('SELECT 1 FROM usuarios WHERE id = ?').get(guardado)) return guardado;
    const viejo = q("SELECT id, nombre, telefono FROM usuarios WHERE usuario = 'asunabot'").get();
    if (viejo && viejo.nombre === 'Bot Camaleón 🤖' && !viejo.telefono) { guardarAjuste('bot_id', viejo.id); return viejo.id; }
    // 🩹 Una persona tenía @asunabot y el bot usaba su cuenta: se le cierran las sesiones (el bot tenía una) para que entre de nuevo
    if (viejo) q('DELETE FROM sesiones WHERE usuario_id = ?').run(viejo.id);
    let nombre = viejo ? 'botcamaleon' : 'asunabot';
    for (let i = 2; q('SELECT 1 FROM usuarios WHERE usuario = ?').get(nombre); i++) nombre = 'botcamaleon' + i;
    const id = Number(q('INSERT INTO usuarios (usuario, nombre, clave, creado, info) VALUES (?,?,?,?,?)')
        .run(nombre, 'Asuna Bot 🤖', cifrarClave(aleatorio(24)), ahora(), 'Escribe #menu para ver todo lo que sé hacer').lastInsertRowid);
    guardarAjuste('bot_id', id);
    return id;
})();
const BOT_USUARIO = q('SELECT usuario FROM usuarios WHERE id = ?').get(BOT_ID).usuario;
// El bot se llama "Asuna Bot" (antes salía "Bot Camaleón"); el owner lo puede cambiar en el panel 👑
q("UPDATE usuarios SET nombre = 'Asuna Bot 🤖' WHERE id = ? AND nombre = 'Bot Camaleón 🤖'").run(BOT_ID);
ruta('POST', '/api/owner/bot/nombre', ({ yo, cuerpo }) => {
    soloOwner(yo);
    const nombre = texto(cuerpo.nombre, 1, 40, 'Nombre');
    q('UPDATE usuarios SET nombre = ? WHERE id = ?').run(nombre, BOT_ID);
    return { ok: true, nombre };
});
const codigosBot = new Map();   // código → vence (ms)
ruta('POST', '/api/owner/bot/codigo', ({ yo }) => {
    soloOwner(yo);
    const codigo = crypto.randomInt(100000, 1000000).toString();
    codigosBot.clear(); codigosBot.set(codigo, Date.now() + 10 * 60_000);
    return { codigo, minutos: 10 };
});
ruta('GET', '/api/owner/bot', ({ yo }) => {
    soloOwner(yo);
    return { vinculado: !!q('SELECT 1 FROM sesiones WHERE usuario_id = ?').get(BOT_ID), conectado: conexiones.has(BOT_ID), usuario: BOT_USUARIO,
        nombre: q('SELECT nombre FROM usuarios WHERE id = ?').get(BOT_ID)?.nombre };
});
ruta('POST', '/api/owner/bot/desvincular', ({ yo }) => {
    soloOwner(yo);
    q('DELETE FROM sesiones WHERE usuario_id = ?').run(BOT_ID);
    for (const r of conexiones.get(BOT_ID) || []) { try { r.end(); } catch { } }
    return { ok: true };
});
ruta('POST', '/api/bot/vincular', ({ cuerpo, ip }) => {
    const c = String(cuerpo.codigo ?? '').trim(), vence = codigosBot.get(c);
    if (!vence || vence < Date.now()) { if (frenado(ip)) falla(429, 'Demasiados intentos. Espera unos minutos.'); anotarIntento(ip); falla(401, 'Código incorrecto o vencido. Pide otro en el panel 👑'); }
    codigosBot.delete(c);
    q('DELETE FROM sesiones WHERE usuario_id = ?').run(BOT_ID);   // solo un bot vinculado a la vez
    const token = aleatorio();
    q('INSERT INTO sesiones (token, usuario_id, creado) VALUES (?,?,?)').run(token, BOT_ID, ahora());
    return { token, bot: { id: BOT_ID, usuario: BOT_USUARIO } };
}, true);
function soloBot(yo) { if (yo.id !== BOT_ID) falla(403, 'Solo para el bot'); }
// 👑 El bot avisa cuál cuenta es la del Owner (por su número de WhatsApp): esa queda con la corona y el chulito
ruta('POST', '/api/bot/owner', ({ yo, cuerpo }) => {
    soloBot(yo);
    const id = parseInt(cuerpo.usuario_id, 10) || 0;
    const u = q("SELECT id FROM usuarios WHERE id = ? AND id <> ? AND usuario <> 'asunaia'").get(id, BOT_ID);
    if (!u) falla(404, 'Esa cuenta no existe');
    guardarAjuste('owner_id', id); idCreador = id;
    return { ok: true };
});
// El bot necesita el número de cada persona: así su dinero y permisos son los mismos que en WhatsApp
ruta('GET', '/api/bot/usuario/(\\d+)', ({ yo, params }) => {
    soloBot(yo);
    const u = q('SELECT * FROM usuarios WHERE id = ?').get(parseInt(params[1], 10) || 0);
    if (!u) falla(404, 'No existe');
    return { id: u.id, usuario: u.usuario, nombre: u.nombre, telefono: u.telefono || null, foto: u.foto || null, creador: esCreador(u.id) };
});
ruta('GET', '/api/bot/grupo/(\\d+)', ({ yo, params }) => {
    soloBot(yo);
    const chat = chatDe(params, yo);
    const miembros = q('SELECT u.id, u.nombre, u.telefono, mi.rol FROM miembros mi JOIN usuarios u ON u.id = mi.usuario_id WHERE mi.chat_id = ?').all(chat.id)
        .map(x => ({ id: x.id, nombre: x.nombre, telefono: x.telefono || null, admin: x.rol === 'admin' || esCreador(x.id), creador: esCreador(x.id) }));
    return { id: chat.id, tipo: chat.tipo, nombre: chat.nombre || '', descripcion: chat.descripcion || '', creado: chat.creado, miembros };
});
const instruccionesIA = () => 'Eres "Asuna IA", la asistente de AsunaChat. Hoy es ' +
    new Intl.DateTimeFormat('es-CO', { dateStyle: 'full', timeZone: 'America/Bogota' }).format(new Date()) + '. ' +
    'Responde en el idioma del usuario (normalmente español), de forma correcta, clara, amable y directa. ' +
    'Si no sabes algo, dilo en vez de inventar. Sé breve salvo que pidan algo largo. No uses tablas ni encabezados con #.';
const PROVEEDORES_IA = [
    // OpenAI (cuenta de pago en platform.openai.com). El modelo se cambia con OPENAI_MODELO.
    { clave: 'OPENAI_API_KEY', url: 'https://api.openai.com/v1/chat/completions', modelo: process.env.OPENAI_MODELO || 'gpt-4.1-mini', openai: true },
    { clave: 'GROQ_API_KEY', url: 'https://api.groq.com/openai/v1/chat/completions', modelo: 'llama-3.3-70b-versatile' },
    { clave: 'GEMINI_API_KEY', gemini: true, modelo: 'gemini-2.0-flash' },
    { clave: 'OPENROUTER_API_KEY', url: 'https://openrouter.ai/api/v1/chat/completions', modelo: 'meta-llama/llama-3.3-70b-instruct:free' },
    { url: 'https://text.pollinations.ai/openai', modelo: 'openai' },
];
async function preguntarIA(historial) {
    const mensajes = [{ role: 'system', content: instruccionesIA() }, ...historial];
    // Una pregunta a un proveedor (con tiempo límite corto para no hacer esperar)
    const uno = async (p, clave, espera) => {
        if (p.gemini) {
            const r = await fetch(`https://generativelanguage.googleapis.com/v1beta/models/${p.modelo}:generateContent?key=${clave}`, {
                method: 'POST', headers: { 'Content-Type': 'application/json' }, signal: AbortSignal.timeout(espera),
                body: JSON.stringify({ systemInstruction: { parts: [{ text: instruccionesIA() }] },
                    contents: historial.map(m => ({ role: m.role === 'assistant' ? 'model' : 'user', parts: [{ text: m.content }] })) }) });
            const t = (await r.json())?.candidates?.[0]?.content?.parts?.map(x => x.text).join('').trim();
            if (r.ok && t) return t; throw new Error('sin respuesta');
        }
        const r = await fetch(p.url, { method: 'POST', signal: AbortSignal.timeout(espera),
            headers: { 'Content-Type': 'application/json', ...(clave ? { Authorization: `Bearer ${clave}` } : {}) },
            body: JSON.stringify({ model: p.modelo, messages: mensajes, ...(p.openai ? { max_completion_tokens: 900 } : { max_tokens: 900 }) }) });
        const t = (await r.json().catch(() => null))?.choices?.[0]?.message?.content?.trim();
        if (r.ok && t) return t; throw new Error('sin respuesta');
    };
    // ⚡ Todos los que tienen clave a la vez: gana el primero que conteste (antes iban de uno en uno)
    const conClave = PROVEEDORES_IA.filter(p => p.clave && process.env[p.clave]);
    if (conClave.length) try { return await Promise.any(conClave.map(p => uno(p, process.env[p.clave], 25000))); } catch { /* todos fallaron */ }
    // Respaldo gratis sin clave (lento): un intento y un reintento corto
    const gratis = PROVEEDORES_IA.find(p => !p.clave);
    for (let i = 0; i < 2; i++) { try { return await uno(gratis, null, 30000); } catch { if (i === 0) await new Promise(r => setTimeout(r, 5000)); } }
    return null;
}

// 🎤 Notas de voz → texto (Groq Whisper o Gemini). Se recuerda para no transcribir dos veces.
const transcripciones = new Map();
function aMp3(origen) {
    return new Promise(listo => {
        try {
            require('child_process').execFile('ffmpeg', ['-v', 'error', '-i', origen, '-ac', '1', '-ar', '16000', '-b:a', '48k', '-f', 'mp3', 'pipe:1'],
                { encoding: 'buffer', maxBuffer: 30 * 1024 * 1024, timeout: 60000 }, (e, salida) => listo(!e && salida?.length ? salida : null));
        } catch { listo(null); }
    });
}
async function transcribir(f) {
    if (transcripciones.has(f.id)) return transcripciones.get(f.id);
    let t = null;
    let datos = fs.readFileSync(path.join(ARCHIVOS, f.archivo));
    let mime = f.archivo_mime || 'audio/mp4', nombre = f.archivo_nombre || 'voz.m4a';
    // 🎧 Se pasa a MP3 (lo entienden todas las IA). Si no hay ffmpeg, se manda tal cual.
    const mp3 = await aMp3(path.join(ARCHIVOS, f.archivo));
    if (mp3) { datos = mp3; mime = 'audio/mpeg'; nombre = 'voz.mp3'; }
    try {
        if (process.env.OPENAI_API_KEY) {
            const fd = new FormData();
            fd.append('file', new Blob([datos], { type: mime }), nombre);
            fd.append('model', 'whisper-1');
            const r = await fetch('https://api.openai.com/v1/audio/transcriptions', { method: 'POST', body: fd,
                headers: { Authorization: `Bearer ${process.env.OPENAI_API_KEY}` }, signal: AbortSignal.timeout(60000) });
            t = (await r.json().catch(() => null))?.text?.trim() || null;
        }
        if (!t && process.env.GROQ_API_KEY) {
            const fd = new FormData();
            fd.append('file', new Blob([datos], { type: mime }), nombre);
            fd.append('model', 'whisper-large-v3-turbo');
            const r = await fetch('https://api.groq.com/openai/v1/audio/transcriptions', { method: 'POST', body: fd,
                headers: { Authorization: `Bearer ${process.env.GROQ_API_KEY}` }, signal: AbortSignal.timeout(60000) });
            t = (await r.json().catch(() => null))?.text?.trim() || null;
        }
        if (!t && process.env.GEMINI_API_KEY) {
            const r = await fetch(`https://generativelanguage.googleapis.com/v1beta/models/gemini-2.0-flash:generateContent?key=${process.env.GEMINI_API_KEY}`, {
                method: 'POST', headers: { 'Content-Type': 'application/json' }, signal: AbortSignal.timeout(60000),
                body: JSON.stringify({ contents: [{ parts: [{ text: 'Transcribe exactamente este audio. Responde solo con el texto dicho.' },
                    { inline_data: { mime_type: mime, data: datos.toString('base64') } }] }] }) });
            t = (await r.json().catch(() => null))?.candidates?.[0]?.content?.parts?.map(x => x.text).join('').trim() || null;
        }
        // Gratis y sin clave: Pollinations (modelo con oído). Necesita el audio en MP3.
        for (let i = 0; !t && mp3 && i < 2; i++) {
            const r = await fetch('https://text.pollinations.ai/openai', { method: 'POST', headers: { 'Content-Type': 'application/json' }, signal: AbortSignal.timeout(90000),
                body: JSON.stringify({ model: 'openai-audio', messages: [{ role: 'user', content: [
                    { type: 'text', text: 'Transcribe exactamente lo que se dice en este audio, en su idioma. Responde solo con el texto dicho, sin comentarios.' },
                    { type: 'input_audio', input_audio: { data: datos.toString('base64'), format: 'mp3' } }] }] }) }).catch(() => null);
            t = (await r?.json().catch(() => null))?.choices?.[0]?.message?.content?.trim() || null;
            if (!t) await new Promise(r => setTimeout(r, 8000));
        }
    } catch { /* sin transcripción */ }
    if (t) transcripciones.set(f.id, t);
    return t;
}
const iaOcupada = new Set();
async function responderIA(chatId) {
    if (iaOcupada.has(chatId)) return;
    iaOcupada.add(chatId);
    const escribiendo = setInterval(() => avisarChat(chatId, { tipo: 'escribiendo', chat: chatId, usuario: IA_ID, nombre: 'Asuna IA ✨' }), 3000);
    avisarChat(chatId, { tipo: 'escribiendo', chat: chatId, usuario: IA_ID, nombre: 'Asuna IA ✨' });
    try {
        await new Promise(r => setTimeout(r, 400));
        const ult = q('SELECT MAX(id) m FROM mensajes WHERE chat_id = ?').get(chatId).m || 0;
        q('UPDATE miembros SET leido = ? WHERE chat_id = ? AND usuario_id = ?').run(ult, chatId, IA_ID);
        avisarChat(chatId, { tipo: 'leido', chat: chatId, usuario: IA_ID, hasta: ult });
        const filas = q('SELECT * FROM mensajes WHERE chat_id = ? AND borrado = 0 ORDER BY id DESC LIMIT 16').all(chatId).reverse();
        const historial = [];
        for (const f of filas) {
            let c = f.texto || '';
            if (f.archivo && ['voz', 'audio'].includes(f.archivo_tipo)) {
                const dicho = await transcribir(f);
                c = dicho ? `[Nota de voz] ${dicho}` + (c ? `\n${c}` : '') : (c || '[Mandó una nota de voz que no se pudo escuchar]');
            } else if (!c) c = f.foto ? '[Mandó una foto]' : f.archivo ? '[Mandó un archivo]' : '';
            if (c) historial.push({ role: f.usuario_id === IA_ID ? 'assistant' : 'user', content: c });
        }
        const ultimo = filas.at(-1);
        if (ultimo && ultimo.usuario_id !== IA_ID && ultimo.archivo && ['voz', 'audio'].includes(ultimo.archivo_tipo) && !transcripciones.has(ultimo.id)) {
            guardarMensaje(chatId, IA_ID, '🎤 Todavía no puedo escuchar audios: falta poner una clave de Groq o Gemini en el servidor. Mientras tanto, escríbeme 😊', null);
            return;
        }
        const t = await preguntarIA(historial);
        guardarMensaje(chatId, IA_ID, (t || 'Uy, ahora mismo no puedo pensar 😵‍💫 Inténtalo en un momento.').slice(0, MAX_TEXTO), null);
    } catch (e) { console.log('Asuna IA:', e.message); }
    finally { clearInterval(escribiendo); iaOcupada.delete(chatId); }
}

// ---------- 📞 Llamadas y videollamadas (WebRTC): el servidor solo pasa las señales entre los dos celulares ----------
// TURN (coturn) para que conecten aunque estén con datos móviles: TURN_HOST y TURN_SECRETO en /etc/asunachat.env
function servidoresICE(uid) {
    const l = [{ urls: ['stun:stun.l.google.com:19302', 'stun:stun1.l.google.com:19302'] }];
    if (process.env.TURN_HOST && process.env.TURN_SECRETO) {
        const usuario = `${Math.floor(Date.now() / 1000) + 12 * 3600}:${uid}`;
        const clave = crypto.createHmac('sha1', process.env.TURN_SECRETO).update(usuario).digest('base64');
        l.push({ urls: [`turn:${process.env.TURN_HOST}:3478?transport=udp`, `turn:${process.env.TURN_HOST}:3478?transport=tcp`], username: usuario, credential: clave });
    }
    return l;
}
// Group call signaling, isolated from private calls. Rooms expire without heartbeats.
const salasGrupo = new Map();
function salaGrupo(chatId, uid) {
    const chat = q("SELECT * FROM chats WHERE id=? AND tipo='grupo'").get(chatId);
    if (!chat || !miembro(chatId, uid)) falla(403, 'No perteneces al grupo');
    let sala = salasGrupo.get(chatId);
    if (sala) {
        for (const [id, t] of sala.gente) if (Date.now()-t > 60000 || !miembro(chatId,id)) sala.gente.delete(id);
        if (!sala.gente.size) { salasGrupo.delete(chatId); sala = null; }
    }
    return sala;
}
ruta('POST', '/api/grupollamada/unir', ({yo,cuerpo}) => {
    const chatId = Number(cuerpo.chat);
    let sala = salaGrupo(chatId,yo.id);
    if (!sala) { sala = {video: !!cuerpo.video, gente: new Map(), id: crypto.randomUUID()}; salasGrupo.set(chatId,sala); }
    if (!sala.gente.has(yo.id) && sala.gente.size >= 8) falla(409,'Llamada llena');
    sala.gente.set(yo.id,Date.now());
    return {id:sala.id, video:sala.video, participantes:[...sala.gente.keys()], ice:servidoresICE(yo.id)};
});
ruta('POST', '/api/grupollamada/estado', ({yo,cuerpo}) => {
    const sala = salaGrupo(Number(cuerpo.chat),yo.id);
    if (!sala) return {activa:false};
    if (sala.gente.has(yo.id) && cuerpo.id === sala.id) sala.gente.set(yo.id,Date.now());
    return {activa:true,id:sala.id,video:sala.video,participantes:[...sala.gente.keys()]};
});
ruta('POST', '/api/grupollamada/senal', ({yo,cuerpo}) => {
    const chat = Number(cuerpo.chat), para = Number(cuerpo.para), sala = salaGrupo(chat,yo.id);
    if (!sala || sala.id !== cuerpo.id || !sala.gente.has(yo.id) || !sala.gente.has(para) || para === yo.id) falla(403,'Participante no disponible');
    if (!cuerpo.datos || JSON.stringify(cuerpo.datos).length > 100000) falla(400,'Señal inválida');
    avisar(para,{tipo:'senal_grupo',chat,sala:sala.id,de:yo.id,datos:cuerpo.datos});
    return {ok:true};
});
ruta('POST', '/api/grupollamada/salir', ({yo,cuerpo}) => {
    const chat = Number(cuerpo.chat), sala = salaGrupo(chat,yo.id);
    if (sala && sala.id === cuerpo.id) {
        sala.gente.delete(yo.id);
        if (!sala.gente.size) salasGrupo.delete(chat);
    }
    return {ok:true};
});
const llamadaMia = (params, yo) => {
    const l = q('SELECT * FROM llamadas WHERE id = ?').get(parseInt(params[1], 10) || 0);
    if (!l || (l.de !== yo.id && l.para !== yo.id)) falla(404, 'Esa llamada no existe');
    return { l, otro: l.de === yo.id ? l.para : l.de };
};
ruta('POST', '/api/llamadas', ({ yo, cuerpo }) => {
    const para = q('SELECT * FROM usuarios WHERE id = ?').get(parseInt(cuerpo.para, 10) || 0);
    if (!para || para.id === yo.id) falla(404, 'No encontré a quién llamar');
    if (para.id === IA_ID) falla(400, 'Asuna IA todavía no contesta llamadas');
    if (q('SELECT 1 FROM bloqueos WHERE (usuario_id = ? AND bloqueado_id = ?) OR (usuario_id = ? AND bloqueado_id = ?)').get(yo.id, para.id, para.id, yo.id))
        falla(403, 'No se puede llamar: hay un bloqueo');
    const video = cuerpo.video ? 1 : 0;
    const id = Number(q('INSERT INTO llamadas (de, para, video, creado) VALUES (?,?,?,?)').run(yo.id, para.id, video, ahora()).lastInsertRowid);
    if (!enLinea(para.id)) q("UPDATE llamadas SET estado = 'perdida' WHERE id = ?").run(id);
    else avisar(para.id, { tipo: 'llamada_entrante', llamada: id, video: !!video, de: publico(yo) });
    return { llamada: { id, video: !!video, enLinea: enLinea(para.id) }, ice: servidoresICE(yo.id) };
});
ruta('POST', '/api/llamadas/(\\d+)/contestar', ({ yo, params }) => {
    const { l, otro } = llamadaMia(params, yo);
    if (l.para !== yo.id || l.estado !== 'sonando') falla(409, 'La llamada ya terminó');
    q("UPDATE llamadas SET estado = 'contestada' WHERE id = ?").run(l.id);
    avisar(otro, { tipo: 'llamada_contestada', llamada: l.id });
    return { ice: servidoresICE(yo.id) };
});
ruta('POST', '/api/llamadas/(\\d+)/senal', ({ yo, params, cuerpo }) => {
    const { l, otro } = llamadaMia(params, yo);
    avisar(otro, { tipo: 'senal', llamada: l.id, datos: cuerpo.datos ?? null });
    return { ok: true };
});
ruta('POST', '/api/llamadas/(\\d+)/fin', ({ yo, params, cuerpo }) => {
    const { l, otro } = llamadaMia(params, yo);
    const estado = l.estado === 'contestada' ? 'contestada' : (l.para === yo.id ? 'rechazada' : 'perdida');
    q('UPDATE llamadas SET estado = ?, duracion = ? WHERE id = ?').run(estado, Math.max(0, Math.min(86400, parseInt(cuerpo.duracion, 10) || 0)), l.id);
    avisar(otro, { tipo: 'llamada_fin', llamada: l.id, estado });
    return { ok: true };
});
ruta('GET', '/api/llamadas', ({ yo }) => ({
    llamadas: q('SELECT * FROM llamadas WHERE de = ? OR para = ? ORDER BY id DESC LIMIT 60').all(yo.id, yo.id).map(l => ({
        id: l.id, video: !!l.video, creado: l.creado, estado: l.estado, duracion: l.duracion, saliente: l.de === yo.id,
        otro: publico(q('SELECT * FROM usuarios WHERE id = ?').get(l.de === yo.id ? l.para : l.de)) })),
}));

// 🚩 Reportar a una persona o un grupo (queda guardado para revisarlo)
ruta('POST', '/api/reportar', ({ yo, cuerpo }) => {
    const tipo = ['grupo', 'mensaje'].includes(cuerpo.tipo) ? cuerpo.tipo : 'usuario';
    const id = parseInt(cuerpo.id, 10) || 0;
    let chatId = parseInt(cuerpo.chat_id, 10) || null;
    let existe;
    if (tipo === 'grupo') existe = q("SELECT 1 FROM chats WHERE id = ? AND tipo = 'grupo'").get(id);
    else if (tipo === 'mensaje') {
        // Solo se puede reportar un mensaje que uno mismo puede ver (de un chat donde está)
        const m = q('SELECT chat_id FROM mensajes WHERE id = ?').get(id);
        existe = m && miembro(m.chat_id, yo.id); if (m) chatId = m.chat_id;
    } else existe = q('SELECT 1 FROM usuarios WHERE id = ?').get(id);
    if (!existe) falla(404, 'No encontré qué reportar');
    q('INSERT INTO reportes (de, tipo, objetivo, motivo, creado, chat_id) VALUES (?,?,?,?,?,?)').run(yo.id, tipo, id, String(cuerpo.motivo ?? '').slice(0, 200), ahora(), chatId);
    const owner = idDueno();
    if (owner) avisar(owner, { tipo: 'reporte', de: publico(yo), que: tipo });
    return { ok: true };
});

// ---------- 👑 Panel del owner (solo la cuenta del creador) ----------
function soloOwner(yo) { if (!esCreador(yo.id)) falla(403, 'Solo el owner de AsunaChat puede hacer eso'); }
/** Pruebas de un reporte: SOLO lo que la persona que reportó ya podía ver (mensajes de chats donde está). */
function pruebas(r) {
    const conDe = (m) => mensajeParaApp(m);
    if (r.tipo === 'mensaje') { const m = q('SELECT * FROM mensajes WHERE id = ?').get(r.objetivo); return m ? [conDe(m)] : []; }
    if (r.tipo === 'grupo') return q('SELECT * FROM mensajes WHERE chat_id = ? AND sistema = 0 AND id IN (SELECT id FROM mensajes WHERE chat_id = ? ORDER BY id DESC LIMIT 15) ORDER BY id')
        .all(r.objetivo, r.objetivo).filter(() => miembro(r.objetivo, r.de)).map(conDe);
    // Persona: sus últimos mensajes en chats que comparte con quien reportó
    return q(`SELECT m.* FROM mensajes m WHERE m.usuario_id = ? AND m.chat_id IN (SELECT chat_id FROM miembros WHERE usuario_id = ?)
        ORDER BY m.id DESC LIMIT 15`).all(r.objetivo, r.de).reverse().map(conDe);
}
ruta('GET', '/api/owner/resumen', ({ yo }) => {
    soloOwner(yo);
    const dia = ahora() - DIA;
    return {
        usuarios: q('SELECT COUNT(*) n FROM usuarios').get().n,
        enLinea: q('SELECT id FROM usuarios').all().filter(u => enLinea(u.id)).length,
        nuevosHoy: q('SELECT COUNT(*) n FROM usuarios WHERE creado > ?').get(dia).n,
        grupos: q("SELECT COUNT(*) n FROM chats WHERE tipo = 'grupo'").get().n,
        mensajesHoy: q('SELECT COUNT(*) n FROM mensajes WHERE creado > ? AND sistema = 0').get(dia).n,
        reportesPendientes: q("SELECT COUNT(*) n FROM reportes WHERE estado = 'pendiente'").get().n,
        suspendidos: q('SELECT COUNT(*) n FROM usuarios WHERE suspendido = 1').get().n,
    };
});
ruta('GET', '/api/owner/reportes', ({ yo, url }) => {
    soloOwner(yo);
    const estado = url.searchParams.get('estado') === 'resueltos' ? "estado != 'pendiente'" : "estado = 'pendiente'";
    return { reportes: q(`SELECT * FROM reportes WHERE ${estado} ORDER BY id DESC LIMIT 100`).all().map(r => {
        const quien = publico(q('SELECT * FROM usuarios WHERE id = ?').get(r.de));
        const u = r.tipo === 'usuario' ? q('SELECT * FROM usuarios WHERE id = ?').get(r.objetivo) : null;
        const g = r.tipo === 'grupo' ? q('SELECT * FROM chats WHERE id = ?').get(r.objetivo) : null;
        const m = r.tipo === 'mensaje' ? q('SELECT * FROM mensajes WHERE id = ?').get(r.objetivo) : null;
        const autor = m?.usuario_id ? q('SELECT * FROM usuarios WHERE id = ?').get(m.usuario_id) : null;
        return { id: r.id, objetivo: r.objetivo, tipo: r.tipo, motivo: r.motivo || '', creado: r.creado, estado: r.estado, de: quien,
            usuario: u ? { ...publico(u), suspendido: !!u.suspendido } : autor ? { ...publico(autor), suspendido: !!autor.suspendido } : null,
            grupo: g ? { id: g.id, nombre: g.nombre, miembros: q('SELECT COUNT(*) n FROM miembros WHERE chat_id = ?').get(g.id).n } : null,
            pruebas: pruebas(r) };
    }) };
});
ruta('POST', '/api/owner/reportes/(\\d+)', ({ yo, params, cuerpo }) => {
    soloOwner(yo);
    const estado = ['resuelto', 'descartado', 'pendiente'].includes(cuerpo.estado) ? cuerpo.estado : 'resuelto';
    q('UPDATE reportes SET estado = ? WHERE id = ?').run(estado, parseInt(params[1], 10));
    return { ok: true };
});
ruta('GET', '/api/owner/usuarios', ({ yo, url }) => {
    soloOwner(yo);
    const t = String(url.searchParams.get('q') || '').trim().toLowerCase().replace(/[%_]/g, '');
    const filas = t ? q('SELECT * FROM usuarios WHERE usuario LIKE ? OR nombre LIKE ? ORDER BY id DESC LIMIT 50').all(`%${t}%`, `%${t}%`)
        : q('SELECT * FROM usuarios ORDER BY id DESC LIMIT 50').all();
    return { usuarios: filas.map(u => ({ ...publico(u), suspendido: !!u.suspendido, creado: u.creado,
        reportes: q("SELECT COUNT(*) n FROM reportes WHERE tipo = 'usuario' AND objetivo = ?").get(u.id).n })) };
});
ruta('POST', '/api/owner/suspender', ({ yo, cuerpo }) => {
    soloOwner(yo);
    const id = parseInt(cuerpo.usuario_id, 10) || 0;
    if (id === yo.id) falla(400, 'No puedes suspender tu propia cuenta');
    const u = q('SELECT * FROM usuarios WHERE id = ?').get(id);
    if (!u) falla(404, 'Esa cuenta no existe');
    const s = cuerpo.suspender === false ? 0 : 1;
    q('UPDATE usuarios SET suspendido = ? WHERE id = ?').run(s, id);
    if (s) { q('DELETE FROM sesiones WHERE usuario_id = ?').run(id); for (const r of conexiones.get(id) || []) { try { r.end(); } catch { } } }
    return { ok: true, suspendido: !!s };
});
// 🗑️ Eliminar una cuenta (solo el owner): queda como "Cuenta eliminada", sin datos personales, y no puede volver a entrar.
// Sus mensajes viejos siguen en los chats de los demás (como en WhatsApp), pero sin nombre, foto ni número.
ruta('POST', '/api/owner/eliminar-cuenta', ({ yo, cuerpo }) => {
    soloOwner(yo);
    const id = parseInt(cuerpo.usuario_id, 10) || 0;
    if (id === yo.id) falla(400, 'No puedes eliminar tu propia cuenta');
    const u = q('SELECT * FROM usuarios WHERE id = ?').get(id);
    if (!u) falla(404, 'Esa cuenta no existe');
    if (u.usuario === 'asunaia') falla(400, 'Asuna IA no se puede eliminar');
    q(`UPDATE usuarios SET usuario = ?, nombre = 'Cuenta eliminada', clave = ?, foto = NULL, info = NULL, telefono = NULL, suspendido = 1 WHERE id = ?`)
        .run('eliminada_' + id, crypto.randomBytes(24).toString('hex'), id);
    for (const t of ['sesiones', 'contactos', 'estados', 'solicitudes']) try { q(`DELETE FROM ${t} WHERE usuario_id = ?`).run(id); } catch { }
    try { q('DELETE FROM contactos WHERE contacto_id = ?').run(id); } catch { }
    // Sale de los grupos; los chats privados quedan para que la otra persona conserve su historial
    for (const c of q(`SELECT mi.chat_id FROM miembros mi JOIN chats c ON c.id = mi.chat_id WHERE mi.usuario_id = ? AND c.tipo = 'grupo'`).all(id)) {
        q('DELETE FROM miembros WHERE chat_id = ? AND usuario_id = ?').run(c.chat_id, id);
        avisarChat(c.chat_id, { tipo: 'chat', chat: c.chat_id });
    }
    for (const r of conexiones.get(id) || []) { try { r.end(); } catch { } }
    return { ok: true };
});
ruta('POST', '/api/owner/borrar-mensaje', ({ yo, cuerpo }) => {
    soloOwner(yo);
    const m = q('SELECT * FROM mensajes WHERE id = ?').get(parseInt(cuerpo.id, 10) || 0);
    if (!m) falla(404, 'Ese mensaje ya no existe');
    q("UPDATE mensajes SET borrado = 1, texto = '', foto = NULL, archivo = NULL WHERE id = ?").run(m.id);
    avisarChat(m.chat_id, { tipo: 'borrado', chat: m.chat_id, id: m.id });
    return { ok: true };
});
ruta('POST', '/api/owner/cerrar-grupo', ({ yo, cuerpo }) => {
    soloOwner(yo);
    const g = q("SELECT * FROM chats WHERE id = ? AND tipo = 'grupo'").get(parseInt(cuerpo.chat_id, 10) || 0);
    if (!g) falla(404, 'Ese grupo ya no existe');
    for (const m of q('SELECT usuario_id FROM miembros WHERE chat_id = ?').all(g.id)) avisar(m.usuario_id, { tipo: 'fuera', chat: g.id });
    q('DELETE FROM chats WHERE id = ?').run(g.id);
    return { ok: true };
});
// 📢 Aviso del owner a todas las personas conectadas (les sale como notificación)
ruta('POST', '/api/owner/anuncio', ({ yo, cuerpo }) => {
    soloOwner(yo);
    const t = texto(cuerpo.texto, 1, 500, 'Anuncio');
    let n = 0;
    for (const [uid] of conexiones) { avisar(uid, { tipo: 'anuncio', texto: t, de: publico(yo) }); n++; }
    return { ok: true, enviados: n };
});

// 🚫 Bloquear / desbloquear a alguien
ruta('POST', '/api/bloquear', ({ yo, cuerpo }) => {
    const id = parseInt(cuerpo.usuario_id, 10) || 0;
    if (!id || id === yo.id || !q('SELECT 1 FROM usuarios WHERE id = ?').get(id)) falla(400, 'Persona inválida');
    if (cuerpo.bloquear === false) q('DELETE FROM bloqueos WHERE usuario_id = ? AND bloqueado_id = ?').run(yo.id, id);
    else q('INSERT OR IGNORE INTO bloqueos (usuario_id, bloqueado_id) VALUES (?, ?)').run(yo.id, id);
    return { bloqueado: cuerpo.bloquear !== false };
});

ruta('POST', '/api/chats/(\\d+)/leido', ({ yo, params }) => {
    const chat = chatDe(params, yo);
    const ultimo = q('SELECT MAX(id) id FROM mensajes WHERE chat_id = ?').get(chat.id).id || 0;
    q('UPDATE miembros SET leido = ? WHERE chat_id = ? AND usuario_id = ?').run(ultimo, chat.id, yo.id);
    avisarChat(chat.id, { tipo: 'leido', chat: chat.id, usuario: yo.id, hasta: ultimo });
    return { ok: true };
});

ruta('POST', '/api/chats/(\\d+)/nombre', ({ yo, params, cuerpo }) => {
    const chat = chatDe(params, yo); permiso(chat, yo, 'editar');
    const nombre = texto(cuerpo.nombre, 1, 50, 'Nombre del grupo');
    q('UPDATE chats SET nombre = ? WHERE id = ?').run(nombre, chat.id);
    avisoSistema(chat.id, `${yo.nombre} cambió el nombre del grupo a "${nombre}"`);
    return { ok: true };
});

// 📝 Descripción del grupo
ruta('POST', '/api/chats/(\\d+)/descripcion', ({ yo, params, cuerpo }) => {
    const chat = chatDe(params, yo); permiso(chat, yo, 'editar');
    const d = String(cuerpo.descripcion ?? '').trim().slice(0, 500);
    q('UPDATE chats SET descripcion = ? WHERE id = ?').run(d || null, chat.id);
    avisoSistema(chat.id, `${yo.nombre} cambió la descripción del grupo`);
    return { ok: true };
});

// ⚙️ Ajustes del grupo (solo admins), como en WhatsApp
ruta('POST', '/api/chats/(\\d+)/ajustes', ({ yo, params, cuerpo }) => {
    const chat = chatDe(params, yo); soloAdmin(chat, yo);
    const quien = (v, antes) => v === 'admins' || v === 'todos' ? v : antes;
    const enviar = quien(cuerpo.enviar, chat.aj_enviar), editar = quien(cuerpo.editar, chat.aj_editar), agregar = quien(cuerpo.agregar, chat.aj_agregar);
    const aprobar = cuerpo.aprobar === undefined ? chat.aj_aprobar : (cuerpo.aprobar ? 1 : 0);
    q('UPDATE chats SET aj_enviar = ?, aj_editar = ?, aj_agregar = ?, aj_aprobar = ? WHERE id = ?').run(enviar, editar, agregar, aprobar, chat.id);
    if (enviar !== chat.aj_enviar) avisoSistema(chat.id, enviar === 'admins' ? `${yo.nombre} cambió los ajustes: solo los admins pueden enviar mensajes` : `${yo.nombre} cambió los ajustes: todos pueden enviar mensajes`);
    if (editar !== chat.aj_editar) avisoSistema(chat.id, editar === 'admins' ? `${yo.nombre} cambió los ajustes: solo los admins pueden editar la info del grupo` : `${yo.nombre} cambió los ajustes: todos pueden editar la info del grupo`);
    if (agregar !== chat.aj_agregar) avisoSistema(chat.id, agregar === 'admins' ? `${yo.nombre} cambió los ajustes: solo los admins pueden agregar personas` : `${yo.nombre} cambió los ajustes: todos pueden agregar personas`);
    if (aprobar !== chat.aj_aprobar) {
        avisoSistema(chat.id, aprobar ? `${yo.nombre} activó la aprobación de nuevos miembros` : `${yo.nombre} desactivó la aprobación de nuevos miembros`);
        // Al apagar la aprobación, los que esperaban entran
        if (!aprobar) for (const s of q('SELECT s.usuario_id, u.nombre FROM solicitudes s JOIN usuarios u ON u.id = s.usuario_id WHERE s.chat_id = ?').all(chat.id)) {
            q('INSERT OR IGNORE INTO miembros (chat_id, usuario_id, unido) VALUES (?,?,?)').run(chat.id, s.usuario_id, ahora());
            avisoSistema(chat.id, `${s.nombre} se unió al grupo`);
        }
        if (!aprobar) q('DELETE FROM solicitudes WHERE chat_id = ?').run(chat.id);
    }
    return { chat: chatParaApp(q('SELECT * FROM chats WHERE id = ?').get(chat.id), yo.id) };
});

// 🙋 Solicitudes pendientes (solo admins): ver, aceptar o rechazar
ruta('GET', '/api/chats/(\\d+)/solicitudes', ({ yo, params }) => {
    const chat = chatDe(params, yo); soloAdmin(chat, yo);
    return { solicitudes: q('SELECT u.*, s.creado pedido FROM solicitudes s JOIN usuarios u ON u.id = s.usuario_id WHERE s.chat_id = ? ORDER BY s.creado').all(chat.id)
        .map(u => ({ ...publico(u), pedido: u.pedido })) };
});
ruta('POST', '/api/chats/(\\d+)/solicitudes', ({ yo, params, cuerpo }) => {
    const chat = chatDe(params, yo); soloAdmin(chat, yo);
    const uid = parseInt(cuerpo.usuario_id, 10) || 0;
    const u = q('SELECT u.* FROM solicitudes s JOIN usuarios u ON u.id = s.usuario_id WHERE s.chat_id = ? AND s.usuario_id = ?').get(chat.id, uid);
    if (!u) falla(404, 'Esa solicitud ya no existe');
    q('DELETE FROM solicitudes WHERE chat_id = ? AND usuario_id = ?').run(chat.id, uid);
    if (cuerpo.aceptar) {
        q('INSERT OR IGNORE INTO miembros (chat_id, usuario_id, unido) VALUES (?,?,?)').run(chat.id, uid, ahora());
        avisoSistema(chat.id, `${yo.nombre} aprobó a ${u.nombre}`);
        avisar(uid, { tipo: 'aprobado', chat: chat.id, nombre: chat.nombre });
    }
    return { ok: true };
});

ruta('POST', '/api/chats/(\\d+)/invitacion', ({ yo, params }) => {
    const chat = chatDe(params, yo); soloAdmin(chat, yo);
    const codigo = codigoCorto();
    q('UPDATE chats SET invitacion = ? WHERE id = ?').run(codigo, chat.id);
    return { invitacion: codigo };
});

ruta('POST', '/api/chats/(\\d+)/agregar', ({ yo, params, cuerpo }) => {
    const chat = chatDe(params, yo); permiso(chat, yo, 'agregar');
    const dato = String(cuerpo.usuario ?? '').trim();
    const u = pareceTelefono(dato)   // 📱 por @usuario o por número
        ? q('SELECT * FROM usuarios WHERE telefono = ?').get(dato.replace(/\D/g, '').replace(/^00/, ''))
        : q('SELECT * FROM usuarios WHERE usuario = ?').get(dato.toLowerCase().replace(/^@/, ''));
    if (!u) falla(404, 'No existe ese usuario');
    q('DELETE FROM solicitudes WHERE chat_id = ? AND usuario_id = ?').run(chat.id, u.id);
    if (miembro(chat.id, u.id)) falla(409, `${u.nombre} ya está en el grupo`);
    q('INSERT INTO miembros (chat_id, usuario_id, unido) VALUES (?,?,?)').run(chat.id, u.id, ahora());
    avisoSistema(chat.id, `${yo.nombre} agregó a ${u.nombre}`);
    return { ok: true };
});

ruta('POST', '/api/chats/(\\d+)/expulsar', ({ yo, params, cuerpo }) => {
    const chat = chatDe(params, yo); soloAdmin(chat, yo);
    const u = otroMiembro(chat, cuerpo);
    if (u.id === yo.id) falla(400, 'Para irte usa "Salir del grupo"');
    avisoSistema(chat.id, `${yo.nombre} expulsó a ${u.nombre}`);
    q('DELETE FROM miembros WHERE chat_id = ? AND usuario_id = ?').run(chat.id, u.id);
    avisar(u.id, { tipo: 'fuera', chat: chat.id });
    return { ok: true };
});

ruta('POST', '/api/chats/(\\d+)/admin', ({ yo, params, cuerpo }) => {
    const chat = chatDe(params, yo); soloAdmin(chat, yo);
    const u = otroMiembro(chat, cuerpo);
    const hacer = !!cuerpo.admin;
    if (!hacer && q("SELECT COUNT(*) n FROM miembros WHERE chat_id = ? AND rol = 'admin'").get(chat.id).n <= 1 && esAdmin(chat.id, u.id))
        falla(400, 'El grupo necesita al menos un admin');
    q('UPDATE miembros SET rol = ? WHERE chat_id = ? AND usuario_id = ?').run(hacer ? 'admin' : 'miembro', chat.id, u.id);
    avisoSistema(chat.id, hacer ? `${u.nombre} ahora es admin` : `${u.nombre} ya no es admin`);
    return { ok: true };
});

ruta('POST', '/api/chats/(\\d+)/salir', ({ yo, params }) => {
    const chat = chatDe(params, yo);
    if (chat.tipo !== 'grupo') falla(400, 'Solo se puede salir de grupos');
    const eraAdmin = esAdmin(chat.id, yo.id);
    avisoSistema(chat.id, `${yo.nombre} salió del grupo`);
    q('DELETE FROM miembros WHERE chat_id = ? AND usuario_id = ?').run(chat.id, yo.id);
    const quedan = q('SELECT * FROM miembros WHERE chat_id = ? ORDER BY unido').all(chat.id);
    if (!quedan.length) q('DELETE FROM chats WHERE id = ?').run(chat.id);
    else if (eraAdmin && !quedan.some(m => m.rol === 'admin')) {
        q("UPDATE miembros SET rol = 'admin' WHERE chat_id = ? AND usuario_id = ?").run(chat.id, quedan[0].usuario_id);
        const u = q('SELECT nombre FROM usuarios WHERE id = ?').get(quedan[0].usuario_id);
        avisoSistema(chat.id, `${u.nombre} ahora es admin`);
    }
    return { ok: true };
});

// ✍️ "escribiendo…"
ruta('POST', '/api/chats/(\\d+)/escribiendo', ({ yo, params }) => {
    const chat = chatDe(params, yo);
    for (const { usuario_id } of q('SELECT usuario_id FROM miembros WHERE chat_id = ? AND usuario_id != ?').all(chat.id, yo.id))
        avisar(usuario_id, { tipo: 'escribiendo', chat: chat.id, usuario: yo.id, nombre: yo.nombre });
    return { ok: true };
});

// Al editar se aplican las mismas restricciones que al enviar.
function comprobarEnvio(chat, yo) {
    if (chat.tipo === 'privado') {
        const otro = q('SELECT usuario_id u FROM miembros WHERE chat_id = ? AND usuario_id != ?').get(chat.id, yo.id);
        if (otro && q('SELECT 1 FROM bloqueos WHERE (usuario_id = ? AND bloqueado_id = ?) OR (usuario_id = ? AND bloqueado_id = ?)').get(yo.id, otro.u, otro.u, yo.id))
            falla(403, 'No se puede enviar: hay un bloqueo en este chat');
    }
    if (chat.tipo === 'grupo' && chat.aj_enviar === 'admins' && !esAdmin(chat.id, yo.id)) falla(403, 'Solo los admins pueden enviar mensajes en este grupo');
}

ruta('POST', '/api/mensajes/(\\d+)/editar', ({ yo, params, cuerpo }) => {
    const m = q('SELECT * FROM mensajes WHERE id=?').get(Number(params[1]));
    if (!m || !miembro(m.chat_id, yo.id) || m.borrado || m.sistema) falla(404, 'Mensaje no disponible');
    if (m.usuario_id !== yo.id) falla(403, 'Solo puedes editar tus mensajes');
    if (m.sticker || m.una_vez) falla(400, 'Este mensaje no se puede editar');
    comprobarEnvio(q('SELECT * FROM chats WHERE id=?').get(m.chat_id), yo);
    const nuevo = texto(cuerpo.texto, 1, MAX_TEXTO, 'Mensaje');
    q('UPDATE mensajes SET texto=?, editado=?, menciones=? WHERE id=?')
        .run(nuevo, Math.max(ahora(), (m.editado || 0) + 1), menciones(m.chat_id, yo.id, nuevo), m.id);
    const mensaje = mensajeParaApp(q('SELECT * FROM mensajes WHERE id=?').get(m.id));
    avisarChat(m.chat_id, { tipo: 'editado', chat: m.chat_id, mensaje });
    return { mensaje };
});

ruta('POST', '/api/mensajes/(\\d+)/borrar', ({ yo, params }) => {
    const m = q('SELECT * FROM mensajes WHERE id = ?').get(parseInt(params[1], 10) || 0);
    if (!m || !miembro(m.chat_id, yo.id) || m.sistema) falla(404, 'Ese mensaje no existe');
    if (m.usuario_id !== yo.id) {
        const grupo = q('SELECT tipo FROM chats WHERE id=?').get(m.chat_id).tipo === 'grupo';
        if (!grupo || !esAdmin(m.chat_id, yo.id)) falla(403, 'Solo puedes borrar tus mensajes');
    }
    q('UPDATE mensajes SET borrado = 1, menciones = NULL, texto = NULL, foto = NULL, archivo = NULL WHERE id = ?').run(m.id);
    borrarFoto(m.foto);
    if (m.archivo) fs.rm(path.join(ARCHIVOS, m.archivo), { force: true }, () => {});
    avisarChat(m.chat_id, { tipo: 'borrado', chat: m.chat_id, id: m.id });
    return { ok: true };
});

// 😍 Reaccionar a un mensaje (el mismo emoji otra vez la quita; uno por persona)
ruta('POST', '/api/mensajes/(\\d+)/reaccion', ({ yo, params, cuerpo }) => {
    const m = q('SELECT * FROM mensajes WHERE id = ?').get(parseInt(params[1], 10) || 0);
    if (!m || !miembro(m.chat_id, yo.id) || m.sistema || m.borrado) falla(404, 'Ese mensaje no existe');
    const emoji = String(cuerpo.emoji ?? '').trim().slice(0, 16);
    const ya = q('SELECT emoji FROM reacciones WHERE mensaje_id = ? AND usuario_id = ?').get(m.id, yo.id);
    if (!emoji || ya?.emoji === emoji) q('DELETE FROM reacciones WHERE mensaje_id = ? AND usuario_id = ?').run(m.id, yo.id);
    else q('INSERT OR REPLACE INTO reacciones (mensaje_id, usuario_id, emoji) VALUES (?,?,?)').run(m.id, yo.id, emoji);
    const reacciones = reaccionesDe(m.id);
    avisarChat(m.chat_id, { tipo: 'reaccion', chat: m.chat_id, id: m.id, reacciones });
    return { reacciones };
});

// 👤 Foto e info del perfil
ruta('POST', '/api/yo/foto', ({ yo, cuerpo }) => {
    const foto = cuerpo.foto ? guardarFoto(cuerpo.foto) : null;
    q('UPDATE usuarios SET foto = ? WHERE id = ?').run(foto, yo.id);
    borrarFoto(yo.foto);
    return { yo: publico(q('SELECT * FROM usuarios WHERE id = ?').get(yo.id)) };
});
ruta('POST', '/api/yo/info', ({ yo, cuerpo }) => {
    q('UPDATE usuarios SET info = ? WHERE id = ?').run(String(cuerpo.info ?? '').trim().slice(0, 140), yo.id);
    return { yo: publico(q('SELECT * FROM usuarios WHERE id = ?').get(yo.id)) };
});
/** 🎵 Limpia la canción que manda la app: solo texto corto y enlaces https (nada raro se guarda). */
function musicaValida(m) {
    if (!m || typeof m !== 'object') return null;
    const url = (x) => typeof x === 'string' && /^https:\/\/[^\s]{1,400}$/.test(x) ? x : null;
    const audio = url(m.audio); if (!audio) return null;
    return JSON.stringify({ titulo: String(m.titulo ?? '').slice(0, 120), artista: String(m.artista ?? '').slice(0, 120),
        ...(Number.isFinite(m.x) && Number.isFinite(m.y) ?
            { x: Math.max(0, Math.min(1, m.x)), y: Math.max(0, Math.min(1, m.y)) } : {}),
        portada: url(m.portada), audio, duracion: Math.max(0, Math.min(3600, parseInt(m.duracion, 10) || 0)),
        inicio: Math.max(0, Math.min(3600, parseInt(m.inicio, 10) || 0)) });
}
function leerMusica(t) { try { return t ? JSON.parse(t) : null; } catch { return null; } }
ruta('POST', '/api/yo/nota', ({ yo, cuerpo }) => {
    const nota = String(cuerpo.nota ?? '').trim().slice(0, 60);
    const musica = musicaValida(cuerpo.musica);
    if (!nota && musica) { q('UPDATE usuarios SET nota = ?, nota_musica = ?, nota_creado = ? WHERE id = ?').run('🎵', musica, ahora(), yo.id); return { yo: publico(q('SELECT * FROM usuarios WHERE id = ?').get(yo.id)) }; }
    q('UPDATE usuarios SET nota = ?, nota_musica = ?, nota_creado = ? WHERE id = ?').run(nota || null, nota ? musica : null, ahora(), yo.id);
    return { yo: publico(q('SELECT * FROM usuarios WHERE id = ?').get(yo.id)) };
});
ruta('POST', '/api/yo/instantanea', ({ yo, cuerpo }) => {
    const vieja = q('SELECT instantanea FROM usuarios WHERE id = ?').get(yo.id)?.instantanea;
    const foto = cuerpo.foto ? guardarFoto(cuerpo.foto) : null;
    q('UPDATE usuarios SET instantanea = ?, instantanea_creado = ? WHERE id = ?').run(foto, ahora(), yo.id);
    if (vieja) borrarFoto(vieja);
    return { yo: publico(q('SELECT * FROM usuarios WHERE id = ?').get(yo.id)) };
});
ruta('POST', '/api/chats/(\\d+)/foto', ({ yo, params, cuerpo }) => {
    const chat = chatDe(params, yo); permiso(chat, yo, 'editar');
    const foto = cuerpo.foto ? guardarFoto(cuerpo.foto) : null;
    q('UPDATE chats SET foto = ? WHERE id = ?').run(foto, chat.id);
    borrarFoto(chat.foto);
    avisoSistema(chat.id, `${yo.nombre} cambió la foto del grupo`);
    return { ok: true };
});

// 📸 Estados / instantáneas (duran 24 horas, los ven las personas con las que compartes un chat)
ruta('POST', '/api/estados', ({ yo, cuerpo }) => {
    const t = String(cuerpo.texto ?? '').trim().slice(0, 300);
    const musica = musicaValida(cuerpo.musica);
    if (!t && !cuerpo.foto && !musica) falla(400, 'El estado está vacío');
    const color = /^#[0-9a-fA-F]{6}$/.test(cuerpo.color || '') ? cuerpo.color : '#1A1A1A';
    const foto = cuerpo.foto ? guardarFoto(cuerpo.foto) : null;
    const r = q('INSERT INTO estados (usuario_id, foto, texto, color, creado, musica) VALUES (?,?,?,?,?,?)').run(yo.id, foto, t, color, ahora(), musica);
    for (const uid of contactosDe(yo.id)) avisar(uid, { tipo: 'estado', usuario: yo.id });
    return { id: Number(r.lastInsertRowid) };
});
ruta('GET', '/api/estados', ({ yo }) => {
    const desde = ahora() - DIA, gente = [yo.id, ...contactosDe(yo.id).filter(uid => puedeVerEstados(uid, yo.id))];
    const lista = [];
    for (const uid of gente) {
        const est = q('SELECT * FROM estados WHERE usuario_id = ? AND creado > ? ' + (uid === yo.id ? '' : 'AND oculto = 0 ') + 'ORDER BY id').all(uid, desde);
        if (!est.length) continue;
        const u = q('SELECT * FROM usuarios WHERE id = ?').get(uid);
        lista.push({ usuario: publico(u), mio: uid === yo.id, estados: est.map(e => ({
            id: e.id, foto: e.foto, texto: e.texto || '', color: e.color, creado: e.creado, musica: leerMusica(e.musica), oculto: !!e.oculto,
            visto: !!q('SELECT 1 FROM vistas WHERE estado_id = ? AND usuario_id = ?').get(e.id, yo.id),
            vistas: uid === yo.id ? q('SELECT u.nombre FROM vistas v JOIN usuarios u ON u.id = v.usuario_id WHERE v.estado_id = ? ORDER BY v.creado DESC').all(e.id).map(v => v.nombre) : undefined,
            // 👁 Quién lo vio, con foto, hora y su reacción (solo para el dueño)
            vistos: uid === yo.id ? q('SELECT u.id, u.nombre, u.foto, v.creado, v.reaccion FROM vistas v JOIN usuarios u ON u.id = v.usuario_id WHERE v.estado_id = ? ORDER BY v.creado DESC').all(e.id)
                .map(v => ({ id: v.id, nombre: v.nombre, foto: v.foto || null, hora: v.creado, reaccion: v.reaccion || null })) : undefined,
            miReaccion: uid !== yo.id ? (q('SELECT reaccion FROM vistas WHERE estado_id = ? AND usuario_id = ?').get(e.id, yo.id)?.reaccion || null) : undefined,
        })) });
    }
    // Primero los míos, luego los que tienen algo sin ver, luego el resto (lo más nuevo arriba)
    lista.sort((a, b) => (b.mio - a.mio) || (b.estados.some(e => !e.visto) - a.estados.some(e => !e.visto))
        || (b.estados.at(-1).creado - a.estados.at(-1).creado));
    return { estados: lista };
});
ruta('POST', '/api/estados/(\\d+)/visto', ({ yo, params }) => {
    const e = q('SELECT * FROM estados WHERE id = ?').get(parseInt(params[1], 10) || 0);
    if (!e || (e.usuario_id !== yo.id && !contactosDe(yo.id).includes(e.usuario_id))) falla(404, 'Ese estado ya no existe');
    if (e.usuario_id !== yo.id) q('INSERT OR IGNORE INTO vistas (estado_id, usuario_id, creado) VALUES (?,?,?)').run(e.id, yo.id, ahora());
    return { ok: true };
});
function estadoAjeno(params, yo) {
    const e = q('SELECT * FROM estados WHERE id = ?').get(parseInt(params[1], 10) || 0);
    if (!e || e.creado < ahora() - DIA || !puedeVerEstados(e.usuario_id, yo.id)) falla(404, 'Ese estado ya no está');
    if (e.usuario_id === yo.id) falla(400, 'Es tu propio estado');
    return e;
}
const resumenEstado = (e) => e.texto ? `"${e.texto.slice(0, 60)}"` : (e.foto ? '📷 Foto' : '');
// ❤️ Reaccionar a un estado: queda en "quién lo vio" y le llega al dueño por chat
ruta('POST', '/api/estados/(\\d+)/reaccion', ({ yo, params, cuerpo }) => {
    const e = estadoAjeno(params, yo);
    const emoji = String(cuerpo.emoji ?? '').slice(0, 8);
    if (!emoji) falla(400, 'Falta el emoji');
    q('INSERT INTO vistas (estado_id, usuario_id, creado, reaccion) VALUES (?,?,?,?) ON CONFLICT(estado_id, usuario_id) DO UPDATE SET reaccion = excluded.reaccion').run(e.id, yo.id, ahora(), emoji);
    avisar(e.usuario_id, { tipo: 'estado', de: yo.id });   // queda en "👁 quién lo vio" del estado, no como mensaje
    return { ok: true };
});
// 💬 Responder a un estado: llega como mensaje en el chat privado
ruta('POST', '/api/estados/(\\d+)/responder', ({ yo, params, cuerpo }) => {
    const e = estadoAjeno(params, yo);
    const t = texto(cuerpo.texto, 1, 2000, 'Respuesta');
    const chat = privadoEntre(yo.id, e.usuario_id);
    const m = guardarMensaje(chat.id, yo.id, `↩️ Respondió a tu estado ${resumenEstado(e)}\n${t}`, null);
    return { mensaje: m, chat: chat.id };
});
// 🔒 Privacidad de mis estados
ruta('GET', '/api/yo/privacidad', ({ yo }) => ({
    modo: q('SELECT priv_estados p FROM usuarios WHERE id = ?').get(yo.id)?.p || 'todos',
    lista: q('SELECT u.* FROM priv_estados p JOIN usuarios u ON u.id = p.otro_id WHERE p.usuario_id = ?').all(yo.id).map(publico) }));
ruta('POST', '/api/yo/privacidad', ({ yo, cuerpo }) => {
    const modo = ['todos', 'contactos', 'excepto', 'solo'].includes(cuerpo.modo) ? cuerpo.modo : 'todos';
    q('UPDATE usuarios SET priv_estados = ? WHERE id = ?').run(modo, yo.id);
    if (Array.isArray(cuerpo.lista)) {
        q('DELETE FROM priv_estados WHERE usuario_id = ?').run(yo.id);
        for (const id of cuerpo.lista.slice(0, 500)) { const n = parseInt(id, 10) || 0;
            if (n && n !== yo.id && q('SELECT 1 FROM usuarios WHERE id = ?').get(n)) q('INSERT OR IGNORE INTO priv_estados (usuario_id, otro_id) VALUES (?,?)').run(yo.id, n); }
    }
    return { ok: true, modo };
});
// 📇 Contactos guardados en la app
ruta('GET', '/api/contactos', ({ yo }) => ({ contactos: q('SELECT c.nombre alias, u.* FROM contactos c JOIN usuarios u ON u.id = c.contacto_id WHERE c.usuario_id = ? ORDER BY COALESCE(c.nombre, u.nombre) COLLATE NOCASE').all(yo.id)
    .map(u => ({ ...publico(u), alias: u.alias || null })) }));
ruta('POST', '/api/contactos', ({ yo, cuerpo }) => {
    const dato = String(cuerpo.usuario ?? '').trim();
    const otro = pareceTelefono(dato)   // 📱 se agrega por @usuario o por número (como WhatsApp)
        ? q('SELECT * FROM usuarios WHERE telefono = ?').get(dato.replace(/\D/g, '').replace(/^00/, ''))
        : q('SELECT * FROM usuarios WHERE usuario = ?').get(dato.toLowerCase().replace(/^@/, ''));
    if (!otro) falla(404, pareceTelefono(dato) ? 'Ese número no tiene AsunaChat todavía' : 'No existe ese usuario');
    if (otro.id === yo.id) falla(400, 'No puedes agregarte a ti mismo');
    const alias = String(cuerpo.nombre ?? '').trim().slice(0, 50) || null;
    q('INSERT INTO contactos (usuario_id, contacto_id, nombre, creado) VALUES (?,?,?,?) ON CONFLICT(usuario_id, contacto_id) DO UPDATE SET nombre = excluded.nombre').run(yo.id, otro.id, alias, ahora());
    return { contacto: { ...publico(otro), alias } };
});
ruta('POST', '/api/contactos/(\\d+)/borrar', ({ yo, params }) => {
    q('DELETE FROM contactos WHERE usuario_id = ? AND contacto_id = ?').run(yo.id, parseInt(params[1], 10) || 0);
    return { ok: true };
});
// ✏️ Editar mi estado: cambiar el texto u ocultarlo (privado: solo yo lo veo)
ruta('POST', '/api/estados/(\\d+)/editar', ({ yo, params, cuerpo }) => {
    const e = q('SELECT * FROM estados WHERE id = ? AND usuario_id = ?').get(parseInt(params[1], 10) || 0, yo.id);
    if (!e) falla(404, 'Ese estado no existe');
    const texto = cuerpo.texto === undefined ? e.texto : String(cuerpo.texto).trim().slice(0, 300);
    if (!texto && !e.foto && !e.musica) falla(400, 'El estado quedaría vacío');
    const oculto = cuerpo.oculto === undefined ? e.oculto : (cuerpo.oculto ? 1 : 0);
    q('UPDATE estados SET texto = ?, oculto = ? WHERE id = ?').run(texto, oculto, e.id);
    return { ok: true, texto, oculto: !!oculto };
});
ruta('POST', '/api/estados/(\\d+)/borrar', ({ yo, params }) => {
    const e = q('SELECT * FROM estados WHERE id = ? AND usuario_id = ?').get(parseInt(params[1], 10) || 0, yo.id);
    if (!e) falla(404, 'Ese estado no existe');
    q('DELETE FROM estados WHERE id = ?').run(e.id); borrarFoto(e.foto);
    return { ok: true };
});
// ---------- 📸 Instantáneas (como Instagram): foto rápida, sin editar, se borra al verla y dura 24 h ----------
const instParaApp = (i) => ({ id: i.id, foto: i.foto, texto: i.texto || '', creado: i.creado, audiencia: i.audiencia || 'amigos' });
ruta('POST', '/api/instantaneas', ({ yo, cuerpo }) => {
    const foto = cuerpo.foto_subida ? tomarSubida(cuerpo.foto_subida, yo, 'foto').url : guardarFoto(cuerpo.foto);
    const audiencia = cuerpo.audiencia === 'contactos' ? 'contactos' : 'amigos';
    const r = q('INSERT INTO instantaneas (usuario_id, foto, texto, creado, audiencia) VALUES (?,?,?,?,?)').run(yo.id, foto, String(cuerpo.texto ?? '').trim().slice(0, 80) || null, ahora(), audiencia);
    const nueva = q('SELECT * FROM instantaneas WHERE id = ?').get(r.lastInsertRowid);
    for (const uid of contactosDe(yo.id)) if (puedeVerInst(nueva, uid)) avisar(uid, { tipo: 'instantanea', de: yo.id });
    return { instantanea: instParaApp(q('SELECT * FROM instantaneas WHERE id = ?').get(r.lastInsertRowid)) };
});
ruta('GET', '/api/instantaneas', ({ yo }) => {
    // Las que me mandaron y todavía no he visto (de más vieja a más nueva, como una pila)
    const recibidas = q(`SELECT i.* FROM instantaneas i WHERE i.usuario_id != ? AND i.creado > ?
        AND NOT EXISTS (SELECT 1 FROM inst_vistas v WHERE v.inst_id = i.id AND v.usuario_id = ?) ORDER BY i.id`).all(yo.id, ahora() - DIA, yo.id)
        .filter(i => puedeVerInst(i, yo.id))
        .map(i => ({ ...instParaApp(i), de: publico(q('SELECT * FROM usuarios WHERE id = ?').get(i.usuario_id)) }));
    const mias = q('SELECT * FROM instantaneas WHERE usuario_id = ? AND creado > ? ORDER BY id DESC').all(yo.id, ahora() - DIA).map(i => ({ ...instParaApp(i),
        vistos: q('SELECT v.reaccion, v.creado, u.* FROM inst_vistas v JOIN usuarios u ON u.id = v.usuario_id WHERE v.inst_id = ? ORDER BY v.creado DESC').all(i.id)
            .map(v => ({ usuario: publico(v), reaccion: v.reaccion || null, creado: v.creado })) }));
    return { recibidas, mias };
});
function instAjena(yo, id) {
    const i = q('SELECT * FROM instantaneas WHERE id = ?').get(parseInt(id, 10) || 0);
    if (!i || i.creado < ahora() - DIA || i.usuario_id === yo.id || !puedeVerInst(i, yo.id)) falla(404, 'Esa instantánea ya no existe');
    return i;
}
ruta('POST', '/api/instantaneas/(\\d+)/visto', ({ yo, params, cuerpo }) => {
    const i = instAjena(yo, params[1]);
    const reaccion = String(cuerpo.reaccion ?? '').trim().slice(0, 16) || null;
    q('INSERT OR REPLACE INTO inst_vistas (inst_id, usuario_id, reaccion, creado) VALUES (?,?,?,?)').run(i.id, yo.id, reaccion, ahora());
    avisar(i.usuario_id, { tipo: 'instantanea', de: yo.id });
    return { ok: true };
});
ruta('POST', '/api/instantaneas/(\\d+)/responder', ({ yo, params, cuerpo }) => {
    const i = instAjena(yo, params[1]);
    const t = String(cuerpo.texto ?? '').trim().slice(0, 2000);
    if (!t) falla(400, 'Escribe una respuesta');
    q('INSERT OR IGNORE INTO inst_vistas (inst_id, usuario_id, creado) VALUES (?,?,?)').run(i.id, yo.id, ahora());
    return { mensaje: guardarMensaje(privadoEntre(yo.id, i.usuario_id).id, yo.id, `↩️ Respondió a tu instantánea 📸\n${t}`, null) };
});
ruta('POST', '/api/instantaneas/(\\d+)/borrar', ({ yo, params }) => {
    const i = q('SELECT * FROM instantaneas WHERE id = ? AND usuario_id = ?').get(parseInt(params[1], 10) || 0, yo.id);
    if (!i) falla(404, 'Esa instantánea no existe');
    q('DELETE FROM instantaneas WHERE id = ?').run(i.id); borrarFoto(i.foto);
    return { ok: true };
});

// Cada hora se borran los estados de más de 24 h (y sus fotos)
setInterval(() => {
    for (const e of q('SELECT * FROM estados WHERE creado < ?').all(ahora() - DIA)) { q('DELETE FROM estados WHERE id = ?').run(e.id); borrarFoto(e.foto); }
    for (const u of q('SELECT id, instantanea FROM usuarios WHERE instantanea IS NOT NULL AND instantanea_creado < ?').all(ahora() - DIA)) {
        q('UPDATE usuarios SET instantanea = NULL WHERE id = ?').run(u.id); borrarFoto(u.instantanea); }
    for (const i of q('SELECT * FROM instantaneas WHERE creado < ?').all(ahora() - DIA)) { q('DELETE FROM instantaneas WHERE id = ?').run(i.id); borrarFoto(i.foto); }
}, 60 * 60 * 1000).unref();

// ---------- 🌐 Servidor HTTP ----------
function responder(res, codigo, datos) {
    res.writeHead(codigo, { 'Content-Type': 'application/json; charset=utf-8' });
    res.end(JSON.stringify(datos));
}
// 📤 Subidas directas: el archivo llega tal cual (sin base64) y se va guardando en el disco mientras llega
const subidas = new Map();   // id → { uid, tipo, url, nombre, mime, tam, creado }
function tomarSubida(id, yo, tipo) {
    const s = subidas.get(String(id));
    if (!s || s.uid !== yo.id || s.tipo !== tipo) falla(400, 'Esa subida no existe o ya se usó');
    subidas.delete(String(id));
    return s;
}
setInterval(() => {   // subidas que nadie usó en 2 h: se borran
    for (const [id, s] of subidas) if (s.creado < ahora() - 2 * 60 * 60 * 1000) {
        subidas.delete(id); fs.rm(path.join(s.tipo === 'foto' ? FOTOS : ARCHIVOS, s.url), { force: true }, () => {}); }
}, 10 * 60 * 1000).unref();
function recibirSubida(req, res, url, yo) {
    const tipo = url.searchParams.get('tipo') === 'foto' ? 'foto' : 'archivo';
    const limite = tipo === 'foto' ? MAX_SUBIDA_FOTO : MAX_SUBIDA_ARCHIVO;
    const nombre = String(url.searchParams.get('nombre') || 'archivo').replace(/[\\/\0]/g, '_').slice(0, 120);
    const ext = tipo === 'foto' ? 'tmp' : (nombre.match(/\.([A-Za-z0-9]{1,8})$/) || [, 'bin'])[1].toLowerCase();
    const dir = tipo === 'foto' ? FOTOS : ARCHIVOS;
    const temporal = aleatorio(18) + '.' + ext;
    const destino = path.join(dir, temporal);
    const salida = fs.createWriteStream(destino);
    let total = 0, roto = false, primeros = null;
    const fallar = (cod, msg) => { if (roto) return; roto = true; salida.destroy(); fs.rm(destino, { force: true }, () => {}); responder(res, cod, { error: msg }); req.destroy(); };
    req.on('data', (c) => {
        if (roto) return;
        if (!primeros) primeros = c.subarray(0, 4);
        total += c.length;
        if (total > limite) return fallar(413, tipo === 'foto' ? 'La foto pesa más de 40 MB' : 'El archivo pesa más de 500 MB');
        if (!salida.write(c)) { req.pause(); salida.once('drain', () => req.resume()); }
    });
    req.on('error', () => fallar(400, 'Se cortó la subida'));
    req.on('end', () => {
        if (roto) return;
        salida.end(() => {
            if (!total) return fallar(400, 'Llegó vacío');
            let final = temporal;
            if (tipo === 'foto') {
                const jpg = primeros[0] === 0xff && primeros[1] === 0xd8, png = primeros[0] === 0x89 && primeros[1] === 0x50;
                if (!jpg && !png) { fs.rm(destino, { force: true }, () => {}); return responder(res, 400, { error: 'Solo fotos JPG o PNG' }); }
                final = temporal.replace(/\.tmp$/, jpg ? '.jpg' : '.png');
                fs.renameSync(destino, path.join(dir, final));
            }
            const id = aleatorio(24);
            subidas.set(id, { uid: yo.id, tipo, url: final, nombre, mime: String(url.searchParams.get('mime') || '').slice(0, 100), tam: total, creado: ahora() });
            responder(res, 200, { subida: id, tam: total });
        });
    });
}
function leerCuerpo(req) {
    return new Promise((ok, mal) => {
        let total = 0; const partes = [];
        req.on('data', (c) => { total += c.length; if (total > MAX_CUERPO) { mal(new Problema(413, 'Mensaje demasiado grande')); req.destroy(); } else partes.push(c); });
        req.on('end', () => { try { ok(partes.length ? JSON.parse(Buffer.concat(partes).toString('utf8')) : {}); } catch { mal(new Problema(400, 'Datos mal formados')); } });
        req.on('error', mal);
    });
}
function usuarioDelToken(token) {
    if (!token) return null;
    const u = q('SELECT u.* FROM sesiones s JOIN usuarios u ON u.id = s.usuario_id WHERE s.token = ?').get(token) || null;
    return u && u.suspendido ? null : u;   // 🚫 cuenta suspendida por el owner: no puede usar la app
}

const servidor = http.createServer(async (req, res) => {
    const url = new URL(req.url, 'http://x');
    const ip = req.socket.remoteAddress || '';
    try {
        // 🖼️ Fotos: nombre aleatorio largo (imposible de adivinar)
        const foto = url.pathname.match(/^\/fotos\/([A-Za-z0-9_-]+\.(jpg|png|webp))$/);
        if (req.method === 'GET' && foto) {
            const archivo = path.join(FOTOS, foto[1]);
            if (!fs.existsSync(archivo)) return responder(res, 404, { error: 'No existe' });
            res.writeHead(200, { 'Content-Type': foto[2] === 'png' ? 'image/png' : foto[2] === 'webp' ? 'image/webp' : 'image/jpeg', 'Cache-Control': 'public, max-age=31536000' });
            return fs.createReadStream(archivo).pipe(res);
        }
        // 📎 Archivos (videos, audios, documentos): también con nombre aleatorio imposible de adivinar
        const arch = url.pathname.match(/^\/archivos\/([A-Za-z0-9_-]+\.[a-z0-9]{1,8})$/);
        if (req.method === 'GET' && arch) {
            const archivo = path.join(ARCHIVOS, arch[1]);
            if (!fs.existsSync(archivo)) return responder(res, 404, { error: 'No existe' });
            const fila = q('SELECT archivo_mime FROM mensajes WHERE archivo = ?').get(arch[1]);
            res.writeHead(200, { 'Content-Type': fila?.archivo_mime || 'application/octet-stream', 'Content-Length': fs.statSync(archivo).size, 'Cache-Control': 'public, max-age=31536000' });
            return fs.createReadStream(archivo).pipe(res);
        }
        const token = (req.headers.authorization || '').replace(/^Bearer\s+/i, '') || url.searchParams.get('token') || '';
        if (req.method === 'POST' && url.pathname === '/api/subir') {
            const yo = usuarioDelToken(token);
            if (!yo) return responder(res, 401, { error: 'Sesión vencida, vuelve a entrar' });
            return recibirSubida(req, res, url, yo);
        }
        // 📡 Eventos en tiempo real
        if (req.method === 'GET' && url.pathname === '/eventos') {
            const yo = usuarioDelToken(token);
            if (!yo) return responder(res, 401, { error: 'Sesión vencida, vuelve a entrar' });
            // ⚡ Sin esperas: sin retraso de Nagle y sin que el proxy guarde los eventos
            req.socket.setNoDelay(true); req.socket.setKeepAlive(true, 10000);
            res.writeHead(200, { 'Content-Type': 'text/event-stream', 'Cache-Control': 'no-cache, no-transform', Connection: 'keep-alive', 'X-Accel-Buffering': 'no' });
            res.flushHeaders();
            res.write(`data: ${JSON.stringify({ tipo: 'hola' })}\n\n`);
            const llega = !conexiones.has(yo.id);
            if (llega) conexiones.set(yo.id, new Set());
            conexiones.get(yo.id).add(res);
            if (llega) for (const uid of contactosDe(yo.id)) avisar(uid, { tipo: 'presencia', usuario: yo.id, enLinea: true });
            marcarEntregado(yo.id);
            req.on('close', () => {
                const s = conexiones.get(yo.id); s?.delete(res);
                if (s && !s.size) {
                    conexiones.delete(yo.id);
                    const t = ahora();
                    q('UPDATE usuarios SET ultima_vez = ? WHERE id = ?').run(t, yo.id);
                    for (const uid of contactosDe(yo.id)) avisar(uid, { tipo: 'presencia', usuario: yo.id, enLinea: false, ultimaVez: t });
                }
            });
            return;
        }
        for (const r of rutas) {
            if (r.metodo !== req.method) continue;
            const params = url.pathname.match(r.patron);
            if (!params) continue;
            const yo = r.publica ? null : usuarioDelToken(token);
            if (!r.publica && !yo) return responder(res, 401, { error: 'Sesión vencida, vuelve a entrar' });
            const cuerpo = req.method === 'POST' ? await leerCuerpo(req) : {};
            return responder(res, 200, await r.fn({ yo, cuerpo, params, url, ip, token }));
        }
        responder(res, 404, { error: 'No existe' });
    } catch (e) {
        if (e instanceof Problema) return responder(res, e.codigo, { error: e.message });
        console.error('[AsunaChat] Error:', e);
        responder(res, 500, { error: 'Error del servidor' });
    }
});

if (require.main === module) {
    servidor.requestTimeout = 30 * 60 * 1000;   // subidas grandes (videos 4K) con internet lento
    servidor.listen(PUERTO, () => console.log(`💬 AsunaChat escuchando en el puerto ${PUERTO} (datos en ${DATOS})`));
    const apagar = () => { servidor.close(); try { db.close(); } catch {} process.exit(0); };
    process.on('SIGTERM', apagar); process.on('SIGINT', apagar);
}
module.exports = { servidor };

// 🛡️ Estabilidad: un error raro se anota y el servidor sigue vivo (no se cae para todos)
process.on('uncaughtException', e => console.error('⚠️ Error sin atrapar:', e));
process.on('unhandledRejection', e => console.error('⚠️ Promesa sin atrapar:', e));

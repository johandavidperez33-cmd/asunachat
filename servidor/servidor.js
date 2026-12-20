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
CREATE INDEX IF NOT EXISTS idx_mensajes_creado ON mensajes(chat_id, creado, id);
CREATE TABLE IF NOT EXISTS reacciones (
  mensaje_id INTEGER NOT NULL REFERENCES mensajes(id) ON DELETE CASCADE, usuario_id INTEGER NOT NULL, emoji TEXT NOT NULL,
  PRIMARY KEY (mensaje_id, usuario_id));
CREATE TABLE IF NOT EXISTS llamadas (
  id INTEGER PRIMARY KEY, de INTEGER NOT NULL, para INTEGER NOT NULL, video INTEGER NOT NULL DEFAULT 0,
  creado INTEGER NOT NULL, estado TEXT NOT NULL DEFAULT 'sonando', duracion INTEGER NOT NULL DEFAULT 0);
CREATE TABLE IF NOT EXISTS reportes (
  id INTEGER PRIMARY KEY, de INTEGER NOT NULL, tipo TEXT NOT NULL, objetivo INTEGER NOT NULL, motivo TEXT, creado INTEGER NOT NULL);
CREATE TABLE IF NOT EXISTS borrados (
  mensaje_id INTEGER PRIMARY KEY, texto TEXT, foto TEXT, archivo TEXT, archivo_nombre TEXT, archivo_tipo TEXT, archivo_mime TEXT,
  borrado_por INTEGER, borrado_en INTEGER NOT NULL);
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
    ['estados', 'oculto INTEGER NOT NULL DEFAULT 0'],
    // 🏷️ Personas marcadas en el estado (lista de ids en JSON)
    ['estados', 'marcados TEXT'],
    // 🔑 Recuperar la cuenta: correo (opcional) y código de recuperación (guardado cifrado, como la contraseña)
    ['usuarios', 'correo TEXT'], ['usuarios', 'codigo_rec TEXT']]) {
    try { db.exec(`ALTER TABLE ${tabla} ADD COLUMN ${col}`); } catch { /* ya existía */ }
}
// ⚡ Cada consulta se prepara UNA sola vez y se reutiliza (prepararla en cada pedido era lo que más CPU gastaba).
//    Tope de 1.000 por si alguna consulta se arma con texto variable.
const preparadas = new Map();
const q = (sql) => {
    let st = preparadas.get(sql);
    if (!st) { if (preparadas.size >= 1000) preparadas.clear(); st = db.prepare(sql); preparadas.set(sql, st); }
    return st;
};
// 🔎 Índices para búsquedas que antes recorrían la tabla entera (fotos de perfil, archivos, correo al entrar, sesiones, estados)
db.exec(`CREATE INDEX IF NOT EXISTS idx_mensajes_archivo ON mensajes(archivo) WHERE archivo IS NOT NULL;
CREATE INDEX IF NOT EXISTS idx_usuarios_foto ON usuarios(foto) WHERE foto IS NOT NULL;
CREATE INDEX IF NOT EXISTS idx_usuarios_correo ON usuarios(correo) WHERE correo IS NOT NULL;
CREATE INDEX IF NOT EXISTS idx_sesiones_usuario ON sesiones(usuario_id);
CREATE INDEX IF NOT EXISTS idx_estados_usuario ON estados(usuario_id, id);
CREATE INDEX IF NOT EXISTS idx_estados_creado ON estados(creado);
CREATE INDEX IF NOT EXISTS idx_instantaneas_usuario ON instantaneas(usuario_id, id);
CREATE INDEX IF NOT EXISTS idx_instantaneas_creado ON instantaneas(creado);`);
// 🙋 Solicitudes para entrar a grupos que piden aprobación
db.exec('CREATE TABLE IF NOT EXISTS solicitudes (chat_id INTEGER NOT NULL REFERENCES chats(id) ON DELETE CASCADE, usuario_id INTEGER NOT NULL REFERENCES usuarios(id) ON DELETE CASCADE, creado INTEGER NOT NULL, PRIMARY KEY (chat_id, usuario_id))');
// 📱 Un número de teléfono = una sola cuenta (como WhatsApp)
db.exec('CREATE UNIQUE INDEX IF NOT EXISTS usuarios_telefono ON usuarios(telefono) WHERE telefono IS NOT NULL');
// 🔑 Códigos de 6 dígitos enviados al correo para cambiar la contraseña (duran 15 minutos, máx. 5 intentos)
db.exec('CREATE TABLE IF NOT EXISTS recuperaciones (usuario_id INTEGER PRIMARY KEY REFERENCES usuarios(id) ON DELETE CASCADE, codigo TEXT NOT NULL, vence INTEGER NOT NULL, intentos INTEGER NOT NULL DEFAULT 0)');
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
// 🔑 Freno aparte para recuperar la cuenta (10 intentos cada 10 min por IP), así no se mezcla con entrar
const intentosRec = new Map();
function frenadoRec(ip) {
    const t = ahora(), lista = (intentosRec.get(ip) || []).filter(x => t - x < 10 * 60 * 1000);
    intentosRec.set(ip, lista);
    return lista.length >= 10;
}
function anotarIntentoRec(ip) { (intentosRec.get(ip) || intentosRec.set(ip, []).get(ip)).push(ahora()); }
// 🧹 Cada 10 min se olvidan los intentos viejos (antes estas listas crecían sin fin con cada IP nueva)
setInterval(() => {
    const t = ahora();
    for (const m of [intentos, intentosRec]) for (const [ip, lista] of m) if (!lista.some(x => t - x < 10 * 60 * 1000)) m.delete(ip);
}, 10 * 60 * 1000).unref();

// ---------- 📡 Tiempo real ----------
const conexiones = new Map(); // usuario_id -> Set(res)
// ⚡ Los avisos de un mismo momento se juntan y salen en UNA sola escritura por celular
//    (al enviar a un grupo salen "mensaje", "entregado" y "leído" seguidos: antes eran 3 escrituras por miembro).
const porEnviar = new Map();   // res -> texto pendiente
let envioProgramado = false;
// 🐢 Celular que no recibe (internet muerto pero sin cerrar): si se le acumula más de 1 MB, se corta y la app se reconecta sola
const MAX_PENDIENTE = 1024 * 1024;
function vaciarEnvios() {
    envioProgramado = false;
    for (const [res, texto] of porEnviar) {
        if (res.destroyed || res.writableEnded) continue;
        if (res.writableLength > MAX_PENDIENTE) { res.destroy(); continue; }
        res.write(texto);
    }
    porEnviar.clear();
}
function escribirEvento(res, texto) {
    const antes = porEnviar.get(res);
    porEnviar.set(res, antes ? antes + texto : texto);
    if (!envioProgramado) { envioProgramado = true; setImmediate(vaciarEnvios); }
}
const textoEvento = (evento) => `data: ${JSON.stringify(evento)}\n\n`;
function avisarTexto(usuarioId, texto) {
    const s = conexiones.get(usuarioId);
    if (s) for (const res of s) escribirEvento(res, texto);
}
function avisar(usuarioId, evento) {
    if (conexiones.has(usuarioId)) avisarTexto(usuarioId, textoEvento(evento));
}
function avisarChat(chatId, evento) {
    let texto = null;   // el evento se convierte a texto una sola vez para todo el grupo
    for (const { usuario_id } of q('SELECT usuario_id FROM miembros WHERE chat_id = ?').all(chatId))
        if (conexiones.has(usuario_id)) avisarTexto(usuario_id, texto ??= textoEvento(evento));
}
setInterval(() => { for (const s of conexiones.values()) for (const res of s) escribirEvento(res, ': latido\n\n'); }, 10000).unref();

// 🚀 Actualizaciones al instante: el servidor mira cada minuto si GitHub publicó una versión nueva de la app
//    y se lo avisa en ese momento a todos los celulares conectados (ellos la bajan e instalan solos).
let versionApp = 0;
// 📦 Copia del APK en este servidor: los celulares la bajan de aquí (más rápido y estable que GitHub).
// Solo se guarda la última versión, y se borra apenas un celular avisa que ya se actualizó (los demás bajan de GitHub).
const APKS = path.join(DATOS, 'apk');
const GH_APK = 'https://github.com/johandavidperez33-cmd/asunachat/releases/download/apk/';
let apkEnServidor = 0;
async function guardarApks(v) {
    const dir = path.join(APKS, String(v));
    fs.mkdirSync(dir, { recursive: true });
    for (const tipo of ['arm64-v8a', 'armeabi-v7a', 'x86_64', 'x86']) {
        const nombre = `asunachat-${tipo}.apk`, destino = path.join(dir, nombre);
        if (fs.existsSync(destino)) continue;
        const r = await fetch(GH_APK + nombre + '?v=' + v, { signal: AbortSignal.timeout(300000) });
        if (!r.ok) throw new Error('GitHub ' + r.status);
        const tmp = destino + '.tmp';
        await require('stream/promises').pipeline(require('stream').Readable.fromWeb(r.body), fs.createWriteStream(tmp));
        fs.renameSync(tmp, destino);
    }
    apkEnServidor = v;
    for (const d of fs.readdirSync(APKS)) if (d !== String(v)) fs.rmSync(path.join(APKS, d), { recursive: true, force: true });
}
function borrarApks() { apkEnServidor = 0; try { fs.rmSync(APKS, { recursive: true, force: true }); } catch { } }

async function revisarVersionApp() {
    try {
        const r = await fetch('https://github.com/johandavidperez33-cmd/asunachat/releases/download/apk/version.json?t=' + Date.now(), { signal: AbortSignal.timeout(15000) });
        if (!r.ok) return;
        const v = parseInt((await r.json()).version, 10) || 0;
        // Se avisa también en la primera revisión (tras reiniciar el servidor): cada celular ignora lo que no sea más nuevo
        if (v <= versionApp) return;
        versionApp = v;
        // 📦 El APK ya no se copia en este servidor: los celulares lo bajan directo de GitHub (no gasta disco ni internet del VPS)
        borrarApks();
        if (v !== versionApp) return;
        for (const [uid] of conexiones) avisar(uid, { tipo: 'actualizacion', version: v, servidor: apkEnServidor === v });
    } catch { }
}
if (!process.env.SIN_ACTUALIZACIONES) { setTimeout(revisarVersionApp, 5000).unref(); setInterval(revisarVersionApp, 15_000).unref(); }

// ---------- 🧩 Ayudantes ----------
const presenciaActiva = new Map();
const enLinea = (uid) => (presenciaActiva.get(uid) || 0) > Date.now() || uid === IA_ID;
function cambiarPresencia(uid, activa, dura = 35000) {
    const antes = presenciaActiva.has(uid);
    if (activa) presenciaActiva.set(uid, Date.now() + dura);   // (WhatsApp avisa al salir: ahí se pide más tiempo)
    else presenciaActiva.delete(uid);
    if (antes === activa) return;
    const t = ahora();
    if (!activa) q('UPDATE usuarios SET ultima_vez = ? WHERE id = ?').run(t, uid);
    for (const contacto of contactosDe(uid)) avisar(contacto, { tipo: 'presencia', usuario: uid, enLinea: activa, ultimaVez: t });
    require('./whatsapp').presencia(uid, activa);   // 📱 en WhatsApp también (solo con la app abierta; Owner o cuenta de prueba con WhatsApp)
}
setInterval(() => { for (const [uid, vence] of presenciaActiva) if (vence <= Date.now()) cambiarPresencia(uid, false); }, 3000).unref();
// ✔️ El creador de AsunaChat (la primera cuenta que se creó, sin contar a Asuna IA): chulito azul y etiqueta "Creador"
// 👑 Quién es el dueño: 1) el que dejó guardado el bot (su número de Owner), 2) el número de OWNER_TELEFONO,
//    3) la primera cuenta creada. Se recuerda en "ajustes" para que no cambie solo.
db.exec('CREATE TABLE IF NOT EXISTS ajustes (clave TEXT PRIMARY KEY, valor TEXT)');
const ajuste = (k) => q('SELECT valor FROM ajustes WHERE clave = ?').get(k)?.valor;
const guardarAjuste = (k, v) => q('INSERT INTO ajustes (clave, valor) VALUES (?, ?) ON CONFLICT(clave) DO UPDATE SET valor = excluded.valor').run(k, String(v));
let idCreador;
// ♻️ Una sola vez: se borra el dueño que dejó guardado el bot (se la había pasado a otro número).
//    Vuelve el dueño de verdad: el número de OWNER_TELEFONO o la primera cuenta creada.
if (!ajuste('owner_reparado_bot')) {
    q("DELETE FROM ajustes WHERE clave = 'owner_id'").run();
    guardarAjuste('owner_reparado_bot', Date.now());
}
function idDueno() {
    if (idCreador) return idCreador;
    const valido = (id) => id && q("SELECT id FROM usuarios WHERE id = ? AND id <> ? AND usuario <> 'asunaia' AND usuario NOT LIKE 'eliminada_%'").get(id, idBot())?.id;
    const tel = String(process.env.OWNER_TELEFONO || '').replace(/\D/g, '');
    idCreador = valido(parseInt(ajuste('owner_id'), 10))
        || (tel && q('SELECT id FROM usuarios WHERE telefono = ?').get(tel)?.id)
        || q("SELECT MIN(id) id FROM usuarios WHERE id <> ? AND usuario <> 'asunaia' AND usuario NOT LIKE 'eliminada_%'").get(idBot())?.id;
    // 📌 El dueño queda FIJO para siempre: nada del servidor ni del bot lo cambia. Solo a mano con servidor/dueno.js
    if (idCreador && !ajuste('owner_id')) guardarAjuste('owner_id', idCreador);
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
    notaCreado: u.nota && u.nota_creado > Date.now() - DIA ? u.nota_creado : null,
    instantanea: null };   // (el sistema viejo de instantáneas se reemplazó por /api/instantaneas)
const DIA = 24 * 60 * 60 * 1000;
// 📱 Mis datos (incluye MI teléfono; a los demás nunca se les muestra el número de nadie)
const mio = (u) => u && { ...publico(u), telefono: u.telefono || null, correo: u.correo || null, wa_vincular: !!u.wa_vincular && !esCreador(u.id) };   // 📱 el Owner le dio permiso de vincular su WhatsApp
/** Deja el número solo con dígitos y con código de país: "+57 300 123 4567" → "573001234567". */
function telefonoValido(v) {
    const t = String(v ?? '').replace(/[\s\-().]/g, '').replace(/^\+/, '').replace(/^00/, '');
    if (!/^[1-9]\d{7,14}$/.test(t)) falla(400, 'Teléfono: escríbelo con el código de país, ej. +57 300 123 4567');
    return t;
}
const pareceTelefono = (v) => /^\+?[\d\s\-().]{8,20}$/.test(String(v ?? '').trim());

// 🖼️ Guarda una foto que llega en base64 (JPG o PNG, máx. 3 MB) y devuelve su nombre
/** 🎞️ Portada de un video (un cuadro, como WhatsApp) con ffmpeg. Devuelve el nombre de la foto o null. */
function portadaVideo(archUrl) {
    const origen = path.join(ARCHIVOS, path.basename(String(archUrl || '')));
    const sacar = (desde) => new Promise((ok) => {
        try {
            require('child_process').execFile('ffmpeg', ['-v', 'error', ...(desde ? ['-ss', desde] : []), '-i', origen, '-frames:v', '1', '-vf', "scale='min(960,iw)':-2", '-q:v', '4', '-f', 'image2', '-c:v', 'mjpeg', 'pipe:1'],
                { encoding: 'buffer', maxBuffer: 8 * 1024 * 1024, timeout: 20000 }, (e, salida) => ok(!e && salida?.length > 100 ? salida : null));
        } catch { ok(null); }
    });
    if (!fs.existsSync(origen)) return Promise.resolve(null);
    return sacar('0.5').then(b => b || sacar(null)).then(b => { try { return b ? guardarFoto(b.toString('base64')) : null; } catch { return null; } });
}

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
    const deWa = require('./whatsapp').duenoDe(dueno);
    if (deWa) return quien === deWa;   // 📱 estados de WhatsApp: solo el dueño de ese WhatsApp (el Owner o su cuenta de prueba)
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
    if (!sinBloqueo(a, b)) falla(403, 'Existe un bloqueo');
    if (!contactoAutorizado(a, b)) falla(403, 'Primero envía una solicitud de mensaje');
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
// 🏷️ Grupos de WhatsApp: "@92638753640543" se muestra como "@Nombre" (como en WhatsApp)
function conEtiquetas(texto, chatId) {
    if (!texto || !/@(\d{6,}|wa[0-9a-z])/i.test(texto)) return { texto, etiquetas: [] };
    try { return require('./whatsapp').nombrarMenciones(texto, chatId); } catch { return { texto, etiquetas: [] }; }
}
function mensajeParaApp(m) {
    if (!m) return null;
    const eti = m.borrado ? { texto: '', etiquetas: [] } : conEtiquetas(m.texto || '', m.chat_id);
    const u = m.usuario_id ? q('SELECT * FROM usuarios WHERE id = ?').get(m.usuario_id) : null;
    let resp = null;
    if (m.responde_a) {
        const r = q('SELECT m.*, u.nombre FROM mensajes m LEFT JOIN usuarios u ON u.id = m.usuario_id WHERE m.id = ?').get(m.responde_a);
        if (r) resp = { id: r.id, usuario: r.usuario_id || null, nombre: r.nombre || '', texto: r.borrado ? '🚫 Mensaje eliminado' : (conEtiquetas(r.texto, r.chat_id).texto || (r.foto ? (r.sticker ? '🌟 Sticker' : '📷 Foto') : r.archivo ? (r.archivo_tipo === 'voz' ? '🎤 Nota de voz' : '📎 ' + (r.archivo_nombre || 'Archivo')) : '')) };
    }
    return { id: m.id, chat: m.chat_id, de: u && { id: u.id, usuario: u.usuario, nombre: u.nombre, foto: u.foto || null, ...insignias(u.id) },
        editado: m.borrado ? 0 : (m.editado || 0), menciones: !m.borrado && m.menciones ? JSON.parse(m.menciones) : [],
        texto: eti.texto || '', etiquetas: eti.etiquetas, foto: m.borrado ? null : (m.foto || null), borrado: !!m.borrado,
        archivo: (m.archivo && !m.borrado) ? { url: m.archivo, nombre: m.archivo_nombre || 'archivo', mime: m.archivo_mime || '', tipo: m.archivo_tipo || 'documento', tam: m.archivo_tam || 0 } : null,
        responde: resp, sistema: !!m.sistema, sticker: !!m.sticker && !m.borrado, unaVez: !!m.una_vez && !m.borrado, veces: m.borrado ? 0 : (m.una_vez || 0), creado: m.creado, reacciones: reaccionesDe(m.id),
        envio: require('./whatsapp').estadoEnvio(m.id) };   // 📤 WhatsApp: 'enviando' (🕓) o 'error' (⚠️); null = enviado
}
const reaccionesDe = (id) => q('SELECT usuario_id AS usuario, emoji FROM reacciones WHERE mensaje_id = ? ORDER BY rowid').all(id);
// Rachas grupales: día civil de Colombia (UTC-5), sin contar mensajes anteriores a la activación.
db.exec(`CREATE TABLE IF NOT EXISTS racha_config (chat_id INTEGER PRIMARY KEY REFERENCES chats(id) ON DELETE CASCADE, activa INTEGER NOT NULL DEFAULT 1);
CREATE TABLE IF NOT EXISTS racha_dias (chat_id INTEGER NOT NULL REFERENCES chats(id) ON DELETE CASCADE, dia INTEGER NOT NULL, mensajes INTEGER NOT NULL DEFAULT 0, PRIMARY KEY(chat_id,dia));
CREATE TABLE IF NOT EXISTS racha_personas (chat_id INTEGER NOT NULL REFERENCES chats(id) ON DELETE CASCADE, dia INTEGER NOT NULL, usuario INTEGER NOT NULL, ultimo INTEGER NOT NULL, huella TEXT NOT NULL, PRIMARY KEY(chat_id,dia,usuario));`);
const diaRacha = () => Math.floor((ahora() - 5*3600000)/86400000);
function rachaGrupo(id) {
    const activa = q('SELECT activa FROM racha_config WHERE chat_id=?').get(id)?.activa !== 0;
    const dia = diaRacha();
    const dias = q('SELECT d.dia FROM racha_dias d WHERE d.chat_id=? AND d.mensajes>=20 AND (SELECT COUNT(*) FROM racha_personas p WHERE p.chat_id=d.chat_id AND p.dia=d.dia)>=3 ORDER BY d.dia').all(id);
    let record=0, tramo=0, anterior=-2;
    for(const d of dias){ tramo=d.dia===anterior+1?tramo+1:1; record=Math.max(record,tramo); anterior=d.dia; }
    const mensajes=q('SELECT mensajes FROM racha_dias WHERE chat_id=? AND dia=?').get(id,dia)?.mensajes||0;
    const participantes=q('SELECT COUNT(*) n FROM racha_personas WHERE chat_id=? AND dia=?').get(id,dia).n;
    return { activa, dias: activa && anterior>=dia-1?tramo:0, record, mensajes, participantes, meta:20, metaParticipantes:3, cumplida:mensajes>=20&&participantes>=3 };
}
function contarRacha(id,uid,txt,foto,arch) {
    if(!uid || uid===idBot() || q('SELECT tipo FROM chats WHERE id=?').get(id)?.tipo!=='grupo' || q('SELECT activa FROM racha_config WHERE chat_id=?').get(id)?.activa===0) return;
    const dia=diaRacha(), t=ahora(), huella=String(txt||foto||arch?.url||'').trim().toLowerCase();
    if(!huella) return;
    const prev=q('SELECT ultimo,huella FROM racha_personas WHERE chat_id=? AND dia=? AND usuario=?').get(id,dia,uid);
    if(prev && (t-prev.ultimo<3000 || prev.huella===huella)) return;
    q('INSERT INTO racha_personas VALUES(?,?,?,?,?) ON CONFLICT(chat_id,dia,usuario) DO UPDATE SET ultimo=excluded.ultimo,huella=excluded.huella').run(id,dia,uid,t,huella);
    q('INSERT INTO racha_dias VALUES(?,?,1) ON CONFLICT(chat_id,dia) DO UPDATE SET mensajes=mensajes+1').run(id,dia);
}
function guardarMensaje(chatId, usuarioId, texto, foto, sistema = 0, respondeA = null, arch = null, sticker = 0, unaVez = 0) {
    const r = q('INSERT INTO mensajes (chat_id, usuario_id, texto, foto, sistema, responde_a, archivo, archivo_nombre, archivo_mime, archivo_tipo, archivo_tam, sticker, una_vez, creado, menciones) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)')
        .run(chatId, usuarioId, texto, foto, sistema, respondeA, arch?.url ?? null, arch?.nombre ?? null, arch?.mime ?? null, arch?.tipo ?? null, arch?.tam ?? null, sticker, unaVez, ahora(), sistema ? null : menciones(chatId, usuarioId, texto));
    const m = mensajeParaApp(q('SELECT * FROM mensajes WHERE id = ?').get(r.lastInsertRowid));
    if (!sistema) contarRacha(chatId, usuarioId, texto, foto, arch);
    m._grupo = q('SELECT tipo FROM chats WHERE id = ?').get(chatId)?.tipo === 'grupo';
    if (m._grupo) m.racha = rachaGrupo(chatId);
    avisarChat(chatId, { tipo: 'mensaje', mensaje: m });
    // ✓✓ A quien tiene la app conectada el mensaje le llegó en este instante: queda "entregado"
    if (!sistema) {
        const llegaron = q('SELECT usuario_id FROM miembros WHERE chat_id = ? AND usuario_id != ?').all(chatId, usuarioId ?? 0).filter(x => conexiones.has(x.usuario_id));
        const marcar = q('UPDATE miembros SET entregado = MAX(entregado, ?) WHERE chat_id = ? AND usuario_id = ?');
        if (llegaron.length > 1) db.exec('BEGIN');   // una sola escritura al disco para todo el grupo
        try { for (const x of llegaron) marcar.run(m.id, chatId, x.usuario_id); }
        finally { if (llegaron.length > 1) db.exec('COMMIT'); }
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
db.exec('CREATE TABLE IF NOT EXISTS racha_avisos (chat_id INTEGER NOT NULL REFERENCES chats(id) ON DELETE CASCADE, dia INTEGER NOT NULL, PRIMARY KEY(chat_id,dia))');
function avisarRachasPendientes() {
    const hora = new Date(ahora()-5*3600000).getUTCHours();
    if (hora < 22) return;
    const dia = diaRacha();
    const grupos = q('SELECT d.chat_id FROM racha_dias d JOIN chats c ON c.id=d.chat_id LEFT JOIN racha_config rc ON rc.chat_id=c.id WHERE d.dia=? AND d.mensajes>=20 AND c.tipo=? AND COALESCE(rc.activa,1)=1 AND NOT EXISTS (SELECT 1 FROM racha_avisos a WHERE a.chat_id=d.chat_id AND a.dia=?)').all(dia-1,'grupo',dia);
    for (const g of grupos) {
        const r = rachaGrupo(g.chat_id);
        if (!r.activa || r.cumplida || !r.dias) continue;
        const marca = q('INSERT OR IGNORE INTO racha_avisos VALUES(?,?)').run(g.chat_id,dia);
        if (!marca.changes) continue;
        try { avisoSistema(g.chat_id, '🔥 ¡No pierdan su racha! Faltan '+Math.max(0,20-r.mensajes)+' mensajes y '+Math.max(0,3-r.participantes)+' participantes para completar la meta antes de medianoche.'); }
        catch(e) { q('DELETE FROM racha_avisos WHERE chat_id=? AND dia=?').run(g.chat_id,dia); console.error('Aviso de racha:',e.message); }
    }
}
setInterval(() => { try { avisarRachasPendientes(); } catch(e) { console.error('Rachas:',e.message); } },60000).unref();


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
    // Quien acaba de entrar no cuenta para mensajes anteriores a su ingreso.
    const marcas = q(`SELECT MIN(MAX(leido, previo)) l, MIN(MAX(entregado, leido, previo)) e FROM (
        SELECT leido, entregado, CASE WHEN ? = 'grupo' THEN COALESCE((
            SELECT id FROM mensajes WHERE chat_id = mi.chat_id AND creado < mi.unido
            ORDER BY creado DESC, id DESC LIMIT 1), 0) ELSE 0 END previo
        FROM miembros mi WHERE chat_id = ? AND usuario_id != ?)`).get(chat.tipo, chat.id, uid);
    const leidoPorTodos = marcas.l || 0;
    // ✓✓ gris: hasta qué mensaje les llegó a TODOS los demás (leer también cuenta como llegar)
    const entregadoPorTodos = marcas.e || 0;
    const grupo = chat.tipo === 'grupo';
    const ajustes = grupo ? { enviar: chat.aj_enviar || 'todos', editar: chat.aj_editar || 'todos', agregar: chat.aj_agregar || 'admins', aprobar: !!chat.aj_aprobar } : null;
    const solicitudes = grupo && yo?.rol === 'admin' ? q('SELECT COUNT(*) n FROM solicitudes WHERE chat_id = ?').get(chat.id).n : 0;
    return { id: chat.id, tipo: chat.tipo, nombre, foto: chat.tipo === 'privado' ? otro?.foto || null : chat.foto || null,
        otro, miembros: n, rol: yo ? (esAdmin(chat.id, uid) ? 'admin' : yo.rol) : null, ultimo, sinLeer, leidoPorTodos, entregadoPorTodos,
        racha: grupo ? rachaGrupo(chat.id) : null,
        descripcion: grupo ? chat.descripcion || '' : '', ajustes, solicitudes, whatsapp: !!chat.wa_jid };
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
const ruta = (metodo, patron, fn, publica = false) => rutas.push({ metodo, patron: new RegExp('^' + patron + '$'), fn, publica });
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
    const correo = correoValido(cuerpo.correo);   // 📧 obligatorio: sirve para entrar y para recuperar la contraseña
    if (!correo) falla(400, 'Escribe tu correo, ej. nombre@gmail.com');
    if (correo && q('SELECT 1 FROM usuarios WHERE correo = ?').get(correo)) falla(409, 'Ese correo ya tiene una cuenta');
    const r = q('INSERT INTO usuarios (usuario, nombre, clave, creado, telefono, correo) VALUES (?,?,?,?,?,?)').run(usuario, nombre, cifrarClave(clave), ahora(), telefono, correo);
    const token = aleatorio();
    q('INSERT INTO sesiones (token, usuario_id, creado) VALUES (?,?,?)').run(token, r.lastInsertRowid, ahora());
    const codigoRecuperacion = nuevoCodigoRec(r.lastInsertRowid);
    return { token, yo: mio(q('SELECT * FROM usuarios WHERE id = ?').get(r.lastInsertRowid)), codigoRecuperacion };
}, true);

ruta('POST', '/api/entrar', ({ cuerpo, ip }) => {
    if (frenado(ip)) falla(429, 'Demasiados intentos. Espera unos minutos.');
    // Se entra con el usuario, con el número de teléfono o con el correo
    const dato = String(cuerpo.usuario ?? '').trim();
    const u = dato.includes('@')
        ? q('SELECT * FROM usuarios WHERE correo = ?').get(dato.toLowerCase())
        : pareceTelefono(dato)
        ? q('SELECT * FROM usuarios WHERE telefono = ?').get(dato.replace(/\D/g, '').replace(/^00/, ''))
        : q('SELECT * FROM usuarios WHERE usuario = ?').get(dato.toLowerCase());
    if (!u || !claveCorrecta(String(cuerpo.clave ?? ''), u.clave)) { anotarIntento(ip); falla(401, 'Usuario, número, correo o contraseña incorrectos'); }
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
// ---------- 🔑 Recuperar la cuenta (correo + código de recuperación) ----------
/** Código de recuperación: 12 letras/números fáciles de leer, se muestra como "abcd-efgh-jkmn". */
function nuevoCodigoRec(usuarioId) {
    const c = Array.from(crypto.randomBytes(12), b => 'abcdefghjkmnpqrstuvwxyz23456789'[b % 31]).join('');
    q('UPDATE usuarios SET codigo_rec = ? WHERE id = ?').run(cifrarClave(c), usuarioId);
    return c.match(/.{4}/g).join('-');
}
const limpiarCodigo = (v) => String(v ?? '').toLowerCase().replace(/[^a-z0-9]/g, '');
function correoValido(v) {
    const c = String(v ?? '').trim().toLowerCase();
    if (!c) return null;
    if (c.length > 120 || !/^[^\s@]+@[^\s@]+\.[a-z]{2,}$/.test(c)) falla(400, 'Correo no válido, ej. nombre@gmail.com');
    return c;
}
/** Busca la cuenta por usuario, número o correo. */
function cuentaPorDato(v) {
    const dato = String(v ?? '').trim();
    if (dato.includes('@') && !dato.startsWith('@')) return q('SELECT * FROM usuarios WHERE correo = ?').get(dato.toLowerCase());
    return pareceTelefono(dato)
        ? q('SELECT * FROM usuarios WHERE telefono = ?').get(dato.replace(/\D/g, '').replace(/^00/, ''))
        : q('SELECT * FROM usuarios WHERE usuario = ?').get(dato.toLowerCase().replace(/^@/, ''));
}
const ocultarCorreo = (c) => c.replace(/^(.)(.*)(@.*)$/, (_, a, b, d) => a + '*'.repeat(Math.min(b.length, 6)) + d);
const correoListo = () => !!(process.env.SMTP_USUARIO && process.env.SMTP_CLAVE);

/** Envía un correo por SMTP con TLS (por defecto Gmail: smtp.gmail.com:465). Sin paquetes extra. */
function enviarCorreo(para, asunto, cuerpoTexto, adjunto = null) {
    const tls = require('tls');
    const host = process.env.SMTP_HOST || 'smtp.gmail.com', puerto = parseInt(process.env.SMTP_PUERTO, 10) || 465;
    const usuario = process.env.SMTP_USUARIO, clave = process.env.SMTP_CLAVE, de = process.env.SMTP_DE || usuario;
    const b64 = (t) => Buffer.from(t, 'utf8').toString('base64');
    const mensaje = [`From: AsunaChat <${de}>`, `To: <${para}>`, `Subject: =?UTF-8?B?${b64(asunto)}?=`, 'MIME-Version: 1.0',
        `Date: ${new Date().toUTCString()}`,
        ...(adjunto ? (() => {   // 📎 con archivo adjunto (la copia de seguridad)
            const limite = 'asuna' + aleatorio(12);
            return [`Content-Type: multipart/mixed; boundary="${limite}"`, '', `--${limite}`,
                'Content-Type: text/plain; charset=UTF-8', 'Content-Transfer-Encoding: base64', '', b64(cuerpoTexto).replace(/.{76}/g, '$&\r\n'),
                `--${limite}`, `Content-Type: application/octet-stream; name="${adjunto.nombre}"`, 'Content-Transfer-Encoding: base64',
                `Content-Disposition: attachment; filename="${adjunto.nombre}"`, '', adjunto.datos.toString('base64').replace(/.{76}/g, '$&\r\n'), `--${limite}--`];
        })() : ['Content-Type: text/plain; charset=UTF-8', 'Content-Transfer-Encoding: base64', '', b64(cuerpoTexto).replace(/.{76}/g, '$&\r\n')])].join('\r\n');
    const pasos = [null, `EHLO asunachat`, 'AUTH LOGIN', b64(usuario), b64(clave), `MAIL FROM:<${de}>`, `RCPT TO:<${para}>`, 'DATA', mensaje + '\r\n.', 'QUIT'];
    return new Promise((resolver, fallar) => {
        const s = tls.connect(puerto, host, { servername: host });
        s.setTimeout(adjunto ? 120000 : 20000, () => { s.destroy(); fallar(new Error('El correo tardó demasiado')); });
        let paso = 0, buf = '';
        s.on('error', fallar);
        s.on('data', (d) => {
            buf += d.toString();
            const lineas = buf.split('\r\n'); if (lineas.length < 2) return;
            const ultima = lineas[lineas.length - 2];
            if (!/^\d{3} /.test(ultima)) return;   // respuesta de varias líneas sin terminar
            buf = '';
            if (!/^[23]/.test(ultima)) { s.destroy(); return fallar(new Error('SMTP: ' + ultima)); }
            paso++;
            if (paso < pasos.length) s.write(pasos[paso] + '\r\n'); else { s.end(); resolver(); }
        });
    });
}

// Pedir un código al correo. Siempre responde igual (no dice si la cuenta existe).
ruta('POST', '/api/recuperar/pedir', async ({ cuerpo, ip }) => {
    if (frenadoRec(ip)) falla(429, 'Demasiados intentos. Espera unos minutos.');
    anotarIntentoRec(ip);
    const u = cuentaPorDato(cuerpo.dato);
    if (!u || u.suspendido || !u.correo) return { ok: true, correo: null };
    if (!correoListo()) falla(503, 'El envío de correos no está activado todavía. Usa tu código de recuperación.');
    const codigo = String(crypto.randomInt(0, 1000000)).padStart(6, '0');
    q('INSERT INTO recuperaciones (usuario_id, codigo, vence, intentos) VALUES (?,?,?,0) ON CONFLICT(usuario_id) DO UPDATE SET codigo = excluded.codigo, vence = excluded.vence, intentos = 0')
        .run(u.id, cifrarClave(codigo), ahora() + 15 * 60 * 1000);
    try {
        await enviarCorreo(u.correo, `Tu código de AsunaChat: ${codigo}`,
            `Hola ${u.nombre},\n\nTu código para cambiar la contraseña de AsunaChat es:\n\n    ${codigo}\n\nDura 15 minutos. Si no lo pediste, ignora este correo.\n\nUsuario: @${u.usuario}`);
    } catch (e) { console.error('📧 No se pudo enviar el correo:', e.message); falla(502, 'No se pudo enviar el correo. Intenta más tarde.'); }
    return { ok: true, correo: ocultarCorreo(u.correo) };
}, true);

// Cambiar la contraseña con el código del correo (6 dígitos) o con el código de recuperación.
ruta('POST', '/api/recuperar/cambiar', ({ cuerpo, ip }) => {
    if (frenadoRec(ip)) falla(429, 'Demasiados intentos. Espera unos minutos.');
    const clave = String(cuerpo.clave ?? '');
    if (clave.length < 6) falla(400, 'Contraseña: mínimo 6 caracteres');
    const u = cuentaPorDato(cuerpo.dato);
    const codigo = limpiarCodigo(cuerpo.codigo);
    let valido = false, conCodigoRec = false;
    if (u && !u.suspendido) {
        if (/^\d{6}$/.test(codigo)) {
            const r = q('SELECT * FROM recuperaciones WHERE usuario_id = ?').get(u.id);
            if (r && r.vence > ahora() && r.intentos < 5) {
                valido = claveCorrecta(codigo, r.codigo);
                if (valido) q('DELETE FROM recuperaciones WHERE usuario_id = ?').run(u.id);
                else q('UPDATE recuperaciones SET intentos = intentos + 1 WHERE usuario_id = ?').run(u.id);
            }
        } else if (codigo.length === 12 && u.codigo_rec) {
            valido = conCodigoRec = claveCorrecta(codigo, u.codigo_rec);
        }
    }
    if (!valido) { anotarIntentoRec(ip); falla(401, 'Código incorrecto o vencido'); }
    q('UPDATE usuarios SET clave = ? WHERE id = ?').run(cifrarClave(clave), u.id);
    q('DELETE FROM sesiones WHERE usuario_id = ?').run(u.id);   // se cierran las sesiones viejas
    const token = aleatorio();
    q('INSERT INTO sesiones (token, usuario_id, creado) VALUES (?,?,?)').run(token, u.id, ahora());
    // El código de recuperación sirve UNA vez: se entrega uno nuevo
    return { token, yo: mio(q('SELECT * FROM usuarios WHERE id = ?').get(u.id)), ...(conCodigoRec ? { codigoRecuperacion: nuevoCodigoRec(u.id) } : {}) };
}, true);

// Poner o quitar mi correo (pide la contraseña para que nadie lo cambie con el celular prestado)
ruta('POST', '/api/yo/correo', ({ yo, cuerpo }) => {
    if (!claveCorrecta(String(cuerpo.clave ?? ''), yo.clave)) falla(403, 'Contraseña incorrecta');
    const correo = correoValido(cuerpo.correo);
    if (correo && q('SELECT 1 FROM usuarios WHERE correo = ? AND id <> ?').get(correo, yo.id)) falla(409, 'Ese correo ya lo usa otra cuenta');
    q('UPDATE usuarios SET correo = ? WHERE id = ?').run(correo, yo.id);
    return { yo: mio({ ...yo, correo }) };
});
// Sacar un código de recuperación nuevo (el anterior deja de servir)
ruta('POST', '/api/yo/codigo-recuperacion', ({ yo, cuerpo }) => {
    if (!claveCorrecta(String(cuerpo.clave ?? ''), yo.clave)) falla(403, 'Contraseña incorrecta');
    return { codigoRecuperacion: nuevoCodigoRec(yo.id) };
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
        ? q('SELECT * FROM usuarios WHERE telefono = ? AND id != ? AND wa_jid IS NULL').get(t.replace(/\D/g, '').replace(/^00/, ''), yo.id)
        : q('SELECT * FROM usuarios WHERE usuario = ? AND id != ? AND wa_jid IS NULL').get(t.replace(/^@/, ''), yo.id);
    // 🔎 También busca en los mensajes de mis chats (para el buscador de la app)
    const mensajes = q(`SELECT m.* FROM mensajes m JOIN miembros mi ON mi.chat_id = m.chat_id AND mi.usuario_id = ?
        WHERE m.borrado = 0 AND m.texto LIKE ? ORDER BY m.id DESC LIMIT 30`).all(yo.id, `%${t}%`).map(mensajeParaApp);
    return { usuarios: exacto && sinBloqueo(yo.id,exacto.id) ? [contactoAutorizado(yo.id,exacto.id) ? publico(exacto) : {id:exacto.id,nombre:exacto.nombre,usuario:exacto.usuario,foto:null,avatar_protegido:exacto.foto?'/api/avatar-protegido/'+exacto.id:null}] : [], mensajes };
});

ruta('GET', '/api/chats', ({ yo }) => {
    const chats = q('SELECT c.* FROM chats c JOIN miembros m ON m.chat_id = c.id WHERE m.usuario_id = ?').all(yo.id)
        .map(c => chatParaApp(c, yo.id));
    chats.sort((a, b) => (b.ultimo?.creado || 0) - (a.ultimo?.creado || 0));
    return { chats };
});

// Solicitudes privadas: una solicitud inicial por pareja, sin abrir un chat hasta aceptar.
db.exec(`CREATE TABLE IF NOT EXISTS solicitudes_mensaje (
 id INTEGER PRIMARY KEY, de INTEGER NOT NULL REFERENCES usuarios(id) ON DELETE CASCADE,
 para INTEGER NOT NULL REFERENCES usuarios(id) ON DELETE CASCADE, texto TEXT, audio TEXT,
 estado TEXT NOT NULL DEFAULT 'pendiente', creado INTEGER NOT NULL, UNIQUE(de,para));`);
function contactoAutorizado(a,b) {
    return a===b || b===IA_ID || a===IA_ID || b===idBot() || a===idBot() ||
        !!q('SELECT 1 FROM chats WHERE clave_privado=?').get([a,b].sort((x,y)=>x-y).join('-')) ||
        !!q('SELECT 1 FROM contactos WHERE usuario_id=? AND contacto_id=?').get(a,b);
}
function sinBloqueo(a,b) {
    return !q('SELECT 1 FROM bloqueos WHERE (usuario_id=? AND bloqueado_id=?) OR (usuario_id=? AND bloqueado_id=?)').get(a,b,b,a);
}
// 👥 Gente de AsunaChat para «Nuevo mensaje»: búsqueda por nombre o usuario, por páginas (limite/offset).
// No salen cuentas suspendidas, de WhatsApp, ni quien te bloqueó o bloqueaste (filtrado en SQL para que la paginación cuadre).
// "solicitud": 'enviada' si ya le mandaste una, 'recibida' si te mandó una pendiente.
ruta('GET','/api/descubrir',({yo,url})=>{
    const t=String(url.searchParams.get('q')||'').trim().slice(0,60).replace(/[\\%_]/g,c=>'\\'+c);
    const offset=Math.max(0,Math.min(100000,parseInt(url.searchParams.get('offset'),10)||0));
    const limite=Math.max(1,Math.min(50,parseInt(url.searchParams.get('limite'),10)||50));
    const filas=q(`SELECT u.id,u.nombre,u.usuario,u.foto,
        (SELECT CASE WHEN s.de=? THEN 'enviada' ELSE 'recibida' END FROM solicitudes_mensaje s
          WHERE (s.de=? AND s.para=u.id) OR (s.de=u.id AND s.para=? AND s.estado='pendiente') ORDER BY s.de=? DESC LIMIT 1) solicitud
        FROM usuarios u WHERE u.id!=? AND u.wa_jid IS NULL AND COALESCE(u.suspendido,0)=0
        AND (u.nombre LIKE ? ESCAPE '\\' OR u.usuario LIKE ? ESCAPE '\\')
        AND NOT EXISTS (SELECT 1 FROM bloqueos b WHERE (b.usuario_id=? AND b.bloqueado_id=u.id) OR (b.usuario_id=u.id AND b.bloqueado_id=?))
        ORDER BY u.nombre COLLATE NOCASE, u.id LIMIT ? OFFSET ?`)
        .all(yo.id,yo.id,yo.id,yo.id,yo.id,'%'+t+'%','%'+t+'%',yo.id,yo.id,limite+1,offset);
    const mas=filas.length>limite;
    return {mas,usuarios:filas.slice(0,limite).map(u=>{const contacto=contactoAutorizado(yo.id,u.id);return {id:u.id,nombre:u.nombre,usuario:u.usuario,contacto,solicitud:contacto?null:(u.solicitud||null),foto:contacto?u.foto:null,avatar_protegido:!contacto&&u.foto?'/api/avatar-protegido/'+u.id:null};})};
});
// 📇 Agenda del celular: la app manda el SHA-256 de los últimos 10 dígitos de cada número guardado
// (nunca los números) y aquí se responde quiénes de esos tienen cuenta. Límite de consultas para que no se abuse.
const consultasAgenda = new Map();
setInterval(() => { const h = Math.floor(Date.now() / 3600000); for (const [u, c] of consultasAgenda) if (c.hora !== h) consultasAgenda.delete(u); }, 10 * 60 * 1000).unref();
const huellaTelefono = (t) => crypto.createHash('sha256').update(String(t || '').replace(/\D/g, '').slice(-10)).digest('hex');
ruta('POST','/api/agenda',({yo,cuerpo})=>{
    const lista=Array.isArray(cuerpo.huellas)?cuerpo.huellas.slice(0,3000).map(String).filter(h=>/^[0-9a-f]{64}$/.test(h)):[];
    const hora=Math.floor(Date.now()/3600000), c=consultasAgenda.get(yo.id);
    const n=c&&c.hora===hora?c.n+1:1;
    if(n>60) falla(429,'Demasiadas consultas, intenta en un rato');
    consultasAgenda.set(yo.id,{hora,n});
    const pedidas=new Set(lista);
    const usuarios=q('SELECT id,nombre,usuario,foto,telefono FROM usuarios WHERE id!=? AND telefono IS NOT NULL AND wa_jid IS NULL AND COALESCE(suspendido,0)=0 ORDER BY nombre COLLATE NOCASE').all(yo.id)
        .filter(u=>pedidas.has(huellaTelefono(u.telefono))&&sinBloqueo(yo.id,u.id))
        .map(u=>{
            // Si tienes su número guardado en el celular, es tu contacto: le escribes directo, sin solicitud
            q('INSERT OR IGNORE INTO contactos(usuario_id,contacto_id,creado) VALUES(?,?,?)').run(yo.id,u.id,ahora());
            const contacto=true;return {id:u.id,nombre:u.nombre,usuario:u.usuario,huella:huellaTelefono(u.telefono),contacto,foto:contacto?u.foto:null,avatar_protegido:!contacto&&u.foto?'/api/avatar-protegido/'+u.id:null};});
    return {usuarios};
});
ruta('POST','/api/solicitudes-mensaje',({yo,cuerpo})=>{
    const para=Number(cuerpo.para);
    if(!Number.isSafeInteger(para)||para===yo.id||!q('SELECT 1 FROM usuarios WHERE id=?').get(para)) falla(404,'Usuario no encontrado');
    if(!sinBloqueo(yo.id,para)||contactoAutorizado(yo.id,para)) falla(403,'Solicitud no disponible');
    if(q('SELECT 1 FROM solicitudes_mensaje WHERE (de=? AND para=?) OR (de=? AND para=? AND estado=?)').get(yo.id,para,para,yo.id,'pendiente')) falla(409,'Ya existe una solicitud');
    if(q('SELECT COUNT(*) n FROM solicitudes_mensaje WHERE de=? AND creado>?').get(yo.id,ahora()-86400000).n>=10) falla(429,'Límite diario de solicitudes');
    const t=String(cuerpo.texto||'').trim().slice(0,1000);
    if(cuerpo.foto || cuerpo.archivo || cuerpo.foto_subida || cuerpo.archivo_subida || cuerpo.sticker) falla(400,'Solo texto o voz');
    let audio=null;
    if(cuerpo.audio){
        const raw=String(cuerpo.audio);
        if(raw.length>2800000) falla(400,'Audio demasiado largo');
        const bytes=Buffer.from(raw,'base64');
        const mp4=bytes.length>12 && bytes.toString('ascii',4,8)==='ftyp';
        const ogg=bytes.length>4 && bytes.toString('ascii',0,4)==='OggS';
        if(!mp4&&!ogg) falla(400,'Formato de voz no válido');
        audio=JSON.stringify({datos:bytes.toString('base64'),ext:mp4?'m4a':'ogg',mime:mp4?'audio/mp4':'audio/ogg'});
    }
    if(!t&&!audio) falla(400,'Envía texto o voz');
    const id=Number(q('INSERT INTO solicitudes_mensaje(de,para,texto,audio,creado) VALUES(?,?,?,?,?)').run(yo.id,para,t,audio,ahora()).lastInsertRowid);
    avisar(para,{tipo:'solicitud_mensaje',id});
    return {id};
});
ruta('GET','/api/solicitudes-mensaje',({yo})=>({solicitudes:q("SELECT s.id,s.de,s.para,s.texto,s.audio,s.estado,s.creado,u.nombre,u.usuario FROM solicitudes_mensaje s JOIN usuarios u ON u.id=s.de WHERE s.para=? AND s.estado='pendiente' ORDER BY s.id DESC").all(yo.id)}));
ruta('POST','/api/solicitudes-mensaje/(\\d+)/resolver',({yo,params,cuerpo})=>{
    const s=q("SELECT * FROM solicitudes_mensaje WHERE id=? AND para=? AND estado='pendiente'").get(Number(params[1]),yo.id);
    if(!s) falla(404,'Solicitud no disponible');
    if(typeof cuerpo.aceptar!=='boolean') falla(400,'Decisión inválida');
    if(!cuerpo.aceptar){q("UPDATE solicitudes_mensaje SET estado='rechazada', audio=NULL WHERE id=?").run(s.id);return {ok:true};}
    if(!sinBloqueo(s.de,s.para)) falla(403,'Existe un bloqueo');
    const clave=[s.de,s.para].sort((a,b)=>a-b).join('-');
    let chat=q('SELECT * FROM chats WHERE clave_privado=?').get(clave);
    if(!chat){const id=q('INSERT INTO chats(tipo,clave_privado,creado_por,creado) VALUES(?,?,?,?)').run('privado',clave,s.de,ahora()).lastInsertRowid;for(const uid of [s.de,s.para])q('INSERT INTO miembros(chat_id,usuario_id,unido) VALUES(?,?,?)').run(id,uid,ahora());chat=q('SELECT * FROM chats WHERE id=?').get(id);}
    for(const [a,b] of [[s.de,s.para],[s.para,s.de]])q('INSERT OR IGNORE INTO contactos(usuario_id,contacto_id,creado) VALUES(?,?,?)').run(a,b,ahora());
    q("UPDATE solicitudes_mensaje SET estado='aceptada', audio=NULL WHERE id=?").run(s.id);
    let arch=null;
    if(s.audio){const a=JSON.parse(s.audio);const bytes=Buffer.from(a.datos,'base64');const url=aleatorio(18)+'.'+a.ext;fs.writeFileSync(path.join(ARCHIVOS,url),bytes);arch={url,nombre:'Nota de voz.'+a.ext,mime:a.mime,tipo:'voz',tam:bytes.length};}
    guardarMensaje(chat.id,s.de,s.texto,null,0,null,arch);
    return {chat:chatParaApp(chat,yo.id)};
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
    // 👥 Desde un grupo que los dos comparten se puede escribir por privado sin solicitud (como en WhatsApp)
    const desdeGrupo = cuerpo.grupo_id != null;
    // 📱 Persona de WhatsApp: solo su dueño (el Owner o su cuenta de prueba) le escribe, y el chat sale por WhatsApp
    const dueWa = otro.wa_jid ? whatsapp.duenoDe(otro.id) : null;
    if (otro.wa_jid && dueWa !== yo.id) falla(403, 'Esa persona solo está en WhatsApp');
    if (!sinBloqueo(yo.id,otro.id)) falla(403,'No puedes escribirle: hay un bloqueo');
    if (!desdeGrupo && !dueWa && !contactoAutorizado(yo.id,otro.id)) falla(403,'Primero debes enviar una solicitud de mensaje');
    const clave = [yo.id, otro.id].sort((a, b) => a - b).join('-');
    let chat = q('SELECT * FROM chats WHERE clave_privado = ?').get(clave);
    if (!chat) {
        const r = dueWa
            ? q('INSERT INTO chats (tipo, clave_privado, creado_por, creado, wa_jid, wa_dueno) VALUES (?,?,?,?,?,?)').run('privado', clave, yo.id, ahora(), otro.wa_jid, otro.wa_dueno ?? null)
            : q('INSERT INTO chats (tipo, clave_privado, creado_por, creado) VALUES (?,?,?,?)').run('privado', clave, yo.id, ahora());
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
    const gente = q('SELECT u.id, u.usuario, u.nombre, u.foto, u.info, u.ultima_vez, m.rol FROM miembros m JOIN usuarios u ON u.id = m.usuario_id WHERE m.chat_id = ? ORDER BY m.rol, u.nombre')
        .all(chat.id).map(u => ({ ...publico(u), rol: esCreador(u.id) ? 'owner' : u.rol }));
    return { chat: chatParaApp(chat, yo.id), miembros: gente, invitacion: chat.invitacion };
});

ruta('POST', '/api/chats/(\\d+)/racha', ({ yo, params, cuerpo }) => {
    const chat=chatDe(params,yo); soloAdmin(chat,yo);
    if(chat.tipo!=='grupo' || typeof cuerpo.activa!=='boolean') falla(400,'Ajuste de racha inválido');
    q('INSERT INTO racha_config VALUES(?,?) ON CONFLICT(chat_id) DO UPDATE SET activa=excluded.activa').run(chat.id,cuerpo.activa?1:0);
    return { racha: rachaGrupo(chat.id) };
});

// ---------- ✨ Asuna IA dentro de cada chat (solo la ve quien la pide) ----------
/** Los últimos mensajes del chat en texto ("Nombre: mensaje"), sin los de "ver una vez" ni los borrados. */
function textoDelChat(chatId, limite) {
    const filas = q(`SELECT m.texto, m.foto, m.archivo, m.archivo_tipo, m.sistema, m.creado, u.nombre FROM mensajes m LEFT JOIN usuarios u ON u.id = m.usuario_id
        WHERE m.chat_id = ? AND m.borrado = 0 AND m.una_vez = 0 ORDER BY m.id DESC LIMIT ?`).all(chatId, limite).reverse();
    return filas.map(f => {
        const c = f.texto || (f.foto ? '[foto]' : f.archivo ? `[${f.archivo_tipo || 'archivo'}]` : '');
        return { creado: f.creado, linea: f.sistema ? `(${c})` : `${f.nombre || 'Alguien'}: ${c}` };
    }).filter(x => x.linea.trim());
}
const iaChatUltimo = new Map();   // usuario → último pedido (para no gastar la IA sin control)
setInterval(() => { const t = ahora(); for (const [u, h] of iaChatUltimo) if (t - h > 60000) iaChatUltimo.delete(u); }, 10 * 60 * 1000).unref();
ruta('POST', '/api/chats/(\\d+)/ia', async ({ yo, params, cuerpo }) => {
    const chat = chatDe(params, yo);
    const accion = String(cuerpo.accion || '');
    if (!['resumir', 'responder', 'corregir'].includes(accion)) falla(400, 'Acción no válida');
    if (ahora() - (iaChatUltimo.get(yo.id) || 0) < 4000) falla(429, 'Espera unos segundos antes de volver a pedirle a la IA');
    iaChatUltimo.set(yo.id, ahora());
    let pedido;
    if (accion === 'corregir') {
        const t = texto(cuerpo.texto, 1, MAX_TEXTO, 'Texto');
        pedido = `Corrige la ortografía, la puntuación y la redacción de este mensaje sin cambiar su sentido ni su tono. Responde SOLO con el mensaje corregido, sin comillas ni explicaciones:\n\n${t}`;
    } else {
        const lineas = textoDelChat(chat.id, accion === 'resumir' ? 150 : 30).map(x => x.linea).join('\n').slice(-12000);
        if (!lineas) falla(400, 'Este chat todavía no tiene mensajes');
        pedido = accion === 'resumir'
            ? `Haz un resumen corto en español (máximo 8 viñetas con "•") de esta conversación: qué se habló, qué se decidió y qué quedó pendiente. Usa los nombres.\n\n${lineas}`
            : `Yo soy ${yo.nombre}. Sugiere UNA respuesta corta y natural que yo podría enviar ahora en esta conversación, en el mismo tono. Responde SOLO con el mensaje, sin comillas ni explicaciones.\n\n${lineas}`;
    }
    const r = await preguntarIA([{ role: 'user', content: pedido }]).catch(() => null);
    if (!r) falla(503, 'La IA no está disponible ahora. Intenta en un momento.');
    return { texto: String(r).trim().slice(0, MAX_TEXTO) };
});

// 💾 Exportar un chat completo como texto (para guardarlo en el celular o en Drive)
ruta('GET', '/api/chats/(\\d+)/exportar', ({ yo, params }) => {
    const chat = chatDe(params, yo);
    const nombre = chat.tipo === 'grupo' ? (chat.nombre || 'Grupo')
        : (q('SELECT u.nombre FROM miembros mi JOIN usuarios u ON u.id = mi.usuario_id WHERE mi.chat_id = ? AND mi.usuario_id <> ?').get(chat.id, yo.id)?.nombre || 'Chat');
    const fecha = (ms) => new Date(ms).toLocaleString('es-CO', { timeZone: 'America/Bogota', dateStyle: 'short', timeStyle: 'short' });
    const lineas = textoDelChat(chat.id, 50000).map(x => `[${fecha(x.creado)}] ${x.linea}`);
    return { nombre, texto: `💬 AsunaChat — ${nombre}\nExportado el ${fecha(ahora())}\n\n${lineas.join('\n')}\n` };
});

ruta('GET', '/api/chats/(\\d+)/mensajes', ({ yo, params, url }) => {
    const chat = chatDe(params, yo);
    const antes = parseInt(url.searchParams.get('antes'), 10) || 0;
    const despues = parseInt(url.searchParams.get('despues'), 10) || 0;
    if (chat.wa_jid && !antes) whatsapp.suscribir(chat);   // 📱 ver si esa persona está en línea
    let filas;
    if (despues) filas = q('SELECT * FROM mensajes WHERE chat_id = ? AND id > ? ORDER BY id LIMIT 200').all(chat.id, despues);
    else filas = q(`SELECT * FROM mensajes WHERE chat_id = ? ${antes ? 'AND id < ?' : ''} ORDER BY id DESC LIMIT 50`)
        .all(...(antes ? [chat.id, antes] : [chat.id])).reverse();
    // Los grupos también confirman la entrega al recuperar mensajes por HTTP,
    // incluso si el canal de eventos se desconectó. No implica que se hayan leído.
    if (chat.tipo === 'grupo' && !antes && filas.length) {
        const hasta = Math.max(...filas.map(m => m.id));
        const cambio = q('UPDATE miembros SET entregado = MAX(entregado, ?) WHERE chat_id = ? AND usuario_id = ? AND entregado < ?')
            .run(hasta, chat.id, yo.id, hasta);
        if (cambio.changes) avisarChat(chat.id, { tipo: 'entregado', chat: chat.id, usuario: yo.id, hasta });
    }
    const lista = filas.map(mensajeParaApp);
    // 🛡️ Owner: los eliminados se ven con lo que decían (marcados como eliminados), sin tener que tocar "Ver"
    if (esCreador(yo.id)) for (const m of lista) if (m.borrado) {
        const b = q('SELECT * FROM borrados WHERE mensaje_id = ?').get(m.id);
        if (b) m.original = { texto: b.texto || '', foto: b.foto || null,
            archivo: b.archivo ? { url: b.archivo, nombre: b.archivo_nombre || 'archivo', tipo: b.archivo_tipo || 'documento', mime: b.archivo_mime || '' } : null };
    }
    return { mensajes: lista };
});

ruta('POST', '/api/chats/(\\d+)/mensajes', async ({ yo, params, cuerpo }) => {
    const chat = chatDe(params, yo);
    comprobarEnvio(chat, yo);
    if (chat.wa_jid) whatsapp.antesDeEnviar(chat, yo);   // 📱 chat de WhatsApp: ¿está conectado?
    const t = String(cuerpo.texto ?? '').trim().slice(0, MAX_TEXTO);
    if (!t && !cuerpo.foto && !cuerpo.archivo && !cuerpo.foto_subida && !cuerpo.archivo_subida) falla(400, 'El mensaje está vacío');
    // 📤 Fotos y archivos que ya se subieron por /api/subir (sin base64: rápido y sin gastar memoria)
    const fotoSub = cuerpo.foto_subida ? tomarSubida(cuerpo.foto_subida, yo, 'foto') : null;
    const archSub = cuerpo.archivo_subida ? tomarSubida(cuerpo.archivo_subida, yo, 'archivo') : null;
    let foto = fotoSub ? fotoSub.url : (cuerpo.foto ? guardarFoto(cuerpo.foto) : null);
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
    // 🎞️ Video sin portada (el celular no la pudo sacar): la saca el servidor, así se ve como en WhatsApp
    if (!foto && arch?.tipo === 'video') foto = await portadaVideo(arch.url);
    const resp = parseInt(cuerpo.responde_a, 10) || 0;
    const respondeA = resp && q('SELECT id FROM mensajes WHERE id = ? AND chat_id = ?').get(resp, chat.id) ? resp : null;
    const m0 = guardarMensaje(chat.id, yo.id, t, foto, 0, respondeA, arch, cuerpo.sticker && foto ? 1 : 0, (foto || ['video', 'audio', 'voz'].includes(arch?.tipo)) ? Math.min(2, Math.max(0, cuerpo.una_vez === true ? 1 : parseInt(cuerpo.una_vez, 10) || 0)) : 0);
    const m = m0;
    if (chat.wa_jid) whatsapp.reenviar(chat, m);   // 📱 también sale por WhatsApp
    // Enviar también confirma la lectura de los mensajes anteriores.
    q('UPDATE miembros SET leido = ? WHERE chat_id = ? AND usuario_id = ?').run(m.id, chat.id, yo.id);
    avisarChat(chat.id, { tipo: 'leido', chat: chat.id, usuario: yo.id, hasta: m.id });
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
// 🤖 Foto de Asuna IA: el robotín con antenita (servidor/ia.png) si todavía no tiene una; el owner la cambia en su panel
try {
    const ia = q('SELECT foto FROM usuarios WHERE id = ?').get(IA_ID);
    const base = path.join(__dirname, 'ia.png');
    if (!ia.foto && fs.existsSync(base)) {
        const nombre = 'asunaia-' + aleatorio(8) + '.png';
        fs.copyFileSync(base, path.join(FOTOS, nombre));
        q('UPDATE usuarios SET foto = ? WHERE id = ?').run(nombre, IA_ID);
    }
} catch (e) { console.log('Foto de Asuna IA:', e.message); }
// 📦 Un celular ya se actualizó: se borra la copia del APK del servidor (a pedido del dueño)
ruta('POST', '/api/apk/instalada', ({ cuerpo }) => {
    if (Number(cuerpo.version) >= apkEnServidor && apkEnServidor) borrarApks();
    return { ok: true };
});

ruta('POST', '/api/owner/ia/foto', ({ yo, cuerpo }) => {
    soloOwner(yo);
    const antes = q('SELECT foto FROM usuarios WHERE id = ?').get(IA_ID).foto;
    let foto;
    if (cuerpo.foto) foto = guardarFoto(cuerpo.foto);
    else { foto = 'asunaia-' + aleatorio(8) + '.png'; fs.copyFileSync(path.join(__dirname, 'ia.png'), path.join(FOTOS, foto)); }
    q('UPDATE usuarios SET foto = ? WHERE id = ?').run(foto, IA_ID);
    borrarFoto(antes);
    return { ok: true, foto };
});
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
const usuarioBot = () => q('SELECT usuario FROM usuarios WHERE id = ?').get(BOT_ID).usuario;
// El bot se llama "Asuna Bot" (antes salía "Bot Camaleón"); el owner lo puede cambiar en el panel 👑
q("UPDATE usuarios SET nombre = 'Asuna Bot 🤖' WHERE id = ? AND nombre = 'Bot Camaleón 🤖'").run(BOT_ID);
ruta('POST', '/api/owner/bot/nombre', ({ yo, cuerpo }) => {
    soloOwner(yo);
    const nombre = texto(cuerpo.nombre, 1, 40, 'Nombre');
    q('UPDATE usuarios SET nombre = ? WHERE id = ?').run(nombre, BOT_ID);
    return { ok: true, nombre };
});
ruta('POST', '/api/owner/bot/perfil', ({ yo, cuerpo }) => {
    soloOwner(yo);
    const actual = q('SELECT * FROM usuarios WHERE id = ?').get(BOT_ID);
    const nombre = cuerpo.nombre == null ? actual.nombre : texto(cuerpo.nombre, 1, 40, 'Nombre');
    const usuario = cuerpo.usuario == null ? actual.usuario : texto(cuerpo.usuario, 3, 20, 'Usuario').toLowerCase();
    if (usuario !== actual.usuario) {
        if (!/^[a-z0-9_.]+$/.test(usuario) || usuario === 'todos' || usuario.startsWith('eliminada_') || pareceTelefono(usuario) || usuario.endsWith('.')) falla(400, 'Usuario reservado o inválido');
        if (q('SELECT 1 FROM usuarios WHERE usuario = ? AND id <> ?').get(usuario, BOT_ID)) falla(409, 'Ese usuario ya existe');
    }
    const clave = cuerpo.clave == null ? null : String(cuerpo.clave);
    if (clave !== null && (clave.length < 8 || clave.length > 128)) falla(400, 'Contraseña: entre 8 y 128 caracteres');
    const hash = clave === null ? actual.clave : cifrarClave(clave);
    const foto = cuerpo.foto == null ? actual.foto : guardarFoto(cuerpo.foto);
    q('UPDATE usuarios SET nombre=?, usuario=?, clave=?, foto=? WHERE id=?').run(nombre, usuario, hash, foto, BOT_ID);
    return { ok: true, nombre, usuario, foto };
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
    return { vinculado: !!q('SELECT 1 FROM sesiones WHERE usuario_id = ?').get(BOT_ID), conectado: conexiones.has(BOT_ID), usuario: usuarioBot(),
        nombre: q('SELECT nombre FROM usuarios WHERE id = ?').get(BOT_ID)?.nombre, foto: q('SELECT foto FROM usuarios WHERE id = ?').get(BOT_ID)?.foto };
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
    return { token, bot: { id: BOT_ID, usuario: usuarioBot() } };
}, true);
function soloBot(yo) { if (yo.id !== BOT_ID) falla(403, 'Solo para el bot'); }
// 👑 El bot avisa cuál cuenta es la del Owner (por su número de WhatsApp): esa queda con la corona y el chulito
// 🚫 El Owner pidió que el bot NUNCA cambie el dueño de AsunaChat (le pasó la corona a un número extraño).
//    La ruta sigue existiendo para que bots viejos no fallen, pero ya no cambia nada.
//    Para elegir el dueño a mano: node servidor/dueno.js
ruta('POST', '/api/bot/owner', ({ yo }) => {
    soloBot(yo);
    return { ok: true, ignorado: true };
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
    { clave: 'GROQ_API_KEY', url: 'https://api.groq.com/openai/v1/chat/completions', modelo: process.env.GROQ_MODELO || 'llama-3.3-70b-versatile', lista: 'https://api.groq.com/openai/v1/models' },
    { clave: 'GEMINI_API_KEY', gemini: true, modelo: process.env.GEMINI_MODELO || 'gemini-2.5-flash' },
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
            const j = await r.json().catch(() => null);
            const t = j?.candidates?.[0]?.content?.parts?.map(x => x.text).join('').trim();
            if (r.ok && t) return t;
            // 🔁 Google retiró el modelo: se busca el "flash" más nuevo que siga existiendo
            if (r.status === 404 && !p.probando) {
                p.probando = true;
                try {
                    const ids = ((await (await fetch(`https://generativelanguage.googleapis.com/v1beta/models?key=${clave}`, { signal: AbortSignal.timeout(8000) })).json())?.models || [])
                        .filter(m => (m.supportedGenerationMethods || []).includes('generateContent')).map(m => m.name.replace('models/', ''))
                        .filter(i => /flash/.test(i) && !/image|tts|live|audio|thinking|exp/.test(i)).sort().reverse();
                    for (const nuevo of ids) { try { const t2 = await uno({ ...p, modelo: nuevo }, clave, espera); console.log('Asuna IA: Gemini', p.modelo, '→', nuevo); p.modelo = nuevo; return t2; } catch { } }
                } catch { } finally { p.probando = false; }
            }
            console.log('Asuna IA: Gemini', r.status, (j?.error?.message || '').slice(0, 120));
            throw new Error('sin respuesta');
        }
        const r = await fetch(p.url, { method: 'POST', signal: AbortSignal.timeout(espera),
            headers: { 'Content-Type': 'application/json', ...(clave ? { Authorization: `Bearer ${clave}` } : {}) },
            body: JSON.stringify({ model: p.modelo, messages: mensajes, ...(p.openai ? { max_completion_tokens: 900 } : { max_tokens: 900 }) }) });
        const j = await r.json().catch(() => null);
        const t = j?.choices?.[0]?.message?.content?.trim();
        if (r.ok && t) return t;
        // 🔁 El proveedor retiró el modelo: se busca otro que siga existiendo y se reintenta una vez
        // (o el modelo no sirve para chat): se prueba el siguiente de la lista de Groq
        if (p.lista && (r.status === 404 || r.status === 400) && !p.probando) {
            p.probando = true;
            try {
                if (!p.candidatos) {
                    const ids = ((await (await fetch(p.lista, { headers: { Authorization: `Bearer ${clave}` }, signal: AbortSignal.timeout(8000) })).json())?.data || []).map(m => m.id)
                        .filter(i => !/guard|whisper|tts|orpheus|compound|prompt/i.test(i));
                    p.candidatos = ['llama-4-maverick', 'llama-4-scout', 'llama-3.3', 'qwen3', 'kimi', 'llama-3.1-8b', 'gpt-oss-120b', 'gpt-oss']
                        .map(k => ids.find(i => i.includes(k))).filter((v, i, a) => v && a.indexOf(v) === i);
                }
                for (const nuevo of p.candidatos.filter(c => c !== p.modelo)) {
                    try { const t2 = await uno({ ...p, modelo: nuevo, lista: null }, clave, espera); console.log('Asuna IA: modelo', p.modelo, '→', nuevo); p.modelo = nuevo; return t2; } catch { }
                }
            } catch { } finally { p.probando = false; }
        }
        console.log('Asuna IA:', p.url, r.status, (j?.error?.message || '').slice(0, 120));
        throw new Error('sin respuesta');
    };
    // ⚡ Todos los que tienen clave a la vez: gana el primero que conteste (antes iban de uno en uno)
    const conClave = PROVEEDORES_IA.filter(p => p.clave && process.env[p.clave]);
    if (conClave.length) try { return await Promise.any(conClave.map(p => uno(p, process.env[p.clave], 25000))); } catch { /* todos fallaron */ }
    // Respaldo gratis sin clave: dos preguntas a la vez (gana la primera) y un reintento, sin esperas largas
    const gratis = PROVEEDORES_IA.find(p => !p.clave);
    for (let i = 0; i < 2; i++) { try { return await uno(gratis, null, 20000); } catch { /* reintento */ } }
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
        const filas = q('SELECT * FROM mensajes WHERE chat_id = ? AND borrado = 0 ORDER BY id DESC LIMIT 12').all(chatId).reverse();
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
function quitarParticipante(sala, id) {
    sala.gente.delete(id);
    for (const participante of sala.gente.values()) {
        participante.cola = participante.cola?.filter(s => s.de !== id);
    }
}
// Libera también las señales de salas abandonadas sin una petición de salida.
setInterval(() => {
    const limite = Date.now() - 60000;
    for (const [chat, sala] of salasGrupo) {
        for (const [id, participante] of sala.gente) {
            if (participante.ultimo < limite) quitarParticipante(sala, id);
        }
        if (!sala.gente.size) salasGrupo.delete(chat);
    }
}, 30000).unref();

function salaGrupo(chatId, uid) {
    const chat = q("SELECT * FROM chats WHERE id=? AND tipo='grupo'").get(chatId);
    if (!chat || !miembro(chatId, uid)) falla(403, 'No perteneces al grupo');
    let sala = salasGrupo.get(chatId);
    if (sala) {
        for (const [id, t] of sala.gente) if (Date.now()-t.ultimo > 60000 || !miembro(chatId,id)) quitarParticipante(sala,id);
        if (!sala.gente.size) { salasGrupo.delete(chatId); sala = null; }
    }
    return sala;
}
ruta('POST', '/api/grupollamada/unir', ({yo,cuerpo}) => {
    const chatId = Number(cuerpo.chat);
    let sala = salaGrupo(chatId,yo.id);
    if (!sala) {
        sala = {video: !!cuerpo.video, gente: new Map(), secuencia: 0, id: crypto.randomUUID()}; salasGrupo.set(chatId,sala);
        // 📞 Que suene en el celular de los demás miembros (antes nadie se enteraba de la llamada grupal)
        const grupo = q('SELECT nombre FROM chats WHERE id = ?').get(chatId);
        for (const m of q('SELECT usuario_id FROM miembros WHERE chat_id = ? AND usuario_id <> ?').all(chatId, yo.id))
            avisar(m.usuario_id, { tipo: 'grupo_llamada', chat: chatId, video: sala.video, grupo: grupo?.nombre || 'Grupo', de: { id: yo.id, nombre: yo.nombre } });
        guardarMensaje(chatId, yo.id, `${sala.video ? '📹' : '📞'} ${yo.nombre} inició una ${sala.video ? 'videollamada' : 'llamada'} grupal. Toca el botón de llamada para unirte.`, null, 1);
    }
    if (!sala.gente.has(yo.id) && sala.gente.size >= 8) falla(409,'Llamada llena');
    if (cuerpo.video) sala.video = true;   // si alguien entra con video, la llamada pasa a videollamada
    if (sala.gente.has(yo.id)) quitarParticipante(sala, yo.id);
    sala.gente.set(yo.id, {ultimo: Date.now(), cola: cuerpo.confirmar === true ? [] : null});
    return {id:sala.id, video:sala.video, participantes:[...sala.gente.keys()], ice:servidoresICE(yo.id)};
});
ruta('POST', '/api/grupollamada/estado', ({yo,cuerpo}) => {
    const sala = salaGrupo(Number(cuerpo.chat),yo.id);
    if (!sala) return {activa:false};
    const participante = sala.gente.get(yo.id);
    if (cuerpo.id === sala.id && participante) {
        participante.ultimo = Date.now();
        if (participante.cola) {
            const recibido = Number.isSafeInteger(cuerpo.recibido) ? cuerpo.recibido : 0;
            participante.cola = participante.cola.filter(s => s.numero > recibido);
            return {activa:true,id:sala.id,video:sala.video,participantes:[...sala.gente.keys()],senales:participante.cola};
        }
    }
    return {activa:true,id:sala.id,video:sala.video,participantes:[...sala.gente.keys()]};
});
ruta('POST', '/api/grupollamada/senal', ({yo,cuerpo}) => {
    const chat = Number(cuerpo.chat), para = Number(cuerpo.para), sala = salaGrupo(chat,yo.id);
    if (!sala || sala.id !== cuerpo.id || !sala.gente.has(yo.id) || !sala.gente.has(para) || para === yo.id) falla(403,'Participante no disponible');
    if (!cuerpo.datos || JSON.stringify(cuerpo.datos).length > 100000) falla(400,'Señal inválida');
    // Los clientes anteriores siguen recibiendo las señales por SSE.
    const cola = sala.gente.get(para).cola;
    if (cola) {
        if (cola.length >= 256 || JSON.stringify(cola).length > 512000) falla(429,'Demasiadas señales pendientes');
        cola.push({numero: ++sala.secuencia, de:yo.id, datos:cuerpo.datos});
    } else avisar(para,{tipo:'senal_grupo',chat,sala:sala.id,de:yo.id,datos:cuerpo.datos});
    return {ok:true};
});
ruta('POST', '/api/grupollamada/salir', ({yo,cuerpo}) => {
    const chat = Number(cuerpo.chat), sala = salaGrupo(chat,yo.id);
    if (sala && sala.id === cuerpo.id) {
        quitarParticipante(sala, yo.id);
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
    if (!contactoAutorizado(yo.id, para.id)) falla(403, 'Primero debe aceptar tu solicitud');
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
// 📱 WhatsApp vinculado del Owner (como WhatsApp Web): ver servidor/whatsapp.js
const whatsapp = require('./whatsapp');
whatsapp.iniciar({ guardarBorrado, db, avisar, avisarChat, idDueno, cambiarPresencia, enLinea, DATOS, FOTOS, ARCHIVOS, falla, cifrarClave, guardarFoto, portadaVideo, guardarMensaje, mensajeParaApp, reaccionesDe, avisoSistema });
whatsapp.rutas(ruta, soloOwner);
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
// 🐞 Fallos (cierres de golpe) que manda la app; el owner los ve para arreglarlos
db.exec('CREATE TABLE IF NOT EXISTS fallos (id INTEGER PRIMARY KEY, usuario_id INTEGER, texto TEXT NOT NULL, creado INTEGER NOT NULL)');
ruta('POST', '/api/fallos', ({ yo, cuerpo }) => {
    const t = String(cuerpo.texto ?? '').slice(0, 8000);
    if (!t) falla(400, 'Vacío');
    const hoy = q('SELECT COUNT(*) n FROM fallos WHERE usuario_id = ? AND creado > ?').get(yo.id, ahora() - DIA).n;
    if (hoy < 20) q('INSERT INTO fallos (usuario_id, texto, creado) VALUES (?,?,?)').run(yo.id, t, ahora());
    q('DELETE FROM fallos WHERE creado < ?').run(ahora() - 30 * DIA);
    return { ok: true };
});
ruta('GET', '/api/owner/fallos', ({ yo }) => {
    soloOwner(yo);
    return { fallos: q('SELECT f.texto, f.creado, u.usuario FROM fallos f LEFT JOIN usuarios u ON u.id = f.usuario_id ORDER BY f.id DESC LIMIT 40').all() };
});
ruta('GET', '/api/owner/resumen', ({ yo }) => {
    soloOwner(yo);
    const dia = ahora() - DIA;
    return {
        fallos: q('SELECT COUNT(*) n FROM fallos WHERE creado > ?').get(ahora() - 7 * DIA).n,
        usuarios: q('SELECT COUNT(*) n FROM usuarios WHERE wa_jid IS NULL').get().n,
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
    const t = String(url.searchParams.get('q') || '').trim().toLowerCase().replace(/[%_]/g, '').replace(/^@/, '');
    // 👥 Solo cuentas de AsunaChat: las personas de WhatsApp (wa_jid) no son cuentas y antes tapaban a las de verdad
    const filas = t ? q("SELECT * FROM usuarios WHERE wa_jid IS NULL AND (usuario LIKE ? OR nombre LIKE ?) ORDER BY (usuario = ?) DESC, id DESC LIMIT 50").all(`%${t}%`, `%${t}%`, t)
        : q('SELECT * FROM usuarios WHERE wa_jid IS NULL ORDER BY id DESC LIMIT 50').all();
    return { usuarios: filas.map(u => ({ ...publico(u), suspendido: !!u.suspendido, creado: u.creado, wa_vincular: !!u.wa_vincular, whatsapp: !!u.wa_jid,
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
    q(`UPDATE usuarios SET usuario = ?, nombre = 'Cuenta eliminada', clave = ?, foto = NULL, info = NULL, telefono = NULL, correo = NULL, codigo_rec = NULL, suspendido = 1 WHERE id = ?`)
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
// 🛡️ Mensajes eliminados en chats de AsunaChat: el owner los puede revisar 30 días (por si hay reportes).
//    También los que te borran en WhatsApp (ya te habían llegado). Pasados 30 días se borran del todo (texto y archivos).
const DIAS_BORRADOS = 30;
function guardarBorrado(m, quien) {
    if (!m.texto && !m.foto && !m.archivo) return false;
    q('INSERT OR REPLACE INTO borrados (mensaje_id, texto, foto, archivo, archivo_nombre, archivo_tipo, archivo_mime, borrado_por, borrado_en) VALUES (?,?,?,?,?,?,?,?,?)')
        .run(m.id, m.texto || null, m.foto || null, m.archivo || null, m.archivo_nombre || null, m.archivo_tipo || null, m.archivo_mime || null, quien, ahora());
    return true;
}
function limpiarBorrados() {
    for (const b of q('SELECT * FROM borrados WHERE borrado_en < ?').all(ahora() - DIAS_BORRADOS * 86400000)) {
        borrarFoto(b.foto);
        if (b.archivo) fs.rm(path.join(ARCHIVOS, b.archivo), { force: true }, () => {});
        q('DELETE FROM borrados WHERE mensaje_id = ?').run(b.mensaje_id);
    }
}
setInterval(() => { try { limpiarBorrados(); } catch (e) { console.error('Borrados:', e.message); } }, 3600000).unref();

// 💾 Multimedia vieja: las fotos, videos, audios y documentos de los chats de más de 90 días se borran del servidor
//    (el texto del mensaje se queda). Cada celular ya guardó su copia con la calidad original (Ajustes › Almacenamiento).
//    No se tocan stickers, fotos de perfil o de grupo, estados ni canales. Se cambia con DIAS_MULTIMEDIA (0 = nunca).
try { db.exec('ALTER TABLE mensajes ADD COLUMN medio_vencido INTEGER NOT NULL DEFAULT 0'); } catch { /* ya existía */ }
const DIAS_MULTIMEDIA = process.env.DIAS_MULTIMEDIA !== undefined ? parseInt(process.env.DIAS_MULTIMEDIA, 10) || 0 : 90;
function vencerMultimedia() {
    if (DIAS_MULTIMEDIA <= 0) return 0;
    const limite = ahora() - DIAS_MULTIMEDIA * DIA;
    const filas = q(`SELECT id, foto, archivo FROM mensajes WHERE creado < ? AND medio_vencido = 0 AND COALESCE(sticker, 0) = 0
        AND (foto IS NOT NULL OR archivo IS NOT NULL) ORDER BY id LIMIT 2000`).all(limite);
    // ¿Lo sigue usando algo más? (otro mensaje más nuevo, un perfil, un grupo, un estado, un canal)
    const fotoEnUso = (n) => q('SELECT 1 FROM mensajes WHERE foto = ? AND (creado >= ? OR COALESCE(sticker, 0) = 1) LIMIT 1').get(n, limite)
        || q('SELECT 1 FROM usuarios WHERE foto = ? OR instantanea = ? LIMIT 1').get(n, n) || q('SELECT 1 FROM chats WHERE foto = ? LIMIT 1').get(n)
        || q('SELECT 1 FROM estados WHERE foto = ? LIMIT 1').get(n) || q('SELECT 1 FROM instantaneas WHERE foto = ? LIMIT 1').get(n)
        || q('SELECT 1 FROM borrados WHERE foto = ? LIMIT 1').get(n);
    const archivoEnUso = (n) => q('SELECT 1 FROM mensajes WHERE archivo = ? AND creado >= ? LIMIT 1').get(n, limite)
        || q('SELECT 1 FROM borrados WHERE archivo = ? LIMIT 1').get(n);
    const enCanal = (n) => { try { return q('SELECT 1 FROM publicaciones WHERE url = ? LIMIT 1').get(n); } catch { return null; } };
    for (const m of filas) {
        if (m.foto && !fotoEnUso(m.foto) && !enCanal(m.foto)) borrarFoto(m.foto);
        if (m.archivo && !archivoEnUso(m.archivo) && !enCanal(m.archivo)) fs.rm(path.join(ARCHIVOS, m.archivo), { force: true }, () => {});
        q('UPDATE mensajes SET medio_vencido = 1 WHERE id = ?').run(m.id);
    }
    return filas.length;
}
setTimeout(() => { try { vencerMultimedia(); } catch (e) { console.error('Multimedia vieja:', e.message); } }, 60000).unref();
setInterval(() => { try { vencerMultimedia(); } catch (e) { console.error('Multimedia vieja:', e.message); } }, 3600000).unref();
ruta('GET', '/api/owner/borrado/(\\d+)', ({ yo, params }) => {
    soloOwner(yo);
    const b = q('SELECT b.*, u.nombre por FROM borrados b LEFT JOIN usuarios u ON u.id = b.borrado_por WHERE b.mensaje_id = ?').get(parseInt(params[1], 10) || 0);
    if (!b) falla(404, 'Ese mensaje no se guardó (era de antes de esta función o de hace más de 30 días)');
    return { texto: b.texto || '', foto: b.foto || null, borradoPor: b.por || '', borradoEn: b.borrado_en,
        archivo: b.archivo ? { url: b.archivo, nombre: b.archivo_nombre || 'archivo', tipo: b.archivo_tipo || 'documento', mime: b.archivo_mime || '' } : null };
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
    const cambio = q('UPDATE miembros SET leido = ? WHERE chat_id = ? AND usuario_id = ? AND leido < ?').run(ultimo, chat.id, yo.id, ultimo);
    if (chat.wa_jid) whatsapp.leido(chat);   // 📱 en WhatsApp también queda leído
    if (!cambio.changes) return { ok: true };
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
    if (chat.wa_jid) whatsapp.escribiendo(chat);   // 📱 "escribiendo…" también en WhatsApp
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
    whatsapp.editado(m, nuevo);   // 📱 también se edita en WhatsApp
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
    whatsapp.borrado(m);   // 📱 también se borra en WhatsApp (si era mío)
    if (!guardarBorrado(m, yo.id)) {
        borrarFoto(m.foto);
        if (m.archivo) fs.rm(path.join(ARCHIVOS, m.archivo), { force: true }, () => {});
    }
    avisarChat(m.chat_id, { tipo: 'borrado', chat: m.chat_id, id: m.id });
    return { ok: true };
});

// 😍 Reaccionar a un mensaje (el mismo emoji otra vez la quita; uno por persona)
ruta('POST', '/api/mensajes/(\\d+)/reaccion', ({ yo, params, cuerpo }) => {
    const m = q('SELECT * FROM mensajes WHERE id = ?').get(parseInt(params[1], 10) || 0);
    if (!m || !miembro(m.chat_id, yo.id) || m.sistema || m.borrado) falla(404, 'Ese mensaje no existe');
    let entrada = String(cuerpo.emoji ?? '').trim();
    let nueva = false;
    if (cuerpo.foto_subida) {
        const f = tomarSubida(cuerpo.foto_subida, yo, 'foto');
        const a = cuerpo.archivo_subida ? tomarSubida(cuerpo.archivo_subida, yo, 'archivo') : null;
        entrada = 'sticker:local:' + f.url + (a ? '|' + a.url : '');
        nueva = true;
    }
    const personalizado = entrada.match(/^sticker:local:([A-Za-z0-9_-]{1,128}\.(?:jpg|png|webp))(?:\|([A-Za-z0-9_-]{1,128}\.[A-Za-z0-9]{1,8}))?$/);
    if (entrada.startsWith('sticker:local:') && (!personalizado || !fs.existsSync(path.join(FOTOS, personalizado[1])) || (personalizado[2] && !fs.existsSync(path.join(ARCHIVOS, personalizado[2]))))) falla(400, 'Sticker no disponible');
    if (personalizado?.[2] && !nueva) {
        const permitido = q('SELECT 1 FROM mensajes WHERE foto = ? AND archivo = ? AND borrado = 0 AND chat_id IN (SELECT chat_id FROM miembros WHERE usuario_id = ?)').get(personalizado[1], personalizado[2], yo.id)
            || q('SELECT 1 FROM reacciones r JOIN mensajes m ON m.id = r.mensaje_id JOIN miembros b ON b.chat_id = m.chat_id WHERE r.emoji = ? AND b.usuario_id = ? AND m.borrado = 0').get(entrada, yo.id);
        if (!permitido) falla(403, 'Audio del sticker no disponible');
    }
    const emoji = personalizado ? entrada : entrada.slice(0, 16);
    const ya = q('SELECT emoji FROM reacciones WHERE mensaje_id = ? AND usuario_id = ?').get(m.id, yo.id);
    if (!emoji || ya?.emoji === emoji) q('DELETE FROM reacciones WHERE mensaje_id = ? AND usuario_id = ?').run(m.id, yo.id);
    else q('INSERT OR REPLACE INTO reacciones (mensaje_id, usuario_id, emoji) VALUES (?,?,?)').run(m.id, yo.id, emoji);
    const reacciones = reaccionesDe(m.id);
    avisarChat(m.chat_id, { tipo: 'reaccion', chat: m.chat_id, id: m.id, reacciones });
    whatsapp.reaccion(m, q('SELECT emoji FROM reacciones WHERE mensaje_id = ? AND usuario_id = ?').get(m.id, yo.id)?.emoji || '');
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
// 💭 Reaccionar a la nota de otro (como Instagram). Sin "emoji" = solo leer mi reacción; "" = quitarla.
// La reacción va pegada a ESA nota (nota_creado): si el dueño publica otra nota, empieza vacía.
// (19 dic 2026) La app ya llamaba a esta ruta pero no existía en el servidor: salía "No se pudo guardar la reacción".
db.exec('CREATE TABLE IF NOT EXISTS nota_reacciones (dueno_id INTEGER NOT NULL REFERENCES usuarios(id) ON DELETE CASCADE, usuario_id INTEGER NOT NULL REFERENCES usuarios(id) ON DELETE CASCADE, nota_creado INTEGER NOT NULL, reaccion TEXT, creado INTEGER NOT NULL, PRIMARY KEY (dueno_id, usuario_id))');
ruta('POST', '/api/notas/(\\d+)/actividad', ({ yo, params, cuerpo }) => {
    const d = q('SELECT id, nota, nota_creado FROM usuarios WHERE id = ?').get(parseInt(params[1], 10) || 0);
    if (!d || !d.nota || !(d.nota_creado > Date.now() - DIA)) falla(404, 'Esa nota ya no existe');
    if (d.id === yo.id) return { reaccion: null };
    if (!sinBloqueo(yo.id, d.id)) falla(403, 'Existe un bloqueo');
    const fila = q('SELECT reaccion FROM nota_reacciones WHERE dueno_id = ? AND usuario_id = ? AND nota_creado = ?').get(d.id, yo.id, d.nota_creado);
    if (!Object.prototype.hasOwnProperty.call(cuerpo || {}, 'emoji')) return { reaccion: fila?.reaccion || null };
    const emoji = String(cuerpo.emoji ?? '').trim().slice(0, 16);
    if (!emoji) { q('DELETE FROM nota_reacciones WHERE dueno_id = ? AND usuario_id = ?').run(d.id, yo.id); return { reaccion: null }; }
    q('INSERT INTO nota_reacciones (dueno_id, usuario_id, nota_creado, reaccion, creado) VALUES (?,?,?,?,?) ON CONFLICT(dueno_id, usuario_id) DO UPDATE SET nota_creado = excluded.nota_creado, reaccion = excluded.reaccion, creado = excluded.creado')
        .run(d.id, yo.id, d.nota_creado, emoji, ahora());
    return { reaccion: emoji };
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
if (!q('PRAGMA table_info(estados)').all().some(c=>c.name==='video')) db.exec('ALTER TABLE estados ADD COLUMN video TEXT');
ruta('POST', '/api/estados', ({ yo, cuerpo }) => {
    const t = String(cuerpo.texto ?? '').trim();
    if ([...t].length > 300) falla(400,'Máximo 300 caracteres');
    const musica = musicaValida(cuerpo.musica);
    if (!t && !cuerpo.foto && !musica && !cuerpo.video_subida) falla(400, 'El estado está vacío');
    const color = /^#[0-9a-fA-F]{6}$/.test(cuerpo.color || '') ? cuerpo.color : '#1A1A1A';
    const foto = cuerpo.foto ? guardarFoto(cuerpo.foto) : null;
    const video=cuerpo.video_subida ? tomarSubida(cuerpo.video_subida,yo,'archivo').url : null;
    // 🏷️ Marcar personas (como en Instagram): solo gente con la que tengo chat y que puede ver mis estados
    const misContactos = contactosDe(yo.id);
    const marcados = [...new Set((Array.isArray(cuerpo.marcados) ? cuerpo.marcados : []).map(n => parseInt(n, 10)))]
        .filter(n => n && n !== yo.id && misContactos.includes(n) && puedeVerEstados(yo.id, n)).slice(0, 20);
    const r = q('INSERT INTO estados (usuario_id, foto, texto, color, creado, musica, video, marcados) VALUES (?,?,?,?,?,?,?,?)')
        .run(yo.id, foto, t, color, ahora(), musica, video, marcados.length ? JSON.stringify(marcados) : null);
    programarLimpieza();
    for (const uid of misContactos) avisar(uid, { tipo: 'estado', usuario: yo.id });
    // 📢 A cada persona marcada le llega un aviso en el chat privado
    for (const uid of marcados) try {
        const chat = privadoEntre(yo.id, uid);
        guardarMensaje(chat.id, yo.id, `🏷️ Te marcó en su estado ${resumenEstado({ texto: t, foto })}`.trim(), null);
    } catch { }
    // 📱 Si el owner lo pidió en "Mi WhatsApp", sale también como estado de WhatsApp
    if (yo.id === idDueno()) whatsapp.subirEstado({ foto, video, texto: t, color }).catch(() => {});
    return { id: Number(r.lastInsertRowid) };
});
ruta('GET', '/api/estados', ({ yo }) => {
    const desde = ahora() - DIA, gente = [yo.id, ...contactosDe(yo.id).filter(uid => puedeVerEstados(uid, yo.id))];
    // 📱 Estados de WhatsApp de tus contactos (aunque no tengas chat con ellos)
    if (esCreador(yo.id) || whatsapp.tieneWhatsApp(yo.id)) for (const { usuario_id } of q('SELECT DISTINCT e.usuario_id FROM estados e JOIN usuarios u ON u.id = e.usuario_id WHERE u.wa_jid IS NOT NULL AND IFNULL(u.wa_dueno, 0) = ? AND e.creado > ?').all(esCreador(yo.id) ? 0 : yo.id, desde))
        if (!gente.includes(usuario_id)) gente.push(usuario_id);
    const lista = [];
    for (const uid of gente) {
        const est = q('SELECT * FROM estados WHERE usuario_id = ? AND creado > ? ' + (uid === yo.id ? '' : 'AND oculto = 0 ') + 'ORDER BY id').all(uid, desde);
        if (!est.length) continue;
        const u = q('SELECT * FROM usuarios WHERE id = ?').get(uid);
        lista.push({ usuario: publico(u), mio: uid === yo.id, estados: est.map(e => ({
            id: e.id, video:e.video?'/archivos/'+e.video:'', foto: e.foto, texto: e.texto || '', color: e.color, creado: e.creado, musica: leerMusica(e.musica), oculto: !!e.oculto,
            visto: !!q('SELECT 1 FROM vistas WHERE estado_id = ? AND usuario_id = ?').get(e.id, yo.id),
            vistas: uid === yo.id ? q('SELECT u.nombre FROM vistas v JOIN usuarios u ON u.id = v.usuario_id WHERE v.estado_id = ? ORDER BY v.creado DESC').all(e.id).map(v => v.nombre) : undefined,
            // 👁 Quién lo vio, con foto, hora y su reacción (solo para el dueño)
            vistos: uid === yo.id ? q('SELECT u.id, u.nombre, u.foto, v.creado, v.reaccion FROM vistas v JOIN usuarios u ON u.id = v.usuario_id WHERE v.estado_id = ? ORDER BY v.creado DESC').all(e.id)
                .map(v => ({ id: v.id, nombre: v.nombre, foto: v.foto || null, hora: v.creado, reaccion: v.reaccion || null })) : undefined,
            miReaccion: uid !== yo.id ? (q('SELECT reaccion FROM vistas WHERE estado_id = ? AND usuario_id = ?').get(e.id, yo.id)?.reaccion || null) : undefined,
            marcados: leerMarcados(e.marcados),
        })) });
    }
    // Primero los míos, luego los que tienen algo sin ver, luego el resto (lo más nuevo arriba)
    lista.sort((a, b) => (b.mio - a.mio) || (b.estados.some(e => !e.visto) - a.estados.some(e => !e.visto))
        || (b.estados.at(-1).creado - a.estados.at(-1).creado));
    return { estados: lista };
});
// 🏷️ Marcados de un estado: [{ id, nombre }] (los que ya no existen se saltan)
function leerMarcados(json) {
    let ids = []; try { ids = JSON.parse(json || '[]'); } catch { }
    return Array.isArray(ids) ? ids.map(n => q('SELECT id, nombre, usuario FROM usuarios WHERE id = ?').get(n)).filter(Boolean) : [];
}
ruta('POST', '/api/estados/(\\d+)/visto', ({ yo, params }) => {
    const e = q('SELECT * FROM estados WHERE id = ?').get(parseInt(params[1], 10) || 0);
    // 👁 Antes solo valía con gente con chat en común: los estados de WhatsApp (sin chat) nunca quedaban vistos
    if (!e || (e.usuario_id !== yo.id && !puedeVerEstados(e.usuario_id, yo.id))) falla(404, 'Ese estado ya no existe');
    if (e.usuario_id !== yo.id) {
        const r = q('INSERT OR IGNORE INTO vistas (estado_id, usuario_id, creado) VALUES (?,?,?)').run(e.id, yo.id, ahora());
        // 📱 Estado de WhatsApp: en WhatsApp también queda visto (como WhatsApp Web)
        if (r.changes) try { whatsapp.estadoVisto(e); } catch { }
    }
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
    if (!sinBloqueo(yo.id, otro.id) || !contactoAutorizado(yo.id, otro.id)) falla(403, 'Primero debe aceptar tu solicitud');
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
    const texto = cuerpo.texto === undefined ? e.texto : String(cuerpo.texto).trim();
    if ([...texto].length > 300) falla(400, 'Máximo 300 caracteres');
    if (!texto && !e.foto && !e.musica && !e.video) falla(400, 'El estado quedaría vacío');
    const oculto = cuerpo.oculto === undefined ? e.oculto : (cuerpo.oculto ? 1 : 0);
    q('UPDATE estados SET texto = ?, oculto = ? WHERE id = ?').run(texto, oculto, e.id);
    return { ok: true, texto, oculto: !!oculto };
});
ruta('POST', '/api/estados/(\\d+)/borrar', ({ yo, params }) => {
    const e = q('SELECT * FROM estados WHERE id = ? AND usuario_id = ?').get(parseInt(params[1], 10) || 0, yo.id);
    if (!e) falla(404, 'Ese estado no existe');
    q('DELETE FROM estados WHERE id = ?').run(e.id); limpiarInst(e);
    return { ok: true };
});
// ---------- 📸 Instantáneas (como Instagram): foto rápida, sin editar, se borra al verla y dura 24 h ----------
require('./espacios')({db,q,ruta,falla,esAdmin,miembro,avisar,tomarSubida,ahora});
// 🔎 Al conectarse cada celular se buscan sus avisos de canales: con este índice no se recorre la tabla entera
db.exec('CREATE INDEX IF NOT EXISTS idx_avisos_espacio_uid ON avisos_espacio(uid, post)');
if (!q('PRAGMA table_info(instantaneas)').all().some(c=>c.name==='video')) db.exec('ALTER TABLE instantaneas ADD COLUMN video TEXT');
function limpiarInst(i) {
    borrarFoto(i.foto);
    if (i.video) fs.rm(path.join(ARCHIVOS,i.video),{force:true},()=>{});
}
const instParaApp = (i) => ({ video:i.video ? '/archivos/'+i.video : '', id: i.id, foto: i.foto, texto: i.texto || '', creado: i.creado, audiencia: i.audiencia || 'amigos' });
ruta('POST', '/api/instantaneas', ({ yo, cuerpo }) => {
    if (cuerpo.video_subida && !(Number(cuerpo.duracion)>0 && Number(cuerpo.duracion)<=6000)) falla(400,'Máximo 6 segundos');
    const video = cuerpo.video_subida ? tomarSubida(cuerpo.video_subida,yo,'archivo').url : null;
    const foto = video ? '' : cuerpo.foto_subida ? tomarSubida(cuerpo.foto_subida, yo, 'foto').url : guardarFoto(cuerpo.foto);
    const audiencia = cuerpo.audiencia === 'contactos' ? 'contactos' : 'amigos';
    const r = q('INSERT INTO instantaneas (usuario_id, foto, texto, creado, audiencia, video) VALUES (?,?,?,?,?,?)').run(yo.id, foto, String(cuerpo.texto ?? '').trim().slice(0, 80) || null, ahora(), audiencia, video);
    programarLimpieza();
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
    q('DELETE FROM instantaneas WHERE id = ?').run(i.id); limpiarInst(i);
    return { ok: true };
});

// 🗑️ Los estados, instantáneas y sus fotos/videos se borran del servidor a las 24 h exactas.
// Se programa un reloj para el próximo que vence (y uno de respaldo cada minuto), así no quedan archivos de más.
let relojLimpieza = null;
function limpiarVencidos() {
    const limite = ahora() - DIA;
    for (const e of q('SELECT * FROM estados WHERE creado <= ?').all(limite)) { q('DELETE FROM estados WHERE id = ?').run(e.id); limpiarInst(e); }
    for (const u of q('SELECT id, instantanea FROM usuarios WHERE instantanea IS NOT NULL AND instantanea_creado <= ?').all(limite)) {
        q('UPDATE usuarios SET instantanea = NULL WHERE id = ?').run(u.id); borrarFoto(u.instantanea); }
    for (const i of q('SELECT * FROM instantaneas WHERE creado <= ?').all(limite)) { q('DELETE FROM instantaneas WHERE id = ?').run(i.id); limpiarInst(i); }
    programarLimpieza();
}
function programarLimpieza() {
    clearTimeout(relojLimpieza);
    const proximo = Math.min(q('SELECT MIN(creado) m FROM estados').get().m ?? Infinity,
        q('SELECT MIN(creado) m FROM instantaneas').get().m ?? Infinity);
    if (proximo === Infinity) return;
    relojLimpieza = setTimeout(limpiarVencidos, Math.max(0, Math.min(proximo + DIA - ahora() + 50, 2 ** 31 - 1)));
    relojLimpieza.unref();
}
limpiarVencidos();
setInterval(limpiarVencidos, 60 * 1000).unref();

// ---------- 🌐 Servidor HTTP ----------
/** 📤 Manda un archivo del disco; si falla a mitad (se borró, disco), se corta esa respuesta sin tumbar nada. */
function mandarArchivo(res, archivo) {
    require('stream').pipeline(fs.createReadStream(archivo), res, () => {});
}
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
                const cabecera = Buffer.alloc(12);
                const fd = fs.openSync(destino, 'r');
                let leidos;
                try { leidos = fs.readSync(fd, cabecera, 0, 12, 0); } finally { fs.closeSync(fd); }
                const webp = leidos === 12 && cabecera.toString('ascii', 0, 4) === 'RIFF' && cabecera.toString('ascii', 8, 12) === 'WEBP';
                if (!jpg && !png && !webp) { fs.rm(destino, { force: true }, () => {}); return responder(res, 400, { error: 'Solo fotos JPG, PNG o WEBP' }); }
                final = temporal.replace(/\.tmp$/, jpg ? '.jpg' : png ? '.png' : '.webp');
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

/** 📲 Página de invitación (se ve bien al abrir el enlace desde cualquier celular). */
function paginaInvitar(u) {
    const esc = (t) => String(t).replace(/[&<>"']/g, c => ({ '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]));
    const titulo = u ? `${esc(u.nombre)} te invita a AsunaChat` : 'Únete a AsunaChat';
    return `<!DOCTYPE html><html lang="es"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>${titulo}</title><meta property="og:title" content="${titulo}"><meta property="og:description" content="Chatea gratis con tus amigos: mensajes, grupos, llamadas, estados, música e IA.">
<style>body{margin:0;min-height:100vh;display:flex;align-items:center;justify-content:center;background:#0b0b0d;color:#f2f2f5;font-family:system-ui,sans-serif;text-align:center}
.c{max-width:380px;padding:32px 24px}h1{color:#ff4d8d;font-size:28px;margin:0 0 8px}p{color:#a0a0aa;line-height:1.5}
a.b{display:block;margin:24px 0 12px;padding:16px;border-radius:30px;background:#ff4d8d;color:#0b0b0d;font-weight:700;text-decoration:none;font-size:17px}
.u{display:inline-block;margin-top:8px;padding:8px 16px;border:1px solid #333;border-radius:20px;color:#f2f2f5}small{color:#666}</style></head>
<body><div class="c"><div style="font-size:64px">💬</div><h1>${titulo}</h1>
<p>Mensajes, grupos, llamadas, estados, música y Asuna IA. Gratis y sin anuncios.</p>
<a class="b" id="bajar" href="/descargar?abi=arm64-v8a">📲 Descargar AsunaChat</a>
<p><small>¿No se instala? Prueba <a href="/descargar?abi=armeabi-v7a" style="color:#ff4d8d">la versión para celulares de 32 bits</a>
o <a href="/descargar" style="color:#ff4d8d">la que sirve en todos</a> (más pesada).</small></p>
<script>/* Elige el APK más liviano para este celular */
(async()=>{try{const d=navigator.userAgentData&&await navigator.userAgentData.getHighEntropyValues(['architecture','bitness']);
if(!d)return;const x=/x86/.test(d.architecture||''),b32=d.bitness==='32';
document.getElementById('bajar').href='/descargar?abi='+(x?(b32?'x86':'x86_64'):(b32?'armeabi-v7a':'arm64-v8a'));}catch(e){}})();</script>
${u ? `<p>Cuando entres, búscame como:</p><div class="u">@${esc(u.usuario)}</div>` : ''}
<p><small>Para Android. Si el celular pregunta, permite instalar apps de este navegador.</small></p></div></body></html>`;
}

const servidor = http.createServer(async (req, res) => {
    const url = new URL(req.url, 'http://x');
    const ip = req.socket.remoteAddress || '';
    try {
        const avatar = url.pathname.match(/^\/api\/avatar-protegido\/(\d+)$/);
        if(req.method==='GET' && avatar){
            const yo=usuarioDelToken((req.headers.authorization||'').replace(/^Bearer\s+/i,''));
            if(!yo)return responder(res,401,{error:'Sesión requerida'});
            const u=q('SELECT id,foto FROM usuarios WHERE id=?').get(Number(avatar[1]));
            if(!u||!sinBloqueo(yo.id,u.id)||!u.foto||!(/^[A-Za-z0-9_-]+\.(jpg|png|webp)$/).test(u.foto))return responder(res,404,{error:'No disponible'});
            const archivo=path.join(FOTOS,u.foto);
            if(!fs.existsSync(archivo))return responder(res,404,{error:'No disponible'});
            res.writeHead(200,{'Content-Type':u.foto.endsWith('.png')?'image/png':u.foto.endsWith('.webp')?'image/webp':'image/jpeg','Cache-Control':'private, no-store'});
            return mandarArchivo(res, archivo);
        }
        // 🖼️ Fotos: nombre aleatorio largo (imposible de adivinar)
        const foto = url.pathname.match(/^\/fotos\/([A-Za-z0-9_-]+\.(jpg|png|webp))$/);
        if (req.method === 'GET' && foto) {
            const perfil=q('SELECT id FROM usuarios WHERE foto=?').get(foto[1]);
            if(perfil){
                const yo=usuarioDelToken((req.headers.authorization||'').replace(/^Bearer\s+/i,''));
                if(!yo||!sinBloqueo(yo.id,perfil.id)||!contactoAutorizado(yo.id,perfil.id))return responder(res,403,{error:'Foto de perfil protegida'});
            }
            const archivo = path.join(FOTOS, foto[1]);
            if (!fs.existsSync(archivo)) return responder(res, 404, { error: 'Esta foto ya no está en el servidor (tenía más de 90 días)' });
            res.writeHead(200, { 'Content-Type': foto[2] === 'png' ? 'image/png' : foto[2] === 'webp' ? 'image/webp' : 'image/jpeg', 'Cache-Control': perfil ? 'private, no-store' : 'public, max-age=31536000' });
            return mandarArchivo(res, archivo);
        }
        // 📎 Archivos (videos, audios, documentos): también con nombre aleatorio imposible de adivinar
        const arch = url.pathname.match(/^\/archivos\/([A-Za-z0-9_-]+\.[a-z0-9]{1,8})$/);
        if (req.method === 'GET' && arch) {
            const archivo = path.join(ARCHIVOS, arch[1]);
            if (!fs.existsSync(archivo)) return responder(res, 404, { error: 'Este archivo ya no está en el servidor (tenía más de 90 días)' });
            const fila = q('SELECT archivo_mime FROM mensajes WHERE archivo = ?').get(arch[1]);
            res.writeHead(200, { 'Content-Type': fila?.archivo_mime || 'application/octet-stream', 'Content-Length': fs.statSync(archivo).size, 'Cache-Control': 'public, max-age=31536000' });
            return mandarArchivo(res, archivo);
        }
        // 📦 APK de la última versión (con reanudación por partes)
        const apk = url.pathname.match(/^\/apk\/(\d+)\/(asunachat-[a-z0-9_-]+\.apk)$/);
        if (req.method === 'GET' && apk) {
            // Ya no se guarda aquí: se manda a GitHub (mismo archivo, misma versión)
            res.writeHead(302, { Location: GH_APK + apk[2] + '?v=' + apk[1], 'Cache-Control': 'no-store' });
            return res.end();
        }
        const token = (req.headers.authorization || '').replace(/^Bearer\s+/i, '') || url.searchParams.get('token') || '';
        // 📲 Invitar: página pública con botón para descargar la app
        const inv = url.pathname.match(/^\/invitar(?:\/@?([A-Za-z0-9_.]{1,30}))?\/?$/);
        if (req.method === 'GET' && inv) {
            const u = inv[1] ? q("SELECT nombre, usuario FROM usuarios WHERE usuario = ? AND suspendido = 0").get(inv[1].toLowerCase()) : null;
            res.writeHead(200, { 'Content-Type': 'text/html; charset=utf-8', 'Cache-Control': 'no-store' });
            return res.end(paginaInvitar(u));
        }
        if (req.method === 'GET' && url.pathname === '/descargar') {
            // 📦 Un APK por tipo de celular (mucho más liviano); sin tipo, el "universal" que sirve en todos
            const abi = ['arm64-v8a', 'armeabi-v7a', 'x86', 'x86_64'].includes(url.searchParams.get('abi')) ? '-' + url.searchParams.get('abi') : '';
            res.writeHead(302, { Location: `https://github.com/johandavidperez33-cmd/asunachat/releases/download/apk/asunachat${abi}.apk` });
            return res.end();
        }
        // 🎙️ Audio en vivo de una llamada de WhatsApp (solo el owner)
        const waAudio = url.pathname.match(/^\/api\/wa-audio\/([A-Za-z0-9_.:-]{1,80})$/);
        if (waAudio && (req.method === 'GET' || req.method === 'POST')) {
            const yo = usuarioDelToken(token);
            if (!yo || yo.id !== idDueno()) return responder(res, 403, { error: 'Solo el owner' });
            return whatsapp.audioLlamada(req, res, waAudio[1]);
        }
        // 📹 Video en vivo de una videollamada de WhatsApp (solo el owner)
        const waVideo = url.pathname.match(/^\/api\/wa-video\/([A-Za-z0-9_.:-]{1,80})$/);
        if (waVideo && (req.method === 'GET' || req.method === 'POST')) {
            const yo = usuarioDelToken(token);
            if (!yo || yo.id !== idDueno()) return responder(res, 403, { error: 'Solo el owner' });
            return whatsapp.videoLlamada(req, res, waVideo[1]);
        }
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
            // 🔄 Al conectarse, el celular sabe al instante si hay una versión más nueva
            if (versionApp) res.write(`data: ${JSON.stringify({ tipo: 'actualizacion', version: versionApp, servidor: apkEnServidor === versionApp })}\n\n`);
            const llega = !conexiones.has(yo.id);
            if (llega) conexiones.set(yo.id, new Set());
            conexiones.get(yo.id).add(res);

            for(const aviso of q("SELECT e.id,e.nombre,e.tipo seccion,a.post FROM avisos_espacio a JOIN espacios e ON e.id=a.espacio WHERE a.uid=? ORDER BY a.post DESC LIMIT 50").all(yo.id))
                res.write("data: "+JSON.stringify({tipo:"publicacion",...aviso})+"\n\n");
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
    // 🔁 Conexiones con Caddy abiertas más tiempo que las de Caddy (evita errores 502 sueltos al reutilizarlas)
    servidor.keepAliveTimeout = 125 * 1000;
    servidor.headersTimeout = 130 * 1000;
    servidor.listen(PUERTO, () => console.log(`💬 AsunaChat escuchando en el puerto ${PUERTO} (datos en ${DATOS})`));
    const apagar = () => { servidor.close(); try { db.close(); } catch {} process.exit(0); };
    process.on('SIGTERM', apagar); process.on('SIGINT', apagar);
}
module.exports = { servidor, vencerMultimedia };

// 🛡️ Estabilidad: un error raro se anota y el servidor sigue vivo (no se cae para todos)
process.on('uncaughtException', e => console.error('⚠️ Error sin atrapar:', e));
process.on('unhandledRejection', e => console.error('⚠️ Promesa sin atrapar:', e));

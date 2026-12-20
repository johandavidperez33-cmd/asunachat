// 📈 Prueba de carga de AsunaChat: mide cuánta CPU gasta el servidor con mucha gente conectada.
// Arranca el servidor aparte (con datos temporales), crea gente, grupos y mensajes directo en la base,
// abre una conexión de eventos por persona y luego dispara pedidos típicos de la app.
// Uso: node servidor/prueba-carga.js [personas=1000] [pedidos=3000]
//   Con 1 núcleo como el VPS: taskset -c 0 se pone solo al servidor si existe (Linux).
// Muestra, por tipo de pedido: pedidos/seg, tiempo p50/p95 y milisegundos de CPU del servidor por pedido.
const fs = require('fs');
const os = require('os');
const path = require('path');
const http = require('http');
const crypto = require('crypto');
const { spawn, execFileSync } = require('child_process');
const { DatabaseSync } = require('node:sqlite');

const PERSONAS = parseInt(process.argv[2], 10) || 1000;
const PEDIDOS = parseInt(process.argv[3], 10) || 3000;
const GRUPOS = 20, POR_GRUPO = 80, PRIVADOS = 6, HISTORIA = 60000, PARALELO = 25;
const DATOS = fs.mkdtempSync(path.join(os.tmpdir(), 'asunachat-carga-'));
const PUERTO = 18000 + Math.floor(Math.random() * 1000);

let taskset = [];
try { execFileSync('taskset', ['-V'], { stdio: 'ignore' }); taskset = ['taskset', '-c', '0']; } catch { }
const cmd = [...taskset, process.execPath, '--no-warnings', ...(process.env.CARGA_PERFIL ? ['--cpu-prof', '--cpu-prof-dir=' + process.env.CARGA_PERFIL] : []), path.join(__dirname, 'servidor.js')];
const hijo = spawn(cmd[0], cmd.slice(1), { env: { ...process.env, DATOS, PUERTO: String(PUERTO), SIN_ACTUALIZACIONES: '1' }, stdio: ['ignore', 'ignore', 'inherit'] });
// CARGA_PERFIL=carpeta → guarda un perfil de CPU del servidor (.cpuprofile) para ver qué gasta más
const fin = async (cod) => {
    try { hijo.kill(process.env.CARGA_PERFIL ? 'SIGTERM' : 'SIGKILL'); } catch { }
    if (process.env.CARGA_PERFIL) await new Promise(r => hijo.once('exit', r));
    fs.rmSync(DATOS, { recursive: true, force: true }); process.exit(cod);
};
process.on('SIGINT', () => fin(1));

const agente = new http.Agent({ keepAlive: true, maxSockets: PARALELO * 2 });
function pedir(metodo, ruta, token, cuerpo) {
    return new Promise((ok, mal) => {
        const datos = cuerpo ? Buffer.from(JSON.stringify(cuerpo)) : null;
        const r = http.request({ host: '127.0.0.1', port: PUERTO, method: metodo, path: ruta, agent: agente,
            headers: { Authorization: 'Bearer ' + token, ...(datos ? { 'Content-Type': 'application/json', 'Content-Length': datos.length } : {}) } }, (res) => {
            const partes = []; res.on('data', c => partes.push(c)); res.on('end', () => ok({ codigo: res.statusCode, cuerpo: Buffer.concat(partes) }));
        });
        r.on('error', mal); if (datos) r.write(datos); r.end();
    });
}
// CPU del servidor (usuario + sistema) en ms, leída de /proc
const tick = 1000 / (parseInt(execFileSync('getconf', ['CLK_TCK']).toString(), 10) || 100);
function cpuServidor() {
    const c = fs.readFileSync(`/proc/${hijo.pid}/stat`, 'utf8').split(') ')[1].split(' ');
    return (parseInt(c[11], 10) + parseInt(c[12], 10)) * tick;
}
function memServidor() {
    return Math.round(parseInt(fs.readFileSync(`/proc/${hijo.pid}/status`, 'utf8').match(/VmRSS:\s+(\d+)/)[1], 10) / 1024);
}
const esperar = (ms) => new Promise(r => setTimeout(r, ms));

(async () => {
    for (let i = 0; i < 100; i++) { try { if ((await pedir('GET', '/api/salud', '')).codigo === 200) break; } catch { } await esperar(100); }
    // 🌱 Gente, sesiones, grupos, privados y mensajes viejos (directo en la base: registrarse por la API tiene freno)
    const db = new DatabaseSync(path.join(DATOS, 'asunachat.db'));
    db.exec('PRAGMA busy_timeout = 10000');
    const t0 = Date.now();
    db.exec('BEGIN');
    const ins = db.prepare('INSERT INTO usuarios (usuario, nombre, clave, creado, telefono) VALUES (?,?,?,?,?)');
    const ses = db.prepare('INSERT INTO sesiones (token, usuario_id, creado) VALUES (?,?,?)');
    const gente = [];
    for (let i = 0; i < PERSONAS; i++) {
        const id = Number(ins.run('p' + i, 'Persona ' + i, 'x:y', Date.now(), String(573000000000 + i)).lastInsertRowid);
        const token = crypto.randomBytes(18).toString('base64url');
        ses.run(token, id, Date.now());
        gente.push({ id, token, chats: [] });
    }
    const chat = db.prepare('INSERT INTO chats (tipo, nombre, clave_privado, invitacion, creado_por, creado) VALUES (?,?,?,?,?,?)');
    const mie = db.prepare('INSERT OR IGNORE INTO miembros (chat_id, usuario_id, rol, unido) VALUES (?,?,?,?)');
    const msg = db.prepare('INSERT INTO mensajes (chat_id, usuario_id, texto, creado) VALUES (?,?,?,?)');
    const chats = [];
    for (let g = 0; g < GRUPOS; g++) {
        const id = Number(chat.run('grupo', 'Grupo ' + g, null, 'inv' + g, gente[0].id, 1).lastInsertRowid);
        const miembros = [];
        for (let k = 0; k < POR_GRUPO; k++) { const p = gente[(g * 37 + k * 13) % PERSONAS]; if (mie.run(id, p.id, k ? 'miembro' : 'admin', 1).changes) { miembros.push(p); p.chats.push(id); } }
        chats.push({ id, miembros });
    }
    for (const p of gente) for (let k = 1; k <= PRIVADOS; k++) {
        const o = gente[(gente.indexOf(p) + k * 7) % PERSONAS]; if (o === p) continue;
        const clave = [p.id, o.id].sort((a, b) => a - b).join('-');
        if (db.prepare('SELECT 1 FROM chats WHERE clave_privado = ?').get(clave)) continue;
        const id = Number(chat.run('privado', null, clave, null, p.id, 1).lastInsertRowid);
        mie.run(id, p.id, 'miembro', 1); mie.run(id, o.id, 'miembro', 1); p.chats.push(id); o.chats.push(id);
        chats.push({ id, miembros: [p, o] });
    }
    for (let i = 0; i < HISTORIA; i++) { const c = chats[i % chats.length]; msg.run(c.id, c.miembros[i % c.miembros.length].id, 'Mensaje viejo número ' + i + ' con algo de texto', Date.now() - (HISTORIA - i) * 1000); }
    db.exec('COMMIT');
    db.close();
    console.log(`🌱 ${PERSONAS} personas, ${chats.length} chats (${GRUPOS} grupos de ~${POR_GRUPO}), ${HISTORIA} mensajes en ${Date.now() - t0} ms`);

    // 📡 Una conexión de eventos por persona (como la app abierta)
    let eventos = 0;
    const sse = [];
    await Promise.all(gente.map(p => new Promise((ok) => {
        const r = http.get({ host: '127.0.0.1', port: PUERTO, path: '/eventos', headers: { Authorization: 'Bearer ' + p.token } }, (res) => {
            res.on('data', (c) => { for (let i = c.indexOf('data: '); i !== -1; i = c.indexOf('data: ', i + 1)) eventos++; }); ok();
        });
        r.on('error', () => ok()); sse.push(r);
    })));
    await esperar(1500);
    console.log(`📡 ${sse.length} conexiones de eventos abiertas · RAM servidor ${memServidor()} MB`);

    const grupos = chats.slice(0, GRUPOS);
    const casos = {
        'enviar a grupo': (i) => { const c = grupos[i % grupos.length], p = c.miembros[i % c.miembros.length]; return pedir('POST', `/api/chats/${c.id}/mensajes`, p.token, { texto: 'hola grupo ' + i }); },
        'escribiendo': (i) => { const c = grupos[i % grupos.length], p = c.miembros[i % c.miembros.length]; return pedir('POST', `/api/chats/${c.id}/escribiendo`, p.token, {}); },
        'leído': (i) => { const c = grupos[i % grupos.length], p = c.miembros[(i * 3) % c.miembros.length]; return pedir('POST', `/api/chats/${c.id}/leido`, p.token, {}); },
        'lista de chats': (i) => { const p = gente[i % PERSONAS]; return pedir('GET', '/api/chats', p.token); },
        'abrir chat (50 msj)': (i) => { const p = gente[i % PERSONAS]; return pedir('GET', `/api/chats/${p.chats[i % p.chats.length]}/mensajes`, p.token); },
        'presencia': (i) => { const p = gente[i % PERSONAS]; return pedir('POST', '/api/presencia', p.token, { activa: true }); },
    };
    const resumen = [];
    for (const [nombre, fn] of Object.entries(casos)) {
        const n = nombre === 'lista de chats' ? Math.ceil(PEDIDOS / 3) : PEDIDOS;
        const tiempos = []; let errores = 0, sig = 0;
        const ev0 = eventos, cpu0 = cpuServidor(), t = Date.now();
        await Promise.all(Array.from({ length: PARALELO }, async () => {
            while (sig < n) { const i = sig++; const a = process.hrtime.bigint(); try { const r = await fn(i); if (r.codigo !== 200) errores++; } catch { errores++; } tiempos.push(Number(process.hrtime.bigint() - a) / 1e6); }
        }));
        const dur = Date.now() - t; await esperar(300);
        const cpu = cpuServidor() - cpu0; tiempos.sort((a, b) => a - b);
        const fila = { caso: nombre, pedidos: n, 'pedidos/s': Math.round(n / dur * 1000), 'p50 ms': +tiempos[Math.floor(n * 0.5)].toFixed(1), 'p95 ms': +tiempos[Math.floor(n * 0.95)].toFixed(1), 'CPU ms/pedido': +(cpu / n).toFixed(2), eventos: eventos - ev0, errores };
        resumen.push(fila);
    }
    // 💤 Gente conectada sin hacer nada: CPU de los latidos y relojes
    const c0 = cpuServidor(); await esperar(10000); const reposo = cpuServidor() - c0;
    console.table(resumen);
    console.log(`💤 En reposo con ${sse.length} conectados: ${(reposo / 100).toFixed(1)} % de un núcleo · RAM servidor ${memServidor()} MB`);
    if (process.env.CARGA_JSON) fs.writeFileSync(process.env.CARGA_JSON, JSON.stringify({ resumen, reposo: reposo / 100, ram: memServidor() }, null, 1));
    for (const r of sse) r.destroy();
    fin(resumen.some(f => f.errores) ? 1 : 0);
})().catch((e) => { console.error(e); fin(1); });

// 👑 Elegir a mano cuál cuenta es la del Owner (corona, chulito y panel 👑). Se corre en el servidor como root:
//    node /opt/asunachat/servidor/dueno.js              → muestra las primeras cuentas y quién es el Owner ahora
//    node /opt/asunachat/servidor/dueno.js @usuario     → esa cuenta queda como Owner (también sirve el número)
//    Después: systemctl restart asunachat
const path = require('path');
const { DatabaseSync } = require('node:sqlite');
const DATOS = process.env.DATOS || (require('fs').existsSync('/var/lib/asunachat') ? '/var/lib/asunachat' : path.join(__dirname, 'datos'));
const db = new DatabaseSync(path.join(DATOS, 'asunachat.db'));
db.exec('CREATE TABLE IF NOT EXISTS ajustes (clave TEXT PRIMARY KEY, valor TEXT)');
const botId = parseInt(db.prepare("SELECT valor FROM ajustes WHERE clave = 'bot_id'").get()?.valor, 10) || 0;
const actual = db.prepare("SELECT valor FROM ajustes WHERE clave = 'owner_id'").get()?.valor;
const quien = process.argv.slice(2).join(' ').trim().replace(/^@/, '');

// ♻️ Recuperar una cuenta eliminada y dejarla como Owner:  node dueno.js recuperar 3 miusuario miclave123
if (process.argv[2] === 'recuperar') {
    const [, , , idTxt, usuario = '', clave = ''] = process.argv;
    const id = parseInt(String(idTxt).replace('#', ''), 10) || 0;
    const nuevo = usuario.replace(/^@/, '').toLowerCase();
    const cu = db.prepare('SELECT id, usuario FROM usuarios WHERE id = ?').get(id);
    if (!cu) { console.log(`❌ No existe la cuenta #${id}`); process.exit(1); }
    if (!/^[a-z0-9._]{3,20}$/.test(nuevo)) { console.log('❌ Usuario: de 3 a 20 letras, números, punto o guion bajo'); process.exit(1); }
    if (clave.length < 6) { console.log('❌ La clave debe tener al menos 6 caracteres'); process.exit(1); }
    const otro = db.prepare('SELECT id FROM usuarios WHERE LOWER(usuario) = ? AND id <> ?').get(nuevo, id);
    if (otro) { console.log(`❌ El usuario @${nuevo} ya lo tiene la cuenta #${otro.id}`); process.exit(1); }
    const crypto = require('crypto'); const sal = crypto.randomBytes(16);
    const cifrada = sal.toString('hex') + ':' + crypto.scryptSync(clave, sal, 32).toString('hex');
    db.prepare('UPDATE usuarios SET usuario = ?, nombre = ?, clave = ?, suspendido = 0 WHERE id = ?').run(nuevo, nuevo, cifrada, id);
    db.prepare("INSERT INTO ajustes (clave, valor) VALUES ('owner_id', ?) ON CONFLICT(clave) DO UPDATE SET valor = excluded.valor").run(String(id));
    console.log(`✅ Cuenta #${id} recuperada: entra con @${nuevo} y tu clave. Es el Owner. Corre: systemctl restart asunachat`);
    process.exit(0);
}

if (!quien) {
    console.log(`👑 Owner guardado ahora: ${actual ? '#' + actual : '(ninguno: se usa la primera cuenta)'}`);
    for (const u of db.prepare("SELECT id, usuario, nombre, telefono FROM usuarios WHERE usuario <> 'asunaia' AND id <> ? ORDER BY id LIMIT 30").all(botId))
        console.log(`  #${u.id}  @${u.usuario}  ${u.nombre}  ${u.telefono ? '+' + u.telefono : ''}`);
    console.log('\nPara elegir, usa el número de la izquierda: node ' + __filename + ' 5');
    process.exit(0);
}
const num = quien.replace(/\D/g, '');
// Sirve: el número de la lista (#5 o 5), el usuario (sin importar mayúsculas), el nombre o el teléfono
const sel = 'SELECT id, usuario, nombre FROM usuarios WHERE ';
const u = (/^#?\d{1,6}$/.test(quien) ? db.prepare(sel + 'id = ?').get(parseInt(quien.replace('#', ''), 10)) : null)
    || db.prepare(sel + 'LOWER(usuario) = LOWER(?)').get(quien)
    || db.prepare(sel + 'LOWER(TRIM(nombre)) = LOWER(?)').get(quien)
    || (num.length >= 8 ? db.prepare(sel + 'telefono = ? OR telefono LIKE ?').get(num, '%' + num.slice(-10)) : null);
if (!u || u.usuario === 'asunaia' || u.id === botId) { console.log(`❌ No encontré la cuenta "${quien}"`); process.exit(1); }
db.prepare("INSERT INTO ajustes (clave, valor) VALUES ('owner_id', ?) ON CONFLICT(clave) DO UPDATE SET valor = excluded.valor").run(String(u.id));
console.log(`✅ @${u.usuario} (${u.nombre}) ahora es el Owner. Corre: systemctl restart asunachat`);

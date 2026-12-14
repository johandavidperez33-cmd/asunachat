// 👑 Elegir a mano cuál cuenta es la del Owner (corona, chulito y panel 👑). Se corre en el servidor como root:
//    node /opt/asunachat/servidor/dueno.js              → muestra las primeras cuentas y quién es el Owner ahora
//    node /opt/asunachat/servidor/dueno.js @usuario     → esa cuenta queda como Owner (también sirve el número)
//    Después: systemctl restart asunachat
const path = require('path');
const { DatabaseSync } = require('node:sqlite');
const DATOS = process.env.DATOS || (require('fs').existsSync('/var/lib/asunachat') ? '/var/lib/asunachat' : path.join(__dirname, 'datos'));
const db = new DatabaseSync(path.join(DATOS, 'asunachat.db'));
db.exec('CREATE TABLE IF NOT EXISTS ajustes (clave TEXT PRIMARY KEY, valor TEXT)');
const actual = db.prepare("SELECT valor FROM ajustes WHERE clave = 'owner_id'").get()?.valor;
const quien = process.argv.slice(2).join(' ').trim().replace(/^@/, '');

if (!quien) {
    console.log(`👑 Owner guardado ahora: ${actual ? '#' + actual : '(ninguno: se usa la primera cuenta)'}`);
    for (const u of db.prepare("SELECT id, usuario, nombre, telefono FROM usuarios WHERE usuario NOT IN ('asunaia', 'asunabot') ORDER BY id LIMIT 30").all())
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
if (!u || ['asunaia', 'asunabot'].includes(u.usuario)) { console.log(`❌ No encontré la cuenta "${quien}"`); process.exit(1); }
db.prepare("INSERT INTO ajustes (clave, valor) VALUES ('owner_id', ?) ON CONFLICT(clave) DO UPDATE SET valor = excluded.valor").run(String(u.id));
console.log(`✅ @${u.usuario} (${u.nombre}) ahora es el Owner. Corre: systemctl restart asunachat`);

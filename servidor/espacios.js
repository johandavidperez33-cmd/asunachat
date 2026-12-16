// Comunidades y canales públicos. Los permisos de un grupo siguen siendo independientes.
module.exports = function espacios({db,q,ruta,falla,esAdmin,miembro,avisar,tomarSubida,ahora}) {
    db.exec(`
    CREATE TABLE IF NOT EXISTS espacios(id INTEGER PRIMARY KEY, tipo TEXT, nombre TEXT,
        propietario INTEGER REFERENCES usuarios(id) ON DELETE CASCADE);
    CREATE TABLE IF NOT EXISTS seguidores(espacio INTEGER REFERENCES espacios ON DELETE CASCADE,
        uid INTEGER REFERENCES usuarios ON DELETE CASCADE, admin INTEGER DEFAULT 0, PRIMARY KEY(espacio,uid));
    CREATE TABLE IF NOT EXISTS enlaces(espacio INTEGER REFERENCES espacios ON DELETE CASCADE,
        chat INTEGER REFERENCES chats ON DELETE CASCADE, PRIMARY KEY(espacio,chat));
    CREATE TABLE IF NOT EXISTS publicaciones(id INTEGER PRIMARY KEY, espacio INTEGER REFERENCES espacios ON DELETE CASCADE,
        texto TEXT, medio TEXT, url TEXT, creado INTEGER);
    CREATE INDEX IF NOT EXISTS idx_publicaciones ON publicaciones(espacio,id);
    CREATE INDEX IF NOT EXISTS idx_seguidores ON seguidores(uid,espacio);
    CREATE TABLE IF NOT EXISTS avisos_espacio(espacio INTEGER,uid INTEGER,post INTEGER,
        PRIMARY KEY(espacio,uid),FOREIGN KEY(espacio,uid) REFERENCES seguidores(espacio,uid) ON DELETE CASCADE);
    CREATE TABLE IF NOT EXISTS aplausos(post INTEGER REFERENCES publicaciones ON DELETE CASCADE,
        uid INTEGER REFERENCES usuarios ON DELETE CASCADE, emoji TEXT, PRIMARY KEY(post,uid));`);

    db.exec(`CREATE TABLE IF NOT EXISTS preguntas_canal(post INTEGER PRIMARY KEY REFERENCES publicaciones ON DELETE CASCADE);
    CREATE TABLE IF NOT EXISTS respuestas_canal(post INTEGER REFERENCES preguntas_canal ON DELETE CASCADE, uid INTEGER REFERENCES usuarios ON DELETE CASCADE, texto TEXT NOT NULL, PRIMARY KEY(post,uid));`);
    db.exec(`CREATE TABLE IF NOT EXISTS encuestas_canal(post INTEGER PRIMARY KEY REFERENCES publicaciones ON DELETE CASCADE, opciones TEXT NOT NULL, correcta INTEGER NOT NULL DEFAULT -1);
    CREATE TABLE IF NOT EXISTS votos_canal(post INTEGER REFERENCES encuestas_canal ON DELETE CASCADE, uid INTEGER REFERENCES usuarios ON DELETE CASCADE, opcion INTEGER NOT NULL, PRIMARY KEY(post,uid));`);
    const columnas = q('PRAGMA table_info(espacios)').all().map(c=>c.name);
    if(!columnas.includes('foto')) db.exec("ALTER TABLE espacios ADD COLUMN foto TEXT NOT NULL DEFAULT ''");
    if(!columnas.includes('descripcion')) db.exec("ALTER TABLE espacios ADD COLUMN descripcion TEXT NOT NULL DEFAULT ''");

    ruta('GET','/api/espacios',({yo}) => ({
        lista:q(`SELECT e.*, s.admin, (SELECT count(*) FROM seguidores WHERE espacio=e.id) AS total
            FROM espacios e LEFT JOIN seguidores s ON s.espacio=e.id AND s.uid=?
            ORDER BY s.admin DESC,e.id DESC`).all(yo.id)
    }));
    ruta('POST','/api/espacios',({yo,cuerpo:b}) => {
        const uid=yo.id, op=b.op;
        if(op==='crear'){
            const nombre=String(b.nombre||'').trim();
            if(!nombre || nombre.length>60 || !['Red','Difusión'].includes(b.tipo)) falla(400,'Revisa nombre y tipo');
            const descripcion=String(b.descripcion||'').trim();
            if(descripcion.length>500) falla(400,'Descripción demasiado larga');
            const id=q('INSERT INTO espacios(tipo,nombre,propietario,descripcion) VALUES (?,?,?,?)').run(b.tipo,nombre,uid,descripcion).lastInsertRowid;
            q('INSERT INTO seguidores VALUES (?,?,1)').run(id,uid);
            return {id};
        }
        const id=Number(b.id), e=q('SELECT * FROM espacios WHERE id=?').get(id);
        if(!e) falla(404,'Espacio inexistente');
        const s=q('SELECT * FROM seguidores WHERE espacio=? AND uid=?').get(id,uid);
        if(op==='seguir') q('INSERT OR IGNORE INTO seguidores(espacio,uid) VALUES (?,?)').run(id,uid);
        else if(op==='salir' && e.propietario!==uid) q('DELETE FROM seguidores WHERE espacio=? AND uid=?').run(id,uid);
        else if(!s) falla(403,'Únete primero');
        else if(op==='ver'){
            const antes=Number(b.antes)||Number.MAX_SAFE_INTEGER;
            if(!b.antes) q('DELETE FROM avisos_espacio WHERE espacio=? AND uid=?').run(id,uid);
            const posts=q(`SELECT p.*, (SELECT emoji FROM aplausos WHERE post=p.id AND uid=?) AS mia
                FROM publicaciones p WHERE espacio=? AND id<? ORDER BY id DESC LIMIT 30`).all(uid,id,antes);
            for(const p of posts) p.reacciones=q('SELECT emoji,count(*) n FROM aplausos WHERE post=? GROUP BY emoji').all(p.id);
            for(const p of posts) {
                const encuesta=q('SELECT * FROM encuestas_canal WHERE post=?').get(p.id);
                if(encuesta){
                    const voto=q('SELECT opcion FROM votos_canal WHERE post=? AND uid=?').get(p.id,uid);
                    p.encuesta={opciones:JSON.parse(encuesta.opciones), cuestionario:encuesta.correcta>=0, correcta:s.admin||voto?encuesta.correcta:-1, mia:voto?.opcion??-1, votos:q('SELECT opcion,count(*) n FROM votos_canal WHERE post=? GROUP BY opcion').all(p.id)};
                }
                p.pregunta=!!q('SELECT post FROM preguntas_canal WHERE post=?').get(p.id);
                if(p.pregunta){
                    p.miRespuesta=q('SELECT texto FROM respuestas_canal WHERE post=? AND uid=?').get(p.id,uid)?.texto||'';
                    if(s.admin) p.respuestas=q('SELECT r.texto,u.nombre FROM respuestas_canal r JOIN usuarios u ON u.id=r.uid WHERE r.post=?').all(p.id);
                }
            }
            const grupos=q('SELECT c.id,c.nombre,c.invitacion FROM enlaces l JOIN chats c ON c.id=l.chat WHERE espacio=?').all(id)
                .map(g=>({...g,dentro:!!miembro(g.id,uid)}));
            const personas=e.propietario===uid?q('SELECT u.id,u.nombre,s.admin FROM seguidores s JOIN usuarios u ON u.id=s.uid WHERE espacio=? AND uid!=?').all(id,uid):[];
            return {posts,grupos,personas};
        } else if(op==='reaccion'){
            const post=Number(b.post);
            if(!q('SELECT id FROM publicaciones WHERE id=? AND espacio=?').get(post,id)) falla(404,'Publicación inexistente');
            if(!['','❤️','👍','😂','🔥','😮'].includes(b.emoji)) falla(400,'Reacción incorrecta');
            if(b.emoji) q('INSERT OR REPLACE INTO aplausos VALUES (?,?,?)').run(post,uid,b.emoji);
            else q('DELETE FROM aplausos WHERE post=? AND uid=?').run(post,uid);
        } else if(op==='votarCanal'){
            const post=Number(b.post), opcion=Number(b.opcion);
            const encuesta=q('SELECT a.* FROM encuestas_canal a JOIN publicaciones p ON p.id=a.post WHERE a.post=? AND p.espacio=?').get(post,id);
            if(!encuesta||!Number.isInteger(opcion)||opcion<0||opcion>=JSON.parse(encuesta.opciones).length) falla(400,'Voto inválido');
            if(encuesta.correcta>=0) q('INSERT OR IGNORE INTO votos_canal VALUES (?,?,?)').run(post,uid,opcion);
            else q('INSERT OR REPLACE INTO votos_canal VALUES (?,?,?)').run(post,uid,opcion);
        } else if(op==='responderPregunta'){
            const post=Number(b.post), texto=String(b.texto||'').trim();
            if(!texto||texto.length>2000) falla(400,'Revisa la respuesta');
            if(!q('SELECT p.id FROM publicaciones p JOIN preguntas_canal g ON g.post=p.id WHERE p.id=? AND p.espacio=?').get(post,id)) falla(404,'Pregunta inexistente');
            q('INSERT OR REPLACE INTO respuestas_canal(post,uid,texto) VALUES (?,?,?)').run(post,uid,texto);
        } else if(!s.admin) falla(403,'Solo administradores');
        else if(op==='eliminarPublicacion'){
            const post=Number(b.post);
            if(!q('DELETE FROM publicaciones WHERE id=? AND espacio=?').run(post,id).changes) falla(404,'Publicación inexistente');
        } else if(op==='editarPublicacion'){
            const post=Number(b.post), texto=String(b.texto||'').trim();
            if(!texto||texto.length>4000) falla(400,'Revisa el texto');
            if(q('SELECT post FROM encuestas_canal WHERE post=?').get(post)||q('SELECT post FROM preguntas_canal WHERE post=?').get(post)) falla(400,'No se puede modificar una publicación interactiva');
            if(!q('UPDATE publicaciones SET texto=? WHERE id=? AND espacio=?').run(texto,post,id).changes) falla(404,'Publicación inexistente');
        } else if(op==='perfil') {
            const nombre=String(b.nombre??e.nombre).trim(), descripcion=String(b.descripcion??e.descripcion).trim();
            if(!nombre || nombre.length>60 || descripcion.length>500) falla(400,'Revisa nombre y descripción');
            const foto=b.subida?tomarSubida(b.subida,yo,'foto').url:(b.quitarFoto===true?'':e.foto);
            q('UPDATE espacios SET nombre=?,descripcion=?,foto=? WHERE id=?').run(nombre,descripcion,foto,id);
        } else if(op==='admin' && e.propietario===uid && Number(b.uid)!==uid){
            if(!q('UPDATE seguidores SET admin=? WHERE espacio=? AND uid=?').run(b.admin===true?1:0,id,Number(b.uid)).changes) falla(404,'Seguidor inexistente');
        } else if(op==='vincular' && e.tipo==='Red'){
            const chat=Number(b.chat);
            if(!esAdmin(chat,uid)||!q("SELECT id FROM chats WHERE id=? AND tipo='grupo'").get(chat)) falla(403,'Debes administrar el grupo');
            q('INSERT OR IGNORE INTO enlaces VALUES (?,?)').run(id,chat);
        } else if(op==='quitar' && e.tipo==='Red'){
            q('DELETE FROM enlaces WHERE espacio=? AND chat=?').run(id,Number(b.chat));
        } else if(op==='publicar'){
            const texto=String(b.texto||'').trim(), medio=b.medio||'';
            if((!texto&&!medio)||texto.length>4000||!['','foto','video','audio'].includes(medio)) falla(400,'Revisa la publicación');
            let opciones=null, correcta=-1;
            if(b.opciones!==undefined){
                if(e.tipo!=='Difusión'||medio||!texto||!Array.isArray(b.opciones)) falla(400,'Encuesta inválida');
                opciones=b.opciones.map(x=>String(x).trim());
                correcta=b.correcta===undefined?-1:Number(b.correcta);
                if(opciones.length<2||opciones.length>12||opciones.some(x=>!x||x.length>200)||new Set(opciones).size!==opciones.length||!Number.isInteger(correcta)||correcta< -1||correcta>=opciones.length) falla(400,'Revisa las opciones');
            }
            const archivo=medio?tomarSubida(b.subida,yo,medio==='foto'?'foto':'archivo'):null;
            const post=q('INSERT INTO publicaciones(espacio,texto,medio,url,creado) VALUES (?,?,?,?,?)').run(id,texto,medio,archivo?.url||'',ahora()).lastInsertRowid;
            if(opciones) q('INSERT INTO encuestas_canal VALUES (?,?,?)').run(post,JSON.stringify(opciones),correcta);
            if(b.pregunta===true && e.tipo==='Difusión' && texto && !medio) q('INSERT INTO preguntas_canal(post) VALUES (?)').run(post);
            q('INSERT OR REPLACE INTO avisos_espacio SELECT espacio,uid,? FROM seguidores WHERE espacio=? AND uid!=?').run(post,id,uid);
            for(const f of q('SELECT uid FROM seguidores WHERE espacio=? AND uid!=?').all(id,uid))
                avisar(f.uid,{tipo:'publicacion',id,post,nombre:e.nombre,seccion:e.tipo});
            return {post};
        } else falla(403,'Acción no permitida');
        return {ok:true};
    });
};

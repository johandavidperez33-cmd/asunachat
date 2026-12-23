// 🧪 Prueba del servidor de AsunaChat: arranca un servidor con datos temporales y simula 3 personas.
// Uso: node servidor/prueba.js   (termina con 🟢 o 🔴)
const fs = require('fs');
const os = require('os');
const path = require('path');
process.env.DATOS = fs.mkdtempSync(path.join(os.tmpdir(), 'asunachat-'));
process.env.PUERTO = '0';
const { servidor } = require('./servidor');

let fallos = 0, ok = 0;
const revisar = (cond, que) => { if (cond) ok++; else { fallos++; console.log('❌ ' + que); } };

servidor.listen(0, async () => {
    const base = `http://127.0.0.1:${servidor.address().port}`;
    const api = async (metodo, ruta, cuerpo, token) => {
        const r = await fetch(base + ruta, { method: metodo, headers: { 'Content-Type': 'application/json', ...(token ? { Authorization: 'Bearer ' + token } : {}) },
            body: cuerpo ? JSON.stringify(cuerpo) : undefined, signal: AbortSignal.timeout(5000) });
        return { codigo: r.status, ...(await r.json()) };
    };
    try {
        // Cuentas
        const a = await api('POST', '/api/registro', { usuario: 'ana', nombre: 'Ana', clave: 'secreta1', telefono: '+57 300 111 1111', correo: 'ana@prueba.com' });
        const b = await api('POST', '/api/registro', { usuario: 'beto', nombre: 'Beto', clave: 'secreta2', telefono: '573002222222', correo: 'beto@prueba.com' });
        const c = await api('POST', '/api/registro', { usuario: 'caro', nombre: 'Caro', clave: 'secreta3', telefono: '573003333333', correo: 'caro@prueba.com' });
        revisar(a.token && b.token && c.token, 'registro de 3 personas');
        // 📇 Agenda: Caro tiene guardado a Beto (sin el +57): lo encuentra, queda como contacto y le escribe directo
        const huella = (t) => require('crypto').createHash('sha256').update(t).digest('hex');
        const ag = await api('POST', '/api/agenda', { huellas: [huella('3002222222'), huella('3119999999')] }, c.token);
        revisar(ag.usuarios?.length === 1 && ag.usuarios[0].usuario === 'beto' && ag.usuarios[0].contacto === true, 'agenda: encuentra solo a quien tienes guardado');
        revisar((await api('GET', '/api/contactos', null, c.token)).contactos?.some(x => x.usuario === 'beto'), 'agenda: queda como contacto (le escribe directo, sin solicitud)');
        await api('POST', '/api/contactos/' + ag.usuarios?.[0]?.id + '/borrar', {}, c.token);   // se deja como estaba para las demás pruebas
        revisar((await api('POST', '/api/agenda', { huellas: 'basura' }, c.token)).usuarios?.length === 0, 'agenda: datos malos no explotan');
        // 👥 «Nuevo mensaje»: toda la gente, por páginas, con estado de solicitud; sin bloqueos
        {
            const todos = await api('GET', '/api/descubrir', null, b.token);
            revisar(todos.usuarios?.some(u => u.usuario === 'caro') && !todos.usuarios.some(u => u.usuario === 'beto'), 'descubrir: lista a todos menos a uno mismo');
            const pag1 = await api('GET', '/api/descubrir?limite=1', null, b.token), pag2 = await api('GET', '/api/descubrir?limite=1&offset=1', null, b.token);
            revisar(pag1.usuarios?.length === 1 && pag1.mas === true && pag2.usuarios?.[0]?.id !== pag1.usuarios[0]?.id, 'descubrir: paginación con "mas"');
            revisar((await api('GET', '/api/descubrir?q=%25', null, b.token)).usuarios?.length === 0, 'descubrir: % no es comodín');
            const sol = await api('POST', '/api/solicitudes-mensaje', { para: c.yo.id, texto: 'Hola' }, b.token);
            const est = (tok, quien) => api('GET', '/api/descubrir?q=' + quien, null, tok).then(r => r.usuarios?.find(u => u.usuario === quien));
            revisar((await est(b.token, 'caro'))?.solicitud === 'enviada', 'descubrir: marca solicitud enviada');
            revisar((await est(c.token, 'beto'))?.solicitud === 'recibida', 'descubrir: marca solicitud recibida');
            await api('POST', '/api/bloquear', { usuario_id: b.yo.id }, c.token);
            revisar(!(await est(b.token, 'caro')) && !(await est(c.token, 'beto')), 'descubrir: el bloqueo oculta a ambos');
            await api('POST', '/api/bloquear', { usuario_id: b.yo.id, bloquear: false }, c.token);   // se deja como estaba
            await api('POST', '/api/solicitudes-mensaje/' + sol.id + '/resolver', { aceptar: false }, c.token);
            revisar((await est(c.token, 'beto'))?.solicitud === null, 'descubrir: solicitud rechazada ya no sale como recibida');
        }
        revisar((await api('POST', '/api/registro', { usuario: 'ANA', clave: 'otra123', telefono: '573009999999' })).codigo === 409, 'usuario repetido se rechaza');
        revisar((await api('POST', '/api/registro', { usuario: 'x', clave: '1' })).codigo === 400, 'usuario/clave cortos se rechazan');
        revisar((await api('POST', '/api/entrar', { usuario: 'ana', clave: 'mala' })).codigo === 401, 'contraseña mala se rechaza');
        revisar((await api('POST', '/api/entrar', { usuario: 'Ana', clave: 'secreta1' })).token, 'entrar con mayúsculas');
        // ✔️ La primera cuenta (el creador) tiene chulito y etiqueta; las demás no
        revisar(a.yo?.verificado === true && a.yo?.creador === true && b.yo?.verificado === false, 'chulito de verificado solo para el creador');
        // 📱 Teléfono como WhatsApp
        revisar(a.yo && a.yo.telefono === '573001111111', 'el número se guarda limpio (con código de país)');
        revisar((await api('POST', '/api/registro', { usuario: 'sinnum', clave: 'secreta9' })).codigo === 400, 'crear cuenta sin número se rechaza');
        revisar((await api('POST', '/api/entrar', { usuario: 'Beto@Prueba.com', clave: 'secreta2' })).token, 'entrar con el correo');
        revisar((await api('POST', '/api/entrar', { usuario: '+57 300 222 2222', clave: 'secreta2' })).token, 'entrar con el número');
        revisar((await api('POST', '/api/entrar', { usuario: '+57 300 111 1111', clave: 'secreta1' })).token, 'entrar con el número');
        {
            const bus = await api('GET', '/api/buscar?q=' + encodeURIComponent('+57 300 222 2222'), null, a.token);
            revisar(bus.usuarios?.[0]?.usuario === 'beto' && !('telefono' in bus.usuarios[0]), 'buscar por número (sin mostrar el número)');
            revisar((await api('POST', '/api/yo/telefono', { telefono: '+57 300-222-2222' }, a.token)).codigo === 409, 'no puedo tomar el número de otro');
            revisar((await api('POST', '/api/yo/telefono', { telefono: '123' }, a.token)).codigo === 400, 'número inválido se rechaza');
            for (const destinatario of [b,c]) {
                revisar((await api('POST','/api/privado',{usuario:destinatario.yo.usuario},a.token)).codigo===403,'requiere solicitud');
                const sol=await api('POST','/api/solicitudes-mensaje',{para:destinatario.yo.id,texto:'Hola'},a.token);
                const respuesta=await api('POST','/api/solicitudes-mensaje/'+sol.id+'/resolver',{aceptar:true},destinatario.token);
                revisar(respuesta.chat,'solicitud aceptada');
                await api('POST','/api/chats/'+respuesta.chat.id+'/leido',{},destinatario.token);
                await api('POST','/api/contactos/'+a.yo.id+'/borrar',{},destinatario.token);
                await api('POST','/api/contactos/'+destinatario.yo.id+'/borrar',{},a.token);
            }
            const ct = await api('POST', '/api/contactos', { usuario: '+57 300 222 2222', nombre: 'Betico' }, a.token);
            revisar(ct.contacto?.usuario === 'beto', 'agregar contacto por número');
            if (ct.contacto) await api('POST', `/api/contactos/${ct.contacto.id}/borrar`, {}, a.token);   // se quita para no cambiar las otras pruebas
            revisar((await api('POST', '/api/contactos', { usuario: '+57 311 000 0000' }, a.token)).codigo === 404, 'número sin cuenta: aviso amable');
            const cambio = await api('POST', '/api/yo/telefono', { telefono: '+1 555 010 0001' }, c.token);
            revisar(cambio.yo?.telefono === '15550100001' && (await api('GET', '/api/yo', null, c.token)).yo.telefono === '15550100001', 'cambiar mi número');
        }
        {   // 🔑 Recuperar la cuenta: código de recuperación y correo
            revisar(/^[a-z0-9]{4}-[a-z0-9]{4}-[a-z0-9]{4}$/.test(a.codigoRecuperacion || ''), 'registro entrega código de recuperación');
            const conCorreo = await api('POST', '/api/yo/correo', { correo: 'Caro@Correo.com', clave: 'secreta3' }, c.token);
            revisar(conCorreo.yo?.correo === 'caro@correo.com', 'guardar mi correo (limpio)');
            const d = { token: c.token, codigoRecuperacion: (await api('POST', '/api/yo/codigo-recuperacion', { clave: 'secreta3' }, c.token)).codigoRecuperacion };
            revisar((await api('POST', '/api/yo/correo', { correo: 'CARO@correo.com', clave: 'secreta2' }, b.token)).codigo === 409, 'correo repetido se rechaza');
            revisar((await api('POST', '/api/yo/correo', { correo: 'malo', clave: 'secreta2' }, b.token)).codigo === 400, 'correo inválido se rechaza');
            revisar((await api('POST', '/api/recuperar/cambiar', { dato: 'caro', codigo: 'aaaa-bbbb-cccc', clave: 'secreta3' })).codigo === 401, 'código de recuperación falso se rechaza');
            revisar((await api('POST', '/api/recuperar/cambiar', { dato: 'caro', codigo: '123456', clave: 'secreta3' })).codigo === 401, 'código de correo sin pedir se rechaza');
            const rec = await api('POST', '/api/recuperar/cambiar', { dato: '+1 555 010 0001', codigo: d.codigoRecuperacion.toUpperCase(), clave: 'secreta3' });
            revisar(rec.token && rec.codigoRecuperacion && rec.codigoRecuperacion !== d.codigoRecuperacion, 'cambiar contraseña con el código de recuperación (por número) y recibir uno nuevo');
            revisar((await api('GET', '/api/yo', null, d.token)).codigo === 401, 'las sesiones viejas se cierran al recuperar');
            c.token = rec.token;
            revisar((await api('POST', '/api/entrar', { usuario: 'caro', clave: 'secreta3' })).token, 'entrar con la contraseña nueva');
            revisar((await api('POST', '/api/recuperar/cambiar', { dato: 'caro', codigo: d.codigoRecuperacion, clave: 'otra1234' })).codigo === 401, 'el código de recuperación sirve una sola vez');
            revisar((await api('POST', '/api/recuperar/pedir', { dato: 'noexiste' })).ok === true, 'pedir código no revela si la cuenta existe');
            revisar((await api('POST', '/api/recuperar/pedir', { dato: 'caro@correo.com' })).codigo === 503, 'sin correo configurado avisa amable');
            revisar((await api('POST', '/api/yo/correo', { correo: 'x@y.com', clave: 'mala' }, rec.token)).codigo === 403, 'cambiar correo pide la contraseña');
            revisar((await api('POST', '/api/yo/correo', { correo: '', clave: 'secreta3' }, rec.token)).yo?.correo === null, 'quitar mi correo');
            revisar((await api('POST', '/api/yo/codigo-recuperacion', { clave: 'secreta3' }, rec.token)).codigoRecuperacion, 'sacar código de recuperación nuevo');
        }
        {   // 📲 Invitar, ✨ IA en el chat, 💾 exportar y copias
            const pag = await fetch(base + '/invitar/ana', { signal: AbortSignal.timeout(5000) });
            const html = await pag.text();
            revisar(pag.status === 200 && html.includes('Ana te invita') && html.includes('@ana'), 'página de invitación con el nombre');
            revisar((await (await fetch(base + '/invitar')).text()).includes('Únete a AsunaChat'), 'invitación sin usuario');
            const des = await fetch(base + '/descargar', { redirect: 'manual' });
            revisar(des.status === 302 && /asunachat\.apk$/.test(des.headers.get('location') || ''), 'enlace de descarga');
            revisar(/asunachat-arm64-v8a\.apk$/.test((await fetch(base + '/descargar?abi=arm64-v8a', { redirect: 'manual' })).headers.get('location') || ''), 'descarga liviana por tipo de celular');
            revisar(/asunachat\.apk$/.test((await fetch(base + '/descargar?abi=../x', { redirect: 'manual' })).headers.get('location') || ''), 'tipo de celular raro: universal');
            const cs = (await api('GET', '/api/chats', null, a.token)).chats || [];
            const priv = cs.find(x => x.tipo !== 'grupo');
            if (priv) {
                await api('POST', `/api/chats/${priv.id}/mensajes`, { texto: 'Hola, mensaje para exportar' }, a.token);
                const ex = await api('GET', `/api/chats/${priv.id}/exportar`, null, a.token);
                revisar(ex.texto?.includes('Ana: Hola, mensaje para exportar'), 'exportar chat como texto');
                revisar((await api('POST', `/api/chats/${priv.id}/ia`, { accion: 'otra' }, a.token)).codigo === 400, 'IA: acción inválida se rechaza');
            } else revisar(false, 'hay un chat privado para probar');
            revisar((await api('GET', '/api/chats/999999/exportar', null, a.token)).codigo === 404, 'no se exporta un chat ajeno');
            revisar((await api('POST', '/api/chats/999999/ia', { accion: 'resumir' }, a.token)).codigo === 404, 'IA no lee un chat ajeno');
        }
        {
        const g=(await api('POST','/api/grupos',{nombre:'Checks'},a.token)).chat;
        const ruta='/api/chats/'+g.id;
        const info=async()=> (await api('GET',ruta,null,a.token)).chat;
        await api('POST',ruta+'/agregar',{usuario:'beto'},a.token);
        const m=(await api('POST',ruta+'/mensajes',{texto:'hola'},a.token)).mensaje;
        revisar(m._grupo && (await info()).leidoPorTodos<m.id,'grupo sin leer');
        await api('POST',ruta+'/leido',{},b.token);
        revisar((await info()).leidoPorTodos>=m.id,'grupo leído');
        await api('POST',ruta+'/agregar',{usuario:'caro'},a.token);
        revisar((await info()).leidoPorTodos>=m.id,'ingreso conserva lectura previa');
        const n=(await api('POST',ruta+'/mensajes',{texto:'todos'},a.token)).mensaje;
        await api('POST',ruta+'/leido',{},b.token);
        revisar((await info()).leidoPorTodos<n.id,'falta uno');
        await api('POST',ruta+'/leido',{},c.token);
        revisar((await info()).leidoPorTodos>=n.id,'todos leyeron');
        }
        // ⚙️ Ajustes de grupo como WhatsApp
        {
            const g = (await api('POST', '/api/grupos', { nombre: 'Ajustes' }, a.token)).chat;
            await api('POST', `/api/chats/${g.id}/agregar`, { usuario: 'beto' }, a.token);
            revisar((await api('POST', `/api/chats/${g.id}/ajustes`, { enviar: 'admins' }, b.token)).codigo === 403, 'un miembro no cambia los ajustes');
            const aj = await api('POST', `/api/chats/${g.id}/ajustes`, { enviar: 'admins', editar: 'admins', agregar: 'admins', aprobar: true }, a.token);
            revisar(aj.chat?.ajustes?.enviar === 'admins' && aj.chat.ajustes.aprobar === true, 'admin cambia los ajustes');
            revisar((await api('POST', `/api/chats/${g.id}/mensajes`, { texto: 'hola' }, b.token)).codigo === 403, 'solo admins envían: el miembro no puede');
            revisar((await api('POST', `/api/chats/${g.id}/mensajes`, { texto: 'hola' }, a.token)).mensaje, 'solo admins envían: el admin sí puede');
            revisar((await api('POST', `/api/chats/${g.id}/nombre`, { nombre: 'X' }, b.token)).codigo === 403, 'solo admins editan la info');
            revisar((await api('POST', `/api/chats/${g.id}/agregar`, { usuario: 'caro' }, b.token)).codigo === 403, 'solo admins agregan');
            const inv = (await api('GET', `/api/chats/${g.id}`, null, a.token)).invitacion;
            const uni = await api('POST', '/api/unirse', { codigo: inv }, c.token);
            revisar(uni.pendiente === true, 'con aprobación, unirse queda pendiente');
            revisar((await api('GET', `/api/chats/${g.id}`, null, c.token)).codigo === 404, 'pendiente todavía no entra');
            const sol = await api('GET', `/api/chats/${g.id}/solicitudes`, null, a.token);
            revisar(sol.solicitudes?.length === 1 && sol.solicitudes[0].usuario === 'caro', 'el admin ve la solicitud');
            revisar((await api('GET', `/api/chats/${g.id}/solicitudes`, null, b.token)).codigo === 403, 'un miembro no ve solicitudes');
            revisar((await api('POST', `/api/chats/${g.id}/solicitudes`, { usuario_id: c.yo.id, aceptar: true }, a.token)).ok, 'aprobar solicitud');
            revisar((await api('GET', `/api/chats/${g.id}`, null, c.token)).chat?.id === g.id, 'aprobado: ya está en el grupo');
            revisar((await api('POST', `/api/chats/${g.id}/descripcion`, { descripcion: 'Reglas: respeto' }, a.token)).ok
                && (await api('GET', `/api/chats/${g.id}`, null, b.token)).chat.descripcion === 'Reglas: respeto', 'descripción del grupo');
            await api('POST', `/api/chats/${g.id}/ajustes`, { enviar: 'todos' }, a.token);
            revisar((await api('POST', `/api/chats/${g.id}/mensajes`, { texto: 'ya puedo' }, b.token)).mensaje, 'todos envían otra vez');
        }
        // 👑 Panel del owner (Ana es la primera cuenta = owner)
        {
            revisar((await api('GET', '/api/owner/resumen', null, b.token)).codigo === 403, 'el panel del owner no es para otros');
            const res = await api('GET', '/api/owner/resumen', null, a.token);
            revisar(res.usuarios >= 3, 'el owner ve el resumen');
            const g = (await api('POST', '/api/grupos', { nombre: 'De Beto' }, b.token)).chat;
            await api('POST', `/api/chats/${g.id}/agregar`, { usuario: 'ana' }, b.token);
            revisar((await api('GET', `/api/chats/${g.id}`, null, a.token)).chat.rol === 'admin', 'el owner es admin en el grupo donde está');
            const msj = (await api('POST', `/api/chats/${g.id}/mensajes`, { texto: 'mensaje feo' }, b.token)).mensaje;
            revisar((await api('POST', '/api/reportar', { tipo: 'mensaje', id: msj.id, motivo: 'Ofensivo' }, a.token)).ok, 'reportar un mensaje');
            revisar((await api('POST', '/api/reportar', { tipo: 'mensaje', id: msj.id }, c.token)).codigo === 404, 'no se reporta un mensaje que uno no ve');
            const reps = await api('GET', '/api/owner/reportes', null, a.token);
            const r = reps.reportes?.find(x => x.tipo === 'mensaje');
            revisar(r && r.pruebas[0]?.texto === 'mensaje feo' && r.usuario?.usuario === 'beto', 'el owner ve el reporte con la prueba');
            revisar((await api('POST', '/api/owner/borrar-mensaje', { id: msj.id }, a.token)).ok, 'el owner borra el mensaje reportado');
            revisar((await api('POST', `/api/owner/reportes/${r.id}`, { estado: 'resuelto' }, a.token)).ok, 'marcar reporte resuelto');
            revisar((await api('POST', '/api/owner/suspender', { usuario_id: b.yo.id }, c.token)).codigo === 403, 'otro no puede suspender');
            const tmp = await api('POST', '/api/registro', { usuario: 'temporal', clave: 'secreta7', telefono: '573006666666', correo: 'temporal@prueba.com' });
            revisar((await api('POST', '/api/owner/suspender', { usuario_id: tmp.yo.id }, a.token)).suspendido === true, 'el owner suspende una cuenta');
            revisar((await api('GET', '/api/yo', null, tmp.token)).codigo === 401, 'la cuenta suspendida queda fuera');
            revisar((await api('POST', '/api/owner/suspender', { usuario_id: tmp.yo.id, suspender: false }, a.token)).suspendido === false, 'reactivar la cuenta');
            revisar((await api('POST', '/api/owner/cerrar-grupo', { chat_id: g.id }, a.token)).ok && (await api('GET', `/api/chats/${g.id}`, null, b.token)).codigo === 404, 'el owner cierra un grupo');
        }
        // 🚩 Reportar y 1️⃣ foto de una vez
        {
            const g = await api('POST', '/api/grupos', { nombre: 'Rep' }, a.token);
            await api('POST', `/api/chats/${g.chat.id}/agregar`, { usuario: 'beto' }, a.token);
            revisar((await api('POST', '/api/reportar', { tipo: 'grupo', id: g.chat.id, motivo: 'Spam' }, b.token)).ok, 'reportar grupo');
            revisar((await api('POST', '/api/reportar', { tipo: 'usuario', id: 99999 }, b.token)).codigo === 404, 'reportar algo que no existe');
            const png = 'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg==';
            const f = await api('POST', `/api/chats/${g.chat.id}/mensajes`, { foto: png, una_vez: true }, a.token);
            revisar(f.mensaje && f.mensaje.unaVez === true && f.mensaje.veces === 1, 'foto de una vez');
            const f2 = await api('POST', `/api/chats/${g.chat.id}/mensajes`, { foto: png, una_vez: 2 }, a.token);
            revisar(f2.mensaje && f2.mensaje.veces === 2, 'foto de dos veces');
            const voz = await api('POST', `/api/chats/${g.chat.id}/mensajes`, { archivo: Buffer.from('audio').toString('base64'), nombre: 'voz_3.m4a', mime: 'audio/mp4', tipo: 'voz', una_vez: 1 }, a.token);
            revisar(voz.mensaje && voz.mensaje.unaVez === true && voz.mensaje.archivo?.tipo === 'voz', 'nota de voz de una vez');
            revisar((await api('GET', `/api/chats/${g.chat.id}`, null, b.token)).invitacion, 'miembro ve el enlace del grupo');
        }
        // 🚫 Bloqueo
        {
            const pr = await api('POST', '/api/privado', { usuario: 'caro' }, a.token);
            const idCaro = pr.chat.otro.id;
            revisar((await api('POST', '/api/bloquear', { usuario_id: idCaro }, a.token)).bloqueado === true, 'bloquear');
            revisar((await api('POST', `/api/chats/${pr.chat.id}/mensajes`, { texto: 'hola' }, c.token)).codigo === 403, 'bloqueado no puede escribir');
            revisar((await api('GET', `/api/chats/${pr.chat.id}`, null, a.token)).chat.otro.bloqueado === true, 'se ve bloqueado');
            await api('POST', '/api/bloquear', { usuario_id: idCaro, bloquear: false }, a.token);
            revisar((await api('POST', `/api/chats/${pr.chat.id}/mensajes`, { texto: 'hola' }, c.token)).mensaje, 'desbloquear deja escribir');
        }
        revisar((await api('GET', '/api/chats')).codigo === 401, 'sin sesión no se ve nada');

        // Tiempo real: Beto escucha
        const recibidos = [];
        const ctl = new AbortController();
        fetch(`${base}/eventos?token=${b.token}`, { signal: ctl.signal }).then(async (r) => {
            const lector = r.body.getReader(); const dec = new TextDecoder();
            for (;;) { const { value, done } = await lector.read(); if (done) break;
                for (const l of dec.decode(value).split('\n')) if (l.startsWith('data: ')) recibidos.push(JSON.parse(l.slice(6))); }
        }).catch(() => {});
        await new Promise(r => setTimeout(r, 200));

        // Chat privado
        const p = await api('POST', '/api/privado', { usuario: 'beto' }, a.token);
        revisar(p.chat?.nombre === 'Beto', 'chat privado lleva el nombre del otro');
        const p2 = await api('POST', '/api/privado', { usuario: 'ana' }, b.token);
        revisar(p2.chat?.id === p.chat.id, 'el privado no se duplica');
        await api('POST', `/api/chats/${p.chat.id}/mensajes`, { texto: 'Hola Beto' }, a.token);
        await new Promise(r => setTimeout(r, 200));
        revisar(recibidos.some(e => e.tipo === 'mensaje' && e.mensaje.texto === 'Hola Beto'), 'Beto recibe el mensaje al instante');
        const chatsB = await api('GET', '/api/chats', null, b.token);
        revisar(chatsB.chats[0]?.sinLeer === 1, 'Beto ve 1 sin leer');
        await api('POST', `/api/chats/${p.chat.id}/leido`, {}, b.token);
        revisar((await api('GET', '/api/chats', null, b.token)).chats[0]?.sinLeer === 0, 'marcar leído');
        revisar((await api('GET', `/api/chats/${p.chat.id}/mensajes`, null, c.token)).codigo === 404, 'Caro no puede leer un privado ajeno');
        revisar((await api('POST', `/api/chats/${p.chat.id}/mensajes`, { texto: '   ' }, a.token)).codigo === 400, 'mensaje vacío se rechaza');

        // Foto
        const png = Buffer.from('89504e470d0a1a0a0000000d49484452000000010000000108060000001f15c4890000000d4944415478da63f8ffff3f0005fe02fea7d6a4b90000000049454e44ae426082', 'hex');
        const f = await api('POST', `/api/chats/${p.chat.id}/mensajes`, { foto: png.toString('base64') }, a.token);
        revisar(f.mensaje?.foto, 'enviar foto');
        revisar((await fetch(`${base}/fotos/${f.mensaje.foto}`)).status === 200, 'la foto se puede ver');
        revisar((await api('POST', `/api/chats/${p.chat.id}/mensajes`, { foto: Buffer.from('hola').toString('base64') }, a.token)).codigo === 400, 'archivo que no es foto se rechaza');

        // Grupo
        const g = (await api('POST', '/api/grupos', { nombre: 'Los panas' }, a.token)).chat;
        revisar(g?.rol === 'admin', 'quien crea el grupo es admin');
        const info = await api('GET', `/api/chats/${g.id}`, null, a.token);
        const unir = await api('POST', '/api/unirse', { codigo: 'asunachat://unirse/' + info.invitacion }, b.token);
        revisar(unir.chat?.id === g.id, 'unirse con el enlace');
        revisar(!!(await api('GET', `/api/chats/${g.id}`, null, b.token)).invitacion, 'un miembro también ve el enlace (para compartir el grupo)');
        revisar((await api('POST', `/api/chats/${g.id}/agregar`, { usuario: 'caro' }, b.token)).codigo === 403, 'un miembro normal no puede agregar');
        revisar((await api('POST', `/api/chats/${g.id}/agregar`, { usuario: 'caro' }, a.token)).ok, 'el admin agrega a Caro');
        revisar((await api('POST', `/api/chats/${g.id}/agregar`, { usuario: 'caro' }, a.token)).codigo === 409, 'no se agrega dos veces');
        revisar((await api('POST', `/api/chats/${g.id}/expulsar`, { usuario_id: a.yo.id }, b.token)).codigo === 403, 'un miembro no puede expulsar');
        revisar((await api('POST', `/api/chats/${g.id}/expulsar`, { usuario_id: c.yo.id }, a.token)).ok, 'el admin expulsa a Caro');
        revisar((await api('GET', `/api/chats/${g.id}/mensajes`, null, c.token)).codigo === 404, 'Caro expulsada ya no lee el grupo');
        revisar((await api('POST', `/api/chats/${g.id}/admin`, { usuario_id: a.yo.id, admin: false }, a.token)).codigo === 400, 'el único admin no se puede quitar');
        const viejo = info.invitacion;
        await api('POST', `/api/chats/${g.id}/invitacion`, {}, a.token);
        revisar((await api('POST', '/api/unirse', { codigo: viejo }, c.token)).codigo === 404, 'el enlace viejo deja de servir');
        await api('POST', `/api/chats/${g.id}/salir`, {}, a.token);
        const g2 = await api('GET', `/api/chats/${g.id}`, null, b.token);
        revisar(g2.chat?.rol === 'admin', 'si el admin se va, el siguiente queda de admin');
        const ms = (await api('GET', `/api/chats/${g.id}/mensajes`, null, b.token)).mensajes;
        revisar(ms.some(m => m.sistema && /salió/.test(m.texto)), 'aviso de "salió del grupo"');
        revisar((await api('GET', '/api/buscar?q=car', null, a.token)).usuarios?.length === 0, 'un usuario a medias no encuentra a nadie');
        revisar((await api('GET', '/api/buscar?q=@Caro', null, a.token)).usuarios?.[0]?.usuario === 'caro', 'el usuario completo sí lo encuentra');
        revisar((await api('GET', '/api/buscar?q=', null, a.token)).usuarios?.length === 0, 'sin texto no muestra a nadie');

        // ✓✓ leído, responder, escribiendo, borrar
        const m1 = (await api('POST', `/api/chats/${p.chat.id}/mensajes`, { texto: '¿Vienes?' }, a.token)).mensaje;
        revisar((await api('GET', '/api/chats', null, a.token)).chats.find(x => x.id === p.chat.id).leidoPorTodos < m1.id, 'sin leer: una sola ✓');
        await api('POST', `/api/chats/${p.chat.id}/leido`, {}, b.token);
        revisar((await api('GET', '/api/chats', null, a.token)).chats.find(x => x.id === p.chat.id).leidoPorTodos >= m1.id, 'leído: ✓✓ azul');
        const r1 = (await api('POST', `/api/chats/${p.chat.id}/mensajes`, { texto: 'Sí', responde_a: m1.id }, b.token)).mensaje;
        revisar(r1.responde?.texto === '¿Vienes?', 'responder a un mensaje');
        await api('POST', `/api/chats/${p.chat.id}/escribiendo`, {}, a.token);
        await new Promise(r => setTimeout(r, 150));
        revisar(recibidos.some(e => e.tipo === 'escribiendo' && e.nombre === 'Ana'), 'Beto ve "Ana está escribiendo"');
        revisar((await api('POST', `/api/mensajes/${m1.id}/borrar`, {}, b.token)).codigo === 403, 'no se borra el mensaje de otro');
        await api('POST', `/api/mensajes/${m1.id}/borrar`, {}, a.token);
        const tras = (await api('GET', `/api/chats/${p.chat.id}/mensajes`, null, b.token)).mensajes.find(x => x.id === m1.id);
        revisar(tras.borrado && tras.texto === '', 'borrar para todos');
        await api('POST','/api/presencia',{activa:true},b.token);
        revisar((await api('GET', '/api/chats', null, a.token)).chats.find(x => x.id === p.chat.id).otro.enLinea === true, 'Beto sale "en línea"');

        // 😍 Reacciones
        const mr = (await api('POST', `/api/chats/${p.chat.id}/mensajes`, { texto: 'Reacciona 😄' }, a.token)).mensaje;
        await api('POST', `/api/mensajes/${mr.id}/reaccion`, { emoji: '❤️' }, b.token);
        await new Promise(r => setTimeout(r, 150));
        const conR = (await api('GET', `/api/chats/${p.chat.id}/mensajes`, null, a.token)).mensajes.find(x => x.id === mr.id);
        revisar(conR.reacciones?.length === 1 && conR.reacciones[0].emoji === '❤️', 'Ana ve la reacción ❤️ de Beto');
        await api('POST', `/api/mensajes/${mr.id}/reaccion`, { emoji: '😂' }, b.token);
        const cambia = (await api('GET', `/api/chats/${p.chat.id}/mensajes`, null, a.token)).mensajes.find(x => x.id === mr.id);
        revisar(cambia.reacciones.length === 1 && cambia.reacciones[0].emoji === '😂', 'cambiar de reacción no la duplica');
        await api('POST', `/api/mensajes/${mr.id}/reaccion`, { emoji: '😂' }, b.token);
        const quita = (await api('GET', `/api/chats/${p.chat.id}/mensajes`, null, a.token)).mensajes.find(x => x.id === mr.id);
        revisar(quita.reacciones.length === 0, 'el mismo emoji otra vez quita la reacción');

        // 📸 Estados de 24 h
        await api('POST', '/api/estados', { texto: 'Buen día 🌸', color: '#112233' }, a.token);
        await api('POST', '/api/estados', { foto: png.toString('base64') }, a.token);
        const eb = (await api('GET', '/api/estados', null, b.token)).estados;
        revisar(eb.length === 1 && eb[0].estados.length === 2 && !eb[0].estados[0].visto, 'Beto ve los 2 estados de Ana sin ver');
        await api('POST', `/api/estados/${eb[0].estados[0].id}/visto`, {}, b.token);
        const ea = (await api('GET', '/api/estados', null, a.token)).estados;
        revisar(ea[0].mio && ea[0].estados[0].vistas?.[0] === 'Beto', 'Ana ve que Beto vio su estado');
        // 🏷️ Marcar a alguien en el estado: le llega un aviso al chat y se ve quién está marcado
        await api('POST', '/api/estados', { foto: png.toString('base64'), marcados: [b.yo.id, 999999] }, a.token);
        const conMarca = (await api('GET', '/api/estados', null, b.token)).estados[0].estados.at(-1);
        revisar(conMarca.marcados?.length === 1 && conMarca.marcados[0].id === b.yo.id, 'Beto sale marcado en el estado (los desconocidos no)');
        const avisoMarca = (await api('GET', `/api/chats/${p.chat.id}/mensajes`, null, b.token)).mensajes.at(-1);
        revisar(avisoMarca?.texto?.startsWith('🏷️ Te marcó en su estado'), 'a Beto le llega el aviso de que lo marcaron');
        // 📸 Instantáneas tipo Instagram
        const ins = await api('POST', '/api/instantaneas', { foto: png.toString('base64'), texto: 'mira' }, a.token);
        revisar(ins.instantanea?.id, 'Ana manda una instantánea');
        const ib = (await api('GET', '/api/instantaneas', null, b.token)).recibidas;
        revisar(ib.length === 1 && ib[0].de?.usuario === 'ana' && ib[0].texto === 'mira', 'Beto tiene la instantánea en su pila');
        await api('POST', `/api/instantaneas/${ib[0].id}/visto`, { reaccion: '🔥' }, b.token);
        revisar((await api('GET', '/api/instantaneas', null, b.token)).recibidas.length === 0, 'al verla desaparece de la pila');
        const im = (await api('GET', '/api/instantaneas', null, a.token)).mias;
        revisar(im[0]?.vistos?.[0]?.usuario?.usuario === 'beto' && im[0].vistos[0].reaccion === '🔥', 'Ana ve que Beto la vio y reaccionó');
        revisar((await api('POST', `/api/instantaneas/${ins.instantanea.id}/borrar`, {}, b.token)).codigo === 404, 'otro no puede borrar mi instantánea');
        revisar((await api('POST', `/api/instantaneas/${ins.instantanea.id}/borrar`, {}, a.token)).ok, 'deshacer la instantánea');
        // 👥 Audiencia "contactos": si Ana no tiene guardado a Beto, Beto no la ve
        const solo = await api('POST', '/api/instantaneas', { foto: png.toString('base64'), audiencia: 'contactos' }, a.token);
        revisar(solo.instantanea?.audiencia === 'contactos', 'instantánea solo para contactos');
        revisar(!(await api('GET', '/api/instantaneas', null, b.token)).recibidas.some(x => x.id === solo.instantanea.id), 'quien no es contacto no ve la instantánea de "contactos"');
        await api('POST', `/api/instantaneas/${solo.instantanea.id}/borrar`, {}, a.token);
        const d = await api('POST', '/api/registro', { usuario: 'dani', clave: 'secreta4', telefono: '573004444444', correo: 'dani@prueba.com' });
        revisar((await api('GET', '/api/estados', null, d.token)).estados.length === 0, 'un desconocido no ve los estados');
        revisar((await api('POST', `/api/estados/${eb[0].estados[0].id}/visto`, {}, d.token)).codigo === 404, 'un desconocido no puede abrir un estado');
        revisar((await api('POST', '/api/estados', { texto: '' }, a.token)).codigo === 400, 'estado vacío se rechaza');
        // 📤 Subida directa (sin base64)
        const sube = async (tipo, datos, tok, extra = '') => (await fetch(`${base}/api/subir?tipo=${tipo}${extra}`, { method: 'POST', body: datos,
            headers: { 'Content-Type': 'application/octet-stream', ...(tok ? { Authorization: 'Bearer ' + tok } : {}) } })).json();
        const sf = await sube('foto', png, a.token);
        revisar(typeof sf.subida === 'string', 'subir foto directa');
        const sv = await sube('archivo', Buffer.alloc(300000, 7), a.token, '&nombre=video.mp4&mime=video/mp4');
        const mv = await api('POST', `/api/chats/${p.chat.id}/mensajes`, { foto_subida: sf.subida, archivo_subida: sv.subida, tipo: 'video' }, a.token);
        revisar(mv.mensaje?.foto && mv.mensaje?.archivo?.tipo === 'video' && mv.mensaje.archivo.tam === 300000, 'mensaje con video subido directo');
        revisar((await api('POST', `/api/chats/${p.chat.id}/mensajes`, { foto_subida: sf.subida }, a.token)).codigo === 400, 'una subida no se usa dos veces');
        // 🎞️ Video sin portada: el servidor le saca una (si hay ffmpeg)
        if (!require('child_process').spawnSync('ffmpeg', ['-version']).error) {
            const tmp = path.join(require('os').tmpdir(), 'portada-prueba.mp4');
            const hecho = require('child_process').spawnSync('ffmpeg', ['-v', 'error', '-y', '-f', 'lavfi', '-i', 'testsrc=size=320x240:rate=10', '-t', '1', '-pix_fmt', 'yuv420p', tmp]);
            if (!hecho.status) {
                const sv2 = await sube('archivo', fs.readFileSync(tmp), a.token, '&nombre=video.mp4&mime=video/mp4');
                const mv2 = await api('POST', `/api/chats/${p.chat.id}/mensajes`, { archivo_subida: sv2.subida, tipo: 'video' }, a.token);
                revisar(mv2.mensaje?.foto && mv2.mensaje?.archivo?.tipo === 'video', 'video sin portada: el servidor le pone una');
                fs.rmSync(tmp, { force: true });
            }
        }
        revisar((await sube('foto', Buffer.from('no es foto'), a.token)).error, 'subida de foto falsa se rechaza');
        revisar((await sube('foto', png, null)).error, 'subir sin sesión se rechaza');
        {
            const g=(await api('POST','/api/grupos',{nombre:'Enlace'},a.token)).chat;
            const espacio=(u,op,id,datos={})=>api('POST','/api/espacios',{op,id,...datos},u.token);
            const red=(await espacio(a,'crear',0,{tipo:'Red',nombre:'Comunidad'})).id;
            const canal=(await espacio(a,'crear',0,{tipo:'Difusión',nombre:'Noticias'})).id;
            revisar((await espacio(b,'ver',red)).codigo===403,'Red privada para miembros');
            revisar((await espacio(b,'seguir',red)).ok,'unirse a comunidad');
            revisar((await espacio(b,'publicar',red,{texto:'Hola'})).codigo===403,'miembros no anuncian');
            revisar((await espacio(a,'vincular',red,{chat:g.id})).ok,'vincular grupo');
            revisar((await espacio(b,'ver',red)).grupos[0].id===g.id,'grupo visible');
            revisar((await espacio(a,'admin',red,{uid:b.yo.id,admin:true})).ok,'delegar permisos');
            revisar((await espacio(b,'publicar',red,{texto:'Anuncio'})).post,'admin anuncia');
            revisar((await espacio(b,'admin',red,{uid:a.yo.id})).codigo===403,'proteger propietario');
            revisar((await espacio(a,'admin',red,{uid:b.yo.id,admin:false})).ok,'revocar permisos');
            revisar((await espacio(b,'quitar',red,{chat:g.id})).codigo===403,'admin revocado');
            revisar((await espacio(a,'quitar',red,{chat:g.id})).ok,'desvincular');
            revisar((await espacio(b,'seguir',canal)).ok,'seguir canal');
            for(const medio of ['foto','video','audio']){
                const subida=(await sube(medio,png,a.token)).subida;
                const {post}=await espacio(a,'publicar',canal,{medio,subida});
                revisar(post>0,'publicar '+medio);
                revisar((await espacio(b,'reaccion',red,{post,emoji:'👍'})).codigo===404,'sin reacciones cruzadas');
                revisar((await espacio(b,'reaccion',canal,{post,emoji:'👍'})).ok,'reaccionar');
                const pub=(await espacio(b,'ver',canal)).posts[0];
                revisar(pub.medio===medio && pub.url && pub.reacciones[0].n===1,'publicación con reacción');
            }
            revisar((await espacio(b,'salir',canal)).ok,'dejar canal');
            revisar((await espacio(b,'ver',canal)).codigo===403,'salida efectiva');
            revisar((await api('POST','/api/estados',{texto:'😀'.repeat(301)},a.token)).codigo===400,'límite estado');
            const subida=(await sube('video',png,a.token,'&nombre=inst.mp4')).subida;
            const inst=(await api('POST','/api/instantaneas',{video_subida:subida,duracion:5000},a.token)).instantanea;
            revisar(inst.video.startsWith('/archivos/'),'ruta vídeo');
            revisar((await api('POST','/api/instantaneas/'+inst.id+'/borrar',{},a.token)).ok,'borrar vídeo');
        }
        // ❤️ Reaccionar y responder a estados
        const ra = await api('POST', `/api/estados/${eb[0].estados[0].id}/reaccion`, { emoji: '❤️' }, b.token);
        revisar(ra.ok && !ra.chat, 'reaccionar a un estado (sin mandar mensaje)');
        revisar(!(await api('GET', '/api/chats', null, a.token)).chats.some(c => c.ultimo?.texto?.includes('Reaccionó')), 'la reacción no llega como mensaje');
        const vis = (await api('GET', '/api/estados', null, a.token)).estados[0].estados[0].vistos;
        revisar(vis?.[0]?.reaccion === '❤️' && vis[0].nombre === 'Beto', 'Ana ve la reacción en quién lo vio');
        const rr = await api('POST', `/api/estados/${eb[0].estados[0].id}/responder`, { texto: 'Qué lindo' }, b.token);
        revisar(rr.mensaje?.texto?.includes('Qué lindo'), 'responder a un estado llega como mensaje');
        revisar((await api('POST', `/api/estados/${eb[0].estados[0].id}/reaccion`, { emoji: '❤️' }, d.token)).codigo === 404, 'un desconocido no reacciona');
        // 🔒 Privacidad: solo contactos
        revisar((await api('POST', '/api/yo/privacidad', { modo: 'contactos' }, a.token)).modo === 'contactos', 'cambiar privacidad');
        revisar((await api('GET', '/api/estados', null, b.token)).estados.length === 0, 'privacidad: Beto (no contacto) ya no ve');
        revisar((await api('POST', '/api/contactos', { usuario: 'beto', nombre: 'Betico' }, a.token)).contacto?.alias === 'Betico', 'guardar contacto');
        revisar((await api('GET', '/api/estados', null, b.token)).estados.length === 1, 'privacidad: como contacto sí ve');
        revisar((await api('GET', '/api/contactos', null, a.token)).contactos.length === 1, 'lista de contactos');
        await api('POST', '/api/yo/privacidad', { modo: 'excepto', lista: [b.yo.id] }, a.token);
        revisar((await api('GET', '/api/estados', null, b.token)).estados.length === 0, 'privacidad: excepto Beto');
        await api('POST', '/api/yo/privacidad', { modo: 'todos', lista: [] }, a.token);

        // 📎 Archivos
        const doc = await api('POST', `/api/chats/${p.chat.id}/mensajes`, { archivo: Buffer.from('%PDF-1.4 hola').toString('base64'), nombre: 'factura.pdf', mime: 'application/pdf', tipo: 'documento' }, a.token);
        revisar(doc.mensaje?.archivo?.nombre === 'factura.pdf' && doc.mensaje.archivo.tam === 13, 'enviar documento');
        const bajado = await fetch(`${base}/archivos/${doc.mensaje.archivo.url}`);
        revisar(bajado.status === 200 && bajado.headers.get('content-type') === 'application/pdf' && (await bajado.text()).startsWith('%PDF'), 'descargar documento');
        revisar((await api('POST', `/api/chats/${p.chat.id}/mensajes`, { archivo: Buffer.alloc(51 * 1024 * 1024).toString('base64'), nombre: 'gigante.mp4', tipo: 'video' }, a.token)).codigo === 400, 'archivo de más de 50 MB se rechaza');
        const audio = await api('POST', `/api/chats/${p.chat.id}/mensajes`, { archivo: Buffer.from('ID3audio').toString('base64'), nombre: '../../nota.mp3', mime: 'audio/mpeg', tipo: 'audio' }, a.token);
        revisar(audio.mensaje?.archivo?.tipo === 'audio' && !audio.mensaje.archivo.url.includes('/'), 'audio con nombre raro se guarda seguro');

        // 🖼️ Sticker con audio
        const st = await api('POST', `/api/chats/${p.chat.id}/mensajes`, { foto: png.toString('base64'), sticker: true, archivo: Buffer.from('ID3x').toString('base64'), nombre: 'risa.mp3', mime: 'audio/mpeg', tipo: 'audio' }, a.token);
        revisar(st.mensaje?.sticker === true && st.mensaje.foto && st.mensaje.archivo?.tipo === 'audio', 'sticker con audio');
        revisar((await api('POST', `/api/chats/${p.chat.id}/mensajes`, { texto: 'hola', sticker: true }, a.token)).mensaje?.sticker === false, 'sin imagen no es sticker');

        // 👤 Perfil
        revisar((await api('POST', '/api/yo/foto', { foto: png.toString('base64') }, a.token)).yo?.foto, 'foto de perfil');
        revisar((await api('POST', '/api/yo/info', { info: 'Disponible' }, a.token)).yo?.info === 'Disponible', 'info del perfil');
        // 💭 Nota y 🔎 buscar mensajes
        revisar((await api('POST', '/api/yo/nota', { nota: 'Maratón 🍿' }, a.token)).yo?.nota === 'Maratón 🍿', 'poner nota');
        const chs = await api('GET', '/api/chats', null, b.token);
        revisar(chs.chats.some(c => c.otro?.nota === 'Maratón 🍿'), 'la nota sale en los chats del otro');
        // 💭 Reaccionar a la nota de otro (antes la ruta no existía: "No se pudo guardar la reacción")
        const rutaNota = `/api/notas/${a.yo.id}/actividad`;
        revisar((await api('POST', rutaNota, {}, b.token)).reaccion === null, 'nota: sin reacción al abrirla');
        revisar((await api('POST', rutaNota, { emoji: '🔥' }, b.token)).reaccion === '🔥', 'nota: reaccionar');
        revisar((await api('POST', rutaNota, {}, b.token)).reaccion === '🔥', 'nota: la reacción queda guardada');
        revisar((await api('POST', rutaNota, { emoji: '' }, b.token)).reaccion === null, 'nota: quitar la reacción');
        revisar((await api('POST', rutaNota, { emoji: '❤️' }, a.token)).codigo === 200, 'nota: la propia no explota');
        revisar((await api('POST', '/api/yo/nota', { nota: '' }, a.token)).yo?.nota === null, 'quitar nota');
        revisar((await api('POST', rutaNota, { emoji: '🔥' }, b.token)).codigo === 404, 'nota: sin nota no se reacciona');
        // (la instantánea vieja encima de la nota se quitó: ahora son las de /api/instantaneas)
        await api('POST', '/api/yo/instantanea', { foto: png.toString('base64') }, a.token);
        revisar(!(await api('GET', '/api/chats', null, b.token)).chats.some(c => c.otro?.instantanea), 'ya no sale la instantánea vieja encima de la nota');
        const bm = await api('GET', '/api/buscar?q=hola', null, b.token);
        revisar(Array.isArray(bm.mensajes) && bm.mensajes.length > 0, 'buscar en mensajes');
        revisar((await api('GET', '/api/buscar?q=hola', null, c.token)).mensajes.every(m => m.chat !== p.chat.id), 'no encuentra mensajes de chats ajenos');
        // ✨ Asuna IA contesta en su chat (aquí sin internet: contesta el aviso amable)
        const ia = await api('POST', '/api/privado', { usuario: 'asunaia' }, c.token);
        revisar(ia.chat?.otro?.enLinea === true, 'Asuna IA existe y sale en línea');
        await api('POST', `/api/chats/${ia.chat.id}/mensajes`, { texto: '¿Cuánto es 2+2?' }, c.token);
        let resp = null;
        for (let i = 0; i < 120 && !resp; i++) {
            await new Promise(r => setTimeout(r, 500));
            resp = (await api('GET', `/api/chats/${ia.chat.id}/mensajes`, null, c.token)).mensajes.find(m => m.de?.usuario === 'asunaia');
        }
        revisar(resp?.texto, 'Asuna IA responde');
        revisar((await api('POST', '/api/registro', { usuario: 'asunaia', clave: 'secreta1', telefono: '573005555555' })).codigo === 409, 'nadie puede registrarse como asunaia');
        // 📞 Llamadas: crear, pasar señal, contestar, colgar e historial
        const ana = (await api('GET', '/api/yo', null, a.token)).yo;
        const bea = (await api('GET', '/api/yo', null, b.token)).yo;
        const ll = await api('POST', '/api/llamadas', { para: bea.id, video: true }, a.token);
        revisar(ll.llamada?.id && Array.isArray(ll.ice), 'crear videollamada');
        revisar((await api('POST', `/api/llamadas/${ll.llamada.id}/senal`, { datos: { sdp: 'x' } }, a.token)).ok, 'pasar señal');
        revisar((await api('POST', `/api/llamadas/${ll.llamada.id}/senal`, { datos: {} }, c.token)).codigo === 404, 'un tercero no se mete en la llamada');
        revisar((await api('POST', `/api/llamadas/${ll.llamada.id}/fin`, { duracion: 5 }, a.token)).ok, 'colgar');
        const hist = await api('GET', '/api/llamadas', null, b.token);
        revisar(hist.llamadas?.[0]?.otro?.id === ana.id && hist.llamadas[0].video === true, 'historial de llamadas');
        revisar((await api("POST","/api/llamadas",{para:bea.id},c.token)).codigo===403,"llamada sin aceptar bloqueada");
        const permiso=await api("POST","/api/solicitudes-mensaje",{para:bea.id,texto:"¿Hablamos?"},c.token);
        revisar((await api("POST","/api/solicitudes-mensaje/"+permiso.id+"/resolver",{aceptar:true},b.token)).chat,"autoriza contacto para llamada");
        revisar((await api('POST', '/api/llamadas', { para: bea.id }, c.token)).llamada?.id, 'llamada de voz');
        // ✓✓ Entregado: sin la app conectada no llega; al pedir eventos sí
        {
            const pv = (await api('POST', '/api/privado', { usuario: 'caro' }, a.token));
            const chatId = pv.chat?.id;
            if (chatId) {
                const m1 = (await api('POST', `/api/chats/${chatId}/mensajes`, { texto: '¿llegó?' }, a.token)).mensaje;
                const antes = (await api('GET', `/api/chats/${chatId}`, null, a.token)).chat;
                revisar(antes.entregadoPorTodos < m1.id, 'sin conexión el mensaje no sale entregado');
                const ctl2 = new AbortController();
                fetch(base + '/eventos', { headers: { Authorization: 'Bearer ' + c.token }, signal: ctl2.signal }).catch(() => {});
                await new Promise(r => setTimeout(r, 300));
                const desp = (await api('GET', `/api/chats/${chatId}`, null, a.token)).chat;
                revisar(desp.entregadoPorTodos >= m1.id, 'al conectarse, el mensaje sale entregado (✓✓)');
                ctl2.abort(); await new Promise(r => setTimeout(r, 100));
            } else revisar(false, 'crear chat privado para probar entregado');
        }
        // 🎵 Música en estados y notas
        {
            const mus = { x: 0.17, y: 0.88, titulo: 'Canción', artista: 'Artista', audio: 'https://ejemplo.com/a.m4a', portada: 'https://ejemplo.com/p.jpg', inicio: 30 };
            revisar((await api('POST', '/api/estados', { texto: '', musica: mus }, a.token)).id, 'estado solo con música');
            const est = (await api('GET', '/api/estados', null, a.token)).estados.find(x => x.mio)?.estados.at(-1);
            revisar(est?.musica?.x === 0.17 && est.musica.y === 0.88, 'posición musical persistente');
            revisar(est?.musica?.titulo === 'Canción' && est.musica.inicio === 30, 'el estado guarda la canción');
            revisar((await api('POST', '/api/estados', { musica: { audio: 'javascript:alert(1)' } }, a.token)).codigo === 400, 'no acepta enlaces raros de música');
            const yoN = (await api('POST', '/api/yo/nota', { nota: 'escuchando', musica: mus }, a.token)).yo;
            revisar(yoN?.notaMusica?.artista === 'Artista', 'la nota guarda la canción');
        }
        // 🤖 Vincular el bot
        {
            revisar((await api('POST', '/api/owner/bot/codigo', {}, b.token)).codigo === 403, 'solo el owner pide código del bot');
            const cod = (await api('POST', '/api/owner/bot/codigo', {}, a.token)).codigo;
            revisar(/^\d{6}$/.test(cod || ''), 'el owner recibe un código de 6 números');
            const vb = await api('POST', '/api/bot/vincular', { codigo: cod });
            revisar(vb.token && vb.bot?.usuario === 'asunabot', 'el bot se vincula con el código');
            revisar((await api('POST', '/api/bot/vincular', { codigo: cod })).codigo >= 400, 'el código sirve una sola vez');
            const anaId = (await api('GET', '/api/yo', null, a.token)).yo.id;
            const info = await api('GET', `/api/bot/usuario/${anaId}`, null, vb.token);
            revisar(info.telefono && info.creador === true, 'el bot ve el número y si es el owner');
            revisar((await api('GET', `/api/bot/usuario/${anaId}`, null, b.token)).codigo === 403, 'una persona normal no ve números ajenos');
            const pvb = (await api('POST', '/api/privado', { usuario: 'asunabot' }, a.token)).chat;
            const webp = Buffer.concat([Buffer.from('RIFF'), Buffer.alloc(4), Buffer.from('WEBPVP8 '), Buffer.alloc(20)]).toString('base64');
            revisar((await api('POST', `/api/chats/${pvb.id}/mensajes`, { foto: webp, sticker: true }, vb.token)).mensaje?.sticker, 'el bot manda stickers WEBP');
            revisar(pvb.otro?.bot === true, 'el bot sale marcado como bot');
            await api('POST', '/api/fallos', { texto: 'java.lang.NullPointerException en prueba' }, b.token);
            revisar((await api('GET', '/api/owner/fallos', null, a.token)).fallos?.[0]?.texto?.includes('NullPointer'), 'el owner ve los fallos de la app');
            revisar((await api('GET', '/api/owner/fallos', null, b.token)).codigo === 403, 'solo el owner ve los fallos');
            revisar((await api('POST', '/api/owner/bot/nombre', { nombre: 'Mi Bot' }, b.token)).codigo === 403, 'solo el owner cambia el nombre del bot');
            await api('POST', '/api/owner/bot/nombre', { nombre: 'Mi Bot' }, a.token);
            revisar((await api('GET', '/api/owner/bot', null, a.token)).nombre === 'Mi Bot', 'el owner cambia el nombre del bot');
            // 👑 El bot fija el owner por su número; luego lo devuelve a Ana
            const benId = (await api('GET', '/api/yo', null, b.token)).yo.id;
            revisar((await api('POST', '/api/bot/owner', { usuario_id: benId }, b.token)).codigo === 403, 'una persona normal no puede cambiar el owner');
            revisar((await api('POST', '/api/bot/owner', { usuario_id: benId }, vb.token)).ok, 'el bot no falla al pedir el owner');
            revisar((await api('GET', '/api/yo', null, b.token)).yo.creador === false && (await api('GET', '/api/yo', null, a.token)).yo.creador === true, 'el bot NO puede quitarle la corona al dueño');
            await api('POST', '/api/bot/owner', { usuario_id: anaId }, vb.token);
            revisar((await api('GET', '/api/yo', null, a.token)).yo.verificado === true, 'el owner vuelve a tener el chulito');
        }
        // ✏️ Editar y ocultar estados
        {
            const id = (await api('POST', '/api/estados', { texto: 'hola estado' }, a.token)).id;
            revisar((await api('POST', `/api/estados/${id}/editar`, { texto: 'cambiado' }, a.token)).texto === 'cambiado', 'editar el texto de mi estado');
            revisar((await api('POST', `/api/estados/${id}/editar`, { texto: 'x' }, b.token)).codigo === 404, 'nadie edita estados ajenos');
            await api('POST', `/api/estados/${id}/editar`, { oculto: true }, a.token);
            const deB = (await api('GET', '/api/estados', null, b.token)).estados.flatMap(g => g.estados).some(x => x.id === id);
            const deA = (await api('GET', '/api/estados', null, a.token)).estados.flatMap(g => g.estados).find(x => x.id === id);
            revisar(!deB && deA?.oculto === true, 'el estado oculto solo lo ve su dueño');
        }
        {
            const grupo = (await api('POST', '/api/grupos', { nombre: 'Menciones' }, a.token)).chat.id;
            await api('POST', `/api/chats/${grupo}/agregar`, { usuario: 'beto' }, a.token);
            const uid = (await api('GET', '/api/yo', null, b.token)).yo.id;
            const privado = await api('POST', '/api/privado', { usuario: 'beto', grupo_id: grupo, usuario_id: uid }, a.token);
            revisar(privado.chat?.id === p.chat.id, 'abrir el privado existente desde un grupo');
            revisar((await api('POST', '/api/privado', { usuario: 'beto', grupo_id: grupo, usuario_id: uid }, c.token)).codigo === 403, 'el grupo debe ser compartido');
            // 👥 Escribir por privado desde el grupo sin solicitud previa
            // (Eva se registra desde otra IP local: la de la prueba ya gastó sus intentos de registro)
            const eva = await new Promise((listo, mal) => {
                const r = require('http').request(base + '/api/registro', { method: 'POST', localAddress: '127.0.0.2', headers: { 'Content-Type': 'application/json' } }, (res) => {
                    let t = ''; res.on('data', d => t += d); res.on('end', () => listo(JSON.parse(t))); });
                r.on('error', mal); r.end(JSON.stringify({ usuario: 'eva', nombre: 'Eva', clave: 'secreta5', telefono: '573007777123', correo: 'eva@prueba.com' }));
            });
            await api('POST', `/api/chats/${grupo}/agregar`, { usuario: 'eva' }, a.token);
            // 👤 Perfil desde el grupo: la lista de miembros trae la info del perfil
            await api('POST', '/api/yo/perfil', { nombre: 'Eva', usuario: 'eva', info: 'Hola, soy Eva' }, eva.token);
            const evaEnGrupo = (await api('GET', `/api/chats/${grupo}`, null, b.token)).miembros.find(x => x.id === eva.yo.id);
            revisar(evaEnGrupo?.info === 'Hola, soy Eva' && 'foto' in evaEnGrupo, 'el perfil del miembro trae su información');
            revisar((await api('POST', '/api/privado', { usuario: 'eva' }, b.token)).codigo === 403, 'fuera del grupo sigue pidiendo solicitud');
            const deGrupo = await api('POST', '/api/privado', { usuario: 'eva', grupo_id: grupo, usuario_id: eva.yo.id }, b.token);
            revisar(deGrupo.chat?.otro?.id === eva.yo.id, 'privado desde el grupo sin solicitud');
            revisar((await api('POST', `/api/chats/${deGrupo.chat.id}/mensajes`, { texto: 'hola desde el grupo' }, b.token)).mensaje, 'escribir al privado abierto desde el grupo');
            await api('POST', `/api/chats/${grupo}/expulsar`, { usuario_id: eva.yo.id }, a.token);
            const enviar = async (texto, token) => (await api('POST', `/api/chats/${grupo}/mensajes`, { texto }, token)).mensaje;
            const m = await enviar('Hola @Beto, @beto y @caro', a.token);
            revisar(m.menciones.length === 1 && m.menciones[0] === uid, 'menciones únicas solo del grupo');
            const editar = (id, texto, token) => api('POST', `/api/mensajes/${id}/editar`, { texto }, token);
            const borrar = (id, token) => api('POST', `/api/mensajes/${id}/borrar`, {}, token);
            revisar((await editar(m.id, 'ajeno', b.token)).codigo === 403, 'no editar mensajes ajenos');
            revisar((await editar(m.id, 'fuera', c.token)).codigo === 404, 'no editar desde fuera');
            revisar((await editar(m.id, ' ', a.token)).codigo === 400, 'no editar en blanco');
            const cambio = (await editar(m.id, 'Hola @todos!', a.token)).mensaje;
            revisar(cambio.editado && cambio.menciones[0] === 'todos', 'edición con mención general');
            const leer = async () => (await api('GET', `/api/chats/${grupo}/mensajes`, null, b.token)).mensajes.find(x => x.id === m.id);
            await new Promise(r => setTimeout(r, 150));
            revisar(recibidos.some(e => e.tipo === 'editado' && e.mensaje.id === m.id), 'edición recibida en tiempo real');
            revisar((await leer()).texto === 'Hola @todos!', 'el otro miembro ve la edición');
            revisar((await borrar(m.id, b.token)).codigo === 403, 'un miembro no borra mensajes ajenos');
            await borrar(m.id, a.token);
            revisar((await leer()).borrado && !(await leer()).texto, 'eliminación para todos en grupo');
            revisar((await editar(m.id, 'revivir', a.token)).codigo === 404, 'un borrado no se reactiva');
            const otro = await enviar('mensaje', b.token);
            revisar((await editar(otro.id, 'admin', a.token)).codigo === 403, 'el admin no edita mensajes ajenos');
            revisar((await borrar(otro.id, a.token)).ok, 'admin modera grupo');
            const dm = (await api('POST', `/api/chats/${privado.chat.id}/mensajes`, { texto: 'DM' }, b.token)).mensaje;
            revisar((await editar(dm.id, 'Corregido', b.token)).mensaje?.texto === 'Corregido', 'editar en privado');
            revisar((await borrar(dm.id, a.token)).codigo === 403, 'el owner no modera conversaciones privadas');
            revisar((await borrar(dm.id, b.token)).ok, 'el autor puede eliminar para ambos');
            const perfil = usuario => api('POST', '/api/yo/perfil', { usuario, nombre: 'Alberto', info: 'En línea' }, b.token);
            revisar((await perfil('ana')).codigo === 409 && (await perfil('todos')).codigo === 400, 'usuarios repetidos y reservados');
            revisar((await perfil('123456789')).codigo === 400, 'no confundir un usuario nuevo con un teléfono');
            const nuevo = (await perfil('Beto.2')).yo;
            revisar(nuevo.id === uid && nuevo.usuario === 'beto.2' && nuevo.nombre === 'Alberto' && nuevo.info === 'En línea', 'perfil actualizado');
            revisar((await api('POST', '/api/privado', { usuario: 'beto.2' }, a.token)).chat.id === privado.chat.id, 'renombrar conserva el chat');
        }
        // 🗑️ Eliminar cuenta (solo owner)
        {
            const dd = c;
            const did = (await api('GET', '/api/yo', null, dd.token)).yo?.id;
            revisar((await api('POST', '/api/owner/eliminar-cuenta', { usuario_id: did }, b.token)).codigo === 403, 'solo el owner elimina cuentas');
            { const rr = await api('POST', '/api/owner/eliminar-cuenta', { usuario_id: did }, a.token); if (!rr.ok) console.log(rr); revisar(rr.ok, 'el owner elimina una cuenta'); }
            revisar((await api('GET', '/api/yo', null, dd.token)).codigo === 401, 'la cuenta eliminada queda fuera');
            revisar((await api('POST', '/api/entrar', { usuario: 'caro', clave: 'secreta3' })).codigo >= 400, 'la cuenta eliminada no puede entrar');
        }
        // 🗜️ Respuestas grandes comprimidas solo si el cliente lo pide, y con el mismo contenido
        {
            const crudo = (gzip) => new Promise((si, no) => require('http').get({ host: '127.0.0.1', port: servidor.address().port, path: '/api/chats',
                headers: { Authorization: 'Bearer ' + a.token, ...(gzip ? { 'Accept-Encoding': 'gzip' } : {}) } }, r => {
                const p = []; r.on('data', c => p.push(c)); r.on('end', () => si({ tipo: r.headers['content-encoding'], cuerpo: Buffer.concat(p) })); }).on('error', no));
            const normal = await crudo(false), chico = await crudo(true);
            revisar(!normal.tipo && normal.cuerpo.length > 1024, 'sin gzip llega tal cual');
            revisar(chico.tipo === 'gzip' && chico.cuerpo.length < normal.cuerpo.length / 2 && require('zlib').gunzipSync(chico.cuerpo).equals(normal.cuerpo), 'con gzip llega comprimido e igual');
        }
        ctl.abort();
    } catch (e) { fallos++; console.log('❌ La prueba explotó:', e); }
    console.log(fallos ? `🔴 ${fallos} fallo(s), ${ok} bien` : `🟢 Todo bien (${ok} revisiones)`);
    servidor.close(); fs.rmSync(process.env.DATOS, { recursive: true, force: true });
    process.exit(fallos ? 1 : 0);
});

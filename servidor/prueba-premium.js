// node --test servidor/prueba-premium.js · requiere ffmpeg para generar archivos de prueba.
const {test} = require('node:test');
const assert = require('node:assert/strict');
const {spawn,execFileSync} = require('node:child_process');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const {once} = require('node:events');

test('publicaciones reales, aviso SSE, estado de vídeo y persistencia', {timeout:30000}, async t => {
    const dir=fs.mkdtempSync(path.join(os.tmpdir(),'asuna-premium-'));
    let server, base;
    async function iniciar(){
        server=spawn(process.execPath,['-e',`require('./servidor').servidor.listen(0,'127.0.0.1',function(){console.log(this.address().port)})`],
            {env:{...process.env,DATOS:dir},cwd:__dirname,stdio:['ignore','pipe','inherit']});
        base='http://127.0.0.1:'+String((await once(server.stdout,'data'))[0]).trim();
    }
    async function detener(){
        if(server?.exitCode===null && !server.killed) {server.kill();await once(server,'exit');}
    }
    t.after(async()=>{await detener();fs.rmSync(dir,{recursive:true,force:true});});
    await iniciar();
    async function api(ruta,token,body,code=200) {
        const res=await fetch(base+'/api/'+ruta,{
            method:body?'POST':'GET', headers:{authorization:'Bearer '+token,'content-type':'application/json'},
            body:body?JSON.stringify(body):undefined
        });
        const data=await res.json();
        assert.equal(res.status,code,data.error);
        return data;
    }
    const cuenta=async(usuario,telefono)=> (await api('registro','',{usuario,telefono,clave:'solo-prueba'})).token;
    const a=await cuenta('primero','573001234567'), b=await cuenta('segundo','573001234568');
    const {id}=await api('espacios',a,{op:'crear',tipo:'Difusión',nombre:'Noticias'});
    await api('espacios',b,{op:'seguir',id});
    const ctl=new AbortController();
    const eventos=await fetch(base+'/eventos',{headers:{authorization:'Bearer '+b},signal:ctl.signal});
    const reader=eventos.body.getReader();
    const aviso=(async()=>{
        let buffer='';
        while(true){
            const {value,done}=await reader.read();
            if(done) throw Error('Flujo terminado sin aviso');
            buffer+=Buffer.from(value).toString();
            const partes=buffer.split('\n\n');
            buffer=partes.pop();
            for(const linea of partes) if(linea.startsWith('data: ')){
                const evento=JSON.parse(linea.slice(6));
                if(evento.tipo==='publicacion') return evento;
            }
        }
    })();
    async function subir(tipo,nombre,datos){
        const res=await fetch(base+'/api/subir?tipo='+tipo+'&nombre='+nombre,
            {method:'POST',headers:{authorization:'Bearer '+a},body:datos});
        assert.equal(res.status,200);
        return (await res.json()).subida;
    }
    for(const [medio,nombre,fuente] of [['video','clip.mp4','color=c=blue:s=160x120:d=1'],['audio','prueba.mp3','sine=frequency=400:duration=1'],['foto','foto.png','color=c=blue:s=160x120:d=0.04']]){
        const file=path.join(dir,nombre);
        execFileSync('ffmpeg',['-loglevel','error','-f','lavfi','-i',fuente,'-threads','1',file]);
        const datos=fs.readFileSync(file);
        const subida=await subir(medio,nombre,datos);
        const {post}=await api('espacios',a,{op:'publicar',id,medio,subida});
        if(medio==='video'){
            const e=await aviso;
            assert.equal(e.id,id);assert.equal(e.post,post);ctl.abort();
            const video_subida=await subir(medio,nombre,datos);
            const texto='😀'.repeat(300);
            const estado=await api('estados',a,{video_subida,texto});
            const item=(await api('estados',a)).estados.flatMap(g=>g.estados).find(x=>x.id===estado.id);
            assert.equal(item.texto,texto);
            assert.deepEqual(Buffer.from(await (await fetch(base+item.video)).arrayBuffer()),datos);
            await api('estados/'+estado.id+'/editar',a,{texto:texto+'x'},400);
            await api('estados/'+estado.id+'/borrar',a,{});
        }
        const pub=(await api('espacios',b,{op:'ver',id})).posts[0];
        assert.equal(pub.id,post);
        const ruta=(medio==='foto'?'/fotos/':'/archivos/')+pub.url;
        assert.deepEqual(Buffer.from(await (await fetch(base+ruta)).arrayBuffer()),datos);
    }
    const pendiente=await api('espacios',a,{op:'publicar',id,texto:'Sin conexión'});
    await detener(); await iniciar();
    const reconexion=await fetch(base+'/eventos',{headers:{authorization:'Bearer '+b},signal:AbortSignal.timeout(3000)});
    const flujo=reconexion.body.getReader();
    let recibido='';
    while(!recibido.includes('"post":'+pendiente.post)) {
        const {value,done}=await flujo.read();
        assert.equal(done,false);
        recibido+=Buffer.from(value).toString();
    }
    await flujo.cancel();
    const datos=await api('espacios',b,{op:'ver',id});
    assert.deepEqual(datos.posts.map(p=>p.medio),['','foto','audio','video']);
});

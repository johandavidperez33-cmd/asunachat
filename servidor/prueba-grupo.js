const fs = require('fs');
const os = require('os');
const path = require('path');
process.env.DATOS = fs.mkdtempSync(path.join(os.tmpdir(), 'asunachat-'));
process.env.PUERTO = '0';
const { servidor } = require('./servidor');
const assert = require('node:assert/strict');
const { test } = require('node:test');

test('señales de tres participantes sin conexión SSE', async t => {
    await new Promise(resolve => servidor.listen(0, '127.0.0.1', resolve));
    t.after(() => {
        servidor.close();
        fs.rmSync(process.env.DATOS, {recursive:true, force:true});
    });
    async function post(ruta, cuerpo, cuenta, codigo = 200) {
        const res = await fetch('http://127.0.0.1:' + servidor.address().port + '/api/' + ruta, {
            method:'POST', body:JSON.stringify(cuerpo),
            headers:{'Content-Type':'application/json', Authorization:'Bearer ' + cuenta?.token}
        });
        const datos = await res.json();
        assert.equal(res.status, codigo, datos.error);
        return datos;
    }
    const cuentas = [];
    for (const usuario of ['ana','beto','caro']) {
        cuentas.push(await post('registro',{usuario,nombre:usuario,clave:'secreta1',telefono:'57300111111'+cuentas.length}));
    }
    const [a,b,c] = cuentas;
    const chat = (await post('grupos',{nombre:'Grupo'},a)).chat.id;
    for (const usuario of ['beto','caro']) await post('chats/'+chat+'/agregar',{usuario},a);
    const unir = quien => post('grupollamada/unir',{chat,confirmar:true,video:true},quien);
    const {id} = await unir(a);
    await unir(b);
    const estado = (quien,recibido=0) => post('grupollamada/estado',{chat,id,recibido},quien);
    const enviar = (de,para,datos) => post('grupollamada/senal',{chat,id,para:para.yo.id,datos},de);
    await enviar(a,b,{ice:{candidate:'prueba'}});
    await enviar(a,b,{sdp:{type:'offer'}});
    assert.equal((await estado(c)).senales,undefined);
    assert.equal((await unir(c)).participantes.length,3);
    const lote = (await estado(b)).senales;
    assert.equal(lote.length,2);
    assert.deepEqual((await estado(b)).senales,lote);
    assert.deepEqual((await estado(b,lote[0].numero)).senales,[lote[1]]);
    assert.deepEqual((await estado(b,lote[1].numero)).senales,[]);
    await enviar(b,a,{sdp:{type:'answer'}});
    assert.equal((await estado(a)).senales[0].datos.sdp.type,'answer');
    await enviar(c,b,{sdp:{type:'offer'}});
    await post('grupollamada/salir',{chat,id},c);
    assert.deepEqual((await estado(b)).senales,[]);
});

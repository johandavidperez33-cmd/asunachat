package com.asuna.chat

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * 🧪 Modo prueba: un servidor de AsunaChat DENTRO del celular (cuando el servidor es "local").
 * Responde igual que el servidor de verdad, guarda todo en el celular y trae gente de prueba
 * (Asuna, Kirito, Yui) que contesta sola, con estados y un grupo, para probar la app sin internet.
 */
object ServidorLocal {
    private lateinit var archivo: File
    private lateinit var carpetaFotos: File
    private var d = JSONObject()
    private val principal = Handler(Looper.getMainLooper())
    private const val DIA = 24 * 60 * 60 * 1000L
    private val respuestas = listOf(
        "¡Jaja, sí! 😄", "Qué bien 🌸", "Cuéntame más", "Estoy de acuerdo", "Hmm… déjame pensarlo 🤔",
        "¡Me encanta!", "Ok, perfecto 👍", "Jajaja no puede ser 😂", "Te leo ✨", "¿En serio? 😮")

    fun iniciar(c: Context) {
        if (::archivo.isInitialized) return
        archivo = File(c.filesDir, "prueba.json")
        carpetaFotos = File(c.filesDir, "fotos_prueba").apply { mkdirs() }
        d = try { JSONObject(archivo.readText()) } catch (e: Exception) { JSONObject() }
        if (!d.has("usuarios")) sembrar()
        val antiguas=cada("usuarios").filter { it.has("clave") }
        antiguas.forEach { u ->
            if(!u.optBoolean("demo")) u.put("verificador",Verificador.crear(u.getString("clave")))
            u.remove("clave")
        }
        if(antiguas.isNotEmpty()) guardar()
        // 💭 Notas de prueba (nunca vencen)
        mapOf("asuna" to "Maratón de anime 🍿", "kirito" to "Entrenando ⚔️").forEach { (u, n) -> usuarioPorNombre(u)?.let { if (!it.has("nota")) it.put("nota", n) } }
    }

    // ---------- 🗄️ Datos ----------
    private fun lista(n: String): JSONArray = d.optJSONArray(n) ?: JSONArray().also { d.put(n, it) }
    private fun nuevoId(): Int { val n = d.optInt("sig", 1); d.put("sig", n + 1); return n }
    private fun guardar() = try { archivo.writeText(d.toString()) } catch (_: Exception) { }
    private fun ahora() = System.currentTimeMillis()
    private fun cada(n: String) = lista(n).let { a -> (0 until a.length()).map { a.getJSONObject(it) } }
    private fun usuario(id: Int) = cada("usuarios").firstOrNull { it.optInt("id") == id }
    private fun usuarioPorNombre(u: String) = cada("usuarios").firstOrNull { it.optString("usuario").equals(u.trim().removePrefix("@"), true) }
    private fun chat(id: Int) = cada("chats").firstOrNull { it.optInt("id") == id }
    private fun miembros(chatId: Int) = cada("miembros").filter { it.optInt("chat") == chatId }
    private fun miembro(chatId: Int, uid: Int) = miembros(chatId).firstOrNull { it.optInt("usuario") == uid }
    private fun quitar(n: String, f: (JSONObject) -> Boolean) {
        val viejo = lista(n); val nuevo = JSONArray()
        for (i in 0 until viejo.length()) viejo.getJSONObject(i).let { if (!f(it)) nuevo.put(it) }
        d.put(n, nuevo)
    }
    private fun bloqueo(de: Int, a: Int) = cada("bloqueos").any { it.optInt("de") == de && it.optInt("a") == a }
    private fun esDemo(uid: Int) = usuario(uid)?.optBoolean("demo") == true

    private fun crearUsuario(u: String, nombre: String, clave: String, demo: Boolean = false): JSONObject {
        val o = JSONObject().put("id", nuevoId()).put("usuario", u).put("nombre", nombre).put("verificador", if(demo) "" else Verificador.crear(clave)).put("info", if (demo) "Usuario de prueba 🧪" else "")
            .put("demo", demo)
        lista("usuarios").put(o); return o
    }
    private fun crearChat(tipo: String, nombre: String?, creador: Int, gente: List<Int>, admin: Int? = null): JSONObject {
        val c = JSONObject().put("id", nuevoId()).put("tipo", tipo).put("nombre", nombre ?: JSONObject.NULL).put("invitacion", if (tipo == "grupo") codigo().take(6) else "")
            .put("creado", ahora()).put("clave", if (tipo == "privado") gente.sorted().joinToString("-") else "")
        lista("chats").put(c)
        for (g in gente) lista("miembros").put(JSONObject().put("chat", c.optInt("id")).put("usuario", g).put("rol", if (g == admin) "admin" else "miembro").put("leido", 0).put("unido", ahora()))
        return c
    }
    private fun codigo() = (1..10).map { "abcdefghjkmnpqrstuvwxyz23456789".random() }.joinToString("")

    private fun sembrar() {
        d = JSONObject()
        val asuna = crearUsuario("asuna", "Asuna 🌸", "", true)
        val kirito = crearUsuario("kirito", "Kirito ⚔️", "", true)
        val yui = crearUsuario("yui", "Yui 💗", "", true)
        val g = crearChat("grupo", "Grupo de prueba 🧪", asuna.optInt("id"), listOf(asuna, kirito, yui).map { it.optInt("id") }, asuna.optInt("id"))
        mensaje(g.optInt("id"), null, "Asuna 🌸 creó el grupo \"Grupo de prueba 🧪\"", sistema = true)
        mensaje(g.optInt("id"), kirito.optInt("id"), "¡Bienvenidos al grupo de prueba!")
        val hace = ahora() - 3 * 60 * 60 * 1000L
        lista("estados").put(JSONObject().put("id", nuevoId()).put("usuario", asuna.optInt("id")).put("texto", "¡Hola! Así se ven las instantáneas ✨").put("color", "#1A1A1A").put("creado", hace).put("vistas", JSONArray()))
        lista("estados").put(JSONObject().put("id", nuevoId()).put("usuario", asuna.optInt("id")).put("texto", "Toca a la derecha para pasar 👉").put("color", "#2E2E2E").put("creado", hace + 60000).put("vistas", JSONArray()))
        lista("estados").put(JSONObject().put("id", nuevoId()).put("usuario", yui.optInt("id")).put("texto", "Buenos días 💗").put("color", "#3F3F3F").put("creado", ahora() - 40 * 60000).put("vistas", JSONArray()))
        guardar()
    }

    /** Borra todo lo del modo prueba y empieza de cero. */
    fun reiniciar() { carpetaFotos.listFiles()?.forEach { it.delete() }; sembrar() }

    // ---------- 🧩 Forma de los datos (igual que el servidor real) ----------
    private fun enLinea(uid: Int) = esDemo(uid) || uid == Api.miId
    private fun publico(u: JSONObject?): Any = u?.let {
        JSONObject().put("id", it.optInt("id")).put("usuario", it.optString("usuario")).put("nombre", it.optString("nombre"))
            .put("foto", it.optString("foto").ifEmpty { null } ?: JSONObject.NULL).put("info", it.optString("info"))
            .put("enLinea", enLinea(it.optInt("id"))).put("ultimaVez", JSONObject.NULL)
            .put("nota", it.optString("nota").takeIf { n -> n.isNotEmpty() && (it.optBoolean("demo") || it.optLong("notaCreado") > ahora() - DIA) } ?: JSONObject.NULL)
            .put("instantanea", it.optString("instantanea").takeIf { n -> n.isNotEmpty() && it.optLong("instCreado") > ahora() - DIA } ?: JSONObject.NULL)
    } ?: JSONObject.NULL

    private fun menciones(id: Int, autor: Int, texto: String): JSONArray {
        if ('@' !in texto || chat(id)?.optString("tipo") != "grupo") return JSONArray()
        val nombres = Menciones.nombres(texto)
        if ("todos" in nombres) return JSONArray().put("todos")
        return JSONArray(miembros(id).map { it.optInt("usuario") }
            .filter { it != autor && usuario(it)?.optString("usuario") in nombres })
    }

    private fun mensajeApp(m: JSONObject?): Any {
        if (m == null) return JSONObject.NULL
        val u = usuario(m.optInt("usuario"))
        val o = JSONObject().put("id", m.optInt("id")).put("chat", m.optInt("chat")).put("de", if (u == null) JSONObject.NULL else publico(u))
            .put("texto", if (m.optBoolean("borrado")) "" else m.optString("texto")).put("foto", if (m.optBoolean("borrado") || m.optString("foto").isEmpty()) JSONObject.NULL else m.optString("foto"))
            .put("editado", m.optLong("editado")).put("menciones", m.optJSONArray("menciones") ?: JSONArray())
            .put("borrado", m.optBoolean("borrado")).put("sistema", m.optBoolean("sistema")).put("creado", m.optLong("creado")).put("responde", JSONObject.NULL)
            .put("archivo", m.optJSONObject("archivo")?.takeIf { !m.optBoolean("borrado") } ?: JSONObject.NULL)
            .put("reacciones", reaccionesApp(m)).put("sticker", m.optBoolean("sticker") && !m.optBoolean("borrado")).put("unaVez", m.optInt("veces") > 0 && !m.optBoolean("borrado")).put("veces", if (m.optBoolean("borrado")) 0 else m.optInt("veces"))
        val r = m.optInt("responde_a")
        if (r > 0) cada("mensajes").firstOrNull { it.optInt("id") == r }?.let { x ->
            o.put("responde", JSONObject().put("id", r).put("nombre", usuario(x.optInt("usuario"))?.optString("nombre") ?: "")
                .put("texto", if (x.optBoolean("borrado")) "🚫 Mensaje eliminado" else x.optString("texto").ifEmpty { if (x.optString("foto").isNotEmpty()) "📷 Foto" else "" }))
        }
        return o
    }

    private fun reaccionesApp(m: JSONObject) = JSONArray().also { a ->
        val r = m.optJSONObject("reacciones") ?: return@also
        r.keys().forEach { k -> a.put(JSONObject().put("usuario", k.toInt()).put("emoji", r.optString(k))) }
    }

    private fun chatApp(c: JSONObject, uid: Int): JSONObject {
        val id = c.optInt("id")
        val ms = cada("mensajes").filter { it.optInt("chat") == id }
        val yo = miembro(id, uid)
        val sinLeer = ms.count { it.optInt("id") > (yo?.optInt("leido") ?: 0) && it.optInt("usuario") != uid }
        var nombre = c.optString("nombre"); var otro: Any = JSONObject.NULL; var foto: Any = c.optString("foto").ifEmpty { null } ?: JSONObject.NULL
        if (c.optString("tipo") == "privado") {
            val o = miembros(id).map { usuario(it.optInt("usuario")) }.firstOrNull { it?.optInt("id") != uid }
            otro = publico(o); nombre = o?.optString("nombre") ?: "Chat"
            (otro as? JSONObject)?.put("bloqueado", bloqueo(uid, o?.optInt("id") ?: 0)); foto = o?.optString("foto")?.ifEmpty { null } ?: JSONObject.NULL
        }
        val leidoTodos = miembros(id).filter { it.optInt("usuario") != uid }.minOfOrNull { it.optInt("leido") } ?: 0
        return JSONObject().put("id", id).put("tipo", c.optString("tipo")).put("nombre", nombre).put("foto", foto).put("otro", otro)
            .put("miembros", miembros(id).size).put("rol", yo?.optString("rol") ?: JSONObject.NULL).put("ultimo", mensajeApp(ms.lastOrNull()))
            .put("sinLeer", sinLeer).put("leidoPorTodos", leidoTodos)
    }

    private fun mensaje(chatId: Int, uid: Int?, texto: String, foto: String? = null, sistema: Boolean = false, respondeA: Int = 0, archivo: JSONObject? = null, sticker: Boolean = false, veces: Int = 0): JSONObject {
        val m = JSONObject().put("sticker", sticker).put("veces", veces).put("id", nuevoId()).put("chat", chatId).put("usuario", uid ?: 0).put("texto", texto).put("foto", foto ?: "")
            .put("sistema", sistema).put("borrado", false).put("responde_a", respondeA).put("creado", ahora())
        if (archivo != null) m.put("archivo", archivo)
        if (!sistema) m.put("menciones", menciones(chatId, uid ?: 0, texto))
        lista("mensajes").put(m)
        avisar(JSONObject().put("tipo", "mensaje").put("mensaje", mensajeApp(m)))
        return m
    }
    private fun sistema(chatId: Int, t: String) = mensaje(chatId, null, t, sistema = true)

    private fun avisar(e: JSONObject) = principal.post { Eventos.repartirLocal(e) }

    private fun guardarFoto(b64: String): String {
        val bytes = Base64.decode(b64, Base64.DEFAULT)
        if (bytes.size > 12 * 1024 * 1024) throw Api.Error(400, "La foto es muy pesada (máximo 12 MB)")
        val n = codigo() + codigo() + ".jpg"
        File(carpetaFotos, n).writeBytes(bytes); return n
    }
    fun guardarAdjuntoEspacio(uri: android.net.Uri, ext:String):String {
        val nombre="local-${Api.miId}-${java.util.UUID.randomUUID()}."+ext
        val destino=File(carpetaFotos,nombre)
        try {
            Api.contextoApp!!.contentResolver.openInputStream(uri)!!.use { input -> destino.outputStream().use { input.copyTo(it) } }
            return nombre
        } catch(e:Exception) { destino.delete(); throw e }
    }
    fun foto(ruta: String): ByteArray = File(carpetaFotos, ruta.substringAfterLast('/')).takeIf { it.exists() }?.readBytes() ?: throw Api.Error(404, "No existe")

    /** 🤖 La gente de prueba lee, escribe "escribiendo…" y responde sola. */
    private fun responderDemo(chatId: Int, ultimo: JSONObject) {
        val demos = miembros(chatId).map { it.optInt("usuario") }.filter { esDemo(it) }
        if (demos.isEmpty()) return
        principal.postDelayed({
            synchronized(this) {
                for (m in miembros(chatId)) if (esDemo(m.optInt("usuario"))) m.put("leido", ultimo.optInt("id"))
                guardar()
            }
            avisar(JSONObject().put("tipo", "leido").put("chat", chatId).put("usuario", demos[0]).put("hasta", ultimo.optInt("id")))
            val quien = demos.random()
            avisar(JSONObject().put("tipo", "escribiendo").put("chat", chatId).put("usuario", quien).put("nombre", usuario(quien)?.optString("nombre")))
            principal.postDelayed({
                synchronized(this) {
                    val t = ultimo.optString("texto").lowercase()
                    val r = when {
                        ultimo.optString("foto").isNotEmpty() -> "¡Qué buena foto! 📸"
                        ultimo.has("archivo") -> "Recibido 📎 ¡gracias!"
                        Regex("hola|buenas|hey").containsMatchIn(t) -> "¡Hola! 👋 ¿Cómo estás?"
                        "?" in t -> "Buena pregunta… creo que sí 🤔"
                        else -> respuestas.random()
                    }
                    // 🧪 Si mandaste una foto de una vez, te responden con otra igual para que la pruebes
                    if (ultimo.optInt("veces") > 0) mensaje(chatId, quien, "", ultimo.optString("foto"), veces = ultimo.optInt("veces"))
                    else mensaje(chatId, quien, r, respondeA = if (Math.random() < 0.3) ultimo.optInt("id") else 0)
                    guardar()
                }
            }, 1800)
        }, 900)
    }

    // ---------- 🛣️ Rutas ----------
    @Synchronized
    fun pedir(metodo: String, ruta: String, cuerpo: JSONObject?): JSONObject {
        val b = cuerpo ?: JSONObject()
        val camino = ruta.substringBefore('?')
        val consulta = ruta.substringAfter('?', "")
        fun param(n: String) = consulta.split('&').firstOrNull { it.startsWith("$n=") }?.substringAfter('=')?.let { java.net.URLDecoder.decode(it, "UTF-8") } ?: ""
        val partes = camino.trim('/').split('/')
        val r = when {
            camino == "/api/salud" -> JSONObject().put("ok", true)
            camino == "/api/registro" -> {
                val u = b.optString("usuario").trim().lowercase()
                if (Menciones.reservado(u) || u.length !in 3..20 || !Regex("^[a-z0-9_.]+$").matches(u)) throw Api.Error(400, "Usuario: mínimo 3 (letras, números, punto o guion bajo)")
                if (b.optString("clave").length < 6) throw Api.Error(400, "Contraseña: mínimo 6 caracteres")
                if (usuarioPorNombre(u) != null) throw Api.Error(409, "Ese usuario ya existe")
                val yo = crearUsuario(u, b.optString("nombre").trim().ifEmpty { u }, b.optString("clave"))
                bienvenida(yo)
                JSONObject().put("token", "local-" + yo.optInt("id")).put("yo", publico(yo))
            }
            camino == "/api/entrar" -> {
                val yo = usuarioPorNombre(b.optString("usuario"))
                if (yo == null || yo.optBoolean("demo") || !Verificador.valido(b.optString("clave"),yo.optString("verificador"))) throw Api.Error(401, "Usuario o contraseña incorrectos")
                JSONObject().put("token", "local-" + yo.optInt("id")).put("yo", publico(yo))
            }
            else -> conSesion(metodo, camino, partes, b, ::param)
        }
        guardar()
        return r
    }

    private fun bienvenida(yo: JSONObject) {
        val asuna = usuarioPorNombre("asuna")!!.optInt("id")
        val c = crearChat("privado", null, asuna, listOf(asuna, yo.optInt("id")))
        mensaje(c.optInt("id"), asuna, "¡Hola ${yo.optString("nombre")}! 🌸 Esto es el *modo prueba*: todo pasa dentro de tu celular. Escríbeme y te respondo.")
        cada("chats").firstOrNull { it.optString("tipo") == "grupo" && it.optString("nombre") == "Grupo de prueba 🧪" }?.let { g ->
            lista("miembros").put(JSONObject().put("chat", g.optInt("id")).put("usuario", yo.optInt("id")).put("rol", "miembro").put("leido", 0).put("unido", ahora()))
            sistema(g.optInt("id"), "${yo.optString("nombre")} se unió al grupo")
        }
    }

    private fun conSesion(metodo: String, camino: String, p: List<String>, b: JSONObject, param: (String) -> String): JSONObject {
        val uid = Api.token.removePrefix("local-").toIntOrNull() ?: 0
        val yo = usuario(uid) ?: throw Api.Error(401, "Sesión vencida, vuelve a entrar")
        fun chatDe(id: String): JSONObject {
            val c = chat(id.toIntOrNull() ?: 0)
            if (c == null || miembro(c.optInt("id"), uid) == null) throw Api.Error(404, "Ese chat no existe o ya no estás en él")
            return c
        }
        fun soloAdmin(c: JSONObject) {
            if (c.optString("tipo") != "grupo") throw Api.Error(400, "Eso es solo para grupos")
            if (miembro(c.optInt("id"), uid)?.optString("rol") != "admin") throw Api.Error(403, "Solo los admins del grupo pueden hacer eso")
        }
        val ok = JSONObject().put("ok", true)
        return when {
            camino == "/api/espacios" -> EspaciosLocales(lista("espacios"),::nuevoId,::usuario,::chat,::miembro).pedir(uid,metodo,b)
            camino == "/api/salir" -> ok
            camino == "/api/yo" && metodo == "GET" -> JSONObject().put("yo", publico(yo))
            camino == "/api/yo" -> { yo.put("nombre", b.optString("nombre").trim().ifEmpty { yo.optString("nombre") }); JSONObject().put("yo", publico(yo)) }
            camino == "/api/yo/perfil" && metodo == "POST" -> {
                val u = b.optString("usuario").trim().lowercase()
                val n = b.optString("nombre").trim()
                val info = b.optString("info").trim()
                if (n.length !in 1..40 || info.length > 140 || !u.matches(Regex("[a-z0-9_.]{3,20}")) ||
                    (u != yo.optString("usuario") && (Menciones.reservado(u))))
                    throw Api.Error(400, "Revisa el nombre, usuario e información")
                if (usuarioPorNombre(u)?.optInt("id")?.let { it != uid } == true) throw Api.Error(409, "Ese usuario ya existe")
                yo.put("usuario", u).put("nombre", n).put("info", info)
                JSONObject().put("yo", publico(yo))
            }
            camino == "/api/yo/instantanea" -> { yo.put("instantanea", if (b.has("foto")) guardarFoto(b.getString("foto")) else "").put("instCreado", ahora()); JSONObject().put("yo", publico(yo)) }
            camino == "/api/yo/nota" -> { yo.put("nota", b.optString("nota").trim().take(60)).put("notaCreado", ahora()); JSONObject().put("yo", publico(yo)) }
            camino == "/api/yo/info" -> { yo.put("info", b.optString("info").take(140)); JSONObject().put("yo", publico(yo)) }
            camino == "/api/yo/foto" -> { yo.put("foto", if (b.has("foto")) guardarFoto(b.getString("foto")) else ""); JSONObject().put("yo", publico(yo)) }
            camino == "/api/reportar" -> { lista("reportes").put(JSONObject().put("de", uid).put("tipo", b.optString("tipo")).put("id", b.optInt("id")).put("motivo", b.optString("motivo")).put("creado", ahora())); ok }
            camino == "/api/bloquear" -> {
                val id = b.optInt("usuario_id"); val si = b.optBoolean("bloquear", true)
                if (usuario(id) == null || id == uid) throw Api.Error(400, "Persona inválida")
                quitar("bloqueos") { it.optInt("de") == uid && it.optInt("a") == id }
                if (si) lista("bloqueos").put(JSONObject().put("de", uid).put("a", id))
                JSONObject().put("bloqueado", si)
            }
            camino == "/api/buscar" -> {
                val t = param("q").lowercase()
                JSONObject().put("usuarios", JSONArray(if (t.length < 2) emptyList() else cada("usuarios").filter {
                    it.optInt("id") != uid && it.optString("usuario").lowercase() == t.removePrefix("@")
                }.map { publico(it) })).put("mensajes", JSONArray(if (t.length < 2) emptyList() else cada("mensajes").filter { m ->
                    !m.optBoolean("borrado") && t in m.optString("texto").lowercase() && miembro(m.optInt("chat"), uid) != null
                }.takeLast(30).reversed().map { mensajeApp(it) }))
            }
            camino == "/api/chats" -> JSONObject().put("chats", JSONArray(cada("miembros").filter { it.optInt("usuario") == uid }
                .mapNotNull { chat(it.optInt("chat")) }.map { chatApp(it, uid) }
                .sortedByDescending { it.optJSONObject("ultimo")?.optLong("creado") ?: 0L }))
            camino == "/api/privado" -> {
                val otro = usuarioPorNombre(b.optString("usuario")) ?: throw Api.Error(404, "No existe ese usuario")
                if (b.has("grupo_id")) {
                    val grupo = b.optInt("grupo_id")
                    if (miembro(grupo, uid) == null || miembro(grupo, otro.optInt("id")) == null ||
                        otro.optInt("id") != b.optInt("usuario_id")) throw Api.Error(409, "Actualiza los miembros")
                }
                if (otro.optInt("id") == uid) throw Api.Error(400, "No puedes abrir un chat contigo mismo")
                val clave = listOf(uid, otro.optInt("id")).sorted().joinToString("-")
                val c = cada("chats").firstOrNull { it.optString("clave") == clave } ?: crearChat("privado", null, uid, listOf(uid, otro.optInt("id")))
                JSONObject().put("chat", chatApp(c, uid))
            }
            camino == "/api/grupos" -> {
                val n = b.optString("nombre").trim().ifEmpty { throw Api.Error(400, "Nombre del grupo: muy corto") }
                val c = crearChat("grupo", n, uid, listOf(uid), uid)
                sistema(c.optInt("id"), "${yo.optString("nombre")} creó el grupo \"$n\"")
                JSONObject().put("chat", chatApp(c, uid))
            }
            camino == "/api/unirse" -> {
                val cod = b.optString("codigo").trim().substringAfterLast('/')
                val c = cada("chats").firstOrNull { it.optString("tipo") == "grupo" && it.optString("invitacion").equals(cod, true) } ?: throw Api.Error(404, "Ese enlace de invitación no existe o ya cambió")
                if (miembro(c.optInt("id"), uid) == null) {
                    lista("miembros").put(JSONObject().put("chat", c.optInt("id")).put("usuario", uid).put("rol", "miembro").put("leido", 0).put("unido", ahora()))
                    sistema(c.optInt("id"), "${yo.optString("nombre")} se unió con el enlace")
                }
                JSONObject().put("chat", chatApp(c, uid))
            }
            camino == "/api/estados" && metodo == "POST" -> {
                if (b.optString("texto").isBlank() && !b.has("foto") && !b.has("musica")) throw Api.Error(400, "El estado está vacío")
                val texto=b.optString("texto")
                if(texto.codePointCount(0,texto.length)>300) throw Api.Error(400,"Máximo 300 caracteres")
                val e = JSONObject().put("id", nuevoId()).put("usuario", uid).put("texto", texto).put("color", b.optString("color", "#1A1A1A"))
                    .put("foto", if (b.has("foto")) guardarFoto(b.getString("foto")) else "").put("creado", ahora()).put("vistas", JSONArray())
                e.put("musica", b.optJSONObject("musica"))
                lista("estados").put(e)
                // La gente de prueba lo ve al rato
                principal.postDelayed({ synchronized(this) { listOf("asuna", "yui").forEach { n -> usuarioPorNombre(n)?.let { e.getJSONArray("vistas").put(it.optInt("id")) } }; guardar() } }, 4000)
                JSONObject().put("id", e.optInt("id"))
            }
            camino == "/api/estados" -> {
                quitar("estados") { ahora() - it.optLong("creado") > DIA }
                val grupos = cada("estados").groupBy { it.optInt("usuario") }.map { (u, est) ->
                    val mio = u == uid
                    JSONObject().put("usuario", publico(usuario(u))).put("mio", mio).put("estados", JSONArray(est.sortedBy { it.optLong("creado") }.map { e ->
                        val vistas = e.optJSONArray("vistas") ?: JSONArray()
                        val ids = (0 until vistas.length()).map { vistas.getInt(it) }
                        JSONObject().put("id", e.optInt("id")).put("texto", e.optString("texto")).put("color", e.optString("color"))
                            .put("foto", e.optString("foto").ifEmpty { null } ?: JSONObject.NULL).put("creado", e.optLong("creado"))
                            .put("musica", e.optJSONObject("musica")).put("visto", uid in ids).apply { if (mio) put("vistas", JSONArray(ids.mapNotNull { usuario(it)?.optString("nombre") })) }
                    }))
                }.sortedWith(compareByDescending<JSONObject> { it.optBoolean("mio") }
                    .thenByDescending { g -> g.getJSONArray("estados").let { a -> (0 until a.length()).any { !a.getJSONObject(it).optBoolean("visto") } } })
                JSONObject().put("estados", JSONArray(grupos))
            }
            p.size == 4 && p[1] == "estados" && p[3] == "visto" -> {
                cada("estados").firstOrNull { it.optInt("id") == p[2].toIntOrNull() }?.let { e ->
                    val v = e.optJSONArray("vistas") ?: JSONArray().also { e.put("vistas", it) }
                    if (e.optInt("usuario") != uid && (0 until v.length()).none { v.getInt(it) == uid }) v.put(uid)
                }; ok
            }
            p.size == 4 && p[1] == "estados" && p[3] == "borrar" -> { quitar("estados") { it.optInt("id") == p[2].toIntOrNull() && it.optInt("usuario") == uid }; ok }
            p.size == 4 && p[1] == "mensajes" && p[3] == "reaccion" -> {
                val m = cada("mensajes").firstOrNull { it.optInt("id") == p[2].toIntOrNull() } ?: throw Api.Error(404, "Ese mensaje no existe")
                val r = m.optJSONObject("reacciones") ?: JSONObject().also { m.put("reacciones", it) }
                val emoji = b.optString("emoji").trim()
                if (emoji.isEmpty() || r.optString(uid.toString()) == emoji) r.remove(uid.toString()) else r.put(uid.toString(), emoji)
                val lista = reaccionesApp(m)
                avisar(JSONObject().put("tipo", "reaccion").put("chat", m.optInt("chat")).put("id", m.optInt("id")).put("reacciones", lista))
                JSONObject().put("reacciones", lista)
            }
            metodo == "POST" && p.size == 4 && p[1] == "mensajes" && p[3] in listOf("editar", "borrar") -> {
                val m = cada("mensajes").firstOrNull { it.optInt("id") == p[2].toIntOrNull() } ?: throw Api.Error(404, "Ese mensaje no existe")
                val id = m.optInt("chat")
                val c = chatDe(id.toString())
                if (m.optBoolean("sistema") || m.optBoolean("borrado")) throw Api.Error(404, "Mensaje no disponible")
                if (p[3] == "editar") {
                    if (m.optInt("usuario") != uid) throw Api.Error(403, "Solo puedes editar tus mensajes")
                    if (c.optString("tipo") == "privado") {
                        val otro = miembros(id).firstOrNull { it.optInt("usuario") != uid }?.optInt("usuario") ?: 0
                        if (bloqueo(uid, otro) || bloqueo(otro, uid)) throw Api.Error(403, "Hay un bloqueo en este chat")
                    }
                    val t = b.optString("texto").trim()
                    if (t.length !in 1..4000 || m.optBoolean("sticker") || m.optInt("veces") > 0) throw Api.Error(400, "Edición inválida")
                    m.put("texto", t).put("editado", maxOf(ahora(), m.optLong("editado") + 1)).put("menciones", menciones(id, uid, t))
                    avisar(JSONObject().put("tipo", "editado").put("chat", id).put("mensaje", mensajeApp(m)))
                    JSONObject().put("mensaje", mensajeApp(m))
                } else {
                    if (m.optInt("usuario") != uid) soloAdmin(c)
                    m.put("borrado", true).put("texto", "").put("foto", "").remove("archivo")
                    m.remove("menciones")
                    avisar(JSONObject().put("tipo", "borrado").put("chat", id).put("id", m.optInt("id")))
                    ok
                }
            }
            p.size >= 3 && p[1] == "chats" -> {
                val c = chatDe(p[2]); val id = c.optInt("id")
                when (if (p.size == 3) "" else p[3]) {
                    "" -> {
                        val ms = miembros(id).map { m -> (publico(usuario(m.optInt("usuario"))) as JSONObject).put("rol", m.optString("rol")) }.sortedBy { it.optString("rol") }
                        JSONObject().put("chat", chatApp(c, uid)).put("miembros", JSONArray(ms))
                            .put("invitacion", c.optString("invitacion"))
                    }
                    "mensajes" -> if (metodo == "GET") {
                        val antes = param("antes").toIntOrNull() ?: 0
                        val ms = cada("mensajes").filter { it.optInt("chat") == id && (antes == 0 || it.optInt("id") < antes) }.takeLast(50)
                        JSONObject().put("mensajes", JSONArray(ms.map { mensajeApp(it) }))
                    } else {
                        if (c.optString("tipo") == "privado") miembros(id).firstOrNull { it.optInt("usuario") != uid }?.optInt("usuario")?.let { o ->
                            if (bloqueo(uid, o) || bloqueo(o, uid)) throw Api.Error(403, "No se puede enviar: hay un bloqueo en este chat") }
                        val t = b.optString("texto").trim().take(4000)
                        if (t.isEmpty() && !b.has("foto") && !b.has("archivo")) throw Api.Error(400, "El mensaje está vacío")
                        var arch: JSONObject? = null
                        if (b.has("archivo")) {
                            val bytes = Base64.decode(b.getString("archivo"), Base64.DEFAULT)
                            if (bytes.size > 50 * 1024 * 1024) throw Api.Error(400, "El archivo es muy pesado (máximo 50 MB)")
                            val nombre = b.optString("nombre", "archivo").replace(Regex("[\\\\/]"), "_").take(120)
                            val ext = Regex("\\.([A-Za-z0-9]{1,8})$").find(nombre)?.groupValues?.get(1)?.lowercase() ?: "bin"
                            val url = codigo() + codigo() + "." + ext
                            File(carpetaFotos, url).writeBytes(bytes)
                            arch = JSONObject().put("url", url).put("nombre", nombre).put("mime", b.optString("mime")).put("tam", bytes.size)
                                .put("tipo", b.optString("tipo").takeIf { it in listOf("video", "audio", "voz", "documento") } ?: "documento")
                        }
                        val m = mensaje(id, uid, t, if (b.has("foto")) guardarFoto(b.getString("foto")) else null, respondeA = b.optInt("responde_a"), archivo = arch, sticker = b.optBoolean("sticker") && b.has("foto"),
                            // ① / ② se guarda ANTES de avisar a la app (antes llegaba como foto normal)
                            veces = if (b.has("foto") || arch?.optString("tipo") in listOf("video", "audio", "voz")) (if (b.optBoolean("una_vez")) 1 else b.optInt("una_vez")).coerceIn(0, 2) else 0)
                        miembro(id, uid)?.put("leido", m.optInt("id"))
                        responderDemo(id, m)
                        JSONObject().put("mensaje", mensajeApp(m))
                    }
                    "leido" -> {
                        val ult = cada("mensajes").filter { it.optInt("chat") == id }.maxOfOrNull { it.optInt("id") } ?: 0
                        miembro(id, uid)?.put("leido", ult); ok
                    }
                    "escribiendo" -> ok
                    "nombre" -> { soloAdmin(c); c.put("nombre", b.optString("nombre").trim()); sistema(id, "${yo.optString("nombre")} cambió el nombre del grupo a \"${b.optString("nombre").trim()}\""); ok }
                    "foto" -> { soloAdmin(c); c.put("foto", if (b.has("foto")) guardarFoto(b.getString("foto")) else ""); sistema(id, "${yo.optString("nombre")} cambió la foto del grupo"); ok }
                    "invitacion" -> { soloAdmin(c); c.put("invitacion", codigo().take(6)); JSONObject().put("invitacion", c.optString("invitacion")) }
                    "agregar" -> {
                        soloAdmin(c)
                        val u = usuarioPorNombre(b.optString("usuario")) ?: throw Api.Error(404, "No existe ese usuario")
                        if (miembro(id, u.optInt("id")) != null) throw Api.Error(409, "${u.optString("nombre")} ya está en el grupo")
                        lista("miembros").put(JSONObject().put("chat", id).put("usuario", u.optInt("id")).put("rol", "miembro").put("leido", 0).put("unido", ahora()))
                        sistema(id, "${yo.optString("nombre")} agregó a ${u.optString("nombre")}"); ok
                    }
                    "expulsar" -> {
                        soloAdmin(c)
                        val u = usuario(b.optInt("usuario_id")) ?: throw Api.Error(404, "Esa persona no está en el grupo")
                        sistema(id, "${yo.optString("nombre")} expulsó a ${u.optString("nombre")}")
                        quitar("miembros") { it.optInt("chat") == id && it.optInt("usuario") == u.optInt("id") }; ok
                    }
                    "admin" -> {
                        soloAdmin(c)
                        val m = miembro(id, b.optInt("usuario_id")) ?: throw Api.Error(404, "Esa persona no está en el grupo")
                        val hacer = b.optBoolean("admin")
                        if (!hacer && miembros(id).count { it.optString("rol") == "admin" } <= 1) throw Api.Error(400, "El grupo necesita al menos un admin")
                        m.put("rol", if (hacer) "admin" else "miembro")
                        sistema(id, "${usuario(m.optInt("usuario"))?.optString("nombre")} " + if (hacer) "ahora es admin" else "ya no es admin"); ok
                    }
                    "salir" -> {
                        if (c.optString("tipo") != "grupo") throw Api.Error(400, "Solo se puede salir de grupos")
                        sistema(id, "${yo.optString("nombre")} salió del grupo")
                        quitar("miembros") { it.optInt("chat") == id && it.optInt("usuario") == uid }
                        val quedan = miembros(id)
                        if (quedan.isNotEmpty() && quedan.none { it.optString("rol") == "admin" }) quedan[0].put("rol", "admin"); ok
                    }
                    else -> throw Api.Error(404, "No existe")
                }
            }
            else -> throw Api.Error(404, "No existe")
        }
    }
}

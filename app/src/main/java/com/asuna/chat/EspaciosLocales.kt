package com.asuna.chat

import org.json.JSONArray
import org.json.JSONObject

/** Directorio persistido exclusivamente en la base del modo local explícito. */
internal class EspaciosLocales(
    private val datos: JSONArray,
    private val nuevoId: () -> Int,
    private val usuario: (Int) -> JSONObject?,
    private val grupo: (Int) -> JSONObject?,
    private val miembro: (Int, Int) -> JSONObject?,
) {
    private fun JSONArray.filas() = List(length()) { getJSONObject(it) }

    private fun denegar(): Nothing = throw Api.Error(403, "No tienes permiso para esta acción")

    fun pedir(uid: Int, metodo: String, b: JSONObject): JSONObject {
        val yo = uid.toString()
        val r = JSONObject()
        if (metodo == "GET")
            return r.put(
                "lista",
                JSONArray(
                    datos.filas().asReversed().map { e ->
                        val roles = e.getJSONObject("roles")
                        JSONObject()
                            .put("id", e.getInt("id"))
                            .put("tipo", e.getString("tipo"))
                            .put("nombre", e.getString("nombre"))
                            .put("propietario", e.getInt("propietario"))
                            .put("total", roles.length())
                            .put("admin", roles.opt(yo) ?: JSONObject.NULL)
                    }
                ),
            )
        val op = b.optString("op")
        if (op == "crear") {
            val nombre = b.optString("nombre").trim()
            val tipo = b.optString("tipo")
            if (nombre.length !in 1..60 || tipo !in listOf("Red", "Difusión"))
                throw Api.Error(400, "Revisa el nombre y el tipo")
            val id = nuevoId()
            datos.put(
                JSONObject()
                    .put("id", id)
                    .put("nombre", nombre)
                    .put("tipo", tipo)
                    .put("propietario", uid)
                    .put("roles", JSONObject().put(yo, 1))
                    .put("grupos", JSONObject())
                    .put("posts", JSONArray())
            )
            return r.put("id", id)
        }
        val e =
            datos.filas().find { it.getInt("id") == b.optInt("id") }
                ?: throw Api.Error(404, "Espacio inexistente")
        val roles = e.getJSONObject("roles")
        val propietario = uid == e.getInt("propietario")
        val enlaces = e.getJSONObject("grupos")
        val posts = e.getJSONArray("posts")
        if (op == "seguir") {
            if (!roles.has(yo)) roles.put(yo, 0)
            return r.put("ok", true)
        }
        if (!roles.has(yo)) denegar()
        when (op) {
            "salir" -> {
                if (propietario) denegar()
                roles.remove(yo)
            }
            "ver" -> {
                val personas = JSONArray()
                if (propietario)
                    roles.keys().forEach { key ->
                        if (key != yo)
                            usuario(key.toInt())?.let { u ->
                                personas.put(
                                    JSONObject()
                                        .put("id", u.getInt("id"))
                                        .put("nombre", u.getString("nombre"))
                                        .put("admin", roles.getInt(key))
                                )
                            }
                    }
                val grupos = JSONArray()
                enlaces.keys().forEach { key ->
                    grupo(key.toInt())?.let { g ->
                        grupos.put(
                            JSONObject()
                                .put("id", key.toInt())
                                .put("nombre", g.getString("nombre"))
                                .put("invitacion", g.getString("invitacion"))
                                .put("dentro", miembro(key.toInt(), uid) != null)
                        )
                    }
                }
                val pagina =
                    posts
                        .filas()
                        .asReversed()
                        .filter { it.getInt("id") < b.optInt("antes", Int.MAX_VALUE) }
                        .take(30)
                        .map { p ->
                            val votos = p.getJSONObject("votos")
                            val conteo =
                                votos
                                    .keys()
                                    .asSequence()
                                    .map { votos.getString(it) }
                                    .groupingBy { it }
                                    .eachCount()
                            JSONObject(p.toString()).apply {
                                remove("votos")
                                put("mia", votos.optString(yo))
                                put(
                                    "reacciones",
                                    JSONArray(
                                        conteo.map { (emoji, n) ->
                                            JSONObject().put("emoji", emoji).put("n", n)
                                        }
                                    ),
                                )
                            }
                        }
                return r.put("posts", JSONArray(pagina))
                    .put("grupos", grupos)
                    .put("personas", personas)
            }
            "reaccion" -> {
                val p =
                    posts.filas().find { it.getInt("id") == b.optInt("post") }
                        ?: throw Api.Error(404, "Publicación inexistente")
                val votos = p.getJSONObject("votos")
                val emoji = b.getString("emoji")
                if (emoji.isEmpty()) votos.remove(yo) else votos.put(yo, emoji)
            }
            "admin" -> {
                val key = b.getInt("uid").toString()
                if (!propietario || key == yo || !roles.has(key)) denegar()
                roles.put(key, if (b.optBoolean("admin")) 1 else 0)
            }
            "vincular",
            "quitar" -> {
                if (roles.getInt(yo) != 1 || e.getString("tipo") != "Red") denegar()
                val chat = b.getInt("chat")
                if (op == "quitar") enlaces.remove(chat.toString())
                else {
                    if (
                        grupo(chat)?.optString("tipo") != "grupo" ||
                            miembro(chat, uid)?.optString("rol") != "admin"
                    )
                        denegar()
                    enlaces.put(chat.toString(), true)
                }
            }
            "publicar" -> {
                if (roles.getInt(yo) != 1) denegar()
                val t = b.optString("texto").trim()
                val url = b.optString("subida")
                if (t.length > 4000 || (t.isBlank() && url.isEmpty()))
                    throw Api.Error(400, "Revisa tu publicación")
                if (
                    url.isNotEmpty() &&
                        !Regex("local-${uid}-[a-f0-9-]+[.][a-zA-Z0-9]+").matches(url)
                )
                    denegar()
                val id = nuevoId()
                posts.put(
                    JSONObject()
                        .put("id", id)
                        .put("texto", t)
                        .put("url", url)
                        .put("medio", b.optString("medio"))
                        .put("votos", JSONObject())
                        .put("creado", System.currentTimeMillis())
                )
                return r.put("post", id)
            }
            else -> denegar()
        }
        return r.put("ok", true)
    }
}

package com.asuna.chat

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Person
import android.app.RemoteInput
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.Icon
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject

/**
 * 🔔 Notificaciones bonitas, como WhatsApp:
 * - Mensajes en forma de conversación (foto con inicial, nombre, varios mensajes juntos) con botones
 *   "Responder" (se escribe ahí mismo) y "Marcar como leído".
 * - Llamadas que suenan con el timbre del celular aunque la app esté cerrada, con "Contestar" y "Rechazar".
 */
object Notificaciones {
    private const val CANAL_MENSAJES = "mensajes_v3"   // v3: con burbujas flotantes
    private const val CANAL_LLAMADAS = "llamadas_timbre"
    private const val CANAL_GRUPOS = "grupos_avisos"
    const val ROSA = 0xFFFF6FAE.toInt()

    /** Últimos mensajes de cada chat que todavía no se han abierto (para mostrarlos juntos). */
    /** Un mensaje de la notificación: quién, texto, hora, su foto de perfil y la foto enviada (si mandó una). */
    private data class Msj(val quien: String, val texto: String, val hora: Long, val foto: String? = null, val imagen: String? = null, val id: Int = 0)
    private val historial = mutableMapOf<Int, MutableList<Msj>>()
    /** Fotos ya listas (redondas) para las notificaciones, por nombre de archivo. */
    private val redondas = android.util.LruCache<String, Bitmap>(60)

    private fun nm(c: Context) = c.getSystemService(NotificationManager::class.java)

    private fun canales(c: Context) {
        val nm = nm(c)
        try { nm.deleteNotificationChannel("mensajes"); nm.deleteNotificationChannel("mensajes_v2"); nm.deleteNotificationChannel("llamadas") } catch (_: Exception) { }   // los canales viejos
        nm.createNotificationChannel(NotificationChannel(CANAL_MENSAJES, "Mensajes", NotificationManager.IMPORTANCE_HIGH).apply {
            enableLights(true); lightColor = ROSA; enableVibration(true); vibrationPattern = longArrayOf(0, 180, 90, 180)
            if (Build.VERSION.SDK_INT >= 29) setAllowBubbles(true) })
        // 🫧 Canal callado solo para abrir un chat en burbuja a mano (sin sonar)
        nm.createNotificationChannel(NotificationChannel("burbujas", "Burbujas de chat", NotificationManager.IMPORTANCE_HIGH).apply {
            setSound(null, null); enableVibration(false); if (Build.VERSION.SDK_INT >= 29) setAllowBubbles(true) })
        nm.createNotificationChannel(NotificationChannel(CANAL_GRUPOS, "Avisos de grupos", NotificationManager.IMPORTANCE_DEFAULT))
        // 📞 Las llamadas usan el timbre del celular (como una llamada normal)
        nm.createNotificationChannel(NotificationChannel(CANAL_LLAMADAS, "Llamadas", NotificationManager.IMPORTANCE_HIGH).apply {
            setSound(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE),
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
            enableVibration(true); vibrationPattern = longArrayOf(0, 900, 700, 900, 700)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC })
    }

    /** Círculo de color con la inicial del nombre (la "foto" de la notificación). */
    /** 👤 Foto de perfil redonda; si no hay, un círculo elegante con degradado y la inicial. */
    private fun circulo(c: Context, nombre: String, foto: String? = null): Icon {
        val lado = (64 * c.resources.displayMetrics.density).toInt()
        foto?.let { f -> redondas.get(f)?.let { return Icon.createWithBitmap(it) } }
        val bmp = Bitmap.createBitmap(lado, lado, Bitmap.Config.ARGB_8888)
        val cv = Canvas(bmp)
        val pares = arrayOf(intArrayOf(0xFFFF7EB3.toInt(), 0xFF8E54E9.toInt()), intArrayOf(0xFF4FACFE.toInt(), 0xFF6A5AF9.toInt()),
            intArrayOf(0xFFF6D365.toInt(), 0xFFFDA085.toInt()), intArrayOf(0xFF43E97B.toInt(), 0xFF2BB5A0.toInt()),
            intArrayOf(0xFFD4B483.toInt(), 0xFF8A6D3B.toInt()), intArrayOf(0xFFFA709A.toInt(), 0xFFFEE140.toInt()))
        val par = pares[Math.abs(nombre.hashCode()) % pares.size]
        cv.drawCircle(lado / 2f, lado / 2f, lado / 2f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = android.graphics.LinearGradient(0f, 0f, lado.toFloat(), lado.toFloat(), par[0], par[1], android.graphics.Shader.TileMode.CLAMP) })
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt(); textSize = lado * 0.42f; textAlign = Paint.Align.CENTER
            typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL) }
        cv.drawText(nombre.trim().take(1).uppercase().ifEmpty { "?" }, lado / 2f, lado / 2f - (p.descent() + p.ascent()) / 2, p)
        return Icon.createWithBitmap(bmp)
    }

    /** Recorta una foto en círculo (para la notificación). */
    private fun redonda(b: Bitmap, lado: Int): Bitmap {
        val out = Bitmap.createBitmap(lado, lado, Bitmap.Config.ARGB_8888)
        val cv = Canvas(out)
        val esc = maxOf(lado.toFloat() / b.width, lado.toFloat() / b.height)
        val m = android.graphics.Matrix().apply { setScale(esc, esc); postTranslate((lado - b.width * esc) / 2f, (lado - b.height * esc) / 2f) }
        val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply { shader = android.graphics.BitmapShader(b, android.graphics.Shader.TileMode.CLAMP, android.graphics.Shader.TileMode.CLAMP).apply { setLocalMatrix(m) } }
        cv.drawCircle(lado / 2f, lado / 2f, lado / 2f, p)
        return out
    }

    /** Baja las fotos que hacen falta (perfiles y la foto enviada) y luego pinta. Si algo tarda, pinta igual a los 2,5 s. */
    private fun conFotos(c: Context, perfiles: List<String>, imagen: String?, listo: () -> Unit) {
        Imagenes.iniciar(c)
        val falta = perfiles.filter { redondas.get(it) == null }.distinct()
        var pendientes = falta.size + (if (imagen != null && archivoNotif(c, imagen)?.exists() != true) 1 else 0)
        var hecho = false
        val h = android.os.Handler(android.os.Looper.getMainLooper())
        fun uno() { pendientes--; if (pendientes <= 0 && !hecho) { hecho = true; listo() } }
        if (pendientes == 0) { listo(); return }
        h.postDelayed({ if (!hecho) { hecho = true; listo() } }, 2500)
        val lado = (64 * c.resources.displayMetrics.density).toInt()
        for (f in falta) Imagenes.cargar(f, 256) { b -> if (b != null) redondas.put(f, redonda(b, lado)); uno() }
        if (imagen != null && archivoNotif(c, imagen)?.exists() != true) Imagenes.cargar(imagen, 900) { b ->
            if (b != null) Thread { try { archivoNotif(c, imagen)?.outputStream()?.use { b.compress(Bitmap.CompressFormat.JPEG, 85, it) } } catch (_: Exception) { }; h.post { uno() } }.start() else uno() }
    }
    private fun archivoNotif(c: Context, foto: String) = try { java.io.File(c.cacheDir, "notif").apply { mkdirs() }.let { java.io.File(it, foto.replace(Regex("[^A-Za-z0-9._-]"), "_") + ".jpg") } } catch (_: Exception) { null }

    /** Nombre y tipo del chat, según la lista guardada en el celular. */
    private fun infoChat(c: Context, chat: Int): JSONObject? = try {
        val lista = JSONArray(c.getSharedPreferences("asunachat_cache", Context.MODE_PRIVATE).getString("chats", "[]"))
        (0 until lista.length()).map { lista.getJSONObject(it) }.firstOrNull { it.optInt("id") == chat }
    } catch (_: Exception) { null }

    fun actualizarMensaje(c: Context, chat: Int, id: Int, m: JSONObject?) {
        val lista = historial[chat] ?: return
        val i = lista.indexOfFirst { it.id == id }
        if (i < 0) return
        if (m == null) lista.removeAt(i) else lista[i] = lista[i].copy(texto = textoDe(m))
        if (lista.isEmpty()) limpiar(c, chat) else pintarMensajes(c, chat, sonar = false)
    }

    private fun textoDe(m: JSONObject): String =
        (if (Menciones.paraMi(m)) (if (m.optJSONArray("menciones")?.optString(0) == "todos") "Mencionó a todos · " else "Te mencionó · ") else "") + m.optString("texto").ifEmpty {
        when {
            m.optBoolean("sticker") -> "💟 Sticker"
            !m.isNull("foto") && m.optString("foto").isNotEmpty() -> "📷 Foto"
            m.optJSONObject("archivo")?.optString("tipo") == "voz" -> "🎤 Nota de voz"
            m.optJSONObject("archivo")?.optString("tipo") == "audio" || m.optJSONObject("archivo")?.optString("mime")?.startsWith("audio") == true -> "🎵 Audio"
            m.optJSONObject("archivo")?.optString("tipo") == "video" -> "🎥 Video"
            m.optJSONObject("archivo") != null -> "📄 Archivo"
            else -> "Mensaje"
        }
    }

    // ---------- 💬 Mensajes ----------
    fun mensaje(c: Context, m: JSONObject, de: JSONObject) {
        val chat = m.optInt("chat")
        val callados = c.getSharedPreferences("asunachat", Context.MODE_PRIVATE).getStringSet("silenciadosChats", emptySet()) ?: emptySet()
        if (chat.toString() in callados && !Menciones.paraMi(m)) return
        if(Acceso.privado(chat)) return reservado(c,chat)
        val lista = historial.getOrPut(chat) { mutableListOf() }
        val imagen = m.optString("foto").takeIf { !m.isNull("foto") && it.isNotEmpty() && !m.optBoolean("unaVez") && !m.optBoolean("sticker") }
        val fotoDe = de.optString("foto").takeIf { !de.isNull("foto") && it.isNotEmpty() }
        lista.add(Msj(de.optString("nombre", "Alguien"), textoDe(m), m.optLong("creado", System.currentTimeMillis()), fotoDe, imagen, m.optInt("id")))
        while (lista.size > 8) lista.removeAt(0)
        val info = infoChat(c, chat)
        val perfiles = listOfNotNull(fotoDe, Api.yo.optString("foto").takeIf { it.isNotEmpty() && it != "null" },
            info?.optString("foto")?.takeIf { it.isNotEmpty() && it != "null" })
        conFotos(c, perfiles, imagen) { pintarMensajes(c, chat, sonar = true) }
    }

    fun publicacion(c:Context,e:JSONObject) {
        val id=e.optInt("id")
        val clave="publicacion.${Api.miId}.$id"
        val post=e.optInt("post")
        if(post<=Api.prefs.getInt(clave,0)) return
        canales(c)
        val i=Intent(c,EspaciosActivity::class.java).putExtra("id",id).putExtra("tipo",e.optString("seccion"))
            .putExtra("cuenta",Api.miId)
        val abrir=PendingIntent.getActivity(c,id,i,PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n=Notification.Builder(c,CANAL_GRUPOS).setSmallIcon(R.drawable.ic_grupo)
            .setContentTitle(if(Acceso.protegido(0)) "AsunaChat" else e.optString("nombre"))
            .setContentText("Nueva publicación").setVisibility(Notification.VISIBILITY_PRIVATE)
            .setContentIntent(abrir).setAutoCancel(true).build()
        try {
            if(nm(c).areNotificationsEnabled()) {
                nm(c).notify("espacio",id,n)
                Api.prefs.edit().putInt(clave,post).apply()
            }
        } catch(_:SecurityException) {}
    }
    fun ocultar(c:Context,chat:Int) {
        if(chat==0) historial.clear() else historial.remove(chat)
        nm(c).activeNotifications.filter { it.id==RESUMEN || it.id==chat || it.id==300000+chat ||
            (chat==0 && it.notification.channelId in listOf(CANAL_MENSAJES,CANAL_GRUPOS)) }.forEach { nm(c).cancel(it.tag,it.id) }
    }
    /** 📞📹 Te están llamando por WhatsApp: aviso con "Rechazar" y "Contestar" (voz o video). */
    fun llamadaWhatsApp(c: Context, e: org.json.JSONObject) {
        canales(c)
        val chat = e.optInt("chat")
        val contestable = e.optBoolean("puedeContestar")   // 📞 llamada de voz: se puede contestar aquí
        val pantalla = Intent(c, WaLlamadaActivity::class.java).putExtra("id", e.optString("id")).putExtra("chat", chat).putExtra("nombre", e.optString("nombre"))
            .putExtra("video", e.optBoolean("video")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val abrir = if (contestable) PendingIntent.getActivity(c, 741000 + chat, pantalla, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            else PendingIntent.getActivity(c, 740000 + chat, Intent(c, ChatActivity::class.java).putExtra("chat", chat), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val rechazar = PendingIntent.getBroadcast(c, 740000 + chat, Intent(c, AccionNotificacion::class.java).setAction(AccionNotificacion.RECHAZAR_WA).putExtra("wa", e.optString("id")),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = Notification.Builder(c, CANAL_LLAMADAS).setSmallIcon(R.drawable.ic_chat)
            .setContentTitle((if (e.optBoolean("video")) "📹 Videollamada" else "📞 Llamada") + " de WhatsApp")
            .setContentText(e.optString("nombre") + (if (contestable) " te está llamando" else " te está llamando · contesta en tu celular"))
            .setCategory(Notification.CATEGORY_CALL).setContentIntent(abrir).setAutoCancel(true)
            .apply { if (contestable) setFullScreenIntent(abrir, true) }
            .addAction(Notification.Action.Builder(null, "Rechazar", rechazar).build())
            .apply { if (contestable) addAction(Notification.Action.Builder(null, "Contestar", abrir).build()) }.build()
        try { nm(c).notify(LLAMADA_WA, n) } catch (_: SecurityException) {}
    }
    fun finLlamadaWhatsApp(c: Context) { nm(c).cancel(LLAMADA_WA) }
    private const val LLAMADA_WA = 740001

    private fun reservado(c:Context,chat:Int) {
        canales(c)
        val i=Intent(c,if(chat==0) MainActivity::class.java else ChatActivity::class.java).putExtra("chat",chat)
        val abrir=PendingIntent.getActivity(c,chat,i,PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n=Notification.Builder(c,CANAL_MENSAJES).setSmallIcon(R.drawable.ic_chat)
            .setContentTitle("AsunaChat").setContentText("Nueva actividad privada")
            .setVisibility(Notification.VISIBILITY_SECRET).setContentIntent(abrir).setAutoCancel(true).build()
        try { nm(c).notify(if(chat==0) 710001 else chat,n) } catch(_:SecurityException) {}
    }
    private fun pintarMensajes(c: Context, chat: Int, sonar: Boolean) {
        if(Acceso.privado(chat)) return reservado(c,chat)
        canales(c)
        val lista = historial[chat] ?: return
        val info = infoChat(c, chat)
        val grupo = info?.optString("tipo") == "grupo"
        val miFoto = Api.yo.optString("foto").takeIf { it.isNotEmpty() && it != "null" }
        val yo = Person.Builder().setName("Tú").setIcon(circulo(c, Api.yo.optString("nombre", "Tú"), miFoto)).build()
        val estilo = Notification.MessagingStyle(yo)
        if (grupo) { estilo.conversationTitle = info?.optString("nombre"); estilo.isGroupConversation = true }
        val personas = mutableMapOf<String, Person>()
        for (x in lista) {
            val p = if (x.quien == "Tú") null else personas.getOrPut(x.quien) { Person.Builder().setName(x.quien).setKey(x.quien).setIcon(circulo(c, x.quien, x.foto)).build() }
            val msj = Notification.MessagingStyle.Message(x.texto, x.hora, p)
            // 📷 Foto enviada: se ve la imagen dentro de la notificación
            x.imagen?.let { f -> archivoNotif(c, f)?.takeIf { it.exists() }?.let { arch ->
                try {
                    val uri = androidx.core.content.FileProvider.getUriForFile(c, c.packageName + ".archivos", arch)
                    c.grantUriPermission("com.android.systemui", uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    msj.setData("image/jpeg", uri)
                } catch (_: Exception) { } } }
            estilo.addMessage(msj)
        }
        val abrir = PendingIntent.getActivity(c, chat, Intent(c, ChatActivity::class.java).putExtra("chat", chat)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        // ✍️ Responder desde la notificación (la caja de texto necesita un PendingIntent que se pueda llenar)
        val responder = PendingIntent.getBroadcast(c, chat * 10 + 1, Intent(c, AccionNotificacion::class.java).setAction(AccionNotificacion.RESPONDER).putExtra("chat", chat),
            PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0))
        val leido = PendingIntent.getBroadcast(c, chat * 10 + 2, Intent(c, AccionNotificacion::class.java).setAction(AccionNotificacion.LEIDO).putExtra("chat", chat),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val accionResponder = Notification.Action.Builder(Icon.createWithResource(c, R.drawable.ic_responder), "Responder", responder)
            .addRemoteInput(RemoteInput.Builder("texto").setLabel("Escribe un mensaje…").build())
            .setSemanticAction(Notification.Action.SEMANTIC_ACTION_REPLY).setAllowGeneratedReplies(true).build()
        val accionLeido = Notification.Action.Builder(Icon.createWithResource(c, R.drawable.ic_leido), "Marcar como leído", leido)
            .setSemanticAction(Notification.Action.SEMANTIC_ACTION_MARK_AS_READ).build()
        val ultimo = lista.last()
        val n = Notification.Builder(c, CANAL_MENSAJES)
            .setSmallIcon(R.drawable.ic_chatburbuja).setColor(ROSA)
            .setLargeIcon(if (grupo) circulo(c, info?.optString("nombre") ?: "G", info?.optString("foto")?.takeIf { it.isNotEmpty() && it != "null" }) else circulo(c, ultimo.quien, ultimo.foto))
            .setStyle(estilo).setContentIntent(abrir).setAutoCancel(true)
            .setCategory(Notification.CATEGORY_MESSAGE).setNumber(lista.size)
            .setGroup("chats").setOnlyAlertOnce(!sonar)
            .addAction(accionResponder).addAction(accionLeido)
            .apply { if (conBurbuja(c, chat)) burbuja(c, this, chat, if (grupo) info?.optString("nombre") ?: "Grupo" else ultimo.quien,
                if (grupo) info?.optString("foto")?.takeIf { it.isNotEmpty() && it != "null" } else ultimo.foto) }
            .build()
        try { nm(c).notify(chat, n) } catch (_: SecurityException) { }
        resumen(c)
    }

    /**
     * 🫧 Burbuja flotante (como Messenger, Android 11+): el chat queda en un circulito encima de cualquier app;
     * al tocarlo se abre la conversación en una ventanita. Android pide un "atajo" de conversación por chat.
     */
    /** ¿Android deja mostrar burbujas de AsunaChat? */
    fun burbujasPermitidas(c: Context): Boolean = when {
        Build.VERSION.SDK_INT >= 31 -> nm(c).bubblePreference != NotificationManager.BUBBLE_PREFERENCE_NONE
        Build.VERSION.SDK_INT >= 30 -> @Suppress("DEPRECATION") nm(c).areBubblesAllowed()
        else -> false
    }

    /** 🫧 Chats que el usuario eligió abrir en burbuja: SOLO esos salen como burbuja al llegar mensajes. */
    private fun chatsBurbuja(c: Context) = c.getSharedPreferences("asunachat", Context.MODE_PRIVATE).getStringSet("chatsBurbuja", emptySet()) ?: emptySet()
    fun conBurbuja(c: Context, chat: Int) = chat.toString() in chatsBurbuja(c)
    /** Activa o quita la burbuja de un chat. */
    fun marcarBurbuja(c: Context, chat: Int, si: Boolean) {
        val set = chatsBurbuja(c).toMutableSet(); if (si) set += chat.toString() else set -= chat.toString()
        c.getSharedPreferences("asunachat", Context.MODE_PRIVATE).edit().putStringSet("chatsBurbuja", set).apply()
        if (!si) {
            try { nm(c).cancel(chat) } catch (_: Exception) { }
            if (Build.VERSION.SDK_INT >= 30) try { c.getSystemService(android.content.pm.ShortcutManager::class.java)?.removeLongLivedShortcuts(listOf("chat_$chat")) } catch (_: Exception) { }
        }
    }

    /** 🫧 Abre este chat en una burbuja flotante ahora mismo (desde el menú del chat). */
    fun abrirBurbuja(c: Context, chat: Int, nombre: String): Boolean {
        if(Acceso.privado(chat)) return false
        if (Build.VERSION.SDK_INT < 30) return false
        marcarBurbuja(c, chat, true)
        canales(c)
        val b = Notification.Builder(c, "burbujas").setSmallIcon(R.drawable.ic_chatburbuja).setColor(ROSA)
            .setContentTitle(nombre).setContentText("Toca la burbuja para chatear").setCategory(Notification.CATEGORY_MESSAGE)
            .setStyle(Notification.MessagingStyle(Person.Builder().setName("Tú").build()).setConversationTitle(nombre))
        burbuja(c, b, chat, nombre, infoChat(c, chat)?.optString("foto")?.takeIf { it.isNotEmpty() && it != "null" }, expandir = true)
        return try { nm(c).notify(chat, b.build()); true } catch (_: Exception) { false }
    }

    private fun burbuja(c: Context, b: Notification.Builder, chat: Int, nombre: String, foto: String? = null, expandir: Boolean = false) {
        if (Build.VERSION.SDK_INT < 30) return
        try {
            val icono = circulo(c, nombre, foto)
            val atajo = android.content.pm.ShortcutInfo.Builder(c, "chat_$chat").setLongLived(true).setShortLabel(nombre.ifBlank { "Chat" })
                .setIcon(icono).setPerson(Person.Builder().setName(nombre).setIcon(icono).build())
                .setIntent(Intent(c, ChatActivity::class.java).setAction(Intent.ACTION_VIEW).putExtra("chat", chat))
                .setCategories(setOf("com.asuna.chat.CONVERSACION")).build()
            c.getSystemService(android.content.pm.ShortcutManager::class.java)?.pushDynamicShortcut(atajo)
            val abrir = PendingIntent.getActivity(c, 500000 + chat, Intent(c, BurbujaActivity::class.java).putExtra("chat", chat).putExtra("burbuja", true),
                PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0))
            b.setShortcutId("chat_$chat").setBubbleMetadata(Notification.BubbleMetadata.Builder(abrir, icono)
                .setDesiredHeight(640).setSuppressNotification(expandir).setAutoExpandBubble(expandir).build())
        } catch (_: Exception) { }
    }

    /** 📚 Resumen que agrupa todos los chats en uno solo y ordenado ("3 mensajes de 2 chats"). */
    private fun resumen(c: Context) {
        val chats = historial.filterKeys { !Acceso.privado(it) }.filterValues { l -> l.any { it.quien != "Tú" } }
        if (chats.size < 2) { try { nm(c).cancel(RESUMEN) } catch (_: Exception) { }; return }
        val total = chats.values.sumOf { l -> l.count { it.quien != "Tú" } }
        val inbox = Notification.InboxStyle().setSummaryText("$total mensajes de ${chats.size} chats")
        for (l in chats.values) l.lastOrNull { it.quien != "Tú" }?.let { inbox.addLine("${it.quien}: ${it.texto}") }
        val abrir = PendingIntent.getActivity(c, RESUMEN, Intent(c, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE)
        val n = Notification.Builder(c, CANAL_MENSAJES).setSmallIcon(R.drawable.ic_chatburbuja).setColor(ROSA)
            .setStyle(inbox).setContentTitle("AsunaChat").setContentText("$total mensajes nuevos").setContentIntent(abrir)
            .setGroup("chats").setGroupSummary(true).setGroupAlertBehavior(Notification.GROUP_ALERT_CHILDREN).setAutoCancel(true).build()
        try { nm(c).notify(RESUMEN, n) } catch (_: Exception) { }
    }
    private const val RESUMEN = 999_999

    /** Se abrió el chat (o se marcó leído): se quita su notificación. */
    fun limpiar(c: Context, chat: Int) {
        historial.remove(chat)
        // 🫧 Si el chat está en burbuja, NO se quita (quitar la notificación cierra la burbuja)
        val enBurbuja = Build.VERSION.SDK_INT >= 30 && try { nm(c).activeNotifications.any { it.id == chat && (it.notification.flags and Notification.FLAG_BUBBLE) != 0 } } catch (_: Exception) { false }
        if (!enBurbuja) try { nm(c).cancel(chat) } catch (_: Exception) { }
        resumen(c)
    }

    /** Después de responder desde la notificación: se agrega "Tú: …" y se actualiza sin sonar. */
    fun agregarMio(c: Context, chat: Int, texto: String) {
        historial.getOrPut(chat) { mutableListOf() }.add(Msj("Tú", texto, System.currentTimeMillis()))
        pintarMensajes(c, chat, sonar = false)
    }

    // ---------- 🙋 Avisos de grupos (solicitudes y aprobaciones) ----------
    fun aviso(c: Context, id: Int, titulo: String, texto: String, chat: Int, abrirSolicitudes: Boolean = false) {
        if(Acceso.privado(chat)) return reservado(c,chat)
        canales(c)
        val abrir = PendingIntent.getActivity(c, 300000 + id, Intent(c, if (chat > 0) ChatActivity::class.java else MainActivity::class.java).putExtra("chat", chat)
            .putExtra("abrirSolicitudes", abrirSolicitudes)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or if (abrirSolicitudes) (Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP) else 0), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = Notification.Builder(c, CANAL_GRUPOS).setSmallIcon(R.drawable.ic_grupo).setColor(ROSA)
            .setContentTitle(titulo).setContentText(texto).setStyle(Notification.BigTextStyle().bigText(texto))
            .setContentIntent(abrir).setAutoCancel(true).build()
        try { nm(c).notify(300000 + id, n) } catch (_: SecurityException) { }
    }

    // ---------- 👥📞 Llamada grupal: suena como una llamada, con Unirme / Ignorar ----------
    fun llamadaGrupo(c: Context, e: JSONObject) {
        val chat = e.optInt("chat"); if (chat <= 0 || Acceso.privado(chat)) return
        canales(c)
        val video = e.optBoolean("video")
        val grupo = if (Acceso.protegido(chat)) "AsunaChat" else e.optString("grupo", "Grupo")
        val quien = e.optJSONObject("de")?.optString("nombre") ?: "Alguien"
        val unirme = PendingIntent.getActivity(c, 700000 + chat, Intent(c, GrupoLlamadaActivity::class.java).putExtra("chat", chat).putExtra("video", video)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val ver = PendingIntent.getActivity(c, 710000 + chat, Intent(c, ChatActivity::class.java).putExtra("chat", chat).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val ignorar = PendingIntent.getBroadcast(c, 720000 + chat, Intent(c, AccionNotificacion::class.java).setAction(AccionNotificacion.IGNORAR_GRUPO).putExtra("chat", chat),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val persona = Person.Builder().setName(grupo).setIcon(circulo(c, grupo)).setImportant(true).build()
        val b = Notification.Builder(c, CANAL_LLAMADAS)
            .setSmallIcon(if (video) R.drawable.ic_video else R.drawable.ic_llamada).setColor(0xFF25D366.toInt()).setColorized(true)
            .setContentTitle(grupo).setContentText("$quien inició una ${if (video) "videollamada" else "llamada"} grupal")
            .setCategory(Notification.CATEGORY_CALL).setFullScreenIntent(ver, true).setContentIntent(ver)
            .setOngoing(true).setAutoCancel(true).setVisibility(Notification.VISIBILITY_PUBLIC).setTimeoutAfter(40000)
        if (Build.VERSION.SDK_INT >= 31) b.setStyle(Notification.CallStyle.forIncomingCall(persona, ignorar, unirme).setIsVideo(video))
        else b.addAction(Notification.Action.Builder(Icon.createWithResource(c, R.drawable.ic_cerrar), "Ignorar", ignorar).build())
            .addAction(Notification.Action.Builder(Icon.createWithResource(c, R.drawable.ic_llamada), "Unirme", unirme).build())
        val n = b.build().apply { flags = flags or Notification.FLAG_INSISTENT }
        try { nm(c).notify(700000 + chat, n) } catch (_: SecurityException) { }
    }
    fun quitarLlamadaGrupo(c: Context, chat: Int) = nm(c).cancel(700000 + chat)

    // ---------- 📞 Llamadas ----------
    fun llamada(c: Context, e: JSONObject) {
        canales(c)
        val id = e.optInt("llamada")
        val video = e.optBoolean("video")
        val de = e.optJSONObject("de") ?: JSONObject()
        val nombre = if(Acceso.protegido(0)) "AsunaChat" else de.optString("nombre", "Alguien")
        fun pantalla(contestar: Boolean) = Intent(c, LlamadaActivity::class.java).putExtra("entrante", true).putExtra("llamada", id)
            .putExtra("video", video).putExtra("de", de.toString()).putExtra("contestarYa", contestar)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val ver = PendingIntent.getActivity(c, 100000 + id, pantalla(false), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val contestar = PendingIntent.getActivity(c, 200000 + id, pantalla(true), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val rechazar = PendingIntent.getBroadcast(c, 100000 + id, Intent(c, AccionNotificacion::class.java).setAction(AccionNotificacion.RECHAZAR).putExtra("llamada", id),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val persona = Person.Builder().setName(nombre).setIcon(circulo(c, nombre)).setImportant(true).build()
        val b = Notification.Builder(c, CANAL_LLAMADAS)
            .setSmallIcon(if (video) R.drawable.ic_video else R.drawable.ic_llamada).setColor(0xFF25D366.toInt()).setColorized(true)
            .setContentTitle(nombre).setContentText(if (video) "📹 Videollamada entrante de AsunaChat" else "📞 Llamada entrante de AsunaChat")
            .setCategory(Notification.CATEGORY_CALL).setFullScreenIntent(ver, true).setContentIntent(ver)
            .setOngoing(true).setAutoCancel(false).setVisibility(Notification.VISIBILITY_PUBLIC)
            .setTimeoutAfter(45000)
        if (Build.VERSION.SDK_INT >= 31) b.setStyle(Notification.CallStyle.forIncomingCall(persona, rechazar, contestar).setIsVideo(video))
        else b.addAction(Notification.Action.Builder(Icon.createWithResource(c, R.drawable.ic_cerrar), "Rechazar", rechazar).build())
            .addAction(Notification.Action.Builder(Icon.createWithResource(c, R.drawable.ic_llamada), "Contestar", contestar).build())
        val n = b.build().apply { flags = flags or Notification.FLAG_INSISTENT }   // el timbre se repite hasta contestar o colgar
        try { nm(c).notify(100000 + id, n) } catch (_: SecurityException) { }
    }
}

/** Botones de las notificaciones: Responder, Marcar como leído y Rechazar llamada. */
class AccionNotificacion : BroadcastReceiver() {
    companion object {
        const val RESPONDER = "com.asuna.chat.RESPONDER"
        const val LEIDO = "com.asuna.chat.LEIDO"
        const val RECHAZAR = "com.asuna.chat.RECHAZAR"
        const val IGNORAR_GRUPO = "com.asuna.chat.IGNORAR_GRUPO"
        const val RECHAZAR_WA = "com.asuna.chat.RECHAZAR_WA"
    }

    override fun onReceive(c: Context, i: Intent) {
        Api.iniciar(c)
        val listo = goAsync()
        val chat = i.getIntExtra("chat", 0)
        if(chat>0 && Acceso.privado(chat)) { listo.finish(); return }
        if (i.action == RECHAZAR_WA) {   // 📞 rechazar la llamada de WhatsApp
            Notificaciones.finLlamadaWhatsApp(c)
            Thread { try { Api.post("/api/owner/whatsapp/rechazar", "id" to i.getStringExtra("wa")) } catch (_: Exception) { }; listo.finish() }.start()
            return
        }
        when (i.action) {
            RESPONDER -> {
                val texto = RemoteInput.getResultsFromIntent(i)?.getCharSequence("texto")?.toString()?.trim().orEmpty()
                if (texto.isEmpty()) { listo.finish(); return }
                Thread {
                    val ok = try { Api.post("/api/chats/$chat/mensajes", "texto" to texto); Api.post("/api/chats/$chat/leido"); true } catch (_: Exception) { false }
                    android.os.Handler(android.os.Looper.getMainLooper()).post {
                        if (ok) Notificaciones.agregarMio(c, chat, texto)
                        else Notificaciones.agregarMio(c, chat, "⚠️ No se envió: $texto")
                        listo.finish()
                    }
                }.start()
            }
            LEIDO -> {
                Notificaciones.limpiar(c, chat)
                Thread { try { Api.post("/api/chats/$chat/leido") } catch (_: Exception) { }; listo.finish() }.start()
            }
            RECHAZAR -> {
                val id = i.getIntExtra("llamada", 0)
                Llamadas.quitarAviso(c, id)
                // Si la pantalla de llamada estaba abierta, se cierra sola con este aviso
                Eventos.repartirLocal(JSONObject().put("tipo", "llamada_fin").put("llamada", id))
                Thread { try { Api.post("/api/llamadas/$id/fin", "duracion" to 0) } catch (_: Exception) { }; listo.finish() }.start()
            }
            IGNORAR_GRUPO -> { Notificaciones.quitarLlamadaGrupo(c, chat); listo.finish() }
            else -> listo.finish()
        }
    }
}

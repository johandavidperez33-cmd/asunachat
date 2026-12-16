package com.asuna.chat

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.view.Gravity
import android.view.inputmethod.EditorInfo
import android.widget.*
import coil.load

class PanelMusica(private val a:Activity, mini:MiniMusica): LinearLayout(a) {
    private fun dp(n:Int)=Ui.dp(a,n)
    private val campo=Ui.campo(a,"Canción o artista")
    private val estado=Ui.texto(a,"",13f,Ui.TEXTO)
    private val lista=Ui.columna(a,0)
    private val scroll=ScrollView(a)
    private var turno=0
    private var tarea:java.util.concurrent.Future<*>?=null
    private var pool=java.util.concurrent.Executors.newFixedThreadPool(2)
    private fun abrirApple(uri:Uri) {
        if(ServicioMusica.enLlamada) return Ui.aviso(a,"Termina la llamada para escuchar música")
        runCatching { a.startActivity(Intent(Intent.ACTION_VIEW,uri)) }
            .onFailure { Ui.aviso(a,"No se pudo abrir Apple Music") }
    }
    private fun enlace(q:String)=Uri.parse("https://music.apple.com/co/"+if(q.isBlank()) "browse" else "search?term="+Uri.encode(q))
    private fun boton(t:String,accion:()->Unit)=Ui.texto(a,t,14f,0xffff6784.toInt(),true).apply {
        gravity=Gravity.CENTER
        setPadding(dp(10),dp(10),dp(10),dp(10))
        minimumHeight=dp(48)
        setOnClickListener { accion() }
    }
    init {
        orientation=VERTICAL
        setPadding(dp(10),dp(6),dp(10),0)
        addView(Ui.fila(a).apply {
            gravity=Gravity.CENTER_VERTICAL
            addView(Ui.texto(a,"Asuna Music",22f,Ui.TEXTO,true),LayoutParams(0,-2,1f))
            addView(boton("Abrir Apple Music") { abrirApple(enlace(campo.text.toString().trim())) })
        })
        addView(Ui.fila(a).apply {
            gravity=Gravity.CENTER_VERTICAL
            campo.setSingleLine()
            campo.imeOptions=EditorInfo.IME_ACTION_SEARCH
            campo.setOnEditorActionListener { _,id,_ ->
                if(id==EditorInfo.IME_ACTION_SEARCH) { buscar(); true } else false
            }
            addView(campo,LayoutParams(0,-2,1f))
            addView(boton("Buscar") { buscar() })
        })
        addView(Ui.texto(a,"Toca una canción para escucharla en Apple Music. Requiere suscripción para canciones completas.",13f,Ui.TEXTO).apply { setPadding(0,dp(10),0,dp(12)) })
        addView(estado)
        scroll.addView(lista)
        addView(scroll,LayoutParams(-1,0,1f))
    }
    fun abrir(){ if(turno==0) buscar() }
    fun cerrarVideo()=false
    fun importar(data:Intent) {}
    override fun onDetachedFromWindow(){
        turno=0
        tarea?.cancel(true)
        pool.shutdownNow()
        super.onDetachedFromWindow()
    }
    private fun buscar(){
        val q=campo.text.toString().trim()
        val id=++turno
        tarea?.cancel(true)
        a.getSystemService(android.view.inputmethod.InputMethodManager::class.java)?.hideSoftInputFromWindow(campo.windowToken,0)
        lista.removeAllViews()
        estado.text="Consultando Apple Music…"
        if(pool.isShutdown) pool=java.util.concurrent.Executors.newFixedThreadPool(2)
        val actual=pool
        tarea=pool.submit {
            val pistas=runCatching { CatalogoApple.consultar(q) }.getOrNull()
            post {
                if(id!=turno || actual.isShutdown) return@post
                estado.text=when {
                    pistas==null -> "No se pudo consultar Apple Music"
                    pistas.isEmpty() -> "Sin resultados"
                    q.isBlank() -> "Top Colombia"
                    else -> "Resultados de Apple Music"
                }
                if(pistas.isNullOrEmpty()){
                    lista.addView(boton("Reintentar"){ buscar() })
                    lista.addView(boton("Buscar en Apple Music"){ abrirApple(enlace(q)) })
                }
                pistas.orEmpty().forEach { p ->
                    lista.addView(Ui.fila(a).apply {
                        gravity=Gravity.CENTER_VERTICAL
                        setPadding(0,dp(7),0,dp(7))
                        addView(ImageView(a).apply { load(p.imagen) },LayoutParams(dp(56),dp(56)))
                        addView(Ui.columna(a,0).apply {
                            setPadding(dp(12),0,dp(6),0)
                            addView(Ui.texto(a,p.titulo,16f,Ui.TEXTO,true).apply { maxLines=2 })
                            addView(Ui.texto(a,p.artista,14f,Ui.TEXTO).apply { alpha=.7f })
                        },LayoutParams(0,-2,1f))
                        addView(Ui.texto(a,"↗",20f,0xffff6784.toInt()))
                        setOnClickListener { abrirApple(p.enlace) }
                    })
                }
                scroll.scrollTo(0,0)
            }
        }
    }
}

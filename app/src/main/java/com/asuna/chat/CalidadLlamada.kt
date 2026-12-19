package com.asuna.chat

import android.app.Activity
import android.app.Dialog
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import org.webrtc.Camera2Enumerator

object CalidadLlamada {
    /** Las de las videollamadas de AsunaChat. */
    val OPCIONES = listOf(Triple(720,"HD · 720p","Menor consumo de datos"),Triple(1080,"Full HD · 1080p","Alta definición"),Triple(2160,"Ultra HD · 4K","Máxima calidad · requiere cámara y red compatibles"))
    fun elegir(a: Activity, actual: Int, opciones: List<Triple<Int,String,String>> = OPCIONES, elegir: (Int)->Unit) {
        val d=Dialog(a)
        val root=LinearLayout(a).apply { orientation=LinearLayout.VERTICAL; background=Ui.fondo(Ui.PANEL,Ui.dp(a,24).toFloat()); setPadding(Ui.dp(a,20),Ui.dp(a,20),Ui.dp(a,20),Ui.dp(a,24)) }
        root.addView(Ui.texto(a,"Calidad de vídeo",22f,Ui.TEXTO,true))
        root.addView(Ui.texto(a,"La conexión puede reducir la resolución real.",13f,Ui.GRIS))
        opciones.forEach { (h,label,nota) ->
            val selected=h==actual
            val row=LinearLayout(a).apply { orientation=LinearLayout.VERTICAL; background=Ui.fondo(if(selected) Ui.ROSA else Ui.PANEL2,Ui.dp(a,16).toFloat()); setPadding(Ui.dp(a,16),Ui.dp(a,12),Ui.dp(a,16),Ui.dp(a,12)) }
            row.addView(Ui.texto(a,(if(selected) "✓  " else "")+label,17f,if(selected) Ui.NEGRO else Ui.TEXTO,true))
            row.addView(Ui.texto(a,nota,12f,if(selected) Ui.NEGRO else Ui.GRIS))
            root.addView(row,LinearLayout.LayoutParams(-1,-2).apply { topMargin=Ui.dp(a,10) })
            row.setOnClickListener { d.dismiss(); elegir(h) }
        }
        d.setContentView(root)
        d.window?.setBackgroundDrawableResource(android.R.color.transparent)
        d.show()
        d.window?.setLayout((a.resources.displayMetrics.widthPixels*0.92).toInt(),-2)
        d.window?.setGravity(Gravity.BOTTOM)
    }
    fun formato(a:Activity, frontal:Boolean, h:Int): Pair<Int,Int>? {
        val en=Camera2Enumerator(a)
        val name=en.deviceNames.firstOrNull { en.isFrontFacing(it)==frontal } ?: en.deviceNames.firstOrNull() ?: return null
        val w=when(h){2160->3840;1080->1920;else->1280}
        val f=en.getSupportedFormats(name).orEmpty().filter { it.width<=w && it.height<=h && it.framerate.max>=30000 }.maxByOrNull { it.width*it.height } ?: return null
        return f.width to f.height
    }
}

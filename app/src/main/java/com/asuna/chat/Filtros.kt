package com.asuna.chat

import android.graphics.Bitmap
import android.opengl.GLES20

/**
 * ✨ Filtros de efecto para estados y cámara: Espiral, Desplazamiento, Vintage y Ojo de pez.
 * Las fotos se procesan píxel a píxel (Bitmap) y los videos con un shader de OpenGL (Media3).
 * Los dos caminos usan la misma fórmula, así la foto y el video se ven igual.
 */
object Filtros {
    const val NORMAL = 0
    const val ESPIRAL = 1
    const val DESPLAZAMIENTO = 2
    const val VINTAGE = 3
    const val OJO_PEZ = 4
    val NOMBRES = listOf("Normal", "Espiral", "Desplazamiento", "Vintage", "Ojo de pez")
    val EMOJIS = listOf("⭕", "🌀", "〰️", "📜", "🐟")

    // Ajustes compartidos con el shader
    private const val GIRO = 3.2            // radianes en el centro de la espiral
    private const val RADIO_ESPIRAL = 0.62  // fracción del lado corto
    private const val AMPLITUD = 0.022      // ola del desplazamiento (fracción del lado corto)
    private const val ONDA = 0.16           // largo de la ola (fracción del lado corto)

    /**
     * De dónde sale el píxel (x, y) de la imagen final, para los filtros que deforman.
     * Devuelve las coordenadas de origen en `sal` (sal[0] = x, sal[1] = y). fase mueve la ola (en segundos).
     */
    fun origen(tipo: Int, x: Double, y: Double, w: Int, h: Int, sal: DoubleArray, fase: Double = 0.0) {
        val cx = w / 2.0; val cy = h / 2.0
        val dx = x - cx; val dy = y - cy
        val corto = minOf(w, h).toDouble()
        when (tipo) {
            ESPIRAL -> {
                val r = Math.hypot(dx, dy); val radio = corto * RADIO_ESPIRAL
                if (r < radio) {
                    val t = (radio - r) / radio
                    val a = GIRO * t * t
                    val c = Math.cos(a); val s = Math.sin(a)
                    sal[0] = cx + dx * c - dy * s; sal[1] = cy + dx * s + dy * c; return
                }
            }
            DESPLAZAMIENTO -> {
                val amp = corto * AMPLITUD; val onda = corto * ONDA
                sal[0] = x + amp * Math.sin(2 * Math.PI * y / onda + fase * 2.4)
                sal[1] = y + amp * Math.sin(2 * Math.PI * x / onda + fase * 1.7); return
            }
            OJO_PEZ -> {
                val rmax = Math.hypot(cx, cy)
                val r = Math.hypot(dx, dy) / rmax
                val f = if (r < 1e-6) 0.6 else Math.pow(r, 1.6) / r * 0.95
                sal[0] = cx + dx * f; sal[1] = cy + dy * f; return
            }
        }
        sal[0] = x; sal[1] = y
    }

    /** Color vintage: sepia suave, colores lavados, viñeta oscura y grano. rgb en 0..255. */
    fun vintage(r: Int, g: Int, b: Int, x: Int, y: Int, w: Int, h: Int, grano: Int): Int {
        val sr = .393 * r + .769 * g + .189 * b
        val sg = .349 * r + .686 * g + .168 * b
        val sb = .272 * r + .534 * g + .131 * b
        var nr = r + (sr - r) * .65; var ng = g + (sg - g) * .65; var nb = b + (sb - b) * .65
        nr = nr * .86 + 26; ng = ng * .86 + 20; nb = nb * .82 + 14          // lavado y cálido
        val dx = (x - w / 2.0) / (w / 2.0); val dy = (y - h / 2.0) / (h / 2.0)
        val vin = 1.0 - .5 * ((dx * dx + dy * dy) / 2.0).coerceIn(0.0, 1.0) * 1.6
        nr = nr * vin + grano; ng = ng * vin + grano; nb = nb * vin + grano
        return (0xFF shl 24) or (nr.toInt().coerceIn(0, 255) shl 16) or (ng.toInt().coerceIn(0, 255) shl 8) or nb.toInt().coerceIn(0, 255)
    }

    /** Aplica el filtro a una foto y devuelve una copia (la original no cambia). */
    fun aplicar(b: Bitmap, tipo: Int, fase: Double = 0.0): Bitmap {
        if (tipo == NORMAL) return b
        val w = b.width; val h = b.height
        val ent = IntArray(w * h); b.getPixels(ent, 0, w, 0, 0, w, h)
        val out = IntArray(w * h)
        if (tipo == VINTAGE) {
            val azar = java.util.Random(7)
            for (j in 0 until h) for (i in 0 until w) {
                val p = ent[j * w + i]
                out[j * w + i] = vintage((p shr 16) and 255, (p shr 8) and 255, p and 255, i, j, w, h, azar.nextInt(17) - 8)
            }
        } else {
            val s = DoubleArray(2)
            for (j in 0 until h) for (i in 0 until w) {
                origen(tipo, i + .5, j + .5, w, h, s, fase)
                out[j * w + i] = muestra(ent, w, h, s[0] - .5, s[1] - .5)
            }
        }
        return Bitmap.createBitmap(out, w, h, Bitmap.Config.ARGB_8888)
    }

    /** Lee un color entre píxeles (mezcla los 4 vecinos) para que no se vea pixelado. */
    private fun muestra(px: IntArray, w: Int, h: Int, x: Double, y: Double): Int {
        val xc = x.coerceIn(0.0, w - 1.0); val yc = y.coerceIn(0.0, h - 1.0)
        val x0 = xc.toInt(); val y0 = yc.toInt(); val x1 = minOf(x0 + 1, w - 1); val y1 = minOf(y0 + 1, h - 1)
        val fx = xc - x0; val fy = yc - y0
        val a = px[y0 * w + x0]; val b = px[y0 * w + x1]; val c = px[y1 * w + x0]; val d = px[y1 * w + x1]
        fun canal(sh: Int): Int {
            val top = ((a shr sh) and 255) * (1 - fx) + ((b shr sh) and 255) * fx
            val bot = ((c shr sh) and 255) * (1 - fx) + ((d shr sh) and 255) * fx
            return (top * (1 - fy) + bot * fy).toInt().coerceIn(0, 255)
        }
        return (canal(24) shl 24) or (canal(16) shl 16) or (canal(8) shl 8) or canal(0)
    }

    /** Foto guardada en un archivo: la endereza, le pone el filtro y la vuelve a guardar. */
    fun aplicarArchivo(f: java.io.File, tipo: Int) {
        if (tipo == NORMAL) return
        val op = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        android.graphics.BitmapFactory.decodeFile(f.path, op)
        var m = 1; while (op.outWidth / m > 3200 || op.outHeight / m > 3200) m *= 2
        var b = android.graphics.BitmapFactory.decodeFile(f.path, android.graphics.BitmapFactory.Options().apply { inSampleSize = m }) ?: return
        val giro = try { android.media.ExifInterface(f.path).getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, 1) } catch (_: Exception) { 1 }
        b = Imagenes.enderezar(b, giro)
        val final = aplicar(b, tipo)
        f.outputStream().use { final.compress(Bitmap.CompressFormat.JPEG, 95, it) }
    }

    // ---------- 🎬 Video (OpenGL) ----------
    private const val VERTICE = """
attribute vec4 aFramePosition;
varying vec2 vTexSamplingCoord;
void main() {
  gl_Position = aFramePosition;
  vTexSamplingCoord = vec2(aFramePosition.x * 0.5 + 0.5, aFramePosition.y * 0.5 + 0.5);
}"""

    /** Shader de cada filtro. Usa uTam (ancho, alto en píxeles) y, si se mueve, uTiempo (segundos). */
    fun fragmento(tipo: Int): String {
        val cuerpo = when (tipo) {
            ESPIRAL -> """
  vec2 p = vTexSamplingCoord * uTam; vec2 c = uTam * 0.5; vec2 d = p - c;
  float radio = min(uTam.x, uTam.y) * $RADIO_ESPIRAL; float r = length(d);
  if (r < radio) { float t = (radio - r) / radio; float a = $GIRO * t * t; float co = cos(a); float si = sin(a);
    d = vec2(d.x * co - d.y * si, d.x * si + d.y * co); }
  gl_FragColor = texture2D(uTexSampler, clamp((c + d) / uTam, 0.0, 1.0));"""
            DESPLAZAMIENTO -> """
  vec2 p = vTexSamplingCoord * uTam; float corto = min(uTam.x, uTam.y);
  float amp = corto * $AMPLITUD; float onda = corto * $ONDA;
  vec2 s = vec2(p.x + amp * sin(6.2831853 * p.y / onda + uTiempo * 2.4), p.y + amp * sin(6.2831853 * p.x / onda + uTiempo * 1.7));
  gl_FragColor = texture2D(uTexSampler, clamp(s / uTam, 0.0, 1.0));"""
            VINTAGE -> """
  vec4 o = texture2D(uTexSampler, vTexSamplingCoord); vec3 c = o.rgb;
  vec3 sep = vec3(dot(c, vec3(0.393, 0.769, 0.189)), dot(c, vec3(0.349, 0.686, 0.168)), dot(c, vec3(0.272, 0.534, 0.131)));
  c = mix(c, sep, 0.65);
  c = c * vec3(0.86, 0.86, 0.82) + vec3(26.0, 20.0, 14.0) / 255.0;
  vec2 d = vTexSamplingCoord * 2.0 - 1.0;
  float vin = 1.0 - 0.5 * clamp(dot(d, d) / 2.0, 0.0, 1.0) * 1.6;
  vec2 q = floor(vTexSamplingCoord * uTam) + floor(uTiempo * 24.0);
  float grano = (fract(sin(dot(q, vec2(12.9898, 78.233))) * 43758.5453) - 0.5) * 16.0 / 255.0;
  gl_FragColor = vec4(clamp(c * vin + grano, 0.0, 1.0), o.a);"""
            OJO_PEZ -> """
  vec2 p = vTexSamplingCoord * uTam; vec2 c = uTam * 0.5; vec2 d = p - c;
  float r = length(d) / length(c);
  float f = r < 0.000001 ? 0.6 : pow(r, 1.6) / r * 0.95;
  gl_FragColor = texture2D(uTexSampler, clamp((c + d * f) / uTam, 0.0, 1.0));"""
            else -> "\n  gl_FragColor = texture2D(uTexSampler, vTexSamplingCoord);"
        }
        val tiempo = if (usaTiempo(tipo)) "uniform float uTiempo;\n" else ""
        return "precision highp float;\nuniform sampler2D uTexSampler;\nuniform vec2 uTam;\n$tiempo" +
            "varying vec2 vTexSamplingCoord;\nvoid main() {$cuerpo\n}"
    }

    fun usaTiempo(tipo: Int) = tipo == DESPLAZAMIENTO || tipo == VINTAGE

    /** Efecto de Media3 para exportar o reproducir un video con el filtro. */
    @androidx.annotation.OptIn(markerClass = [androidx.media3.common.util.UnstableApi::class])
    class Efecto(private val tipo: Int) : androidx.media3.effect.GlEffect {
        override fun toGlShaderProgram(context: android.content.Context, useHdr: Boolean): androidx.media3.effect.GlShaderProgram = Programa(tipo, useHdr)
    }

    @androidx.annotation.OptIn(markerClass = [androidx.media3.common.util.UnstableApi::class])
    private class Programa(private val tipo: Int, useHdr: Boolean) : androidx.media3.effect.BaseGlShaderProgram(useHdr, 1) {
        private val gl = androidx.media3.common.util.GlProgram(VERTICE, fragmento(tipo)).apply {
            setBufferAttribute("aFramePosition", androidx.media3.common.util.GlUtil.getNormalizedCoordinateBounds(),
                androidx.media3.common.util.GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE)
        }
        private var ancho = 1f
        private var alto = 1f

        override fun configure(inputWidth: Int, inputHeight: Int): androidx.media3.common.util.Size {
            ancho = inputWidth.toFloat(); alto = inputHeight.toFloat()
            return androidx.media3.common.util.Size(inputWidth, inputHeight)
        }

        override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
            gl.use()
            gl.setSamplerTexIdUniform("uTexSampler", inputTexId, 0)
            gl.setFloatsUniform("uTam", floatArrayOf(ancho, alto))
            if (usaTiempo(tipo)) gl.setFloatUniform("uTiempo", (presentationTimeUs / 1_000_000.0 % 1000.0).toFloat())
            gl.bindAttributesAndUniforms()
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        }

        override fun release() { super.release(); try { gl.delete() } catch (_: Exception) { } }
    }
}

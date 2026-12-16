package com.asuna.chat

object PosicionEstado {
    fun fraccion(pixel: Float, total: Int, objeto: Int): Float =
        (pixel / (total - objeto).coerceAtLeast(1)).coerceIn(0f, 1f)

    fun pixel(fraccion: Float, total: Int, objeto: Int): Float =
        fraccion.coerceIn(0f, 1f) * (total - objeto).coerceAtLeast(0)

    // Permite mover incluso una miniatura. Conserva un borde para recuperarla.
    fun correccion(inicio: Float, medida: Float, total: Int, borde: Float): Float {
        val visible = minOf(medida, total / 2f, borde)
        return inicio.coerceIn(visible - medida, total - visible) - inicio
    }
}

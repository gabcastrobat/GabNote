package com.gabi.gabnote.tools

import android.graphics.Bitmap
import androidx.ink.brush.TextureBitmapStore
import kotlin.math.floor
import kotlin.random.Random

/**
 * Texturas de las plumas, generadas por código al arrancar (no hay imágenes en el APK).
 * Son píxeles blancos con transparencia variable: con el modo MODULATE la transparencia
 * "agujerea" la tinta y da el grano.
 */
object Textures {
    const val SOFT_GRAIN = "gabnote:soft_grain"
    const val GRAPHITE = "gabnote:graphite"

    private val bitmaps: Map<String, Bitmap> by lazy {
        mapOf(
            // Grano suave y amplio para la pluma de pintura.
            SOFT_GRAIN to noiseBitmap(size = 128, cell = 6, minAlpha = 0.55f, seed = 7, fine = 0.25f),
            // Grano fino y marcado, como grafito sobre papel.
            GRAPHITE to noiseBitmap(size = 128, cell = 2, minAlpha = 0.15f, seed = 11, fine = 0.6f),
        )
    }

    val store = TextureBitmapStore { id -> bitmaps[id] }

    /**
     * Ruido de valor que se repite sin costuras (los bordes coinciden), mezclado con
     * ruido fino por píxel. [minAlpha] es la opacidad mínima de la tinta.
     */
    private fun noiseBitmap(size: Int, cell: Int, minAlpha: Float, seed: Int, fine: Float): Bitmap {
        val rnd = Random(seed)
        val grid = size / cell
        val lattice = Array(grid) { FloatArray(grid) { rnd.nextFloat() } }
        val pixels = IntArray(size * size)
        for (y in 0 until size) {
            for (x in 0 until size) {
                val gx = x.toFloat() / cell
                val gy = y.toFloat() / cell
                val x0 = floor(gx).toInt()
                val y0 = floor(gy).toInt()
                val tx = smooth(gx - x0)
                val ty = smooth(gy - y0)
                val a = lattice[y0 % grid][x0 % grid]
                val b = lattice[y0 % grid][(x0 + 1) % grid]
                val c = lattice[(y0 + 1) % grid][x0 % grid]
                val d = lattice[(y0 + 1) % grid][(x0 + 1) % grid]
                val smoothValue = lerp(lerp(a, b, tx), lerp(c, d, tx), ty)
                val value = lerp(smoothValue, rnd.nextFloat(), fine)
                val alpha = (minAlpha + (1f - minAlpha) * value).coerceIn(0f, 1f)
                pixels[y * size + x] = ((alpha * 255).toInt() shl 24) or 0x00FFFFFF
            }
        }
        return Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888)
    }

    private fun smooth(t: Float) = t * t * (3 - 2 * t)
    private fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t
}

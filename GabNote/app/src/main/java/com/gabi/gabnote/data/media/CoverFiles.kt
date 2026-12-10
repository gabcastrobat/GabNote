package com.gabi.gabnote.data.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Portadas propias de los cuadernos: una imagen por cuaderno en filesDir/covers/<uid>.webp.
 *
 * Sin archivo, el cuaderno usa la portada de siempre (su color con el lomo y la etiqueta).
 * Va por el uid del cuaderno y fuera de la base de datos a propósito: así la sincronización no la
 * pisa al bajar cambios y no hace falta migrar la base. Entra en el backup (carpeta "covers"),
 * pero no se sube a la nube: es de este dispositivo.
 */
object CoverFiles {

    /** Tamaño de la portada guardada: proporción 3:4 como la tarjeta, nítida en la tablet. */
    private const val WIDTH = 600
    private const val HEIGHT = 800

    fun dir(context: Context): File = File(context.filesDir, "covers").apply { mkdirs() }

    fun file(context: Context, uid: String): File = File(dir(context), "$uid.webp")

    fun exists(context: Context, uid: String): Boolean = uid.isNotEmpty() && file(context, uid).exists()

    /**
     * Copia la imagen [uri] como portada del cuaderno [uid]: recortada al centro a 3:4 y achicada
     * (una foto de la cámara pesa megas; la portada, unos 60 KB). Devuelve false si no se pudo leer.
     */
    suspend fun import(context: Context, uid: String, uri: Uri): Boolean = withContext(Dispatchers.IO) {
        if (uid.isEmpty()) return@withContext false
        runCatching {
            val source = ImageDecoder.createSource(context.contentResolver, uri)
            val decoded = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                // Se decodifica ya chica: lo justo para cubrir 600×800 después de recortar.
                val scale = max(WIDTH.toFloat() / info.size.width, HEIGHT.toFloat() / info.size.height)
                if (scale < 1f) {
                    decoder.setTargetSize(
                        (info.size.width * scale).roundToInt().coerceAtLeast(WIDTH),
                        (info.size.height * scale).roundToInt().coerceAtLeast(HEIGHT),
                    )
                }
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
            val cover = centerCrop(decoded, WIDTH, HEIGHT)
            if (cover !== decoded) decoded.recycle()
            // Primero a un temporal: si algo falla a la mitad, la portada anterior queda intacta.
            val tmp = File(dir(context), "$uid.tmp")
            tmp.outputStream().use { cover.compress(Bitmap.CompressFormat.WEBP_LOSSY, 85, it) }
            cover.recycle()
            tmp.renameTo(file(context, uid))
        }.getOrDefault(false)
    }

    /** Vuelve a la portada de siempre. */
    suspend fun remove(context: Context, uid: String) = withContext(Dispatchers.IO) {
        if (uid.isNotEmpty()) file(context, uid).delete()
    }

    /** La portada guardada, o null si el cuaderno usa la de siempre. */
    suspend fun load(context: Context, uid: String): Bitmap? = withContext(Dispatchers.IO) {
        val f = file(context, uid)
        if (uid.isEmpty() || !f.exists()) null else runCatching { BitmapFactory.decodeFile(f.path) }.getOrNull()
    }

    /** Borra las portadas de cuadernos que ya no existen (borrados aquí o en otro dispositivo). */
    suspend fun prune(context: Context, existingUids: Set<String>) = withContext(Dispatchers.IO) {
        dir(context).listFiles()?.forEach { f ->
            val uid = f.name.substringBeforeLast('.')
            if (uid !in existingUids) f.delete()
        }
    }

    /** Recorta al centro con la proporción de [w]×[h] y escala a ese tamaño. */
    private fun centerCrop(src: Bitmap, w: Int, h: Int): Bitmap {
        val target = w.toFloat() / h
        val ratio = src.width.toFloat() / src.height
        val (cw, ch) = if (ratio > target) (src.height * target).roundToInt() to src.height
        else src.width to (src.width / target).roundToInt()
        val x = (src.width - cw) / 2
        val y = (src.height - ch) / 2
        val cropped = Bitmap.createBitmap(src, x, y, cw.coerceAtLeast(1), ch.coerceAtLeast(1))
        if (cropped.width == w && cropped.height == h) return cropped
        val scaled = Bitmap.createScaledBitmap(cropped, w, h, true)
        if (cropped !== src && cropped !== scaled) cropped.recycle()
        return scaled
    }
}

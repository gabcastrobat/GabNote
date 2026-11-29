package com.gabi.gabnote.data.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import java.io.File
import java.util.UUID
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Copias de las imágenes dentro de la app (fotos, stickers y miniaturas de etiquetas).
 * Así nada depende del archivo original: si se borra de la galería, la hoja sigue igual.
 * Todo esto se llama fuera del hilo principal.
 */
object MediaFiles {

    /** Lado mayor máximo de la copia guardada. */
    private const val MAX_SIDE = 2048

    class Imported(val file: String, val width: Int, val height: Int)

    fun mediaDir(context: Context) = File(context.filesDir, "media").apply { mkdirs() }
    fun tagsDir(context: Context) = File(context.filesDir, "tags").apply { mkdirs() }

    /** Etapa 26: imágenes de las plantillas propias. */
    fun templatesDir(context: Context) = File(context.filesDir, "templates").apply { mkdirs() }

    /**
     * Lee la imagen de [uri] (galería, cámara o carpeta de stickers), la achica si hace falta
     * (respetando la orientación de la foto) y guarda una copia WebP comprimida que conserva
     * la transparencia de los stickers.
     */
    fun import(context: Context, uri: Uri): Imported {
        val source = ImageDecoder.createSource(context.contentResolver, uri)
        val bitmap = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            val w = info.size.width
            val h = info.size.height
            val scale = MAX_SIDE.toFloat() / max(w, h)
            if (scale < 1f) decoder.setTargetSize((w * scale).roundToInt(), (h * scale).roundToInt())
            // Software: se puede comprimir y dibujar también en lienzos de software (miniaturas).
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }
        val name = "${UUID.randomUUID()}.webp"
        File(mediaDir(context), name).outputStream().use {
            bitmap.compress(Bitmap.CompressFormat.WEBP_LOSSY, 85, it)
        }
        val result = Imported(name, bitmap.width, bitmap.height)
        bitmap.recycle()
        return result
    }

    /** Carga una copia para dibujarla, con el lado mayor limitado a [maxSide]. */
    fun load(context: Context, file: String, maxSide: Int = 1600): Bitmap? {
        val f = File(mediaDir(context), file)
        if (!f.exists()) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.path, bounds)
        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxSide) sample *= 2
        return BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = sample })
    }

    /** Miniatura chica de una imagen cualquiera (para el panel de stickers). */
    fun thumbnail(context: Context, uri: Uri, size: Int): Bitmap? = runCatching {
        val source = ImageDecoder.createSource(context.contentResolver, uri)
        ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            val scale = size.toFloat() / max(info.size.width, info.size.height)
            if (scale < 1f) {
                decoder.setTargetSize(
                    (info.size.width * scale).roundToInt().coerceAtLeast(1),
                    (info.size.height * scale).roundToInt().coerceAtLeast(1),
                )
            }
        }
    }.getOrNull()

    fun saveTagThumb(context: Context, bitmap: Bitmap): String {
        val name = "${UUID.randomUUID()}.webp"
        File(tagsDir(context), name).outputStream().use {
            bitmap.compress(Bitmap.CompressFormat.WEBP_LOSSY, 80, it)
        }
        return name
    }

    fun tagThumb(context: Context, file: String): File = File(tagsDir(context), file)

    /** Borra las copias que no están en [usedImages]/[usedThumbs] y son anteriores a [olderThan]. */
    fun cleanUp(context: Context, usedImages: Set<String>, usedThumbs: Set<String>, olderThan: Long) {
        cleanDir(mediaDir(context), usedImages, olderThan)
        cleanDir(tagsDir(context), usedThumbs, olderThan)
    }

    /** Borra de [dir] lo que no está en [keep] y se modificó antes de [olderThan]. */
    fun cleanDir(dir: File, keep: Set<String>, olderThan: Long) {
        dir.listFiles()?.forEach { if (it.isFile && it.name !in keep && it.lastModified() < olderThan) it.delete() }
    }
}

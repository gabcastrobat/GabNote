package com.gabi.gabnote.data.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import java.io.File
import java.util.UUID
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Plantillas propias (Etapa 26): imágenes en filesDir/templates. Una imagen se copia tal cual
 * (achicada si es enorme); un PDF se convierte en una imagen por página, así se dibujan igual en
 * la hoja, en las miniaturas y en el PDF exportado, y viajan a la nube como las fotos.
 * Todo esto se llama fuera del hilo principal.
 */
object TemplateFiles {

    /** Lado mayor de cada plantilla: nítida con zoom en la hoja (1920 × 2715 unidades). */
    private const val MAX_SIDE = 2800

    class Imported(val file: String, val width: Int, val height: Int, val name: String)

    sealed interface Result {
        class Ok(val templates: List<Imported>) : Result
        class Failed(val message: String) : Result
    }

    fun file(context: Context, name: String) = File(MediaFiles.templatesDir(context), name)

    /** Importa una imagen o un PDF (cada página, una plantilla). Nunca lanza. */
    fun import(context: Context, uri: Uri): Result {
        val type = context.contentResolver.getType(uri).orEmpty()
        val title = displayName(context, uri)?.substringBeforeLast('.')?.trim()?.ifEmpty { null } ?: "Plantilla"
        return try {
            if (type == "application/pdf" || title.endsWith(".pdf", true) || isPdf(context, uri)) importPdf(context, uri, title)
            else Result.Ok(listOf(importImage(context, uri, title)))
        } catch (e: SecurityException) {
            Result.Failed("Ese PDF tiene contraseña. Quítasela y vuelve a importarlo.")
        } catch (e: Exception) {
            android.util.Log.e("GabNote", "No se pudo importar la plantilla", e)
            Result.Failed("No se pudo abrir ese archivo como plantilla (¿es una imagen o un PDF?).")
        }
    }

    private fun isPdf(context: Context, uri: Uri): Boolean = runCatching {
        context.contentResolver.openInputStream(uri)?.use { it.readNBytes(5).decodeToString() == "%PDF-" } == true
    }.getOrDefault(false)

    private fun importImage(context: Context, uri: Uri, name: String): Imported {
        val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
            val scale = MAX_SIDE.toFloat() / max(info.size.width, info.size.height)
            if (scale < 1f) decoder.setTargetSize((info.size.width * scale).roundToInt(), (info.size.height * scale).roundToInt())
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }
        return save(context, bitmap, name)
    }

    private fun importPdf(context: Context, uri: Uri, title: String): Result {
        // PdfRenderer necesita un archivo: copia temporal en la caché.
        val temp = File(context.cacheDir, "plantilla-${UUID.randomUUID()}.pdf")
        try {
            context.contentResolver.openInputStream(uri)?.use { input -> temp.outputStream().use { input.copyTo(it) } }
                ?: return Result.Failed("No se pudo leer el archivo.")
            ParcelFileDescriptor.open(temp, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
                PdfRenderer(fd).use { renderer ->
                    if (renderer.pageCount == 0) return Result.Failed("El PDF no tiene páginas.")
                    val out = ArrayList<Imported>()
                    for (i in 0 until renderer.pageCount) {
                        renderer.openPage(i).use { page ->
                            val scale = MAX_SIDE.toFloat() / max(page.width, page.height)
                            val w = (page.width * scale).roundToInt().coerceAtLeast(1)
                            val h = (page.height * scale).roundToInt().coerceAtLeast(1)
                            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                            bmp.eraseColor(Color.WHITE)
                            page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                            val name = if (renderer.pageCount == 1) title else "$title · ${i + 1}"
                            out += save(context, bmp, name)
                        }
                    }
                    return Result.Ok(out)
                }
            }
        } finally {
            temp.delete()
        }
    }

    private fun save(context: Context, bitmap: Bitmap, name: String): Imported {
        val file = "${UUID.randomUUID()}.webp"
        file(context, file).outputStream().use { bitmap.compress(Bitmap.CompressFormat.WEBP_LOSSY, 92, it) }
        val result = Imported(file, bitmap.width, bitmap.height, name)
        bitmap.recycle()
        return result
    }

    /** La imagen de una plantilla, con el lado mayor limitado a [maxSide]; null si no está (todavía no bajó). */
    fun load(context: Context, name: String, maxSide: Int): Bitmap? {
        val f = file(context, name)
        if (!f.exists()) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.path, bounds)
        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= maxSide) sample *= 2
        return BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = sample })
    }

    private fun displayName(context: Context, uri: Uri): String? = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/')
}

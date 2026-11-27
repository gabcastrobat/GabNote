package com.gabi.gabnote.data.media

import android.content.Context
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import java.io.File
import java.util.UUID

/** Copias de los PDF abiertos, en filesDir/pdf. */
object PdfFiles {

    sealed interface Imported {
        /** [file]: nombre de la copia; [title]: nombre del archivo sin ".pdf". */
        class Ok(val file: String, val title: String, val pageCount: Int) : Imported

        /** Mensaje para la persona. */
        class Failed(val message: String) : Imported
    }

    private fun dir(context: Context) = File(context.filesDir, "pdf").apply { mkdirs() }

    fun file(context: Context, name: String) = File(dir(context), name)

    /**
     * Copia el PDF a la app y comprueba que se pueda abrir. Si tiene contraseña o está dañado
     * borra la copia y devuelve un mensaje claro (nunca lanza). Llamar fuera del hilo principal.
     */
    fun import(context: Context, uri: Uri): Imported {
        val title = displayName(context, uri)?.removeSuffix(".pdf")?.removeSuffix(".PDF")?.trim()
            ?.ifEmpty { null } ?: "PDF"
        val name = UUID.randomUUID().toString() + ".pdf"
        val target = file(context, name)
        try {
            val input = context.contentResolver.openInputStream(uri)
                ?: return Imported.Failed("No se pudo leer el archivo.")
            input.use { src -> target.outputStream().use { src.copyTo(it) } }
        } catch (e: Exception) {
            target.delete()
            return Imported.Failed("No se pudo copiar el archivo (¿hay espacio libre?).")
        }
        return try {
            ParcelFileDescriptor.open(target, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
                PdfRenderer(fd).use { renderer ->
                    val count = renderer.pageCount
                    if (count <= 0) {
                        target.delete()
                        Imported.Failed("El PDF no tiene páginas.")
                    } else {
                        // Abrir la primera página detecta archivos rotos que sí tienen cabecera.
                        renderer.openPage(0).close()
                        Imported.Ok(name, title, count)
                    }
                }
            }
        } catch (e: SecurityException) {
            target.delete()
            Imported.Failed("Este PDF tiene contraseña. Quítasela (por ejemplo, imprimiéndolo como PDF) y vuelve a abrirlo.")
        } catch (e: Exception) {
            target.delete()
            Imported.Failed("El archivo está dañado o no es un PDF válido.")
        }
    }

    private fun displayName(context: Context, uri: Uri): String? = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull()

    /** Borra las copias que ya no usa ningún cuaderno. */
    fun cleanUp(context: Context, used: Set<String>) {
        dir(context).listFiles()?.forEach { if (it.name !in used) it.delete() }
    }
}

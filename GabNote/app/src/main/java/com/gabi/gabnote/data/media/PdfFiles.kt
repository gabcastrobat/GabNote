package com.gabi.gabnote.data.media

import android.content.Context
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import java.io.File
import java.io.InputStream
import java.security.DigestInputStream
import java.security.MessageDigest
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

    /** Tamaño del bloque al copiar y calcular el hash: nunca se carga el PDF entero en memoria. */
    private const val BLOCK = 64 * 1024

    /**
     * Copia el PDF a la app y comprueba que se pueda abrir. Desde la Etapa 15 la copia se llama
     * `<sha256>.pdf` (los PDF de antes conservan su nombre UUID): el mismo PDF en dos dispositivos
     * tiene el mismo nombre, y si ya estaba en la app se reutiliza la copia. Si tiene contraseña o está dañado
     * borra la copia y devuelve un mensaje claro (nunca lanza). Llamar fuera del hilo principal.
     */
    fun import(context: Context, uri: Uri): Imported {
        val title = displayName(context, uri)?.removeSuffix(".pdf")?.removeSuffix(".PDF")?.trim()
            ?.ifEmpty { null } ?: "PDF"
        // Primero a un archivo temporal (en la misma carpeta, para poder renombrarlo sin copiar).
        val temp = file(context, ".importando-" + UUID.randomUUID() + ".tmp")
        val name: String
        try {
            val input = context.contentResolver.openInputStream(uri)
                ?: return Imported.Failed("No se pudo leer el archivo.")
            name = input.use { copyWithSha256(it, temp) } + ".pdf"
        } catch (e: Exception) {
            temp.delete()
            return Imported.Failed("No se pudo copiar el archivo (¿hay espacio libre?).")
        }
        val target = file(context, name)
        // Si ya estaba (el mismo PDF abierto antes), se usa esa copia; nunca se reemplaza un archivo en uso.
        val reused = target.exists()
        if (reused) {
            temp.delete()
        } else if (!temp.renameTo(target)) {
            temp.delete()
            return Imported.Failed("No se pudo copiar el archivo (¿hay espacio libre?).")
        }
        // Si el PDF no sirve, se borra la copia solo si la acabamos de crear.
        fun discard() { if (!reused) target.delete() }
        return try {
            ParcelFileDescriptor.open(target, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
                PdfRenderer(fd).use { renderer ->
                    val count = renderer.pageCount
                    if (count <= 0) {
                        discard()
                        Imported.Failed("El PDF no tiene páginas.")
                    } else {
                        // Abrir la primera página detecta archivos rotos que sí tienen cabecera.
                        renderer.openPage(0).close()
                        Imported.Ok(name, title, count)
                    }
                }
            }
        } catch (e: SecurityException) {
            discard()
            Imported.Failed("Este PDF tiene contraseña. Quítasela (por ejemplo, imprimiéndolo como PDF) y vuelve a abrirlo.")
        } catch (e: Exception) {
            discard()
            Imported.Failed("El archivo está dañado o no es un PDF válido.")
        }
    }

    private fun displayName(context: Context, uri: Uri): String? = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull()

    /** Copia [input] a [target] por bloques y devuelve su SHA-256 (hex, minúsculas). */
    internal fun copyWithSha256(input: InputStream, target: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        DigestInputStream(input, digest).use { src -> target.outputStream().use { src.copyTo(it, BLOCK) } }
        return hex(digest.digest())
    }

    /** SHA-256 en hexadecimal, en minúsculas. */
    internal fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }

    /** Borra las copias que ya no usa ningún cuaderno. */
    fun cleanUp(context: Context, used: Set<String>) {
        dir(context).listFiles()?.forEach { if (it.name !in used) it.delete() }
    }
}

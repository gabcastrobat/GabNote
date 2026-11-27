package com.gabi.gabnote.data

import android.content.Context
import android.util.AtomicFile
import android.util.Log
import com.gabi.gabnote.model.Notebook
import com.gabi.gabnote.model.Page
import com.gabi.gabnote.model.Template
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Guarda todo en archivos JSON dentro del almacenamiento privado de la app:
 *
 *   files/data/notebooks.json      -> lista de cuadernos
 *   files/data/pages/<id>.json     -> trazos de cada página
 *
 * Todas las escrituras usan AtomicFile: si la app se cierra a mitad de un guardado,
 * queda la versión anterior intacta en vez de un archivo corrupto (la queja #1 de StarNote).
 *
 * OJO: no es thread-safe. El ViewModel llama todo desde un único hilo de IO.
 */
class NoteRepository(context: Context) {

    private val root = File(context.filesDir, "data").apply { mkdirs() }
    private val pagesDir = File(root, "pages").apply { mkdirs() }
    private val indexFile = File(root, "notebooks.json")

    // ---------- Cuadernos ----------

    fun loadNotebooks(): List<Notebook> {
        if (!indexFile.exists() && !File(root, "notebooks.json.bak").exists()) return emptyList()
        return try {
            Json.notebooksFromJson(read(AtomicFile(indexFile)))
        } catch (e: Exception) {
            // Nunca sobrescribimos un índice que no pudimos leer: lo apartamos para rescatarlo.
            Log.e(TAG, "notebooks.json ilegible", e)
            runCatching {
                indexFile.copyTo(File(root, "notebooks.corrupt-${System.currentTimeMillis()}.json"), overwrite = true)
            }
            throw IOException("No se pudo leer la lista de cuadernos", e)
        }
    }

    fun saveNotebooks(list: List<Notebook>) {
        write(AtomicFile(indexFile), Json.notebooksToJson(list).toByteArray())
    }

    // ---------- Páginas ----------

    fun loadPage(id: String, defaultTemplate: Template): Page {
        val file = pageFile(id)
        if (!file.exists() && !File(pagesDir, "$id.json.bak").exists()) {
            return Page(id, defaultTemplate, emptyList())
        }
        return try {
            Json.pageFromJson(read(AtomicFile(file)))
        } catch (e: Exception) {
            Log.e(TAG, "Página $id ilegible", e)
            runCatching { file.copyTo(File(pagesDir, "$id.corrupt-${System.currentTimeMillis()}"), overwrite = true) }
            Page(id, defaultTemplate, emptyList())
        }
    }

    fun savePage(page: Page) {
        write(AtomicFile(pageFile(page.id)), Json.pageToJson(page).toByteArray())
    }

    fun deletePage(id: String) {
        AtomicFile(pageFile(id)).delete()
    }

    private fun pageFile(id: String) = File(pagesDir, "$id.json")

    // ---------- Backup ----------

    /** Escribe un .zip con todos los cuadernos y páginas. */
    fun exportBackup(out: OutputStream) {
        ZipOutputStream(BufferedOutputStream(out)).use { zip ->
            if (indexFile.exists()) putEntry(zip, "notebooks.json", read(AtomicFile(indexFile)).toByteArray())
            pagesDir.listFiles { f -> f.name.endsWith(".json") }?.forEach { f ->
                putEntry(zip, "pages/${f.name}", AtomicFile(f).readFully())
            }
        }
    }

    /**
     * Importa un .zip de backup y lo MEZCLA con lo que ya hay (no borra nada):
     * - cuaderno nuevo -> se agrega
     * - cuaderno que ya existe -> gana la versión editada más recientemente
     * Devuelve la lista final y cuántos cuadernos entraron.
     */
    fun importBackup(input: InputStream, current: List<Notebook>): Pair<List<Notebook>, Int> {
        val entries = HashMap<String, ByteArray>()
        var total = 0L
        ZipInputStream(BufferedInputStream(input)).use { zip ->
            var e: ZipEntry? = zip.nextEntry
            while (e != null) {
                val name = e.name
                // Solo aceptamos nombres esperados (evita "zip slip" y basura).
                if (!e.isDirectory && (name == "notebooks.json" || PAGE_ENTRY.matches(name))) {
                    val bytes = zip.readBytes()
                    total += bytes.size
                    if (total > MAX_IMPORT_BYTES) throw IOException("El backup es demasiado grande")
                    entries[name] = bytes
                }
                e = zip.nextEntry
            }
        }

        val idx = entries["notebooks.json"] ?: throw IOException("Ese archivo no es un backup de GabNote")
        val imported = Json.notebooksFromJson(String(idx, Charsets.UTF_8))

        val result = current.toMutableList()
        var count = 0
        for (nb in imported) {
            if (!ID.matches(nb.id) || nb.pageIds.any { !ID.matches(it) }) continue
            val i = result.indexOfFirst { it.id == nb.id }
            if (i >= 0 && result[i].updatedAt >= nb.updatedAt) continue

            for (pid in nb.pageIds) {
                val bytes = entries["pages/$pid.json"] ?: continue
                val ok = runCatching { Json.pageFromJson(String(bytes, Charsets.UTF_8)) }.isSuccess
                if (ok) write(AtomicFile(pageFile(pid)), bytes)
            }
            if (i >= 0) result[i] = nb else result.add(nb)
            count++
        }
        saveNotebooks(result)
        return result to count
    }

    // ---------- Helpers ----------

    private fun read(file: AtomicFile): String = String(file.readFully(), Charsets.UTF_8)

    private fun write(file: AtomicFile, bytes: ByteArray) {
        val out = file.startWrite()
        try {
            out.write(bytes)
            file.finishWrite(out)
        } catch (e: IOException) {
            file.failWrite(out)
            throw e
        }
    }

    private fun putEntry(zip: ZipOutputStream, name: String, bytes: ByteArray) {
        zip.putNextEntry(ZipEntry(name))
        zip.write(bytes)
        zip.closeEntry()
    }

    companion object {
        private const val TAG = "GabNoteRepo"
        private const val MAX_IMPORT_BYTES = 500L * 1024 * 1024
        private val ID = Regex("[A-Za-z0-9-]{1,64}")
        private val PAGE_ENTRY = Regex("pages/[A-Za-z0-9-]{1,64}\\.json")
    }
}

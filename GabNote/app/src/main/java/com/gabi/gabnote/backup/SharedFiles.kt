package com.gabi.gabnote.backup

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import android.util.Log
import java.io.File
import java.io.InputStream

/**
 * Etapa 48: los archivos grandes de los backups automáticos (audios, PDF, fotos, plantillas y
 * miniaturas de etiquetas) se guardan una sola vez, en la subcarpeta [FOLDER] junto a los .zip.
 * Cada .zip anota en su manifest cuáles usa ([Backup.Manifest.external]) y ya no los repite.
 *
 * Es seguro compartirlos porque sus nombres son un UUID o el SHA-256 del contenido: el mismo
 * nombre siempre es el mismo archivo. Aun así se compara el tamaño, por si una copia se cortó.
 */
object SharedFiles {
    const val FOLDER = "GabNote-archivos"

    /** Nombre en la subcarpeta para la entrada del backup "recordings/abc.m4a" → "recordings_abc.m4a". */
    fun nameFor(entry: String): String = entry.replace('/', '_')

    /** Qué hay que copiar: lo que falta o quedó con otro tamaño (una copia cortada). */
    fun toCopy(wanted: Map<String, Long>, existing: Map<String, Long>): List<String> =
        wanted.filter { (name, size) -> existing[name] != size }.keys.toList()

    /** Qué sobra: lo que ya no usa ningún backup automático que quede en la carpeta. */
    fun toDelete(existing: Collection<String>, referenced: Set<String>): List<String> =
        existing.filter { it !in referenced }
}

/** Dónde deja [Backup.export] los archivos grandes en vez de meterlos en el .zip. */
interface SharedSink {
    /** Deja [file] con el nombre de [entry] (si ya está con ese tamaño, no hace nada). Lanza si falla. */
    fun put(entry: String, file: File)
}

/** La subcarpeta [SharedFiles.FOLDER] dentro de una carpeta elegida con el selector de Android. */
class SafSharedFolder private constructor(
    private val resolver: ContentResolver,
    private val tree: Uri,
    private val dir: Uri,
) : SharedSink {

    class Entry(val docId: String, val size: Long)

    /** Lo que hay en la subcarpeta: nombre → documento y tamaño. */
    val files: MutableMap<String, Entry> = list()

    private fun list(): MutableMap<String, Entry> {
        val out = HashMap<String, Entry>()
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getDocumentId(dir))
        resolver.query(
            children,
            arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_SIZE,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
            ),
            null, null, null,
        )?.use { c ->
            while (c.moveToNext()) {
                if (c.getString(3) == DocumentsContract.Document.MIME_TYPE_DIR) continue
                val name = c.getString(1) ?: continue
                out[name] = Entry(c.getString(0), if (c.isNull(2)) -1L else c.getLong(2))
            }
        }
        return out
    }

    override fun put(entry: String, file: File) {
        val name = SharedFiles.nameFor(entry)
        val size = file.length()
        if (files[name]?.size == size) return
        // Una copia vieja cortada (otro tamaño): se reemplaza.
        files.remove(name)?.let { delete(it) }
        var doc = DocumentsContract.createDocument(resolver, dir, "application/octet-stream", name)
            ?: error("No se pudo crear $name en la carpeta del backup")
        try {
            // Si el proveedor le cambió el nombre (p. ej. le agregó una extensión), se corrige: el
            // restaurar lo busca por su nombre exacto.
            if (displayName(doc) != name) {
                doc = runCatching { DocumentsContract.renameDocument(resolver, doc, name) }.getOrNull() ?: doc
                check(displayName(doc) == name) { "La carpeta del backup no acepta el nombre $name" }
            }
            resolver.openOutputStream(doc, "wt")!!.use { out -> file.inputStream().use { it.copyTo(out, 64 * 1024) } }
        } catch (e: Exception) {
            runCatching { DocumentsContract.deleteDocument(resolver, doc) }
            throw e
        }
        files[name] = Entry(DocumentsContract.getDocumentId(doc), size)
    }

    fun open(name: String): InputStream? {
        val e = files[name] ?: return null
        return resolver.openInputStream(DocumentsContract.buildDocumentUriUsingTree(tree, e.docId))
    }

    fun delete(name: String) {
        files.remove(name)?.let { delete(it) }
    }

    private fun delete(e: Entry) {
        runCatching { DocumentsContract.deleteDocument(resolver, DocumentsContract.buildDocumentUriUsingTree(tree, e.docId)) }
            .onFailure { Log.w(Backup.TAG, "No se pudo borrar un archivo compartido del backup", it) }
    }

    private fun displayName(doc: Uri): String? =
        resolver.query(doc, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)
            ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }

    companion object {
        /**
         * La subcarpeta dentro de [tree]. [tree] puede ser la carpeta del backup (la busca adentro)
         * o la misma GabNote-archivos. Con [create], si no está, la crea. null si no hay.
         */
        fun find(resolver: ContentResolver, tree: Uri, create: Boolean): SafSharedFolder? {
            val root = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
            val rootName = resolver.query(root, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)
                ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
            if (rootName == SharedFiles.FOLDER) return SafSharedFolder(resolver, tree, root)
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getDocumentId(root))
            var found: Uri? = null
            resolver.query(
                children,
                arrayOf(
                    DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                    DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                    DocumentsContract.Document.COLUMN_MIME_TYPE,
                ),
                null, null, null,
            )?.use { c ->
                while (c.moveToNext()) {
                    if (c.getString(1) == SharedFiles.FOLDER && c.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR) {
                        found = DocumentsContract.buildDocumentUriUsingTree(tree, c.getString(0))
                        break
                    }
                }
            }
            val dir = found ?: if (create) {
                DocumentsContract.createDocument(resolver, root, DocumentsContract.Document.MIME_TYPE_DIR, SharedFiles.FOLDER)
            } else null
            return dir?.let { SafSharedFolder(resolver, tree, it) }
        }
    }
}

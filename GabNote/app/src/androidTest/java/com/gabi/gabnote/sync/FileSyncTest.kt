package com.gabi.gabnote.sync

import android.content.Context
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.gabi.gabnote.canvas.Change
import com.gabi.gabnote.canvas.ImageItem
import com.gabi.gabnote.data.db.GabNoteDatabase
import com.gabi.gabnote.data.entity.TagEntity
import com.gabi.gabnote.data.media.MediaFiles
import com.gabi.gabnote.data.repository.NoteRepository
import com.gabi.gabnote.tools.PageTemplate
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Archivos (Etapa 17) contra la nube en memoria. Las carpetas son de la caché y la base está en
 * memoria: no toca los cuadernos ni las carpetas media/tags/pdf de verdad.
 */
@RunWith(AndroidJUnit4::class)
class FileSyncTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val root = File(context.cacheDir, "files-test").apply { deleteRecursively(); mkdirs() }
    private val dirs = FileKind.entries.associateWith { File(root, it.wire).apply { mkdirs() } }
    private val db = Room.inMemoryDatabaseBuilder(context, GabNoteDatabase::class.java).build()
    private val repo = NoteRepository(db)
    private val remote = FakeRemoteStore()
    private val files = FileSync(context, db, remote) { dirs.getValue(it) }
    private val prefs = SyncPrefs(context.getSharedPreferences("files-test", Context.MODE_PRIVATE).also { it.edit().clear().commit() })
    private val engine = SyncEngine(db, remote, prefs)

    @After
    fun close() {
        db.close()
        root.deleteRecursively()
        context.deleteSharedPreferences("files-test")
    }

    private fun write(kind: FileKind, name: String, size: Int = 3000): ByteArray =
        ByteArray(size) { (it * 13 + name.length).toByte() }.also { File(dirs.getValue(kind), name).writeBytes(it) }

    private fun image(id: Long, file: String) = ImageItem(
        id, z = 0, file = file, sticker = false, cx = 10f, cy = 10f, w = 20f, h = 20f, rotation = 0f,
        crop = android.graphics.RectF(0f, 0f, 1f, 1f),
    )

    private val pdfName = "a".repeat(64) + ".pdf"
    private val imgName = "11111111-2222-4333-8444-555555555555.webp"
    private val thumbName = "99999999-8888-4777-8666-555555555555.webp"

    /** Cuaderno PDF con una foto y una etiqueta con miniatura. */
    private suspend fun seed(): Long {
        val nb = repo.createPdfNotebook("Libro", 0, pdfName, pageCount = 2)
        val page = repo.pagesOf(nb).first()
        repo.prepareIds()
        repo.persist(nb, page.id, Change(removed = emptyList(), added = listOf(image(repo.newElementId(), imgName))))
        repo.addTag(TagEntity(notebookId = nb, pageId = page.id, name = "t", left = 0f, top = 0f, right = 1f, bottom = 1f, thumbFile = thumbName, createdAt = 1))
        repo.notebook(nb)
        return nb
    }

    @Test
    fun cada_archivo_nuevo_queda_anotado_para_subir() = runBlocking {
        seed()
        val pending = db.syncDao().pendingFiles(FileKind.entries, 50).map { it.kind to it.name }.toSet()
        assertEquals(setOf(FileKind.PDF to pdfName, FileKind.MEDIA to imgName, FileKind.TAGS to thumbName), pending)
    }

    @Test
    fun sube_imagenes_aparte_de_pdf_y_sin_duplicar() = runBlocking {
        seed()
        val img = write(FileKind.MEDIA, imgName)
        write(FileKind.TAGS, thumbName)
        write(FileKind.PDF, pdfName, 200_000)

        // Sin WiFi solo viajan imágenes y miniaturas; el PDF espera en la cola.
        assertEquals(2, files.uploadPending(listOf(FileKind.MEDIA, FileKind.TAGS)))
        assertArrayEquals(img, remote.files.getValue("media/$imgName"))
        assertEquals(1, db.syncDao().fileCount(FileKind.entries))
        assertFalse(remote.fileExists(FileKind.PDF, pdfName))

        // Con WiFi sube el PDF.
        assertEquals(1, files.uploadPending(listOf(FileKind.PDF)))
        assertEquals(200_000, remote.files.getValue("pdf/$pdfName").size)
        assertEquals(0, db.syncDao().fileCount(FileKind.entries))

        // El mismo PDF en otro cuaderno (mismo hash = mismo nombre): no se vuelve a subir.
        repo.createPdfNotebook("Copia", 0, pdfName, pageCount = 2)
        assertEquals(0, files.uploadPending(listOf(FileKind.PDF)))
        assertEquals(0, db.syncDao().fileCount(FileKind.entries))
    }

    @Test
    fun archivo_que_ya_no_esta_sale_de_la_cola() = runBlocking {
        seed() // sin escribir los archivos en disco
        assertEquals(0, files.uploadPending(FileKind.entries))
        assertEquals(0, db.syncDao().fileCount(FileKind.entries))
        assertTrue(remote.files.isEmpty())
    }

    @Test
    fun descarga_perezosa() = runBlocking {
        val bytes = ByteArray(5000) { it.toByte() }
        remote.files["media/$imgName"] = bytes
        assertTrue(files.download(FileKind.MEDIA, imgName))
        assertArrayEquals(bytes, File(dirs.getValue(FileKind.MEDIA), imgName).readBytes())
        // Si la nube todavía no lo tiene, no queda nada a medias.
        assertFalse(files.download(FileKind.PDF, pdfName))
        assertFalse(File(dirs.getValue(FileKind.PDF), pdfName).exists())
    }

    @Test
    fun carga_inicial_anota_los_archivos_que_ya_existian() = runBlocking {
        seed()
        db.syncDao().pendingFiles(FileKind.entries, 50).forEach { db.syncDao().deleteFile(it.kind, it.name) }
        engine.bootstrapFilesIfNeeded("u1")
        assertEquals(3, db.syncDao().fileCount(FileKind.entries))
        // Una sola vez por cuenta.
        db.syncDao().pendingFiles(FileKind.entries, 50).forEach { db.syncDao().deleteFile(it.kind, it.name) }
        engine.bootstrapFilesIfNeeded("u1")
        assertEquals(0, db.syncDao().fileCount(FileKind.entries))
    }

    @Test
    fun limpieza_respeta_7_dias_y_pendientes() {
        val dir = dirs.getValue(FileKind.MEDIA)
        val now = System.currentTimeMillis()
        val eightDays = now - 8L * 24 * 60 * 60 * 1000
        fun file(name: String, modified: Long) = File(dir, name).apply { writeBytes(byteArrayOf(1)); setLastModified(modified) }
        val usedOld = file("usada.webp", eightDays)
        val unusedOld = file("vieja.webp", eightDays)
        val unusedNew = file("nueva.webp", now)
        val pendingOld = file("pendiente.webp", eightDays)
        MediaFiles.cleanDir(dir, keep = setOf("usada.webp", "pendiente.webp"), olderThan = now - NoteRepository.MIN_FILE_AGE_MS)
        assertTrue(usedOld.exists())
        assertFalse(unusedOld.exists())
        assertTrue("menos de 7 días: se queda", unusedNew.exists())
        assertTrue("pendiente de subir: se queda", pendingOld.exists())
    }
}

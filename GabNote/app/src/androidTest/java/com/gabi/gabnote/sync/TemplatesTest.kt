package com.gabi.gabnote.sync

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.gabi.gabnote.canvas.PdfExporter
import com.gabi.gabnote.data.db.GabNoteDatabase
import com.gabi.gabnote.data.entity.TemplateEntity
import com.gabi.gabnote.data.media.TemplateFiles
import com.gabi.gabnote.data.repository.NoteRepository
import com.gabi.gabnote.tools.PageTemplate
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Etapa 26: plantillas propias. Archivos en una carpeta de prueba de filesDir/templates (se
 * borran al terminar) y bases en memoria: no toca los cuadernos.
 */
@RunWith(AndroidJUnit4::class)
class TemplatesTest {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val cloud = FakeRemoteStore()
    private val dir = File(context.cacheDir, "templates-test").apply { deleteRecursively(); mkdirs() }
    private val created = mutableListOf<String>()

    @get:Rule
    val helper = MigrationTestHelper(instrumentation, GabNoteDatabase::class.java)

    inner class Device(private val name: String) {
        val db: GabNoteDatabase = Room.inMemoryDatabaseBuilder(context, GabNoteDatabase::class.java).build()
        val repo = NoteRepository(db)
        private val prefs = SyncPrefs(context.getSharedPreferences("tpl-$name", Context.MODE_PRIVATE).also { it.edit().clear().commit() })
        private val engine = SyncEngine(db, cloud, prefs)
        private val applier = SyncApplier(db, repo, cloud)
        suspend fun sync() { engine.pushAll(); applier.pullAll() }
        fun close() { db.close(); context.deleteSharedPreferences("tpl-$name") }
    }

    private val devices = mutableListOf<Device>()
    private fun device(name: String) = Device(name).also { devices += it }

    @After
    fun clean() {
        devices.forEach { it.close() }
        created.forEach { TemplateFiles.file(context, it).delete() }
        dir.deleteRecursively()
    }

    private fun png(color: Int, w: Int = 600, h: Int = 848): Uri {
        val f = File(dir, "plantilla-${color.toUInt().toString(16)}.png")
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }
        f.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return Uri.fromFile(f)
    }

    private fun pdf(pages: Int): Uri {
        val doc = PdfDocument()
        val p = Paint().apply { color = Color.BLACK; textSize = 30f }
        for (i in 0 until pages) {
            val page = doc.startPage(PdfDocument.PageInfo.Builder(595, 842, i + 1).create())
            page.canvas.drawText("Página ${i + 1}", 60f, 100f, p)
            doc.finishPage(page)
        }
        val f = File(dir, "plantillas.pdf")
        f.outputStream().use { doc.writeTo(it) }
        doc.close()
        return Uri.fromFile(f)
    }

    private fun imported(uri: Uri): List<TemplateFiles.Imported> =
        (TemplateFiles.import(context, uri) as TemplateFiles.Result.Ok).templates.also { list -> created += list.map { it.file } }

    @Test
    fun importa_imagen_y_pdf_una_por_pagina() {
        val img = imported(png(Color.RED)).single()
        assertTrue(TemplateFiles.file(context, img.file).exists())
        assertEquals(600, img.width)
        val pages = imported(pdf(3))
        assertEquals(3, pages.size)
        assertEquals(listOf("plantillas · 1", "plantillas · 2", "plantillas · 3"), pages.map { it.name })
        assertTrue(pages.all { it.height > it.width })
    }

    @Test
    fun la_plantilla_y_la_hoja_llegan_al_otro_dispositivo_y_borrarla_deja_la_hoja_en_blanco() = runBlocking {
        val tablet = device("tablet")
        val phone = device("phone")
        val t = tablet.repo.addTemplates(imported(png(Color.BLUE))).single()
        val nb = tablet.repo.createNotebook("Con plantilla", 0, t.templateId)
        tablet.sync(); phone.sync()
        val phoneNb = phone.db.syncApplyDao().notebook(tablet.db.notebookDao().uidOf(nb)!!)!!.id
        assertEquals(t.templateId, phone.repo.pagesOf(phoneNb).single().templateId)
        assertEquals(t.file, phone.repo.template(t.id)!!.file)
        // Su imagen quedó en la cola de subida.
        assertTrue(tablet.db.syncDao().allPendingFileNames().contains(t.file))

        tablet.repo.renameTemplate(t.id, "Rayado verde")
        tablet.repo.notebook(0)
        tablet.sync(); phone.sync()
        assertEquals("Rayado verde", phone.repo.template(t.id)!!.name)

        phone.repo.deleteTemplate(t.id)
        phone.repo.notebook(0)
        phone.sync(); tablet.sync()
        assertNull(tablet.repo.template(t.id))
        // La hoja sigue apuntando a la plantilla borrada: se ve en blanco.
        val page = tablet.repo.pagesOf(nb).single()
        assertEquals(PageTemplate.BLANK, PageTemplate.fromId(page.templateId))
        assertEquals(t.id, TemplateEntity.idOf(page.templateId))
    }

    @Test
    fun sale_en_el_pdf_exportado_sin_deformarse() {
        // Plantilla cuadrada roja: en una hoja alta queda centrada, con blanco arriba y abajo.
        val red = imported(png(Color.RED, 800, 800)).single()
        val out = File(dir, "export.pdf")
        out.outputStream().use {
            PdfExporter(context).export(listOf(PdfExporter.Page(emptyList(), PageTemplate.BLANK, null, red.file)), null, true, it) {}
        }
        ParcelFileDescriptor.open(out, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
            PdfRenderer(fd).use { r ->
                r.openPage(0).use { p ->
                    val bmp = Bitmap.createBitmap(p.width, p.height, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }
                    p.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    val center = bmp.getPixel(bmp.width / 2, bmp.height / 2)
                    val top = bmp.getPixel(bmp.width / 2, bmp.height / 20)
                    assertTrue("centro rojo", Color.red(center) > 200 && Color.green(center) < 60)
                    assertTrue("arriba blanco", Color.green(top) > 200)
                }
            }
        }
    }

    @Test
    fun migra_10_a_11() {
        val name = File(context.cacheDir, "m1011.db").path
        helper.createDatabase(name, 10).close()
        val db = helper.runMigrationsAndValidate(name, 11, true)
        db.query("SELECT COUNT(*) FROM template").use { c -> c.moveToFirst(); assertEquals(0, c.getInt(0)) }
        db.close()
        listOf("", "-wal", "-shm").forEach { File(name + it).delete() }
    }
}

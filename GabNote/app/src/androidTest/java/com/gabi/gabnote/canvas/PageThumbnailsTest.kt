package com.gabi.gabnote.canvas

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.gabi.gabnote.data.db.GabNoteDatabase
import com.gabi.gabnote.data.entity.PageEntity
import com.gabi.gabnote.data.media.PdfFiles
import com.gabi.gabnote.data.repository.NoteRepository
import com.gabi.gabnote.tools.Colors
import com.gabi.gabnote.tools.PenType
import com.gabi.gabnote.tools.Pens
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Miniaturas del panel de hojas (Etapa 20a): se dibujan, se guardan como archivo, se reusan
 * mientras page.updatedAt no cambie y se rehacen cuando cambia.
 *
 * Usa ids de hoja que no existen en la tablet y una base en memoria: no toca los cuadernos.
 * Solo borra sus propios archivos.
 */
@RunWith(AndroidJUnit4::class)
class PageThumbnailsTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val db = Room.inMemoryDatabaseBuilder(context, GabNoteDatabase::class.java).build()
    private val repository = NoteRepository(db)
    private val dir = File(context.cacheDir, "page-thumbs")
    private val pdfName = "thumb-test-${System.nanoTime()}.pdf"

    private val pageA = 9_000_000_001L
    private val pageB = 9_000_000_002L

    @After
    fun cleanUp() {
        dir.listFiles()?.forEach { f -> if (f.name.startsWith("${pageA}_") || f.name.startsWith("${pageB}_")) f.delete() }
        PdfFiles.file(context, pdfName).delete()
        db.close()
    }

    private fun page(id: Long, updatedAt: Long, pdfPage: Int? = null) = PageEntity(
        id = id, notebookId = 1, position = 0.0, widthPt = PageSize.WIDTH, heightPt = PageSize.HEIGHT,
        templateId = null, updatedAt = updatedAt, pdfPage = pdfPage,
    )

    /** Línea negra gruesa por el centro de la hoja. */
    private fun middleLine(): List<PageItem> {
        val y = PageSize.HEIGHT / 2
        val pts = floatArrayOf(200f, y, PageSize.WIDTH - 200f, y)
        val pen = PenType.BALLPOINT
        return listOf(InkItem(1, 1, pen, Shapes.toStroke(pts, Pens.brush(pen, 40f, Colors.forPen(pen, Color.BLACK)))))
    }

    private fun Bitmap.centerIsDark(): Boolean = Color.red(getPixel(width / 2, height / 2)) < 128

    private fun filesOf(id: Long) = dir.listFiles()?.filter { it.name.startsWith("${id}_") }.orEmpty()

    @Test
    fun se_guarda_se_reusa_y_se_rehace_si_cambia_updatedAt() = runBlocking {
        val first = PageThumbnails(context, repository).get(page(pageA, 100), null, middleLine())
        assertNotNull(first)
        assertEquals(PageThumbnails.WIDTH, first!!.width)
        assertEquals(PageThumbnails.HEIGHT, first.height)
        assertTrue("la línea se ve en la miniatura", first.centerIsDark())
        assertEquals(listOf("${pageA}_100.webp"), filesOf(pageA).map { it.name })

        // Otra instancia (sin memoria), misma versión: sale del archivo, no se vuelve a dibujar
        // (si se dibujara con la lista vacía, el centro saldría blanco).
        val again = PageThumbnails(context, repository).get(page(pageA, 100), null, emptyList())
        assertTrue("se leyó el archivo guardado", again!!.centerIsDark())

        // Cambió updatedAt: se dibuja de nuevo y el archivo viejo se borra.
        val thumbs = PageThumbnails(context, repository)
        val changed = thumbs.get(page(pageA, 200), null, emptyList())
        assertFalse("se rehízo con el contenido nuevo", changed!!.centerIsDark())
        assertEquals(listOf("${pageA}_200.webp"), filesOf(pageA).map { it.name })
        assertTrue(thumbs.cached(page(pageA, 200)) != null)
        assertTrue("otra versión no sale de memoria", thumbs.cached(page(pageA, 100)) == null)

        // Lo que llega de la nube no sube updatedAt: invalidar la borra de memoria y de disco.
        thumbs.invalidate(listOf(pageA))
        assertTrue(filesOf(pageA).isEmpty())
        assertTrue(thumbs.cached(page(pageA, 200)) == null)
    }

    @Test
    fun hoja_de_pdf_muestra_la_pagina_y_sin_pdf_no_se_guarda() = runBlocking {
        val thumbs = PageThumbnails(context, repository)

        // Todavía no bajó el PDF: se muestra sin fondo y no queda en disco.
        val missing = thumbs.get(page(pageB, 1, pdfPage = 0), pdfName, emptyList())
        assertNotNull(missing)
        assertFalse(missing!!.centerIsDark())
        assertTrue("incompleta: no se guarda", filesOf(pageB).isEmpty())

        // PDF de una página toda negra: la miniatura la muestra de fondo.
        val doc = PdfDocument()
        val p = doc.startPage(PdfDocument.PageInfo.Builder(595, 842, 1).create())
        p.canvas.drawRect(0f, 0f, 595f, 842f, Paint().apply { color = Color.BLACK })
        doc.finishPage(p)
        PdfFiles.file(context, pdfName).apply { parentFile?.mkdirs() }.outputStream().use { doc.writeTo(it) }
        doc.close()

        val withPdf = thumbs.get(page(pageB, 1, pdfPage = 0), pdfName, emptyList())
        assertTrue("se ve la página del PDF", withPdf!!.centerIsDark())
        assertEquals(1, filesOf(pageB).size)
        thumbs.releasePdf()
    }
}

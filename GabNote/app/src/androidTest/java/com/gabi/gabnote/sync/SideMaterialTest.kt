package com.gabi.gabnote.sync

import android.app.Application
import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.net.Uri
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.gabi.gabnote.canvas.Change
import com.gabi.gabnote.canvas.TapeItem
import com.gabi.gabnote.data.db.GabNoteDatabase
import com.gabi.gabnote.data.repository.NoteRepository
import com.gabi.gabnote.tools.PageTemplate
import com.gabi.gabnote.ui.editor.SideMaterial
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Etapa 32: material al lado. Un PDF de prueba en la caché y una base en memoria. */
@RunWith(AndroidJUnit4::class)
class SideMaterialTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val app = context.applicationContext as Application
    private val dir = File(context.cacheDir, "side-test").apply { deleteRecursively(); mkdirs() }
    private val db = Room.inMemoryDatabaseBuilder(context, GabNoteDatabase::class.java).build()
    private val repo = NoteRepository(db)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val side = SideMaterial(app, repo, scope) { emptyMap() }

    @After
    fun clean() {
        runBlocking { withContext(Dispatchers.Main) { side.close() } }
        scope.cancel()
        db.close()
        dir.deleteRecursively()
    }

    private fun pdf(pages: Int): Uri {
        val f = File(dir, "material.pdf")
        val doc = PdfDocument()
        val paint = Paint().apply { color = Color.BLACK; textSize = 40f }
        for (i in 0 until pages) {
            val p = doc.startPage(PdfDocument.PageInfo.Builder(595, 842, i + 1).create())
            p.canvas.drawText("Página ${i + 1}", 60f, 100f, paint)
            doc.finishPage(p)
        }
        f.outputStream().use { doc.writeTo(it) }
        doc.close()
        return Uri.fromFile(f)
    }

    /** Espera (en el hilo principal) a que el panel tenga la página [page] dibujada. */
    private suspend fun waitPage(page: Int) = withTimeout(10_000) {
        while (side.page != page || side.bitmap == null || side.loading) delay(50)
    }

    @Test
    fun un_pdf_se_lee_al_ancho_del_panel_y_pasa_de_pagina() = runBlocking {
        withContext(Dispatchers.Main) {
            side.setWidth(600)
            side.openPdf(pdf(3))
            waitPage(0)
            assertTrue(side.source is SideMaterial.Source.Pdf)
            assertEquals("material", side.source!!.title)
            assertEquals(3, side.pageCount)
            // Se dibuja a 1.5 veces el ancho del panel, con la proporción de la página.
            val bmp = side.bitmap!!
            assertEquals(900, bmp.width)
            assertEquals(900f * 842 / 595, bmp.height.toFloat(), 2f)

            side.go(2)
            waitPage(2)
            side.go(5) // no pasa de la última
            assertEquals(2, side.page)

            side.close()
            assertNull(side.source)
            assertNull(side.bitmap)
        }
    }

    @Test
    fun otro_cuaderno_se_ve_con_lo_escrito() = runBlocking {
        val nb = repo.createNotebook("Biología", 0, PageTemplate.BLANK)
        val page = repo.pagesOf(nb).single()
        repo.persist(nb, page.id, Change(emptyList(), listOf(TapeItem(1, 0, 100f, 400f, 1800f, 400f, 300f, 0))))
        repo.insertPage(nb, 1, PageTemplate.BLANK)
        repo.notebook(0)
        val summary = repo.observeNotebooks().first().single { it.id == nb }
        withContext(Dispatchers.Main) {
            side.setWidth(400)
            side.openNotebook(summary)
            waitPage(0)
            assertEquals(2, side.pageCount)
            val bmp = side.bitmap!!
            assertEquals(600, bmp.width)
            // La cinta (a 400 de 2715 de alto) se ve en la imagen.
            val row = (400f / 2715f * bmp.height).toInt()
            var colored = 0
            for (x in 0 until bmp.width step 6) {
                val c = bmp.getPixel(x, row)
                if (minOf(Color.red(c), Color.green(c), Color.blue(c)) < 245) colored++
            }
            assertTrue("pixeles con color: $colored", colored > 20)
        }
    }
}

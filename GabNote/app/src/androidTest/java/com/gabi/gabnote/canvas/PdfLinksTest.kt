package com.gabi.gabnote.canvas

import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.gabi.gabnote.data.entity.LinkEntity
import com.gabi.gabnote.data.entity.LinkType
import com.gabi.gabnote.tools.PageTemplate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Etapa 28: los enlaces llegan al PDF exportado (escritor propio). Se leen con el lector de PDF
 * de Android 15, como lo haría otra app. Todo en la caché: no toca los cuadernos.
 */
@RunWith(AndroidJUnit4::class)
class PdfLinksTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val dir = File(context.cacheDir, "pdf-links-test").apply { deleteRecursively(); mkdirs() }
    private val H = PageSize.HEIGHT

    @After
    fun clean() {
        dir.deleteRecursively()
    }

    private fun link(page: Long, top: Float, type: LinkType, target: String) =
        LinkEntity(pageId = page, left = 200f, top = top, right = 900f, bottom = top + 80f, type = type, target = target, createdAt = 1, updatedAt = 1)

    @Test
    fun los_enlaces_salen_en_el_pdf() {
        assumeTrue("Leer enlaces de un PDF necesita Android 15", Build.VERSION.SDK_INT >= 35)
        val pages = listOf(
            // Hoja 1: un enlace a una web y otro a la hoja 3.
            PdfExporter.Page(
                emptyList(), PageTemplate.LINED, null, uid = "hoja-1",
                links = listOf(link(1, 300f, LinkType.URL, "https://es.wikipedia.org/wiki/Física"), link(1, 600f, LinkType.PAGE, "hoja-3")),
            ),
            // Hoja 2: continua de 2 altos, con un enlace en su segundo tramo y otro a otro cuaderno (no va).
            PdfExporter.Page(
                emptyList(), PageTemplate.BLANK, null, heightPt = 2 * H, uid = "hoja-2",
                links = listOf(link(2, H + 400f, LinkType.URL, "https://example.com"), link(2, 100f, LinkType.NOTEBOOK, "otro")),
            ),
            PdfExporter.Page(emptyList(), PageTemplate.GRID, null, uid = "hoja-3"),
        )
        val out = File(dir, "enlaces.pdf")
        out.outputStream().use { PdfExporter(context).export(pages, null, true, it) {} }

        ParcelFileDescriptor.open(out, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
            PdfRenderer(fd).use { r ->
                assertEquals(4, r.pageCount) // 1 + 2 tramos + 1
                r.openPage(0).use { p ->
                    val uris = p.linkContents.flatMap { it.uri.let { u -> listOf(u.toString()) } }
                    assertTrue(uris.toString(), uris.any { it.startsWith("https://es.wikipedia.org/wiki/F") })
                    val gotos = p.gotoLinks
                    assertEquals(1, gotos.size)
                    assertEquals(3, gotos[0].destination.pageNumber) // la hoja 3 es la página 4 del PDF
                    // El enlace web está arriba en la página (sus cajas vienen en coordenadas de la página).
                    val box = p.linkContents.first().bounds.first()
                    assertTrue("$box", box.top < p.height / 3)
                    // Sigue dibujándose bien.
                    Bitmap.createBitmap(p.width / 4, p.height / 4, Bitmap.Config.ARGB_8888).also {
                        p.render(it, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    }
                }
                r.openPage(1).use { p -> assertTrue("primer tramo sin enlaces", p.linkContents.isEmpty()) }
                r.openPage(2).use { p ->
                    assertEquals(listOf("https://example.com"), p.linkContents.map { it.uri.toString() })
                    assertTrue(p.gotoLinks.isEmpty())
                }
            }
        }
    }

    @Test
    fun sin_enlaces_el_pdf_queda_como_antes() {
        val out = File(dir, "sin.pdf")
        out.outputStream().use {
            PdfExporter(context).export(listOf(PdfExporter.Page(emptyList(), PageTemplate.BLANK, null)), null, true, it) {}
        }
        val text = String(out.readBytes(), Charsets.ISO_8859_1)
        assertTrue(!text.contains("/Annots"))
        assertEquals(1, Regex("startxref").findAll(text).count())
    }
}

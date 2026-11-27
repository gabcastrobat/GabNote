package com.gabi.gabnote.canvas

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.gabi.gabnote.tools.Colors
import com.gabi.gabnote.tools.PageTemplate
import com.gabi.gabnote.tools.PenType
import com.gabi.gabnote.tools.Pens
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Exporta un PDF de 3 páginas con resaltador, tinta, texto y cinta, y lo vuelve a abrir con
 * PdfRenderer (como lo haría otra app) para revisar que todo esté en su lugar.
 * Trabaja solo en la caché de la app: no toca los cuadernos.
 */
@RunWith(AndroidJUnit4::class)
class PdfExporterTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val dir = File(context.cacheDir, "export-test").apply { mkdirs() }

    /** Puntos del PDF (A4) → unidades de la hoja: A4 llena la hoja entera. */
    private val k = PageSize.WIDTH / 595f

    private fun sourcePdf(): File {
        val doc = PdfDocument()
        val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 24f; color = Color.BLACK }
        val black = Paint().apply { color = Color.BLACK }
        for (i in 0 until 3) {
            val page = doc.startPage(PdfDocument.PageInfo.Builder(595, 842, i + 1).create())
            page.canvas.drawText("Pagina ${i + 1}: texto impreso", 60f, 100f, text)
            page.canvas.drawRect(60f, 200f, 300f, 240f, black) // bloque negro "de texto"
            doc.finishPage(page)
        }
        val f = File(dir, "original.pdf")
        f.outputStream().use { doc.writeTo(it) }
        doc.close()
        return f
    }

    private fun line(pen: PenType, x0: Float, x1: Float, yPt: Float, size: Float, color: Int, id: Long): InkItem {
        val pts = floatArrayOf(x0 * k, yPt * k, x1 * k, yPt * k)
        return InkItem(id, id.toInt(), pen, Shapes.toStroke(pts, Pens.brush(pen, size, Colors.forPen(pen, color))))
    }

    private fun pages(): List<PdfExporter.Page> {
        val yellow = 0xFFFFD600.toInt()
        val p0 = listOf(
            line(PenType.HIGHLIGHTER, 60f, 500f, 220f, 60f, yellow, 1), // sobre el bloque negro y el papel
            line(PenType.BALLPOINT, 60f, 500f, 300f, 8f, Color.BLACK, 2),
        )
        val p1 = listOf(
            TextItem(3, 3, "Hola", 0, Color.BLUE, 200f * k, 500f * k, 60f, 0f, 150f, 70f),
            TapeItem(4, 4, 60f * k, 400f * k, 500f * k, 400f * k, 60f, 0),
        )
        val p2 = listOf(line(PenType.FOUNTAIN, 100f, 400f, 600f, 10f, Color.RED, 5))
        return listOf(
            PdfExporter.Page(p0, PageTemplate.BLANK, 0),
            PdfExporter.Page(p1, PageTemplate.BLANK, 1),
            PdfExporter.Page(p2, PageTemplate.BLANK, 2),
            PdfExporter.Page(emptyList(), PageTemplate.LINED, null), // hoja en blanco agregada
        )
    }

    private fun export(withTapes: Boolean): File {
        val out = File(dir, if (withTapes) "con-cintas.pdf" else "sin-cintas.pdf")
        out.outputStream().use { PdfExporter(context).export(pages(), sourcePdf(), withTapes, it) {} }
        return out
    }

    /** Página [index] del PDF exportado, a 2 px por punto. */
    private fun render(file: File, index: Int, save: String? = null): Bitmap =
        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
            PdfRenderer(fd).use { r ->
                r.openPage(index).use { p ->
                    val bmp = Bitmap.createBitmap(p.width * 2, p.height * 2, Bitmap.Config.ARGB_8888)
                    bmp.eraseColor(Color.WHITE)
                    p.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    save?.let { name -> File(dir, name).outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) } }
                    bmp
                }
            }
        }

    private fun Bitmap.at(xPt: Float, yPt: Float) = getPixel((xPt * 2).toInt(), (yPt * 2).toInt())
    private fun luminance(c: Int) = (Color.red(c) * 299 + Color.green(c) * 587 + Color.blue(c) * 114) / 1000

    @Test fun exportKeepsPagesAndAnnotationsInPlace() {
        val file = export(withTapes = true)
        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
            PdfRenderer(fd).use { r ->
                assertEquals(4, r.pageCount)
                r.openPage(0).use { assertEquals(595, it.width); assertEquals(842, it.height) }
            }
        }
        val p0 = render(file, 0, "p0.png")
        // Texto impreso bajo el resaltador: sigue negro (mezcla "multiplicar").
        assertTrue("bloque bajo el resaltador", luminance(p0.at(180f, 220f)) < 60)
        // Papel bajo el resaltador: amarillo.
        val hl = p0.at(400f, 220f)
        assertTrue("resaltador amarillo: ${Integer.toHexString(hl)}", Color.blue(hl) < Color.red(hl) - 40)
        // Tinta del bolígrafo, encima.
        assertTrue("tinta", luminance(p0.at(250f, 300f)) < 90)
        // Papel limpio donde no hay nada.
        assertTrue("papel", luminance(p0.at(400f, 700f)) > 245)

        val p1 = render(file, 1, "p1.png")
        assertTrue("cinta tapando", luminance(p1.at(250f, 400f)) < 245)
        render(file, 2, "p2.png")
        render(file, 3, "p3.png")
    }

    @Test fun withoutTapesLeavesContentVisible() {
        val p1 = render(export(withTapes = false), 1)
        assertTrue("sin cinta", luminance(p1.at(250f, 400f)) > 245)
    }
}

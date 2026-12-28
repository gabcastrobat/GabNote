package com.gabi.gabnote.canvas

import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Etapa 46: con el zoom máximo nuevo, la zona nítida del PDF no crece (como mucho la pantalla)
 * y una línea fina del PDF se ve con bordes limpios, no como la página base estirada.
 */
@RunWith(AndroidJUnit4::class)
class PdfDetailZoomTest {

    private val instr = InstrumentationRegistry.getInstrumentation()
    private val file = File(instr.targetContext.cacheDir, "zoom-test.pdf")
    private var bg: PdfBackground? = null

    @After
    fun clean() {
        instr.runOnMainSync { bg?.close() }
        file.delete()
    }

    @Test
    fun zonaNitidaAlZoomMaximo() {
        // Carta (612×792 pt) con una línea vertical negra de 1 pt en el centro.
        val doc = PdfDocument()
        val page = doc.startPage(PdfDocument.PageInfo.Builder(612, 792, 1).create())
        page.canvas.drawLine(306f, 100f, 306f, 700f, Paint().apply { color = Color.BLACK; strokeWidth = 1f })
        doc.finishPage(page)
        file.outputStream().use { doc.writeTo(it) }
        doc.close()

        // La tablet en horizontal.
        val w = 1920
        val h = 1200
        instr.runOnMainSync { bg = PdfBackground(file).also { it.show(0, emptyList(), w) } }

        val pr = RectF()
        waitFor { var ok = false; instr.runOnMainSync { ok = bg!!.pageRect(0, pr) }; ok }

        // Zoom máximo, centrado en la línea.
        val s = w / PageSize.WIDTH * NoteCanvasView.MAX_ZOOM
        val lineX = pr.left + pr.width() / 2
        val midY = pr.top + pr.height() / 2
        val m = Matrix().apply { setScale(s, s); postTranslate(w / 2f - lineX * s, h / 2f - midY * s) }

        var detail: PdfBackground.Detail? = null
        waitFor { instr.runOnMainSync { detail = bg!!.detail(0, m, w, h) }; detail != null }
        val bmp = detail!!.bitmap
        assertNotNull(bmp)
        // No crece con el zoom: como mucho, la pantalla.
        assertTrue("zona de ${bmp.width}×${bmp.height}", bmp.width <= w && bmp.height <= h)

        // Fila del medio: la línea tiene que tener píxeles negros y casi nada de gris alrededor.
        val y = bmp.height / 2
        var dark = 0
        var gray = 0
        for (x in 0 until bmp.width) {
            val v = Color.red(bmp.getPixel(x, y))
            if (v < 60) dark++ else if (v < 200) gray++
        }
        assertTrue("sin la línea (oscuros=$dark)", dark >= 4)
        assertTrue("borde borroso (grises=$gray, oscuros=$dark)", gray <= 4)
    }

    private fun waitFor(check: () -> Boolean) {
        val end = System.currentTimeMillis() + 10_000
        while (!check()) {
            assertTrue("tardó demasiado", System.currentTimeMillis() < end)
            Thread.sleep(50)
        }
    }
}

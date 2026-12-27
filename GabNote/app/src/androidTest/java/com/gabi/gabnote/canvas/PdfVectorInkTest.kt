package com.gabi.gabnote.canvas

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.gabi.gabnote.tools.Colors
import com.gabi.gabnote.tools.PageTemplate
import com.gabi.gabnote.tools.PenType
import com.gabi.gabnote.tools.Pens
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Etapa 43b: la tinta del PDF es vectorial. Con zoom ×16 sobre el borde de una línea gruesa, una
 * imagen de 200 DPI se ve borrosa (cada punto de la imagen ocupa casi 6 píxeles y el borde sale
 * en una rampa de grises); un trazado vectorial tiene el borde casi limpio. No toca los cuadernos.
 */
@RunWith(AndroidJUnit4::class)
class PdfVectorInkTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val dir = File(context.cacheDir, "vector-ink-test").apply { deleteRecursively(); mkdirs() }

    @After
    fun clean() {
        dir.deleteRecursively()
    }

    @Test
    fun inkEdgesStaySharpWhenZoomed() {
        val y = PageSize.HEIGHT / 2
        val pen = PenType.BALLPOINT
        val line = InkItem(1, 1, pen, Shapes.toStroke(floatArrayOf(200f, y, PageSize.WIDTH - 200f, y), Pens.brush(pen, 40f, Colors.forPen(pen, Color.BLACK))))
        val file = File(dir, "tinta.pdf")
        file.outputStream().use { PdfExporter(context).export(listOf(PdfExporter.Page(listOf(line), PageTemplate.BLANK, null)), null, true, it) {} }

        val zoom = 16f
        val grays = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
            PdfRenderer(fd).use { r ->
                r.openPage(0).use { p ->
                    val k = p.width / PageSize.WIDTH // puntos por unidad de la hoja
                    val cx = PageSize.WIDTH / 2 * k
                    val cy = y * k
                    // Una franja vertical de 40 × 600 px alrededor de la línea, con zoom ×16.
                    val bmp = Bitmap.createBitmap(40, 600, Bitmap.Config.ARGB_8888)
                    bmp.eraseColor(Color.WHITE)
                    val t = Matrix().apply { setScale(zoom, zoom); postTranslate(20f - cx * zoom, 300f - cy * zoom) }
                    p.render(bmp, null, t, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    var count = 0
                    var black = 0
                    for (py in 0 until bmp.height) {
                        val c = bmp.getPixel(20, py)
                        val lum = (Color.red(c) * 299 + Color.green(c) * 587 + Color.blue(c) * 114) / 1000
                        if (lum in 41..214) count++
                        if (lum <= 40) black++
                    }
                    bmp.recycle()
                    assertTrue("La línea debe verse ($black px negros)", black > 50)
                    count
                }
            }
        }
        Log.i("GabNoteBench", "Borde de la tinta con zoom ×16: $grays píxeles grises (imagen de 200 DPI: unos 10)")
        assertTrue("El borde debe ser nítido (grises: $grays)", grays <= 6)
    }
}

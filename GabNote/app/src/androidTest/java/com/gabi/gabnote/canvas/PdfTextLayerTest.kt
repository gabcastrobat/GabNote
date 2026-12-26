package com.gabi.gabnote.canvas

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.gabi.gabnote.tools.PageTemplate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Etapa 43a: lo reconocido va en el PDF como texto (hay una fuente en el archivo), pero no se ve
 * (la página sale en blanco donde está). No toca los cuadernos.
 */
@RunWith(AndroidJUnit4::class)
class PdfTextLayerTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val dir = File(context.cacheDir, "text-layer-test").apply { deleteRecursively(); mkdirs() }

    @After
    fun clean() {
        dir.deleteRecursively()
    }

    private fun export(name: String, lines: List<PdfTextLayer.Line>): File {
        val out = File(dir, name)
        val page = PdfExporter.Page(emptyList(), PageTemplate.BLANK, null, textLines = lines)
        out.outputStream().use { PdfExporter(context).export(listOf(page), null, includeTapes = true, out = it) {} }
        return out
    }

    private fun hasFont(file: File) = String(file.readBytes(), Charsets.ISO_8859_1).contains("/Font")

    @Test
    fun recognizedTextIsInThePdfButNotVisible() {
        val line = PdfTextLayer.Line("hola mundo", 200f, 300f, 900f, 380f)
        val with = export("con-texto.pdf", listOf(line))
        val without = export("sin-texto.pdf", emptyList())
        assertTrue("El PDF debe llevar el texto", hasFont(with))
        assertFalse("Sin líneas no hay texto", hasFont(without))

        ParcelFileDescriptor.open(with, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
            PdfRenderer(fd).use { r ->
                assertEquals(1, r.pageCount)
                r.openPage(0).use { p ->
                    val bmp = Bitmap.createBitmap(p.width, p.height, Bitmap.Config.ARGB_8888)
                    bmp.eraseColor(Color.WHITE)
                    p.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    // Toda la caja de la línea sigue en blanco: el texto no se ve.
                    val k = p.width / PageSize.WIDTH
                    var darkest = 255
                    for (x in (line.left * k).toInt() until (line.right * k).toInt() step 2) {
                        for (y in (line.top * k).toInt() until (line.bottom * k).toInt() step 2) {
                            val c = bmp.getPixel(x, y)
                            darkest = minOf(darkest, (Color.red(c) + Color.green(c) + Color.blue(c)) / 3)
                        }
                    }
                    bmp.recycle()
                    assertTrue("El texto no debe verse (más oscuro: $darkest)", darkest > 245)
                }
            }
        }
    }
}

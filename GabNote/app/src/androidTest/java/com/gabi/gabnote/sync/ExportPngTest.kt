package com.gabi.gabnote.sync

import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.core.content.FileProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.gabi.gabnote.canvas.LayerInfo
import com.gabi.gabnote.canvas.PageSize
import com.gabi.gabnote.canvas.PdfExporter
import com.gabi.gabnote.canvas.TapeItem
import com.gabi.gabnote.tools.PageTemplate
import com.gabi.gabnote.ui.editor.EditorViewModel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Etapa 31: exportar la hoja como PNG y compartir. Archivos en la caché: no toca los cuadernos. */
@RunWith(AndroidJUnit4::class)
class ExportPngTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val dir = File(context.cacheDir, "png-test").apply { deleteRecursively(); mkdirs() }

    @After
    fun clean() {
        dir.deleteRecursively()
    }

    /** Cinta gruesa de lado a lado a la altura [y] (hoja), en la capa [layer]. */
    private fun tape(id: Long, y: Float) = TapeItem(id, 0, 100f, y, PageSize.WIDTH - 100f, y, 300f, 0)

    private fun png(page: PdfExporter.Page, tapes: Boolean = true): File {
        val out = File(dir, "hoja-${System.nanoTime()}.png")
        out.outputStream().use { PdfExporter(context).exportPng(page, null, tapes, it) }
        return out
    }

    /** ¿Hay algo dibujado (no blanco) a la altura [y] de la hoja, en una imagen de ancho [w]? */
    private fun inkAt(file: File, y: Float): Boolean {
        val opts = BitmapFactory.Options().apply { inSampleSize = 4 }
        val bmp = BitmapFactory.decodeFile(file.path, opts)
        val row = (y / PageSize.HEIGHT * bmp.height).toInt()
        var n = 0
        for (x in 0 until bmp.width step 8) {
            val c = bmp.getPixel(x, row)
            if (minOf(Color.red(c), Color.green(c), Color.blue(c)) < 245) n++
        }
        bmp.recycle()
        return n > 10
    }

    @Test
    fun la_hoja_sale_al_doble_y_sin_lo_oculto() {
        val layers = listOf(LayerInfo.DEFAULT_PRINCIPAL, LayerInfo(7, 7, "Oculta", 1, visible = false, locked = false))
        val page = PdfExporter.Page(
            items = listOf(tape(1, 800f), tape(2, 1800f)),
            template = PageTemplate.BLANK,
            pdfPage = null,
            layers = layers,
            itemLayers = mapOf(1L to null, 2L to 7L),
        )
        val file = png(page)
        val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }.also { BitmapFactory.decodeFile(file.path, it) }
        assertEquals("image/png", size.outMimeType)
        assertEquals((PageSize.WIDTH * 2).toInt(), size.outWidth)
        assertEquals((PageSize.HEIGHT * 2).toInt(), size.outHeight)
        assertTrue("la cinta de la capa visible sale", inkAt(file, 800f))
        assertTrue("la de la capa oculta no", !inkAt(file, 1800f))
        // Sin cintas: nada.
        assertTrue(!inkAt(png(page, tapes = false), 800f))
    }

    @Test
    fun una_hoja_continua_muy_larga_se_achica() {
        val page = PdfExporter.Page(listOf(tape(1, 300f)), PageTemplate.BLANK, null, heightPt = PageSize.HEIGHT * 6)
        val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }.also { BitmapFactory.decodeFile(png(page).path, it) }
        assertTrue("${size.outWidth}×${size.outHeight}", size.outWidth.toFloat() * size.outHeight <= PdfExporter.MAX_PNG_PIXELS * 1.01f)
        // Conserva la proporción de la hoja.
        assertEquals(6f * PageSize.HEIGHT / PageSize.WIDTH, size.outHeight.toFloat() / size.outWidth, 0.01f)
    }

    @Test
    fun la_carpeta_de_exportar_se_puede_compartir() {
        val exports = File(context.cacheDir, EditorViewModel.EXPORT_DIR).apply { mkdirs() }
        val file = File(exports, "prueba-compartir.pdf").apply { writeText("%PDF-1.4") }
        try {
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
            assertEquals("content", uri.scheme)
            context.contentResolver.openInputStream(uri)!!.use { assertEquals("%PDF-1.4", it.readBytes().decodeToString()) }
        } finally {
            file.delete()
        }
    }
}

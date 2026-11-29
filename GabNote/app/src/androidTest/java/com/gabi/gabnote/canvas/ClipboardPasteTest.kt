package com.gabi.gabnote.canvas

import android.graphics.RectF
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Etapa 23: copiar al portapapeles de GabNote y pegar en otra hoja. Usa un lienzo de verdad con
 * hojas en memoria: no toca los cuadernos.
 */
@RunWith(AndroidJUnit4::class)
class ClipboardPasteTest {

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    /** El lienzo necesita un contexto con pantalla (el predictor de movimiento la pide). */
    private val viewContext = context.createDisplayContext(
        context.getSystemService(android.hardware.display.DisplayManager::class.java).getDisplay(android.view.Display.DEFAULT_DISPLAY)
    )

    private var nextId = 1000L
    private fun doc(items: List<PageItem>, saved: MutableList<Change>) = PageDocument(items, { nextId++ }, { saved += it })

    private fun tape(id: Long, z: Int, x: Float) = TapeItem(id, z, x, 100f, x + 200f, 100f, 40f, 0)

    @Test
    fun copiar_no_cambia_la_hoja_y_pegar_en_otra_es_un_solo_paso() {
        val clipboard = PageClipboard(context)
        val savedA = mutableListOf<Change>()
        val savedB = mutableListOf<Change>()
        val source = doc(listOf(tape(1, 0, 100f), tape(2, 1, 400f)), savedA)
        val target = doc(listOf(tape(3, 0, 900f)), savedB)

        // Copiar: la hoja de origen no cambia.
        clipboard.copy(source.items.toList())
        assertEquals(2, source.items.size)
        assertTrue(savedA.isEmpty())

        val items = (clipboard.source(context) as PageClipboard.Source.Items).items
        instrumentation.runOnMainSync {
            val canvas = NoteCanvasView(viewContext)
            canvas.layout(0, 0, 1200, 1700)
            canvas.document = target
            canvas.pasteItems(items)
            // Pegadas: 2 nuevas (ids nuevos), encima de lo que había y centradas en lo que se ve.
            assertEquals(3, target.items.size)
            val pasted = target.items.filter { it.id != 3L }
            assertTrue(pasted.none { it.id == 1L || it.id == 2L })
            assertTrue(pasted.all { it.z > 0 })
            val box = Selection.bounds(pasted)!!
            val center = canvas.visibleCenter()
            assertEquals(center[0], box.centerX(), 1f)
            assertEquals(center[1], box.centerY(), 1f)
            assertEquals(1, savedB.size)
            // Un solo deshacer las quita a las dos.
            target.undo()
            assertEquals(listOf(3L), target.items.map { it.id })
            // Se puede pegar otra vez (el portapapeles sigue igual).
            canvas.pasteItems(items)
            assertEquals(3, target.items.size)
        }
    }

    @Test
    fun pegar_texto_crea_un_cuadro_de_texto() {
        val saved = mutableListOf<Change>()
        val page = doc(emptyList(), saved)
        instrumentation.runOnMainSync {
            val canvas = NoteCanvasView(viewContext)
            canvas.layout(0, 0, 1200, 1700)
            canvas.document = page
            canvas.pasteText("Texto copiado de otra app\ncon dos líneas")
            val text = page.items.single() as TextItem
            assertTrue(text.isBox)
            assertEquals("Texto copiado de otra app\ncon dos líneas", text.text)
            assertTrue(text.h > text.size * 1.5f)
            assertEquals(1, saved.size)
        }
    }

    @Test
    fun el_portapapeles_conserva_el_orden_de_capas() {
        val clipboard = PageClipboard(context)
        clipboard.copy(listOf(tape(5, 9, 0f), tape(6, 2, 0f), tape(7, 5, 0f)))
        val items = (clipboard.source(context) as PageClipboard.Source.Items).items
        assertEquals(listOf(6L, 7L, 5L), items.map { it.id })
        assertTrue(Selection.bounds(items) is RectF)
    }
}

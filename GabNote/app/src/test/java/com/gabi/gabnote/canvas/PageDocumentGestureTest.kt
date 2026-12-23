package com.gabi.gabnote.canvas

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Etapa 39: un cambio que llega mientras hay un borrado en curso se ve en la hoja, y al terminar el
 * borrado todo queda en el historial y guardado. Usa cintas (no necesitan androidx.ink).
 */
class PageDocumentGestureTest {

    private var nextId = 100L
    private val saved = ArrayList<Change>()

    private fun tape(id: Long, z: Int) = TapeItem(id, z, 0f, 0f, 100f, 0f, 20f, 0)

    private fun doc(vararg items: PageItem) = PageDocument(items.toList(), idSource = { nextId++ }) { saved += it }

    private fun ids(doc: PageDocument) = doc.items.map { it.id }.toSet()

    @Test
    fun changeDuringGestureIsShownAndSaved() {
        val a = tape(1, 0)
        val doc = doc(a)
        doc.beginGesture()
        doc.applyLive(removed = listOf(a), added = emptyList())
        // Mientras se borra llega otra cosa (p. ej. una foto insertada desde la barra).
        val b = tape(2, 1)
        doc.commit(Change(emptyList(), listOf(b)))
        assertEquals(setOf(2L), ids(doc))
        doc.endGesture()
        assertEquals(setOf(2L), ids(doc))
        assertEquals(2, saved.size)
        // Deshacer el borrado devuelve la cinta borrada; la nueva sigue.
        doc.undo()
        assertEquals(setOf(1L, 2L), ids(doc))
    }

    @Test
    fun commitAfterGestureIsShown() {
        val a = tape(1, 0)
        val doc = doc(a)
        doc.beginGesture()
        doc.applyLive(removed = listOf(a), added = emptyList())
        doc.endGesture()
        assertTrue(doc.canUndo)
        doc.commit(Change(emptyList(), listOf(tape(3, 2))))
        assertEquals(setOf(3L), ids(doc))
    }

    @Test
    fun endGestureTwiceDoesNothing() {
        val doc = doc(tape(1, 0))
        doc.beginGesture()
        doc.endGesture()
        doc.endGesture()
        assertFalse(doc.canUndo)
        assertTrue(saved.isEmpty())
    }
}

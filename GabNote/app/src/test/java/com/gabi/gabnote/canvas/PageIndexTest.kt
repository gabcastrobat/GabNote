package com.gabi.gabnote.canvas

import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.random.Random

/** Etapa 42: el índice por zonas da lo mismo que revisar toda la hoja. Usa cintas (sin androidx.ink). */
class PageIndexTest {

    private var nextId = 1000L

    /** Cinta horizontal de [x0] a [x1] a la altura [y], de 20 de ancho (caja: y ± 10). */
    private fun tape(id: Long, z: Int, x0: Float, y: Float, x1: Float) = TapeItem(id, z, x0, y, x1, y, 20f, 0)

    private fun doc(items: List<PageItem>) = PageDocument(items, idSource = { nextId++ }) {}

    /** Lo que daría revisar toda la hoja: cajas que tocan el rectángulo, en el orden de la hoja. */
    private fun brute(doc: PageDocument, l: Float, t: Float, r: Float, b: Float): List<Long> =
        doc.items.filter { item ->
            val c = (item as TapeItem).corners()
            val xs = c.filterIndexed { i, _ -> i % 2 == 0 }
            val ys = c.filterIndexed { i, _ -> i % 2 == 1 }
            xs.max() >= l && xs.min() <= r && ys.max() >= t && ys.min() <= b
        }.map { it.id }

    @Test
    fun sameAsCheckingTheWholePage() {
        val rnd = Random(42)
        val items = List(600) { i ->
            val x = rnd.nextFloat() * 1900f - 100f // algunas salen de la hoja por la izquierda
            val y = rnd.nextFloat() * 2700f
            tape(i + 1L, rnd.nextInt(50), x, y, x + 20f + rnd.nextFloat() * 600f)
        }
        val doc = doc(items)
        repeat(300) {
            val l = rnd.nextFloat() * 2000f - 150f
            val t = rnd.nextFloat() * 2800f - 50f
            val r = l + rnd.nextFloat() * 400f
            val b = t + rnd.nextFloat() * 400f
            assertEquals(brute(doc, l, t, r, b), doc.itemsNear(l, t, r, b).map { it.id })
        }
    }

    @Test
    fun followsChangesUndoAndRedo() {
        val a = tape(1, 0, 100f, 100f, 300f)
        val b = tape(2, 1, 1000f, 1000f, 1200f)
        val doc = doc(listOf(a, b))
        assertEquals(listOf(1L), doc.itemsNear(150f, 90f, 160f, 110f).map { it.id })

        // Se borra la cinta a y aparece c en el mismo lugar.
        val c = tape(3, 2, 120f, 100f, 200f)
        doc.commit(Change(removed = listOf(a), added = listOf(c)))
        assertEquals(listOf(3L), doc.itemsNear(150f, 90f, 160f, 110f).map { it.id })

        doc.undo()
        assertEquals(listOf(1L), doc.itemsNear(150f, 90f, 160f, 110f).map { it.id })
        doc.redo()
        assertEquals(listOf(3L), doc.itemsNear(150f, 90f, 160f, 110f).map { it.id })

        // Cambios de otro dispositivo también.
        doc.applyRemote(removedIds = setOf(3L), added = emptyList())
        assertEquals(emptyList<Long>(), doc.itemsNear(0f, 0f, 400f, 400f).map { it.id })
        assertEquals(listOf(2L), doc.itemsNear(1100f, 990f, 1100f, 1010f).map { it.id })
    }

    @Test
    fun resultsKeepThePageOrder() {
        // Mismo lugar, z desordenadas: sale de abajo hacia arriba, como la hoja.
        val doc = doc(listOf(tape(1, 5, 0f, 50f, 600f), tape(2, 1, 0f, 50f, 600f), tape(3, 3, 0f, 50f, 600f)))
        assertEquals(doc.items.map { it.id }, doc.itemsNear(500f, 40f, 520f, 60f).map { it.id })
        assertEquals(listOf(2L, 3L, 1L), doc.itemsNear(500f, 40f, 520f, 60f).map { it.id })
    }

    @Test
    fun absurdBoxesAndHugeAreasDoNotHang() {
        // Una cinta con coordenadas rotas no se pierde: sale en cualquier consulta.
        val broken = tape(1, 0, 0f, 0f, 1e12f)
        val normal = tape(2, 1, 100f, 100f, 200f)
        val doc = doc(listOf(broken, normal))
        assertEquals(listOf(1L), doc.itemsNear(5000f, 5000f, 5001f, 5001f).map { it.id })
        // Una zona enorme revisa todo sin recorrer los cuadros uno por uno.
        assertEquals(listOf(1L, 2L), doc.itemsNear(-1e9f, -1e9f, 1e9f, 1e9f).map { it.id })
        doc.commit(Change(removed = listOf(broken), added = emptyList()))
        assertEquals(listOf(2L), doc.itemsNear(-1e9f, -1e9f, 1e9f, 1e9f).map { it.id })
    }

    @Test
    fun nextZIsAboveEverything() {
        val doc = doc(listOf(tape(1, 7, 0f, 0f, 10f), tape(2, 2, 0f, 0f, 10f)))
        assertEquals(8, doc.nextZ())
        doc.commit(Change(emptyList(), listOf(tape(3, doc.nextZ(), 0f, 0f, 10f))))
        assertEquals(9, doc.nextZ())
        assertEquals(0, doc(emptyList()).nextZ())
    }
}

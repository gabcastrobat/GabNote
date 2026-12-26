package com.gabi.gabnote.canvas

import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * Etapa 42: índice por zonas de lo que hay en una hoja.
 *
 * La hoja se parte en cuadros de [cell] unidades. Cada elemento se anota en los cuadros que toca
 * su caja. Para saber qué hay cerca de un punto (el borrador, un toque, el lazo) se miran solo
 * esos cuadros, en vez de recorrer toda la hoja.
 *
 * [near] devuelve los elementos cuya caja toca la zona pedida (puede sumar alguno vecino de más:
 * quien lo usa hace igual su prueba exacta), en el mismo orden que la hoja (de abajo hacia arriba).
 *
 * Solo se usa desde el hilo principal, igual que [PageDocument].
 */
class PageIndex(
    private val order: Comparator<PageItem>,
    private val cell: Float = CELL,
) {
    companion object {
        /** Lado de cada cuadro, en unidades de la hoja (la hoja mide 1920 de ancho: 7,5 cuadros). */
        const val CELL = 256f

        /**
         * Más cuadros que esto (una caja absurda, con coordenadas rotas): el elemento va con los
         * que no tienen caja, y una consulta así de grande revisa todo sin pasar por los cuadros.
         */
        const val MAX_CELLS = 20_000L
    }

    private val cells = HashMap<Long, ArrayList<PageItem>>()

    /** Caja anotada de cada elemento (xMin, yMin, xMax, yMax), para poder sacarlo. */
    private val boxes = HashMap<Long, FloatArray>()

    /** Elementos sin caja (un trazo vacío) o con una rota: salen en todas las consultas, para no perderlos. */
    private val unboxed = LinkedHashMap<Long, PageItem>()

    /**
     * Grosor del pincel más grueso que entró. El borrador corta con un margen de "radio + grosor"
     * alrededor de la caja: con esto se le pide al índice una zona que no deje ninguno afuera.
     */
    var maxBrushSize = 0f
        private set

    val size: Int get() = boxes.size + unboxed.size

    fun add(item: PageItem) {
        // El mismo id dos veces: queda una sola anotación (la nueva), no restos de la vieja.
        if (item.id in boxes || item.id in unboxed) remove(item)
        if (item is InkItem) maxBrushSize = max(maxBrushSize, item.stroke.brush.size)
        val box = boxOf(item)?.takeIf { b -> b.all { it.isFinite() } && cellCount(b[0], b[1], b[2], b[3]) <= MAX_CELLS }
        if (box == null) {
            unboxed[item.id] = item
            return
        }
        boxes[item.id] = box
        forEachCell(box[0], box[1], box[2], box[3]) { key -> cells.getOrPut(key) { ArrayList(8) }.add(item) }
    }

    fun remove(item: PageItem) {
        if (unboxed.remove(item.id) != null) return
        val box = boxes.remove(item.id) ?: return
        forEachCell(box[0], box[1], box[2], box[3]) { key ->
            val list = cells[key] ?: return@forEachCell
            list.removeAll { it.id == item.id }
            if (list.isEmpty()) cells.remove(key)
        }
    }

    fun clear() {
        cells.clear()
        boxes.clear()
        unboxed.clear()
        maxBrushSize = 0f
    }

    /** Elementos cuya caja toca el rectángulo (en coordenadas de la hoja), en el orden de la hoja. */
    fun near(left: Float, top: Float, right: Float, bottom: Float): List<PageItem> {
        val seen = HashSet<Long>()
        val found = ArrayList<PageItem>()
        if (!(cellCount(left, top, right, bottom) <= MAX_CELLS)) {
            for (list in cells.values) for (item in list) {
                if (!seen.add(item.id)) continue
                val b = boxes.getValue(item.id)
                if (b[2] < left || b[0] > right || b[3] < top || b[1] > bottom) continue
                found += item
            }
            found.addAll(unboxed.values)
            if (found.size > 1) found.sortWith(order)
            return found
        }
        forEachCell(left, top, right, bottom) { key ->
            val list = cells[key] ?: return@forEachCell
            for (item in list) {
                if (item.id in seen) continue
                val b = boxes[item.id] ?: continue
                if (b[2] < left || b[0] > right || b[3] < top || b[1] > bottom) continue
                seen += item.id
                found += item
            }
        }
        found.addAll(unboxed.values)
        if (found.size > 1) found.sortWith(order)
        return found
    }

    /** Cuántos cuadros cubre el rectángulo (en Double: con coordenadas rotas no se desborda). */
    private fun cellCount(left: Float, top: Float, right: Float, bottom: Float): Double {
        val w = floor(max(left, right) / cell.toDouble()) - floor(min(left, right) / cell.toDouble()) + 1
        val h = floor(max(top, bottom) / cell.toDouble()) - floor(min(top, bottom) / cell.toDouble()) + 1
        return w * h
    }

    private inline fun forEachCell(left: Float, top: Float, right: Float, bottom: Float, block: (Long) -> Unit) {
        val x0 = floor(min(left, right) / cell).toInt()
        val x1 = floor(max(left, right) / cell).toInt()
        val y0 = floor(min(top, bottom) / cell).toInt()
        val y1 = floor(max(top, bottom) / cell).toInt()
        for (cx in x0..x1) for (cy in y0..y1) block((cx.toLong() shl 32) or (cy.toLong() and 0xffffffffL))
    }

    /** Caja de [item] sin crear RectF (así también sirve en las pruebas de JVM con cintas). */
    private fun boxOf(item: PageItem): FloatArray? = when (item) {
        is InkItem -> item.bounds?.let { floatArrayOf(it.xMin, it.yMin, it.xMax, it.yMax) }
        is TapeItem -> extent(item.corners())
        else -> item.boundsRect()?.let { floatArrayOf(it.left, it.top, it.right, it.bottom) }
    }

    private fun extent(points: FloatArray): FloatArray? {
        if (points.size < 2) return null
        var l = Float.POSITIVE_INFINITY
        var t = Float.POSITIVE_INFINITY
        var r = Float.NEGATIVE_INFINITY
        var b = Float.NEGATIVE_INFINITY
        var i = 0
        while (i + 1 < points.size) {
            l = min(l, points[i]); r = max(r, points[i])
            t = min(t, points[i + 1]); b = max(b, points[i + 1])
            i += 2
        }
        return floatArrayOf(l, t, r, b)
    }
}

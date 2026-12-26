package com.gabi.gabnote.canvas

import android.graphics.Matrix
import android.graphics.RectF
import androidx.ink.geometry.Box
import androidx.ink.strokes.Stroke
import com.gabi.gabnote.tools.PenType
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Algo que está en la hoja. [id] es también el id del elemento en Room y [z] fija el orden de
 * capas dentro de su grupo (las fotos van debajo de la tinta y las cintas encima de todo).
 */
sealed interface PageItem {
    val id: Long
    val z: Int

    /** Caja que lo contiene, en coordenadas de la hoja. */
    fun boundsRect(): RectF?

    /** Puntos que lo representan (para el lazo): esquinas o puntos del trazo. */
    fun hitPoints(): FloatArray
}

/**
 * Un trazo ya terminado. Los pedazos que deja el borrador por área heredan la [z] del original.
 */
class InkItem(
    override val id: Long,
    override val z: Int,
    val pen: PenType,
    val stroke: Stroke,
    /** Forma geométrica (se guarda como elemento SHAPE, aunque se dibuja como un trazo). */
    val shape: Boolean = false,
) : PageItem {
    /** Caja en coordenadas de la hoja; null si el trazo quedó vacío. */
    val bounds: Box? = stroke.shape.computeBoundingBox()

    /** Bytes de los puntos, calculados una sola vez (para guardar y volver a guardar al rehacer). */
    val encodedInputs: ByteArray by lazy { StrokeCodec.encode(stroke.inputs) }

    override fun boundsRect(): RectF? = bounds?.let { RectF(it.xMin, it.yMin, it.xMax, it.yMax) }
    override fun hitPoints(): FloatArray = FloatArray(0) // el lazo usa su propia lógica para la tinta
}

/**
 * Foto o sticker. Se dibuja centrado en ([cx], [cy]) con tamaño [w]×[h] y girado [rotation]°.
 * [crop] es la parte del archivo que se ve, en fracciones (0–1) del ancho y alto del archivo.
 */
class ImageItem(
    override val id: Long,
    override val z: Int,
    val file: String,
    val sticker: Boolean,
    val cx: Float,
    val cy: Float,
    val w: Float,
    val h: Float,
    val rotation: Float,
    val crop: RectF = RectF(0f, 0f, 1f, 1f),
) : PageItem {

    fun copy(
        id: Long = this.id, z: Int = this.z, cx: Float = this.cx, cy: Float = this.cy,
        w: Float = this.w, h: Float = this.h, rotation: Float = this.rotation, crop: RectF = this.crop,
    ) = ImageItem(id, z, file, sticker, cx, cy, w, h, rotation, RectF(crop))

    /** Esquinas en la hoja: arriba-izq, arriba-der, abajo-der, abajo-izq. */
    fun corners(): FloatArray {
        val m = Matrix().apply { setRotate(rotation); postTranslate(cx, cy) }
        return floatArrayOf(-w / 2, -h / 2, w / 2, -h / 2, w / 2, h / 2, -w / 2, h / 2).also { m.mapPoints(it) }
    }

    fun contains(x: Float, y: Float): Boolean = Selection.inside(corners(), x, y)

    override fun boundsRect(): RectF = boundsOf(corners())
    override fun hitPoints(): FloatArray = corners()
}

/**
 * Texto, centrado en ([cx], [cy]) y girado [rotation]°. [size] es el tamaño de letra en unidades
 * de la hoja; [w] y [h] su caja medida.
 *
 * - [boxWidth] = 0: texto "embellecido" de la escritura a mano (una línea).
 * - [boxWidth] > 0: cuadro de texto escrito con teclado (Etapa 22): el texto se parte en líneas
 *   dentro de ese ancho y el alto crece solo. Se dibuja con [TextRender].
 */
class TextItem(
    override val id: Long,
    override val z: Int,
    val text: String,
    val font: Int,
    val color: Int,
    val cx: Float,
    val cy: Float,
    val size: Float,
    val rotation: Float,
    val w: Float,
    val h: Float,
    val boxWidth: Float = 0f,
    val bold: Boolean = false,
) : PageItem {
    val isBox: Boolean get() = boxWidth > 0f

    fun copy(
        id: Long = this.id, z: Int = this.z, cx: Float = this.cx, cy: Float = this.cy,
        size: Float = this.size, rotation: Float = this.rotation, w: Float = this.w, h: Float = this.h,
        boxWidth: Float = this.boxWidth,
    ) = TextItem(id, z, text, font, color, cx, cy, size, rotation, w, h, boxWidth, bold)

    fun corners(): FloatArray {
        val m = Matrix().apply { setRotate(rotation); postTranslate(cx, cy) }
        return floatArrayOf(-w / 2, -h / 2, w / 2, -h / 2, w / 2, h / 2, -w / 2, h / 2).also { m.mapPoints(it) }
    }

    fun contains(x: Float, y: Float): Boolean = Selection.inside(corners(), x, y)

    override fun boundsRect(): RectF = boundsOf(corners())
    override fun hitPoints(): FloatArray = corners()
}

/** Cinta: franja recta de ([x0],[y0]) a ([x1],[y1]) con ancho [width] y un [design]. */
class TapeItem(
    override val id: Long,
    override val z: Int,
    val x0: Float,
    val y0: Float,
    val x1: Float,
    val y1: Float,
    val width: Float,
    val design: Int,
) : PageItem {
    /** Las 4 esquinas de la franja. */
    fun corners(): FloatArray {
        val len = hypot(x1 - x0, y1 - y0).coerceAtLeast(0.001f)
        val nx = -(y1 - y0) / len * width / 2
        val ny = (x1 - x0) / len * width / 2
        return floatArrayOf(x0 + nx, y0 + ny, x1 + nx, y1 + ny, x1 - nx, y1 - ny, x0 - nx, y0 - ny)
    }

    fun contains(x: Float, y: Float): Boolean = Selection.inside(corners(), x, y)

    override fun boundsRect(): RectF = boundsOf(corners())
    override fun hitPoints(): FloatArray = corners()
}

internal fun boundsOf(points: FloatArray): RectF {
    val r = RectF(points[0], points[1], points[0], points[1])
    for (i in 1 until points.size / 2) r.union(points[2 * i], points[2 * i + 1])
    return r
}

/** Aplica una transformación de semejanza (mover, escalar parejo, rotar) a una foto o cinta. */
fun PageItem.transformed(t: Matrix): PageItem = when (this) {
    is InkItem -> this // la tinta se transforma en Selection.bake
    is ImageItem -> {
        val v = FloatArray(9).also { t.getValues(it) }
        val scale = hypot(v[Matrix.MSCALE_X], v[Matrix.MSKEW_Y])
        val angle = Math.toDegrees(kotlin.math.atan2(v[Matrix.MSKEW_Y], v[Matrix.MSCALE_X]).toDouble()).toFloat()
        val c = floatArrayOf(cx, cy).also { t.mapPoints(it) }
        copy(cx = c[0], cy = c[1], w = w * scale, h = h * scale, rotation = (rotation + angle) % 360f)
    }
    is TextItem -> {
        val v = FloatArray(9).also { t.getValues(it) }
        val scale = hypot(v[Matrix.MSCALE_X], v[Matrix.MSKEW_Y])
        val angle = Math.toDegrees(kotlin.math.atan2(v[Matrix.MSKEW_Y], v[Matrix.MSCALE_X]).toDouble()).toFloat()
        val c = floatArrayOf(cx, cy).also { t.mapPoints(it) }
        copy(
            cx = c[0], cy = c[1], size = size * scale, w = w * scale, h = h * scale,
            boxWidth = boxWidth * scale, rotation = (rotation + angle) % 360f,
        )
    }
    is TapeItem -> {
        val v = FloatArray(9).also { t.getValues(it) }
        val scale = hypot(v[Matrix.MSCALE_X], v[Matrix.MSKEW_Y])
        val p = floatArrayOf(x0, y0, x1, y1).also { t.mapPoints(it) }
        TapeItem(id, z, p[0], p[1], p[2], p[3], width * scale, design)
    }
}

/** Recorta la foto a la parte que cae dentro de [r] (coordenadas de la hoja). */
fun ImageItem.croppedTo(r: RectF): ImageItem? {
    // Pasar las esquinas del rectángulo al sistema local de la foto (sin rotación, centro en 0).
    val toLocal = Matrix().apply { setTranslate(-cx, -cy); postRotate(-rotation) }
    val pts = floatArrayOf(r.left, r.top, r.right, r.top, r.right, r.bottom, r.left, r.bottom)
    toLocal.mapPoints(pts)
    val local = boundsOf(pts)
    // Fracciones dentro de lo que hoy se ve.
    val u0 = ((local.left + w / 2) / w).coerceIn(0f, 1f)
    val u1 = ((local.right + w / 2) / w).coerceIn(0f, 1f)
    val v0 = ((local.top + h / 2) / h).coerceIn(0f, 1f)
    val v1 = ((local.bottom + h / 2) / h).coerceIn(0f, 1f)
    if (u1 - u0 < 0.02f || v1 - v0 < 0.02f) return null
    val cw = crop.width()
    val ch = crop.height()
    val newCrop = RectF(crop.left + u0 * cw, crop.top + v0 * ch, crop.left + u1 * cw, crop.top + v1 * ch)
    // Nuevo centro: centro del trozo elegido, devuelto a la hoja.
    val lx = ((u0 + u1) / 2 - 0.5f) * w
    val ly = ((v0 + v1) / 2 - 0.5f) * h
    val rad = Math.toRadians(rotation.toDouble())
    val ncx = cx + (lx * cos(rad) - ly * sin(rad)).toFloat()
    val ncy = cy + (lx * sin(rad) + ly * cos(rad)).toFloat()
    return copy(cx = ncx, cy = ncy, w = w * (u1 - u0), h = h * (v1 - v0), crop = newCrop)
}

/** Etapa 30b: grabación ([uid]) y momento ([ms] desde que empezó) en que se hizo un trazo. */
data class AudioStamp(val uid: String, val ms: Long)

/** Etapa 30b: grabación abierta en el reproductor ([uid]) y por dónde va ([positionMs]). */
data class AudioPlayback(val uid: String, val positionMs: Long)

/** Cuánto duró el trazo (del primer al último punto), en ms. */
fun InkItem.durationMs(): Long {
    val inputs = stroke.inputs
    if (inputs.size == 0) return 0
    val last = androidx.ink.strokes.StrokeInput()
    inputs.populate(inputs.size - 1, last)
    return last.elapsedTimeMillis
}

/**
 * Un cambio en la hoja: lo que se quitó y lo que se agregó. Deshacer = aplicar el inverso.
 *
 * [layers] fija la capa de lo agregado y [removedLayers] guarda la que tenía lo quitado (Etapa 29b:
 * mover a otra capa); vacíos = cada cosa conserva o hereda su capa como siempre.
 */
class Change(
    val removed: List<PageItem>,
    val added: List<PageItem>,
    val layers: Map<Long, Long?> = emptyMap(),
    val removedLayers: Map<Long, Long?> = emptyMap(),
) {
    fun inverse() = Change(removed = added, added = removed, layers = removedLayers, removedLayers = layers)
    fun isEmpty() = removed.isEmpty() && added.isEmpty()
}

/**
 * Lo que hay en una hoja, en memoria, con su historial para deshacer/rehacer.
 * Solo se usa desde el hilo principal.
 */
class PageDocument(
    initialItems: List<PageItem>,
    /** Da ids de elemento únicos en toda la base (los comparten todas las hojas). */
    private val idSource: () -> Long,
    /** Se llama con cada cambio confirmado (nuevo, deshacer o rehacer) para guardarlo en Room. */
    private val persist: (Change) -> Unit,
) {
    companion object {
        const val HISTORY_LIMIT = 100
    }

    private val list = ArrayList(initialItems.sortedWith(order))
    val items: List<PageItem> get() = list

    /** Etapa 42: qué hay en cada zona de la hoja (para el borrador, el lazo y los toques). */
    private val index = PageIndex(order).apply { list.forEach { add(it) } }

    /** Elementos cuya caja toca el rectángulo (coordenadas de la hoja), en el orden de la hoja. */
    fun itemsNear(left: Float, top: Float, right: Float, bottom: Float): List<PageItem> =
        index.near(left, top, right, bottom)

    /** Trazos que se pueden borrar cerca del rectángulo (sin capas ocultas ni bloqueadas). */
    fun editableInksNear(left: Float, top: Float, right: Float, bottom: Float): List<InkItem> =
        index.near(left, top, right, bottom).filterIsInstance<InkItem>().filter(editable)

    /** Grosor del pincel más grueso de la hoja: margen para pedir zonas al borrador. */
    val maxBrushSize: Float get() = index.maxBrushSize

    // ---- Capas (Etapa 29a) ---------------------------------------------------------------------

    /** Capa de cada elemento (id de la capa; null o sin entrada = Principal). Se conserva al quitar (deshacer). */
    val layerOf = HashMap<Long, Long?>()

    /** Capa donde van los elementos nuevos (null = Principal). */
    var activeLayer: Long? = null

    /** ¿Se puede seleccionar o borrar? (Lo de capas ocultas o bloqueadas, no.) */
    var editable: (PageItem) -> Boolean = { true }

    fun layerKey(item: PageItem): Long? = layerOf[item.id]

    val editableItems: List<PageItem> get() = list.filter(editable)
    val editableInks: List<InkItem> get() = inks.filter(editable)

    /**
     * Capa de lo nuevo: si reemplaza cosas de una sola capa (borrar por área, letra bonita,
     * autoforma), la de ellas; si no, la activa.
     */
    private fun assignLayers(change: Change) {
        val from = change.removed.map { layerOf[it.id] }.distinct()
        val layer = if (change.removed.isNotEmpty() && from.size == 1) from[0] else activeLayer
        for (item in change.added) if (!layerOf.containsKey(item.id)) layerOf[item.id] = layer
        layerOf.putAll(change.layers)
        assignAudio(change)
    }

    // ---- Audio (Etapa 30b) ---------------------------------------------------------------------

    /** Momento de la grabación de cada trazo que lo tiene. Se conserva al quitar (deshacer). */
    val audioOf = HashMap<Long, AudioStamp>()

    /** Si se está grabando este cuaderno: la grabación y el momento actual. */
    var audioClock: () -> AudioStamp? = { null }

    /**
     * Trazos nuevos: si reemplazan otros (pedazos del borrador, autoforma), heredan su momento;
     * si no, y se está grabando, el de ahora menos lo que duró el trazo (= cuando bajó el lápiz).
     */
    private fun assignAudio(change: Change) {
        val added = change.added.filterIsInstance<InkItem>().filter { !audioOf.containsKey(it.id) }
        if (added.isEmpty()) return
        if (change.removed.isNotEmpty()) {
            val sources = change.removed.filterIsInstance<InkItem>().filter { audioOf.containsKey(it.id) }
            if (sources.isEmpty()) return
            val shared = sources.map { audioOf.getValue(it.id) }.distinct().singleOrNull()
                ?.takeIf { sources.size == change.removed.size }
            for (item in added) {
                // Cada pedazo, del trazo que lo contiene (el más chico si hay varios).
                val from = shared ?: item.bounds?.let { b ->
                    sources.filter { s ->
                        val o = s.bounds ?: return@filter false
                        b.xMin >= o.xMin - 1f && b.xMax <= o.xMax + 1f && b.yMin >= o.yMin - 1f && b.yMax <= o.yMax + 1f
                    }.minByOrNull { s -> s.bounds!!.let { (it.xMax - it.xMin) * (it.yMax - it.yMin) } }
                        ?.let { audioOf[it.id] }
                }
                if (from != null) audioOf[item.id] = from
            }
            return
        }
        val now = audioClock() ?: return
        for (item in added) audioOf[item.id] = AudioStamp(now.uid, (now.ms - item.durationMs()).coerceAtLeast(0))
    }

    /**
     * Etapa 29b: pasa [items] a la capa [layer] (null = Principal) como un solo paso de deshacer.
     * Son los mismos elementos (mismos ids): solo cambia su capa. Devuelve cuántos se movieron.
     */
    fun moveToLayer(items: List<PageItem>, layer: Long?): Int {
        val present = list.mapTo(HashSet()) { it.id }
        val moving = items.filter { it.id in present && layerOf[it.id] != layer }
        if (moving.isEmpty()) return 0
        commit(
            Change(
                removed = moving,
                added = moving,
                layers = moving.associate { it.id to layer },
                removedLayers = moving.associate { it.id to layerOf[it.id] },
            )
        )
        return moving.size
    }

    /** Olvida el deshacer y rehacer (p. ej. después de borrar una capa con lo que tenía). */
    fun clearHistory() {
        undoStack.clear()
        redoStack.clear()
        onChanged?.invoke()
    }

    /** Solo los trazos (lo que usa la autoforma). Etapa 42: se arma solo cuando se pide. */
    val inks: List<InkItem>
        get() = cachedInks ?: list.filterIsInstance<InkItem>().also { cachedInks = it }
    private var cachedInks: List<InkItem>? = null

    private val undoStack = ArrayDeque<Change>()
    private val redoStack = ArrayDeque<Change>()

    /** Avisa a la vista (redibujar) y a la barra (habilitar deshacer/rehacer). */
    var onChanged: (() -> Unit)? = null

    /** Etapa 27: cada cambio nuevo (no deshacer/rehacer), para que la hoja continua crezca. */
    var onCommitted: ((Change) -> Unit)? = null

    val canUndo get() = undoStack.isNotEmpty()
    val canRedo get() = redoStack.isNotEmpty()

    fun newId(): Long = idSource()
    /** Etapa 42: la lista ya está ordenada por z, así que el último tiene la más alta. */
    fun nextZ(): Int = (list.lastOrNull()?.z ?: -1) + 1

    /** Elemento encima de todo en (x, y): cinta, foto o sticker. */
    fun tapeAt(x: Float, y: Float): TapeItem? = list.asReversed().firstOrNull { it is TapeItem && it.contains(x, y) && editable(it) } as TapeItem?
    fun imageAt(x: Float, y: Float): ImageItem? = list.asReversed().firstOrNull { it is ImageItem && it.contains(x, y) && editable(it) } as ImageItem?
    fun textAt(x: Float, y: Float): TextItem? = list.asReversed().firstOrNull { it is TextItem && it.contains(x, y) && editable(it) } as TextItem?

    /** Cambio nuevo (trazo terminado, foto insertada…): se ve, entra al historial y se guarda. */
    fun commit(change: Change) = record(change, alreadyApplied = false)

    /**
     * Etapa 39: antes "ya aplicado" se deducía de que hubiera un borrado en curso, y cualquier otro
     * cambio que llegara durante el borrado (o con un borrado que quedó abierto) se guardaba pero
     * no se veía. Ahora solo el fin del borrado ([endGesture]) dice que ya está aplicado.
     */
    private fun record(change: Change, alreadyApplied: Boolean) {
        if (change.isEmpty()) return
        assignLayers(change)
        if (!alreadyApplied) apply(change)
        undoStack.addLast(change)
        if (undoStack.size > HISTORY_LIMIT) undoStack.removeFirst()
        redoStack.clear()
        persist(change)
        onChanged?.invoke()
        onCommitted?.invoke(change)
    }

    fun undo() {
        val change = undoStack.removeLastOrNull() ?: return
        val inverse = change.inverse()
        apply(inverse)
        redoStack.addLast(change)
        persist(inverse)
        onChanged?.invoke()
    }

    /**
     * Si lo último que se hizo fue agregar solo [id] (el punto que deja un toque con la pluma),
     * lo quita como si no hubiera pasado (sin dejarlo para rehacer). Lo usa el doble toque sobre
     * un cuadro de texto (Etapa 22).
     */
    fun dropLastAdded(id: Long): Boolean {
        val last = undoStack.lastOrNull() ?: return false
        if (last.removed.isNotEmpty() || last.added.singleOrNull()?.id != id) return false
        undoStack.removeLast()
        val inverse = last.inverse()
        apply(inverse)
        persist(inverse)
        onChanged?.invoke()
        return true
    }

    fun redo() {
        val change = redoStack.removeLastOrNull() ?: return
        apply(change)
        undoStack.addLast(change)
        persist(change)
        onChanged?.invoke()
    }

    /**
     * Cambios que llegaron de otro dispositivo (Etapa 18): se ven en la hoja sin entrar al
     * historial de deshacer y sin volver a guardarse (ya están en la base).
     */
    fun applyRemote(removedIds: Set<Long>, added: List<PageItem>) {
        val present = list.mapTo(HashSet()) { it.id }
        val toAdd = added.filter { it.id !in present }
        val toRemove = list.filter { it.id in removedIds }
        if (toAdd.isEmpty() && toRemove.isEmpty()) return
        apply(Change(toRemove, toAdd))
        gesture?.let { g -> removedIds.forEach { g.created.remove(it); g.removedOriginals.remove(it) } }
        onChanged?.invoke()
    }

    // ---- Gestos del borrador: se ven en vivo y se confirman como un solo paso al soltar ------

    private class Gesture {
        val removedOriginals = LinkedHashMap<Long, PageItem>()
        val created = LinkedHashMap<Long, PageItem>()
    }

    private var gesture: Gesture? = null

    fun beginGesture() {
        gesture = Gesture()
    }

    /** Aplica en pantalla sin tocar el historial ni la base. */
    fun applyLive(removed: List<PageItem>, added: List<PageItem>) {
        val g = gesture ?: return
        assignLayers(Change(removed, added))
        for (item in removed) {
            // Si el pedazo nació en este mismo gesto, simplemente desaparece.
            if (g.created.remove(item.id) == null) g.removedOriginals[item.id] = item
        }
        for (item in added) g.created[item.id] = item
        apply(Change(removed, added))
        onChanged?.invoke()
    }

    /** Termina el gesto y lo guarda como un solo paso de deshacer. */
    fun endGesture() {
        val g = gesture ?: return
        gesture = null
        // Lo borrado ya se ve (applyLive): solo falta el historial y guardarlo.
        record(Change(g.removedOriginals.values.toList(), g.created.values.toList()), alreadyApplied = true)
    }

    private fun apply(change: Change) {
        layerOf.putAll(change.layers)
        if (change.removed.isNotEmpty()) {
            val ids = change.removed.mapTo(HashSet()) { it.id }
            list.removeAll { it.id in ids }
            change.removed.forEach(index::remove)
        }
        for (item in change.added) {
            var at = list.binarySearch(item, order)
            if (at < 0) at = -at - 1
            list.add(at, item)
            index.add(item)
        }
        cachedInks = null
    }
}

private val order = compareBy<PageItem>({ it.z }, { it.id })

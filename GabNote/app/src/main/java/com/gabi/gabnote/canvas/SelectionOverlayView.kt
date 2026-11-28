package com.gabi.gabnote.canvas

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.View
import com.gabi.gabnote.tools.ToolIcon
import kotlin.math.hypot

/**
 * Capa superior: la regla, la vista previa de una forma, el puntero láser, el lazo mientras se
 * dibuja y, con algo seleccionado, su recuadro, las
 * manijas (escalar abajo a la derecha, rotar arriba al centro) y los botones Copiar / Borrar.
 * Solo dibuja; los toques los maneja [NoteCanvasView] con [hitTest].
 */
/** Espera del láser desde que se levanta el lápiz hasta que empieza a desvanecerse. */
const val LASER_FADE_MS = 1000L

/** Duración del desvanecido del láser. */
private const val LASER_FADE_OUT_MS = 400L

class SelectionOverlayView(context: Context, private val viewport: Viewport) : View(context) {

    enum class Target { NONE, MOVE, SCALE, ROTATE, COPY, DUPLICATE, LINK, LAYER, DELETE, CROP, BEAUTIFY }

    private val density = resources.displayMetrics.density
    private val handleRadius = 11f * density
    private val touchSlop = 26f * density
    private val rotateOffset = 34f * density

    private val accent = 0xFF3F51B5.toInt()
    private val lassoPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
        color = accent
        pathEffect = DashPathEffect(floatArrayOf(10f * density, 6f * density), 0f)
    }
    private val boxPaint = Paint(lassoPaint)
    private val handleFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt() }
    private val handleStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
        color = accent
    }
    private val menuFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xF2FFFFFF.toInt() }
    private val menuBorder = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f * density
        color = 0xFFD3D7E0.toInt()
    }
    private val menuText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 15f * density
        color = 0xFF1F2330.toInt()
        textAlign = Paint.Align.CENTER
    }
    private val deleteText = Paint(menuText).apply { color = 0xFFC62828.toInt() }
    private val emojiText = Paint(menuText).apply { textSize = 24f * density }

    /** Tooltip de un botón del menú: (nombre, rectángulo del botón). */
    private var tooltip: Pair<String, RectF>? = null
    private val tooltipBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xE61F2330.toInt() }
    private val tooltipText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFFFFFF.toInt()
        textSize = 14f * density
        textAlign = Paint.Align.CENTER
    }

    /** Muestra el nombre del botón [target] del menú; null lo oculta. */
    fun showTooltip(target: Target?) {
        tooltip = target?.let { t -> menuIcon(t)?.let { icon -> menuRects[t]?.let { icon.label to RectF(it) } } }
        invalidate()
    }
    private val beautifyText = Paint(menuText).apply { color = 0xFF3F51B5.toInt(); isFakeBoldText = true }

    // ---- Regla, forma en curso y láser --------------------------------------------------------

    var ruler: Ruler? = null

    /** Forma mientras se arrastra (pantalla). */
    private val shapePreview = Path()
    private var shapeVisible = false
    private val shapePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }

    /** Destello azul alrededor de la forma recién reconocida (se apaga en 0,35 s). */
    private var haloAlpha = 0f
    private val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
        color = 0xFF3F51B5.toInt()
        maskFilter = BlurMaskFilter(6f * resources.displayMetrics.density, BlurMaskFilter.Blur.NORMAL)
    }

    fun flashShape() {
        ValueAnimator.ofFloat(0.8f, 0f).apply {
            duration = 350
            addUpdateListener {
                haloAlpha = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    fun setShapePreview(path: Path?, color: Int, width: Float) {
        shapePreview.reset()
        if (path != null) shapePreview.set(path)
        shapeVisible = path != null
        shapePaint.color = color
        shapePaint.strokeWidth = width
        invalidate()
    }

    /** Trazos del láser (pantalla), con su color. Todos se desvanecen juntos. */
    private val laserPaths = ArrayList<Pair<Path, Int>>()
    private var laserAlpha = 1f
    private var laserFade: ValueAnimator? = null
    private val laserGlow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        strokeWidth = 14f * resources.displayMetrics.density
        maskFilter = BlurMaskFilter(10f * resources.displayMetrics.density, BlurMaskFilter.Blur.NORMAL)
    }
    private val laserCore = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        strokeWidth = 4f * resources.displayMetrics.density
    }
    private val fadeStart = Runnable { startLaserFade() }

    /** Empieza un trazo nuevo del láser; cancela el desvanecido pendiente. */
    fun laserStart(x: Float, y: Float, color: Int) {
        removeCallbacks(fadeStart)
        laserFade?.cancel()
        laserAlpha = 1f
        laserPaths += Path().apply { moveTo(x, y) } to color
        invalidate()
    }

    fun laserTo(x: Float, y: Float) {
        laserPaths.lastOrNull()?.first?.lineTo(x, y)
        invalidate()
    }

    /** Al levantar el lápiz: LASER_FADE_MS después, se desvanece (0,4 s) y desaparece. */
    fun laserEnd() {
        removeCallbacks(fadeStart)
        postDelayed(fadeStart, LASER_FADE_MS)
    }

    private fun startLaserFade() {
        laserFade?.cancel()
        laserFade = ValueAnimator.ofFloat(1f, 0f).apply {
            duration = LASER_FADE_OUT_MS
            // Empieza lento y acelera: el brillo se apaga de forma suave, sin cortes.
            interpolator = android.view.animation.AccelerateInterpolator()
            addUpdateListener {
                laserAlpha = it.animatedValue as Float
                if (laserAlpha <= 0f) laserPaths.clear()
                invalidate()
            }
            start()
        }
    }

    private fun drawLaser(canvas: Canvas) {
        if (laserPaths.isEmpty()) return
        val a = (laserAlpha * 255).toInt()
        for ((path, color) in laserPaths) {
            laserGlow.color = color
            laserGlow.alpha = (a * 0.8f).toInt()
            canvas.drawPath(path, laserGlow)
            // Centro casi blanco: da el aspecto de luz.
            laserCore.color = blendWhite(color)
            laserCore.alpha = a
            canvas.drawPath(path, laserCore)
        }
    }

    private fun blendWhite(c: Int): Int {
        val r = (android.graphics.Color.red(c) + 255 * 2) / 3
        val g = (android.graphics.Color.green(c) + 255 * 2) / 3
        val b = (android.graphics.Color.blue(c) + 255 * 2) / 3
        return android.graphics.Color.rgb(r, g, b)
    }

    // ---- Cinta en curso, zona destacada y avisos -----------------------------------------------

    private var tapePreview: TapeItem? = null

    fun setTapePreview(tape: TapeItem?) {
        tapePreview = tape
        invalidate()
    }

    /** Zona (en la hoja) que parpadea al llegar desde una etiqueta. */
    private var zone: RectF? = null
    private var zoneAlpha = 0f
    private val zonePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF3F51B5.toInt() }
    private val zoneStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3f * resources.displayMetrics.density
        color = 0xFF3F51B5.toInt()
    }

    fun flashZone(r: RectF) {
        zone = RectF(r)
        ValueAnimator.ofFloat(0f, 1f, 0f, 1f, 0f).apply {
            duration = 1800
            addUpdateListener {
                zoneAlpha = it.animatedValue as Float
                if (it.animatedFraction >= 1f) zone = null
                invalidate()
            }
            start()
        }
    }

    /** Texto de ayuda arriba al centro (p. ej. "Arrastra para recortar"); null lo oculta. */
    private var hint: String? = null
    private val hintBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xE61F2330.toInt() }
    private val hintText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFFFFFF.toInt()
        textSize = 15f * resources.displayMetrics.density
        textAlign = Paint.Align.CENTER
    }

    fun setHint(text: String?) {
        hint = text
        invalidate()
    }

    private fun drawExtras(canvas: Canvas) {
        tapePreview?.let {
            canvas.save()
            canvas.concat(viewport.pageToScreen)
            Tapes.draw(canvas, it, covered = true)
            canvas.restore()
        }
        zone?.let {
            val r = RectF(it)
            viewport.pageToScreen.mapRect(r)
            zonePaint.alpha = (zoneAlpha * 60).toInt()
            zoneStroke.alpha = (zoneAlpha * 255).toInt()
            canvas.drawRect(r, zonePaint)
            canvas.drawRect(r, zoneStroke)
        }
        hint?.let {
            val d = resources.displayMetrics.density
            val w = hintText.measureText(it) + 32f * d
            val top = 72f * d
            val rect = RectF(width / 2f - w / 2, top, width / 2f + w / 2, top + 36f * d)
            canvas.drawRoundRect(rect, 18f * d, 18f * d, hintBg)
            canvas.drawText(it, rect.centerX(), rect.centerY() - (hintText.ascent() + hintText.descent()) / 2, hintText)
        }
    }

    // ---- Estado ------------------------------------------------------------------------------

    /** Lazo en curso, en coordenadas de pantalla. */
    private val lasso = Path()
    private var lassoVisible = false

    /** Recuadro de la selección en coordenadas de la hoja (antes de la transformación en curso). */
    private var selectionBox: RectF? = null
    private val transform = Matrix()

    // Geometría en pantalla, recalculada al dibujar y usada para tocar.
    private val corners = FloatArray(8)
    private var scaleX = 0f
    private var scaleY = 0f
    private var rotateX = 0f
    private var rotateY = 0f
    /** Botones del menú de la selección, en orden, con su lugar en pantalla. */
    private val menuRects = LinkedHashMap<Target, RectF>()

    private fun menuIcon(t: Target): ToolIcon? = when (t) {
        Target.COPY -> ToolIcon.COPY
        Target.DUPLICATE -> ToolIcon.DUPLICATE
        Target.LINK -> ToolIcon.LINK
        Target.LAYER -> ToolIcon.MOVE_LAYER
        Target.DELETE -> ToolIcon.DELETE
        Target.CROP -> ToolIcon.CROP
        Target.BEAUTIFY -> ToolIcon.BEAUTIFY
        else -> null
    }
    private var showMenu = true
    private var showCrop = false
    private var showBeautify = false
    private var showLayer = false

    fun setLasso(path: Path?) {
        lasso.reset()
        if (path != null) lasso.set(path)
        lassoVisible = path != null
        invalidate()
    }

    /** [box] en coordenadas de la hoja; null oculta la selección. */
    fun setSelection(
        box: RectF?, inProgress: Matrix?, menu: Boolean, crop: Boolean = false, beautify: Boolean = false,
        layer: Boolean = false,
    ) {
        showBeautify = beautify
        showLayer = layer
        selectionBox = box?.let { RectF(it) }
        transform.reset()
        if (inProgress != null) transform.set(inProgress)
        showMenu = menu
        showCrop = crop
        invalidate()
    }

    /** Centro del recuadro en coordenadas de la hoja (para rotar). */
    fun boxCenter(): FloatArray? = selectionBox?.let { floatArrayOf(it.centerX(), it.centerY()) }

    /** Esquina superior izquierda del recuadro en la hoja (punto fijo al escalar). */
    fun boxAnchor(): FloatArray? = selectionBox?.let { floatArrayOf(it.left, it.top) }

    fun hitTest(x: Float, y: Float): Target {
        if (selectionBox == null) return Target.NONE
        updateGeometry()
        if (showMenu) menuRects.entries.firstOrNull { it.value.contains(x, y) }?.let { return it.key }
        if (hypot(x - scaleX, y - scaleY) < touchSlop) return Target.SCALE
        if (hypot(x - rotateX, y - rotateY) < touchSlop) return Target.ROTATE
        if (Selection.inside(corners, x, y)) return Target.MOVE
        return Target.NONE
    }

    /** Las 4 esquinas del recuadro (con margen) en pantalla, más manijas y menú. */
    private fun updateGeometry() {
        val box = selectionBox ?: return
        val pad = 10f / scaleOf(viewport.pageToScreen)
        val r = RectF(box.left - pad, box.top - pad, box.right + pad, box.bottom + pad)
        corners[0] = r.left; corners[1] = r.top
        corners[2] = r.right; corners[3] = r.top
        corners[4] = r.right; corners[5] = r.bottom
        corners[6] = r.left; corners[7] = r.bottom
        transform.mapPoints(corners)
        viewport.pageToScreen.mapPoints(corners)

        scaleX = corners[4]
        scaleY = corners[5]
        // Rotar: por encima del centro del borde superior.
        val topMidX = (corners[0] + corners[2]) / 2
        val topMidY = (corners[1] + corners[3]) / 2
        val cx = (corners[0] + corners[4]) / 2
        val cy = (corners[1] + corners[5]) / 2
        val len = hypot(topMidX - cx, topMidY - cy).coerceAtLeast(1f)
        rotateX = topMidX + (topMidX - cx) / len * rotateOffset
        rotateY = topMidY + (topMidY - cy) / len * rotateOffset

        // Menú: debajo del recuadro o, si no cabe, encima.
        var minY = Float.MAX_VALUE
        var maxY = -Float.MAX_VALUE
        for (i in 0 until 4) {
            minY = minOf(minY, corners[2 * i + 1])
            maxY = maxOf(maxY, corners[2 * i + 1])
        }
        val w = 56f * density
        val h = 40f * density
        val gap = 14f * density
        val top = if (maxY + gap + h < height) maxY + gap else (minY - gap - h - rotateOffset).coerceAtLeast(0f)
        // Etapa 23: Copiar (al portapapeles) y Duplicar (en la misma hoja) son botones distintos.
        // El último lugar es para Recortar (fotos) o Embellecer (escritura): nunca van juntos.
        val targets = listOfNotNull(
            Target.COPY, Target.DUPLICATE, Target.LINK, Target.LAYER.takeIf { showLayer }, Target.DELETE,
            Target.CROP.takeIf { showCrop }, Target.BEAUTIFY.takeIf { showBeautify },
        )
        val gapX = 8f * density
        val total = targets.size * w + (targets.size - 1) * gapX
        val left = (cx - total / 2).coerceIn(0f, (width - total).coerceAtLeast(0f))
        menuRects.clear()
        targets.forEachIndexed { i, t ->
            val l = left + i * (w + gapX)
            menuRects[t] = RectF(l, top, l + w, top + h)
        }
    }

    override fun onDraw(canvas: Canvas) {
        ruler?.draw(canvas, viewport.pageToScreen)
        if (shapeVisible && haloAlpha > 0f) {
            haloPaint.alpha = (haloAlpha * 255).toInt()
            haloPaint.strokeWidth = shapePaint.strokeWidth + 12f * resources.displayMetrics.density
            canvas.drawPath(shapePreview, haloPaint)
        }
        if (shapeVisible) canvas.drawPath(shapePreview, shapePaint)
        drawLaser(canvas)
        drawExtras(canvas)
        if (lassoVisible) canvas.drawPath(lasso, lassoPaint)
        if (selectionBox == null) return
        updateGeometry()

        val path = Path().apply {
            moveTo(corners[0], corners[1])
            lineTo(corners[2], corners[3])
            lineTo(corners[4], corners[5])
            lineTo(corners[6], corners[7])
            close()
        }
        canvas.drawPath(path, boxPaint)

        val topMidX = (corners[0] + corners[2]) / 2
        val topMidY = (corners[1] + corners[3]) / 2
        canvas.drawLine(topMidX, topMidY, rotateX, rotateY, handleStroke)
        drawHandle(canvas, rotateX, rotateY)
        drawHandle(canvas, scaleX, scaleY)

        if (showMenu) {
            for ((t, rect) in menuRects) menuIcon(t)?.let { drawButton(canvas, rect, it.emoji, emojiText) }
        }
        tooltip?.let { (text, anchor) ->
            // Nombre del botón, encima de él (mantener presionado).
            val tw = tooltipText.measureText(text) + 24f * density
            val th = 32f * density
            val left = (anchor.centerX() - tw / 2).coerceIn(4f, (width - tw - 4f).coerceAtLeast(4f))
            val r = RectF(left, anchor.top - th - 8f * density, left + tw, anchor.top - 8f * density)
            canvas.drawRoundRect(r, th / 2, th / 2, tooltipBg)
            canvas.drawText(text, r.centerX(), r.centerY() - (tooltipText.ascent() + tooltipText.descent()) / 2, tooltipText)
        }
    }

    private fun drawHandle(canvas: Canvas, x: Float, y: Float) {
        canvas.drawCircle(x, y, handleRadius, handleFill)
        canvas.drawCircle(x, y, handleRadius, handleStroke)
    }

    private fun drawButton(canvas: Canvas, rect: RectF, label: String, text: Paint) {
        val radius = 12f * density
        canvas.drawRoundRect(rect, radius, radius, menuFill)
        canvas.drawRoundRect(rect, radius, radius, menuBorder)
        canvas.drawText(label, rect.centerX(), rect.centerY() - (text.ascent() + text.descent()) / 2, text)
    }

    private fun scaleOf(m: Matrix): Float {
        val v = FloatArray(9).also { m.getValues(it) }
        return hypot(v[Matrix.MSCALE_X], v[Matrix.MSKEW_Y]).coerceAtLeast(0.01f)
    }
}

package com.gabi.gabnote.ui

import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.Path
import android.view.MotionEvent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInteropFilter
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import com.gabi.gabnote.model.PAGE_H
import com.gabi.gabnote.model.PAGE_W
import com.gabi.gabnote.model.Page
import com.gabi.gabnote.model.Stroke
import com.gabi.gabnote.model.Template
import com.gabi.gabnote.model.Tool
import com.gabi.gabnote.render.PageRenderer

/** Presión que usamos cuando se escribe con el dedo (los dedos reportan valores raros). */
private const val FINGER_PRESSURE = 0.5f

/**
 * El lienzo de una página.
 *
 * Truco de rendimiento: los trazos ya terminados se dibujan una sola vez en un Bitmap
 * (RenderCache) y en cada frame solo se pinta ese bitmap + el trazo que estás haciendo.
 * Así no importa si la página tiene 5 o 5000 trazos: escribir se siente igual de fluido.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun PageCanvas(
    page: Page,
    tool: Tool,
    color: Int,
    width: Float,
    stylusOnly: Boolean,
    onStroke: (Stroke) -> Unit,
    onEraseStart: () -> Unit,
    onErase: (Float, Float) -> Unit,
    onEraseEnd: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val view = LocalView.current
    val cache = remember { RenderCache() }
    val live = remember { LiveStroke() }
    val gesture = remember { GestureState() }
    val inkPaint = remember { PageRenderer.newInkPaint() }
    val livePath = remember { Path() }
    val eraserPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 3f
            this.color = 0xFF9AA0A6.toInt()
        }
    }

    // `frame` solo existe para avisarle al Canvas que se redibuje mientras escribes.
    var frame by remember { mutableIntStateOf(0) }
    var widthPx by remember { mutableFloatStateOf(1f) }

    // Siempre leemos los valores más recientes dentro del manejador táctil.
    val curTool by rememberUpdatedState(tool)
    val curColor by rememberUpdatedState(color)
    val curWidth by rememberUpdatedState(width)
    val curStylusOnly by rememberUpdatedState(stylusOnly)
    val curOnStroke by rememberUpdatedState(onStroke)
    val curOnEraseStart by rememberUpdatedState(onEraseStart)
    val curOnErase by rememberUpdatedState(onErase)
    val curOnEraseEnd by rememberUpdatedState(onEraseEnd)

    BoxWithConstraints(
        modifier
            .fillMaxSize()
            .background(Color(0xFFE4E7EB))
            .padding(12.dp),
        contentAlignment = Alignment.Center,
    ) {
        // Encajamos la hoja A4 en el espacio disponible.
        val ratio = PAGE_W / PAGE_H
        val pageW = if (maxWidth / maxHeight > ratio) maxHeight * ratio else maxWidth
        val pageH = pageW / ratio

        Canvas(
            Modifier
                .size(pageW, pageH)
                .shadow(6.dp)
                .background(Color.White)
                .onSizeChanged { widthPx = it.width.toFloat() }
                .pointerInteropFilter { ev ->
                    val s = widthPx / PAGE_W
                    when (ev.actionMasked) {
                        MotionEvent.ACTION_DOWN -> {
                            val type = ev.getToolType(0)
                            val isStylus = type == MotionEvent.TOOL_TYPE_STYLUS || type == MotionEvent.TOOL_TYPE_ERASER
                            // Modo "solo lápiz": la mano/dedo no raya la hoja.
                            if (curStylusOnly && !isStylus) return@pointerInteropFilter false

                            // Pide los eventos sin agrupar por frame = menos latencia.
                            view.requestUnbufferedDispatch(ev)

                            gesture.stylus = isStylus
                            gesture.erasing = curTool == Tool.ERASER ||
                                type == MotionEvent.TOOL_TYPE_ERASER || // la goma de atrás del lápiz
                                (ev.buttonState and MotionEvent.BUTTON_STYLUS_PRIMARY) != 0 // botón del S Pen

                            val x = ev.x / s
                            val y = ev.y / s
                            if (gesture.erasing) {
                                curOnEraseStart()
                                gesture.eraserX = x; gesture.eraserY = y
                                curOnErase(x, y)
                            } else {
                                val t = if (curTool == Tool.HIGHLIGHTER) Tool.HIGHLIGHTER else Tool.PEN
                                live.start(t, curColor, curWidth)
                                live.add(x, y, pressureOf(ev, gesture.stylus))
                            }
                            frame++
                            true
                        }

                        MotionEvent.ACTION_MOVE -> {
                            // Los puntos "históricos" son los que pasaron entre un frame y otro:
                            // usarlos hace que las curvas salgan suaves.
                            for (h in 0 until ev.historySize) {
                                val x = ev.getHistoricalX(0, h) / s
                                val y = ev.getHistoricalY(0, h) / s
                                if (gesture.erasing) {
                                    curOnErase(x, y)
                                } else {
                                    val p = if (gesture.stylus) ev.getHistoricalPressure(0, h) else FINGER_PRESSURE
                                    live.add(x, y, p)
                                }
                            }
                            val x = ev.x / s
                            val y = ev.y / s
                            if (gesture.erasing) {
                                curOnErase(x, y)
                                gesture.eraserX = x; gesture.eraserY = y
                            } else {
                                live.add(x, y, pressureOf(ev, gesture.stylus))
                            }
                            frame++
                            true
                        }

                        MotionEvent.ACTION_UP -> {
                            if (gesture.erasing) {
                                curOnEraseEnd()
                                gesture.erasing = false
                            } else if (live.size > 0) {
                                live.add(ev.x / s, ev.y / s, pressureOf(ev, gesture.stylus))
                                curOnStroke(live.toStroke())
                            }
                            live.clear()
                            frame++
                            true
                        }

                        MotionEvent.ACTION_CANCEL -> {
                            // El sistema canceló el toque (ej. rechazo de palma): descartamos el trazo.
                            if (gesture.erasing) {
                                curOnEraseEnd()
                                gesture.erasing = false
                            }
                            live.clear()
                            frame++
                            true
                        }

                        else -> true
                    }
                }
        ) {
            @Suppress("UNUSED_VARIABLE")
            val tick = frame // leerlo suscribe este dibujo a los cambios
            val scale = size.width / PAGE_W
            drawIntoCanvas { c ->
                val nc = c.nativeCanvas
                cache.render(page, size.width.toInt(), size.height.toInt())?.let { nc.drawBitmap(it, 0f, 0f, null) }
                if (live.size > 0) {
                    PageRenderer.drawStrokeData(
                        nc, live.tool, live.color, live.width,
                        live.xs, live.ys, live.ps, live.size,
                        scale, inkPaint, livePath,
                    )
                }
                if (gesture.erasing) {
                    nc.drawCircle(gesture.eraserX * scale, gesture.eraserY * scale, ERASER_RADIUS * scale, eraserPaint)
                }
            }
        }
    }
}

private fun pressureOf(ev: MotionEvent, stylus: Boolean) = if (stylus) ev.pressure else FINGER_PRESSURE

private class GestureState {
    var erasing = false
    var stylus = false
    var eraserX = 0f
    var eraserY = 0f
}

/** El trazo que estás dibujando ahora mismo (arreglos que crecen, sin crear objetos por punto). */
private class LiveStroke {
    var tool = Tool.PEN
    var color = 0
    var width = 1f
    var xs = FloatArray(256)
    var ys = FloatArray(256)
    var ps = FloatArray(256)
    var size = 0

    fun start(t: Tool, c: Int, w: Float) {
        tool = t; color = c; width = w; size = 0
    }

    fun add(x: Float, y: Float, p: Float) {
        if (size > 0) {
            val dx = x - xs[size - 1]
            val dy = y - ys[size - 1]
            if (dx * dx + dy * dy < 0.6f) return // punto casi repetido: no aporta nada
        }
        if (size == xs.size) {
            xs = xs.copyOf(size * 2); ys = ys.copyOf(size * 2); ps = ps.copyOf(size * 2)
        }
        xs[size] = x; ys[size] = y; ps[size] = p
        size++
    }

    fun toStroke() = Stroke(tool, color, width, xs.copyOf(size), ys.copyOf(size), ps.copyOf(size))

    fun clear() {
        size = 0
    }
}

/**
 * Bitmap con los trazos terminados. Si solo se agregó un trazo nuevo, dibuja únicamente ese;
 * si algo se borró/deshizo, redibuja todo.
 */
private class RenderCache {
    private var bitmap: Bitmap? = null
    private var pageId: String? = null
    private var template: Template? = null
    private var drawn: List<Stroke> = emptyList()
    private val paint = PageRenderer.newInkPaint()
    private val path = Path()

    fun render(page: Page, w: Int, h: Int): Bitmap? {
        if (w <= 0 || h <= 0) return null
        val scale = w / PAGE_W

        val old = bitmap
        val target: Bitmap
        var full = page.id != pageId || page.template != template || !isAppend(page.strokes)
        if (old != null && old.width == w && old.height == h) {
            target = old
        } else {
            old?.recycle()
            target = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            bitmap = target
            full = true
        }

        // Mientras escribes se llama en cada frame: si no cambió nada, devolvemos el bitmap tal cual.
        if (!full && page.strokes === drawn) return target

        val canvas = android.graphics.Canvas(target)
        if (full) {
            PageRenderer.drawBackground(canvas, page.template, scale)
            for (s in page.strokes) PageRenderer.drawStroke(canvas, s, scale, paint, path)
        } else {
            for (i in drawn.size until page.strokes.size) {
                PageRenderer.drawStroke(canvas, page.strokes[i], scale, paint, path)
            }
        }

        drawn = page.strokes
        pageId = page.id
        template = page.template
        return target
    }

    /** ¿La lista nueva es la anterior + trazos al final? (comparando por identidad) */
    private fun isAppend(list: List<Stroke>): Boolean {
        if (list.size < drawn.size) return false
        if (drawn.isEmpty()) return true
        return list[drawn.size - 1] === drawn[drawn.size - 1]
    }
}

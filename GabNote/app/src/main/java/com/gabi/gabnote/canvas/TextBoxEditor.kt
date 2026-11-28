package com.gabi.gabnote.canvas

import android.content.Context
import android.graphics.Matrix
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.gabi.gabnote.tools.TextBoxStyle
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Editor de un cuadro de texto (Etapa 22), dentro del lienzo.
 *
 * Es un EditText de Android, con la misma fuente y los mismos ajustes de líneas que [TextRender]:
 * lo que se ve al escribir es lo que queda en la hoja. Trabaja en unidades de la hoja (su ancho es
 * el del cuadro) y la vista lo lleva a la pantalla con escala, giro y desplazamiento. Mientras se
 * edita, el lienzo no dibuja ese cuadro.
 *
 * La esquina de arriba a la izquierda queda fija: el cuadro crece hacia abajo al escribir.
 * El asa redonda del borde derecho cambia el ancho.
 */
internal class TextBoxEditor(
    private val host: FrameLayout,
    private val viewport: Viewport,
    private val accent: Int,
) {
    private val context: Context = host.context
    private val density = context.resources.displayMetrics.density

    val edit: EditText = EditText(context).apply {
        TextRender.configure(this)
        gravity = Gravity.TOP or Gravity.START
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or
            InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_FLAG_NO_FULLSCREEN
        isSingleLine = false
        setHorizontallyScrolling(false)
        minLines = 1
        visibility = View.GONE
        pivotX = 0f
        pivotY = 0f
    }

    private val border = GradientDrawable().apply { setColor(0x00000000) }

    /** Asa para cambiar el ancho: un círculo de tamaño fijo en la pantalla. */
    private val handleSize = (26 * density).roundToInt()
    private val handle = View(context).apply {
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(0xFFFFFFFF.toInt())
            setStroke((2.5f * density).roundToInt(), accent)
        }
        visibility = View.GONE
        elevation = 4 * density
    }

    init {
        edit.background = border
        edit.setPadding(0, 0, 0, 0)
        host.addView(edit, FrameLayout.LayoutParams(1, FrameLayout.LayoutParams.WRAP_CONTENT))
        host.addView(handle, FrameLayout.LayoutParams(handleSize, handleSize))
        edit.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> reposition() }
    }

    /** El cuadro de antes (al editar uno que ya existía), o null si es nuevo. */
    var original: TextItem? = null
        private set
    var active = false
        private set

    private var id = 0L
    private var z = 0
    private var anchorX = 0f
    private var anchorY = 0f
    private var rotation = 0f
    private var boxWidth = 0f
    private var style = TextBoxStyle(0, 16f, false)
    private var color = 0

    /** Desplazamiento hacia arriba del lienzo para que el teclado no tape el cuadro. */
    private var imeShift = 0f

    /** Empieza a editar. [anchorX]/[anchorY]: esquina superior izquierda (ya girada) en la hoja. */
    fun start(
        original: TextItem?, id: Long, z: Int, text: String, anchorX: Float, anchorY: Float,
        rotation: Float, boxWidth: Float, style: TextBoxStyle, color: Int,
    ) {
        this.original = original
        this.id = id
        this.z = z
        this.anchorX = anchorX
        this.anchorY = anchorY
        this.rotation = rotation
        this.boxWidth = boxWidth
        this.color = color
        active = true
        applyStyle(style)
        edit.setTextColor(color)
        edit.setText(text)
        edit.setSelection(edit.text.length)
        edit.visibility = View.VISIBLE
        handle.visibility = View.VISIBLE
        setWidth(boxWidth)
        reposition()
        edit.requestFocus()
        edit.post { showKeyboard() }
        // El teclado tarda en aparecer: se revisa un par de veces si tapa el cuadro.
        edit.postDelayed({ reposition() }, 350)
        edit.postDelayed({ reposition() }, 700)
    }

    /** Pedido explícito (SHOW_IMPLICIT se puede ignorar): con la API de insets y, por si acaso, el IMM. */
    private fun showKeyboard() {
        if (!active) return
        edit.requestFocus()
        ViewCompat.getWindowInsetsController(edit)?.show(WindowInsetsCompat.Type.ime())
        context.getSystemService(InputMethodManager::class.java)?.showSoftInput(edit, 0)
    }

    fun setStyle(style: TextBoxStyle) {
        if (!active || style == this.style) return
        applyStyle(style)
    }

    fun setColor(color: Int) {
        if (!active || color == this.color) return
        this.color = color
        edit.setTextColor(color)
    }

    private fun applyStyle(style: TextBoxStyle) {
        this.style = style
        edit.typeface = com.gabi.gabnote.tools.TextFonts.typeface(context, style.font, style.bold)
        edit.setTextSize(TypedValue.COMPLEX_UNIT_PX, style.pageSize)
    }

    private fun setWidth(width: Float) {
        // Entero: el EditText y StaticLayout parten las líneas con el mismo ancho exacto.
        val w = width.roundToInt().coerceAtLeast(1)
        boxWidth = w.toFloat()
        edit.layoutParams = edit.layoutParams.apply { this.width = w }
    }

    /**
     * Termina de editar y devuelve el cambio para la hoja (null si no cambió nada). Un cuadro
     * vacío se borra.
     */
    fun finish(): Change? {
        if (!active) return null
        active = false
        val text = edit.text.toString().trimEnd()
        hide()
        val old = original
        original = null
        if (text.isEmpty()) return old?.let { Change(listOf(it), emptyList()) }
        val size = style.pageSize
        val h = TextRender.boxHeight(context, text, style.font, style.bold, size, boxWidth)
        val rad = Math.toRadians(rotation.toDouble())
        val hx = boxWidth / 2
        val hy = h / 2
        val cx = anchorX + (hx * cos(rad) - hy * sin(rad)).toFloat()
        val cy = anchorY + (hx * sin(rad) + hy * cos(rad)).toFloat()
        val item = TextItem(
            id = id, z = z, text = text, font = style.font, color = color, cx = cx, cy = cy, size = size,
            rotation = rotation, w = boxWidth, h = h, boxWidth = boxWidth, bold = style.bold,
        )
        if (old != null && old.text == item.text && old.font == item.font && old.bold == item.bold &&
            old.color == item.color && old.boxWidth == item.boxWidth && old.size == item.size
        ) return null
        return Change(listOfNotNull(old), listOf(item))
    }

    /** Descarta lo escrito (p. ej. la hoja cambió por otro motivo). */
    fun cancel() {
        if (!active) return
        active = false
        original = null
        hide()
    }

    private fun hide() {
        context.getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(edit.windowToken, 0)
        edit.clearFocus()
        edit.visibility = View.GONE
        handle.visibility = View.GONE
        imeShift = 0f
        host.translationY = 0f
    }

    // ---- Posición en pantalla -------------------------------------------------------------------

    private val matrix = Matrix()
    private val inverse = Matrix()
    private val pts = FloatArray(8)

    /** Lleva el EditText y el asa a donde está el cuadro con el zoom actual. */
    fun reposition() {
        if (!active) return
        val s = viewport.scale
        val anchor = floatArrayOf(anchorX, anchorY).also { viewport.pageToScreen.mapPoints(it) }
        edit.scaleX = s
        edit.scaleY = s
        edit.rotation = rotation
        edit.translationX = anchor[0]
        edit.translationY = anchor[1]
        border.setStroke((1.5f * density / s).roundToInt().coerceAtLeast(1), accent, 6f * density / s, 4f * density / s)
        // Asa: en el medio del borde derecho.
        val h = edit.height.coerceAtLeast(1).toFloat()
        screenPoint(boxWidth, h / 2).let { (x, y) ->
            handle.translationX = x - handleSize / 2f
            handle.translationY = y - handleSize / 2f
        }
        avoidKeyboard()
    }

    /** Punto local del cuadro (unidades de la hoja, sin girar) → pantalla. */
    private fun screenPoint(lx: Float, ly: Float): Pair<Float, Float> {
        matrix.reset()
        matrix.postRotate(rotation)
        matrix.postScale(viewport.scale, viewport.scale)
        matrix.postTranslate(edit.translationX, edit.translationY)
        val p = floatArrayOf(lx, ly).also { matrix.mapPoints(it) }
        return p[0] to p[1]
    }

    /** Si el teclado tapa el borde de abajo del cuadro, sube todo el lienzo lo justo. */
    private fun avoidKeyboard() {
        val ime = ViewCompat.getRootWindowInsets(host)?.getInsets(WindowInsetsCompat.Type.ime())?.bottom ?: 0
        if (ime <= 0) {
            if (imeShift != 0f) { imeShift = 0f; host.translationY = 0f }
            return
        }
        val loc = IntArray(2)
        host.getLocationOnScreen(loc)
        val screenH = host.rootView.height
        // Borde de abajo del cuadro en la pantalla, sin el desplazamiento actual.
        val h = edit.height.coerceAtLeast(1).toFloat()
        var bottom = 0f
        for ((lx, ly) in listOf(0f to h, boxWidth to h, 0f to 0f, boxWidth to 0f)) {
            bottom = maxOf(bottom, screenPoint(lx, ly).second)
        }
        val visibleBottom = screenH - ime - (loc[1] - host.translationY) - 16 * density
        val needed = (bottom - visibleBottom).coerceAtLeast(0f)
        if (needed != imeShift) {
            imeShift = needed
            host.translationY = -needed
        }
    }

    // ---- Toques -------------------------------------------------------------------------------

    /** ¿(x, y) del lienzo cae sobre el texto que se edita? (ahí el EditText recibe el toque). */
    fun hitsText(x: Float, y: Float): Boolean {
        if (!active) return false
        edit.matrix.invert(inverse)
        val p = floatArrayOf(x - edit.left, y - edit.top).also { inverse.mapPoints(it) }
        return p[0] >= 0 && p[0] <= edit.width && p[1] >= 0 && p[1] <= edit.height
    }

    fun hitsHandle(x: Float, y: Float): Boolean {
        if (!active) return false
        val cx = handle.translationX + handleSize / 2f
        val cy = handle.translationY + handleSize / 2f
        val r = handleSize * 0.9f
        return (x - cx) * (x - cx) + (y - cy) * (y - cy) <= r * r
    }

    private var dragging = false

    /** Arrastrar el asa. Devuelve true mientras el gesto es suyo. */
    fun onHandleTouch(event: MotionEvent, screenToPage: Matrix): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> dragging = hitsHandle(event.x, event.y)
            MotionEvent.ACTION_MOVE -> if (dragging) {
                val p = floatArrayOf(event.x, event.y).also { screenToPage.mapPoints(it) }
                val rad = Math.toRadians(rotation.toDouble())
                // Distancia desde la esquina a lo largo del borde de arriba del cuadro.
                val along = ((p[0] - anchorX) * cos(rad) + (p[1] - anchorY) * sin(rad)).toFloat()
                setWidth(along.coerceIn(MIN_WIDTH, PageSize.WIDTH * 1.5f))
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val was = dragging
                dragging = false
                return was
            }
        }
        return dragging
    }

    val isDragging get() = dragging

    companion object {
        /** Ancho mínimo del cuadro, en unidades de la hoja. */
        const val MIN_WIDTH = 120f
    }
}

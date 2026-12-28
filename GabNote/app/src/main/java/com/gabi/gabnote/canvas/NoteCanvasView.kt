package com.gabi.gabnote.canvas

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Path
import android.graphics.RectF
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.ViewConfiguration
import android.widget.OverScroller
import android.widget.FrameLayout
import androidx.ink.authoring.InProgressStrokeId
import androidx.ink.authoring.InProgressStrokesFinishedListener
import androidx.ink.authoring.InProgressStrokesView
import androidx.ink.brush.InputToolType
import androidx.ink.strokes.MutableStrokeInputBatch
import androidx.ink.strokes.Stroke
import androidx.ink.strokes.StrokeInput
import androidx.input.motionprediction.MotionEventPredictor
import com.gabi.gabnote.tools.Colors
import com.gabi.gabnote.tools.EraserMode
import com.gabi.gabnote.tools.LassoMode
import com.gabi.gabnote.tools.PageTemplate
import com.gabi.gabnote.tools.PenType
import com.gabi.gabnote.tools.PressureCurve
import com.gabi.gabnote.tools.PenWidth
import com.gabi.gabnote.tools.Pens
import com.gabi.gabnote.tools.ShapeKind
import com.gabi.gabnote.tools.Textures
import com.gabi.gabnote.tools.TextBoxStyle
import com.gabi.gabnote.tools.Tool
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot

/**
 * El lienzo. Es una View clásica (no Compose) para que escribir no provoque recomposiciones.
 *
 * Capas, de abajo arriba:
 * - [committed]: formato, resaltador, tinta y la ventana de la lupa.
 * - [inProgress]: trazo en curso, dibujado por androidx.ink con baja latencia.
 * - [overlay]: regla, forma en curso, láser, lazo y selección.
 *
 * El lápiz dibuja, borra, selecciona, hace formas o usa el láser. El dedo pasa de hoja, mueve la
 * lupa, mueve y rota la regla (dos dedos) o manipula una selección si empieza sobre ella.
 */
@SuppressLint("ViewConstructor")
class NoteCanvasView(context: Context) : FrameLayout(context), InputTarget {

    val viewport = Viewport()
    // Etapa 45: con los dpi de la pantalla, el router reconoce la palma por el tamaño del toque.
    private val router = InputRouter(this).apply { xdpi = context.resources.displayMetrics.xdpi }
    private val committed = CommittedStrokesView(context, viewport)
    private val inProgress = InProgressStrokesView(context)
    private val overlay = SelectionOverlayView(context, viewport)
    private val predictor = MotionEventPredictor.newInstance(this)
    private val density = resources.displayMetrics.density

    private val ruler = Ruler()
    private val magnifier = Magnifier()

    /** Cuadro de texto que se está escribiendo (Etapa 22). */
    private lateinit var textEditor: TextBoxEditor

    /** Herramienta activa; la fija la barra. Salir del lazo suelta la selección. */
    var tool: Tool = Tool.Pen(PenType.BALLPOINT, PenType.BALLPOINT.defaultMm)
        set(value) {
            if (field == value) return
            field = value
            if (value !is Tool.Lasso) clearSelection()
            if (value !is Tool.Text) finishTextEdit()
        }

    /** Pluma y grosor que usan las formas (la última pluma de escritura elegida). */
    var shapePen: Tool.Pen = Tool.Pen(PenType.BALLPOINT, PenType.BALLPOINT.defaultMm)

    /** Color elegido (el resaltador lo usa en su versión pastel; el cuadro de texto, tal cual). */
    var inkColor: Int = Pens.INK_COLOR
        set(value) {
            if (field == value) return
            field = value
            textEditor.setColor(value)
        }

    /** Estilo de los cuadros de texto nuevos y del que se edita (Etapa 22). */
    var textStyle: TextBoxStyle = TextBoxStyle(com.gabi.gabnote.tools.TextFonts.SYSTEM, 16f, false)
        set(value) {
            if (field == value) return
            field = value
            textEditor.setStyle(value)
        }

    /** Avisa cuando empieza (con el estilo del cuadro) o termina (null) la edición de un cuadro. */
    var onTextEditing: ((style: TextBoxStyle?) -> Unit)? = null

    val isEditingText: Boolean get() = textEditor.active

    var rulerVisible: Boolean
        get() = ruler.visible
        set(value) {
            if (ruler.visible == value) return
            ruler.visible = value
            overlay.invalidate()
        }

    /** 0 = lupa apagada; 2, 3 o 4 = aumento. */
    var magnifierZoom: Float
        get() = magnifier.zoom
        set(value) {
            if (magnifier.zoom == value) return
            if (magnifier.zoom == 0f && value > 0f && width > 0) {
                val p = toScreenPage(width * 0.1f, height * 0.25f)
                magnifier.srcLeft = p[0]
                magnifier.srcTop = p[1]
            }
            magnifier.zoom = value
            magnifier.update()
            committed.invalidateDecorations()
        }

    var document: PageDocument? = null
        set(value) {
            if (field === value) return
            // Etapa 39: un gesto del lápiz a medio hacer se cierra en la hoja donde empezó.
            closeGestureForPageChange()
            // Lo que se estaba escribiendo se guarda en su hoja antes de cambiar.
            finishTextEdit()
            field?.onChanged = null
            field = value
            clearSelection()
            if (width > 0) resetToFit()
            committed.document = value
            // Etapa 27: escribir a menos de 1/4 del borde de abajo hace crecer la hoja continua media hoja.
            value?.onCommitted = { change -> growIfNeeded(change) }
            value?.onChanged = {
                // Deshacer, rehacer o cualquier cambio ajeno a la selección la suelta.
                if (!changingSelection) clearSelection()
                // Etapa 36: un trazo nuevo encima de todo no obliga a volver a dibujar la hoja.
                val ink = appendingInk
                if (ink != null) committed.appendInk(ink) else committed.invalidate()
                onDocumentChanged?.invoke()
            }
            // Etapa 36: lo escrito mientras esta hoja cargaba entra ahora, en esta hoja.
            if (value != null) commitWaitingInk(value)
        }

    /**
     * Etapa 39: se cambió de hoja con el lápiz todavía apoyado (por ejemplo, tocando una miniatura
     * del panel de hojas con la otra mano mientras se borra). Antes la hoja vieja quedaba "a mitad
     * de un borrado" para siempre: lo borrado no se guardaba y lo que se escribía después en ella
     * se guardaba pero desaparecía de la pantalla.
     *
     * Ahora, todavía con la hoja vieja:
     * - Lo borrado se confirma en ella, como si se hubiera levantado el lápiz.
     * - La autoforma en espera deja el trazo a mano tal como se dibujó.
     * - El lazo, mover una selección, las formas, las cintas, las etiquetas, los recortes y los
     *   cuadros de texto nuevos se anulan: no saltan a la otra hoja.
     * El resto del gesto, hasta levantar el lápiz, no hace nada. El trazo de tinta en curso sigue
     * como en la etapa 36 (entra en la hoja que queda abierta).
     */
    private fun closeGestureForPageChange() {
        if (erasing != null) finishErasing()
        if (fingerAction == FingerAction.MANIPULATE) {
            cancelManipulation()
            fingerAction = FingerAction.NONE
        }
        when (stylusAction) {
            StylusAction.ERASE -> Unit
            StylusAction.MANIPULATE -> cancelManipulation()
            StylusAction.LASSO, StylusAction.TAG, StylusAction.CROP, StylusAction.TEXT -> overlay.setLasso(null)
            StylusAction.SHAPE -> overlay.setShapePreview(null, 0, 0f)
            StylusAction.AUTOSHAPE -> keepHandStrokeOfAutoShape()
            StylusAction.TAPE -> overlay.setTapePreview(null)
            else -> return
        }
        stylusAction = StylusAction.DONE
    }

    /** La autoforma no se llegó a confirmar: el trazo a mano queda en su hoja, tal cual. */
    private fun keepHandStrokeOfAutoShape() {
        overlay.setShapePreview(null, 0, 0f)
        autoResult = null
        val doc = document ?: return
        val pen = currentPen ?: return
        val hand = runCatching { InkItem(doc.newId(), doc.nextZ(), pen.type, Stroke(brushFor(pen), handInputs)) }.getOrNull()
        if (hand != null) doc.commit(Change(emptyList(), listOf(hand)))
    }

    /** Trazo que se está agregando (lo usa onChanged para dibujarlo encima, sin redibujar todo). */
    private var appendingInk: InkItem? = null

    /**
     * Etapa 36: trazos terminados mientras no había hoja (la hoja nueva todavía cargaba). Siguen
     * a la vista en la capa del trazo en curso y se guardan en la hoja apenas llega.
     */
    private val waitingInk = LinkedHashMap<InProgressStrokeId, Stroke>()

    private fun commitWaitingInk(doc: PageDocument) {
        if (waitingInk.isEmpty()) return
        val ids = waitingInk.keys.toList()
        for ((id, stroke) in waitingInk) {
            val pen = penOfStroke.remove(id) ?: PenType.BALLPOINT
            doc.commit(Change(removed = emptyList(), added = listOf(InkItem(doc.newId(), doc.nextZ(), pen, storedStroke(id, stroke)))))
        }
        waitingInk.clear()
        inProgress.removeFinishedStrokes(ids.toSet())
    }

    /** Avisa a la barra para refrescar deshacer/rehacer. */
    var onDocumentChanged: (() -> Unit)? = null

    /**
     * Hoja oscura (solo pantalla): papel carbón, plantillas suaves y la tinta oscura se ve clara.
     * Lo guardado no cambia: un trazo negro sigue siendo negro en la base, el PDF y el PNG.
     */
    var darkPaper: Boolean
        get() = committed.darkPaper
        set(value) {
            if (committed.darkPaper == value) return
            committed.darkPaper = value
            updateDesk()
        }

    /**
     * Etapa 34: con la interfaz oscura, el escritorio alrededor de la hoja también es oscuro.
     * La hoja sigue blanca: oscurecerla es la "Hoja oscura", aparte.
     */
    var darkUi: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            updateDesk()
        }

    private fun updateDesk() {
        setBackgroundColor(
            when {
                committed.darkPaper -> Colors.DARK_DESK
                darkUi -> DARK_UI_DESK
                else -> LIGHT_DESK
            },
        )
    }

    /** Formato de la hoja actual (fondo). */
    var template: PageTemplate
        get() = committed.template
        set(value) {
            committed.template = value
        }

    /** Etapa 27: alto de la hoja actual (crece en la hoja continua). */
    var pageHeight: Float = PageSize.HEIGHT
        set(value) {
            if (field == value) return
            field = value
            committed.pageHeight = value
            if (width > 0) applyViewport(viewport.scale, viewport.tx, viewport.ty)
        }

    /**
     * Etapa 27: cuaderno de hoja continua: un dedo desplaza siempre (no pasa de hoja) y al
     * escribir cerca del borde de abajo se pide crecer ([onGrow]).
     */
    var continuous: Boolean = false

    /** La hoja continua debe crecer hasta este alto. */
    var onGrow: ((newHeight: Float) -> Unit)? = null

    /** Etapa 26: imagen de la plantilla propia de la hoja actual, o null. */
    var templateImage: Bitmap?
        get() = committed.templateImage
        set(value) {
            committed.templateImage = value
        }

    /** PDF del cuaderno; null en los cuadernos normales. */
    var pdf: PdfBackground?
        get() = committed.pdf
        set(value) {
            committed.pdf = value
        }

    /** El PDF del cuaderno está bajando: sus hojas se ven grises con un aviso (Etapa 17). */
    var pdfDownloading: Boolean
        get() = committed.pdfDownloading
        set(value) {
            committed.pdfDownloading = value
        }

    /** Página del PDF de la hoja actual (null si no tiene) y las de las hojas vecinas. */
    fun setPdfPage(page: Int?, neighbours: List<Int>) = committed.setPdfPage(page, neighbours)

    /**
     * Modo dedo (Etapa 19): un dedo dibuja con la herramienta activa y dos dedos desplazan, hacen
     * zoom y pasan de hoja. Apagado (tablet con lápiz), el dedo solo navega, como siempre.
     */
    var fingerMode: Boolean = false
        set(value) {
            if (field == value) return
            field = value
            router.fingerDraws = value
        }

    /**
     * Etapa 47: curva de presión del lápiz. Con [PressureCurve.NORMAL] androidx.ink lee la presión
     * del MotionEvent, como siempre; con otra, los puntos le llegan ya convertidos (como la regla).
     * Se toma al apoyar el lápiz: cambiarla no altera el trazo en curso ni lo ya escrito.
     */
    var pressureCurve: PressureCurve = PressureCurve.NORMAL

    /** Deslizar con un dedo: true = hacia la izquierda (siguiente), false = derecha (anterior). */
    var onSwipe: ((toNext: Boolean) -> Unit)? = null

    /** Zona marcada con la herramienta Etiqueta (en la hoja) y su miniatura. */
    var onTagZone: ((zone: RectF, thumbnail: Bitmap?) -> Unit)? = null

    /** Centro de lo que se ve, en coordenadas de la hoja (donde aparecen fotos y stickers). */
    fun visibleCenter(): FloatArray = toScreenPage(width / 2f, height * 0.45f)

    /** Pone en la hoja una foto o sticker nuevo y lo deja seleccionado para acomodarlo. */
    fun insertItem(item: PageItem) {
        val doc = document ?: return
        changingSelection = true
        doc.commit(Change(emptyList(), listOf(item)))
        changingSelection = false
        setSelection(listOf(item))
    }

    // ---- Capas (Etapa 29a) ---------------------------------------------------------------------

    var layers: List<LayerInfo>
        get() = committed.layers
        set(value) {
            committed.layers = value
        }

    /** La capa activa está oculta o bloqueada: no se puede dibujar ni insertar en ella. */
    var activeLayerBlocked: Boolean = false

    /** Se intentó dibujar en una capa oculta o bloqueada. */
    var onBlocked: (() -> Unit)? = null

    // ---- Enlaces (Etapa 28) --------------------------------------------------------------------

    /** Enlaces de la hoja actual: se dibujan y se abren con el dedo. */
    var links: List<com.gabi.gabnote.data.entity.LinkEntity>
        get() = committed.links
        set(value) {
            committed.links = value
        }

    /** Etapa 29b: "Mover a capa" del lazo, con lo seleccionado (ya sin seleccionar). */
    var onMoveToLayer: ((items: List<PageItem>) -> Unit)? = null

    /** Etapa 30b: lo que suena (resalta los trazos de esa grabación). */
    var audio: AudioPlayback?
        get() = committed.audio
        set(value) {
            committed.audio = value
        }

    /**
     * Etapa 30b: toque con el dedo sobre un trazo con audio. Devuelve true si lo usó (salta a ese
     * momento); false deja que el toque haga lo de siempre.
     */
    var onAudioStroke: ((AudioStamp) -> Boolean)? = null

    /** El trazo con audio bajo el dedo (el de más arriba), sin contar las capas ocultas. */
    private fun audioStrokeAt(x: Float, y: Float): AudioStamp? {
        val doc = document ?: return null
        if (doc.audioOf.isEmpty()) return null
        val p = toScreenPage(x, y)
        val radius = 14f * density / viewport.scale
        val hidden = layers.filter { !it.visible }.mapTo(HashSet()) { it.key }
        // Etapa 42: solo los trazos de alrededor del dedo.
        val candidates = doc.itemsNear(p[0] - radius, p[1] - radius, p[0] + radius, p[1] + radius)
            .filterIsInstance<InkItem>()
            .filter { doc.audioOf.containsKey(it.id) && doc.layerKey(it) !in hidden }
        return Erasers.strokesHit(candidates, p[0], p[1], p[0], p[1], radius).lastOrNull()?.let { doc.audioOf[it.id] }
    }

    /** "Enlazar" del lazo: zona (en la hoja) para la que se elige un destino. */
    var onLinkZone: ((RectF) -> Unit)? = null

    /** Un toque con el dedo sobre un enlace lo abre; mantenerlo presionado lo edita. */
    var onOpenLink: ((com.gabi.gabnote.data.entity.LinkEntity) -> Unit)? = null
    var onEditLink: ((com.gabi.gabnote.data.entity.LinkEntity) -> Unit)? = null

    /** El enlace en (x, y) de la pantalla, con un poco de margen para el dedo. */
    private fun linkAt(x: Float, y: Float): com.gabi.gabnote.data.entity.LinkEntity? {
        if (links.isEmpty()) return null
        val p = toScreenPage(x, y)
        val pad = 16f * density / viewport.scale
        return links.lastOrNull { p[0] >= it.left - pad && p[0] <= it.right + 40f + pad && p[1] >= it.top - pad && p[1] <= it.bottom + pad }
    }

    private var linkHold: Runnable? = null

    private fun cancelLinkHold() {
        linkHold?.let { removeCallbacks(it) }
        linkHold = null
    }

    /** "Copiar" del lazo (Etapa 23): la selección va al portapapeles de GabNote. */
    var onCopy: ((items: List<PageItem>) -> Unit)? = null

    /**
     * Pega [items] (del portapapeles de GabNote) centrados en lo que se ve, como un solo paso de
     * deshacer, y los deja seleccionados para moverlos.
     */
    fun pasteItems(items: List<PageItem>) {
        val doc = document ?: return
        val box = Selection.bounds(items) ?: return
        finishTextEdit()
        val center = visibleCenter()
        val copies = Selection.duplicate(items, center[0] - box.centerX(), center[1] - box.centerY(), doc::newId, doc.nextZ())
        changingSelection = true
        doc.commit(Change(removed = emptyList(), added = copies))
        changingSelection = false
        setSelection(copies)
    }

    /** Pega texto de otra app como cuadro de texto (Etapa 22), centrado en lo que se ve. */
    fun pasteText(text: String) {
        val doc = document ?: return
        finishTextEdit()
        val style = textStyle
        val w = PageSize.WIDTH * 0.45f
        val h = TextRender.boxHeight(context, text, style.font, style.bold, style.pageSize, w)
        val center = visibleCenter()
        insertItem(
            TextItem(
                id = doc.newId(), z = doc.nextZ(), text = text, font = style.font, color = inkColor,
                cx = center[0], cy = center[1], size = style.pageSize, rotation = 0f, w = w, h = h,
                boxWidth = w, bold = style.bold,
            )
        )
    }

    /** "Embellecer": se pide reconocer estos trazos (los seleccionados). */
    var onBeautify: ((strokes: List<InkItem>, area: RectF) -> Unit)? = null

    /**
     * Cambia los trazos por el texto ya reconocido, en un solo paso de deshacer: deshacer
     * devuelve la escritura original tal cual.
     */
    fun replaceWithText(strokes: List<InkItem>, text: TextItem) {
        val doc = document ?: return
        clearSelection()
        doc.commit(Change(removed = strokes, added = listOf(text)))
    }

    /** Centra una zona de la hoja (al llegar desde una etiqueta) y la hace parpadear. */
    fun flashZone(zone: RectF) {
        val s = viewport.scale
        applyViewport(s, width / 2f - zone.centerX() * s, height / 2f - zone.centerY() * s)
        committed.invalidate()
        overlay.flashZone(zone)
    }

    // Trazo en curso
    private var strokePointerId = -1
    private var strokeId: InProgressStrokeId? = null
    private val penOfStroke = HashMap<InProgressStrokeId, PenType>()

    // Borrador en curso
    private var erasing: EraserMode? = null
    private var lastX = 0f
    private var lastY = 0f

    /**
     * Pantalla → hoja para el gesto en curso del lápiz. Es la del lienzo, o la de la lupa
     * si el gesto empezó dentro de su ventana.
     */
    private val inputToPage = Matrix()
    private val pageToInput = Matrix()

    init {
        // Fuera de la hoja (al alejar) se ve este gris; la hoja la pinta CommittedStrokesView.
        setBackgroundColor(LIGHT_DESK)
        inProgress.textureBitmapStore = Textures.store
        addView(committed, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(inProgress, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(overlay, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        textEditor = TextBoxEditor(this, viewport, 0xFF3F51B5.toInt())
        overlay.ruler = ruler
        committed.magnifier = magnifier
        inProgress.addFinishedStrokesListener(object : InProgressStrokesFinishedListener {
            override fun onStrokesFinished(strokes: Map<InProgressStrokeId, Stroke>) {
                onInkFinished(strokes)
            }
        })
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        stopFling()
        if (oldw <= 0 || oldh <= 0) {
            // Primera vez: donde me quedé (etapa 37) o el zoom de ajuste.
            val saved = pendingView
            pendingView = null
            if (saved != null) applySavedView(saved) else resetToFit()
        } else {
            // Etapa 36: al girar la tablet o mover el divisor del material al lado se conserva el
            // zoom (relativo al de ajuste) y lo que estaba arriba a la izquierda sigue ahí.
            val ratio = viewport.scale / (oldw / PageSize.WIDTH)
            val corner = toScreenPage(0f, 0f)
            val s = fitScale() * ratio
            applyViewport(s, -corner[0] * s, -corner[1] * s)
        }
        magnifier.layout(w, h, density)
        if (oldw == 0) {
            val center = toScreenPage(w / 2f, h * 0.4f)
            ruler.cx = center[0]
            ruler.cy = center[1]
        }
        committed.invalidate()
    }

    // Los eventos se interceptan aquí para que las capas hijas no los consuman por su cuenta.
    // Excepción (Etapa 22): lo que cae sobre el cuadro de texto que se edita va a su EditText.
    private var touchToEditor = false

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) {
            touchToEditor = textEditor.active && !textEditor.hitsHandle(ev.x, ev.y) && textEditor.hitsText(ev.x, ev.y)
        }
        val toEditor = touchToEditor
        if (ev.actionMasked == MotionEvent.ACTION_UP || ev.actionMasked == MotionEvent.ACTION_CANCEL) touchToEditor = false
        return !toEditor
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            // Cualquier toque nuevo (dedo o lápiz) frena la inercia del desplazamiento.
            stopFling()
            // El índice de letra a mano espera a que la app quede quieta (ver HandwritingIndex).
            com.gabi.gabnote.ml.HandwritingIndex.noteUserActivity()
        }
        // El asa del cuadro de texto (dedo o lápiz) cambia su ancho.
        if (textEditor.active && (textEditor.isDragging ||
                (event.actionMasked == MotionEvent.ACTION_DOWN && textEditor.hitsHandle(event.x, event.y)))
        ) {
            textEditor.onHandleTouch(event, viewport.screenToPage)
            return true
        }
        return router.onTouchEvent(event)
    }

    override fun onDetachedFromWindow() {
        stopFling()
        finishTextEdit()
        super.onDetachedFromWindow()
    }

    override fun onHoverEvent(event: MotionEvent): Boolean =
        router.onHoverEvent(event) || super.onHoverEvent(event)

    private fun toScreenPage(x: Float, y: Float): FloatArray =
        floatArrayOf(x, y).also { viewport.screenToPage.mapPoints(it) }

    private fun toPage(x: Float, y: Float): FloatArray =
        floatArrayOf(x, y).also { inputToPage.mapPoints(it) }

    /** Elige el sistema de coordenadas del gesto: ¿empezó dentro de la ventana de la lupa? */
    private fun chooseInputSpace(x: Float, y: Float): Boolean {
        val inLens = magnifier.active && magnifier.window.contains(x, y)
        inputToPage.set(if (inLens) magnifier.windowToPage else viewport.screenToPage)
        inputToPage.invert(pageToInput)
        return inLens
    }

    // ---- Dedos -------------------------------------------------------------------------------

    private enum class FingerAction { NONE, SWIPE, PAN, PINCH, MANIPULATE, LENS_PAN, LENS_SOURCE, RULER, CROP }

    private var fingerAction = FingerAction.NONE
    private var twoFingerSwipeX = 0f
    private var twoFingerSwipeY = 0f
    private var twoFingerAtFit = false
    private var swipeX = 0f
    private var swipeY = 0f
    private var fingerLastX = 0f
    private var fingerLastY = 0f
    private val minSwipe = 90f * density
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()

    /** Velocidad del dedo, para la inercia al soltar un desplazamiento. */
    private var velocity: VelocityTracker? = null

    // Regla con dos dedos
    private var rulerStartMidX = 0f
    private var rulerStartMidY = 0f
    private var rulerStartFingerAngle = 0f
    private var rulerStartAngle = 0f
    private var rulerStartCx = 0f
    private var rulerStartCy = 0f

    /**
     * Un dedo: manipula la selección si empieza sobre ella; mueve la lupa si empieza en su
     * ventana o en su recuadro; si no, deslizar en horizontal pasa de hoja.
     * Dos dedos sobre la regla: la mueven y rotan. Otros gestos de varios dedos se ignoran.
     */
    override fun onFinger(event: MotionEvent) {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val x = event.x
                val y = event.y
                velocity?.recycle()
                velocity = VelocityTracker.obtain().also { it.addMovement(event) }
                inputToPage.set(viewport.screenToPage)
                inputToPage.invert(pageToInput)
                fingerLastX = x
                fingerLastY = y
                fingerAction = when {
                    cropping != null -> { startCropRect(x, y); FingerAction.CROP }
                    beginManipulation(x, y) -> FingerAction.MANIPULATE
                    magnifier.active && magnifier.window.contains(x, y) -> FingerAction.LENS_PAN
                    magnifier.active && lensSourceOnScreen().contains(x, y) -> FingerAction.LENS_SOURCE
                    else -> {
                        swipeX = x
                        swipeY = y
                        downTime = event.eventTime
                        // Etapa 28: mantener el dedo sobre un enlace lo edita.
                        linkAt(x, y)?.let { link ->
                            cancelLinkHold()
                            linkHold = Runnable {
                                linkHold = null
                                if (fingerAction == FingerAction.PAN) endViewGesture()
                                fingerAction = FingerAction.NONE
                                performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                                onEditLink?.invoke(link)
                            }.also { postDelayed(it, 550) }
                        }
                        // Con zoom mayor al de ajuste un dedo desplaza; en el de ajuste, pasa de hoja.
                        // Etapa 27: en la hoja continua desplaza siempre (para hoja nueva hay un botón).
                        if (isZoomedIn() || continuous) {
                            beginViewGesture()
                            FingerAction.PAN
                        } else FingerAction.SWIPE
                    }
                }
            }

            MotionEvent.ACTION_POINTER_DOWN -> {
                cancelLinkHold()
                if (fingerAction == FingerAction.MANIPULATE) cancelManipulation()
                val wasViewGesture = fingerAction == FingerAction.PAN
                fingerAction = when {
                    // Arreglo: un tercer dedo (o la palma) ya no corta el pellizco en curso.
                    fingerAction == FingerAction.PINCH -> FingerAction.PINCH
                    event.pointerCount == 2 && rulerUnderFingers(event) -> {
                        if (wasViewGesture) endViewGesture()
                        startRulerGesture(event)
                        FingerAction.RULER
                    }
                    // Dos dedos (fuera de la regla): zoom y desplazamiento a la vez.
                    event.pointerCount == 2 && fingerAction != FingerAction.CROP &&
                        fingerAction != FingerAction.LENS_PAN && fingerAction != FingerAction.LENS_SOURCE -> {
                        if (!wasViewGesture) beginViewGesture()
                        startPinch(event)
                        // Modo dedo: deslizar con dos dedos en el zoom de ajuste pasa de hoja.
                        twoFingerSwipeX = (event.getX(0) + event.getX(1)) / 2
                        twoFingerSwipeY = (event.getY(0) + event.getY(1)) / 2
                        twoFingerAtFit = !isZoomedIn() && !continuous
                        FingerAction.PINCH
                    }
                    else -> {
                        if (wasViewGesture) endViewGesture()
                        FingerAction.NONE
                    }
                }
            }

            MotionEvent.ACTION_MOVE -> {
                velocity?.addMovement(event)
                if (linkHold != null && hypot(event.x - swipeX, event.y - swipeY) > 12f * density) cancelLinkHold()
                when (fingerAction) {
                    FingerAction.SWIPE -> {
                        // Arreglo: en el zoom de ajuste un dedo solo pasaba de hoja, y en horizontal
                        // no se podía bajar por la hoja (se ve menos de la mitad). Ahora, si el
                        // dedo va claramente en vertical, desplaza; en horizontal sigue pasando de hoja.
                        val dx = event.x - swipeX
                        val dy = event.y - swipeY
                        if (abs(dy) > touchSlop && abs(dy) > 1.2f * abs(dx) && canScrollVertically()) {
                            cancelLinkHold()
                            beginViewGesture()
                            fingerAction = FingerAction.PAN
                            updateViewGesture(viewport.scale, viewport.tx, viewport.ty + event.y - fingerLastY)
                        }
                    }
                    FingerAction.MANIPULATE -> updateManipulation(event.x, event.y)
                    FingerAction.PAN -> updateViewGesture(
                        viewport.scale, viewport.tx + event.x - fingerLastX, viewport.ty + event.y - fingerLastY,
                    )
                    FingerAction.PINCH -> if (event.pointerCount >= 2) updatePinch(event)
                    FingerAction.LENS_PAN -> {
                        // Arrastrar el contenido de la ventana: la zona se mueve al revés y más lento.
                        magnifier.moveSource(-(event.x - fingerLastX) / magnifier.zoom, -(event.y - fingerLastY) / magnifier.zoom)
                        committed.invalidateDecorations()
                    }
                    FingerAction.LENS_SOURCE -> {
                        // El dedo se mueve en pantalla; la zona, en la hoja (depende del zoom).
                        magnifier.moveSource((event.x - fingerLastX) / viewport.scale, (event.y - fingerLastY) / viewport.scale)
                        committed.invalidateDecorations()
                    }
                    FingerAction.RULER -> if (event.pointerCount >= 2) updateRulerGesture(event)
                    FingerAction.CROP -> updateCropRect(event.x, event.y)
                    else -> Unit
                }
                fingerLastX = event.x
                fingerLastY = event.y
            }

            MotionEvent.ACTION_POINTER_UP -> when (fingerAction) {
                FingerAction.RULER -> fingerAction = FingerAction.NONE
                FingerAction.PINCH -> pinchFingerUp(event)
                else -> Unit
            }

            MotionEvent.ACTION_CANCEL -> {
                velocity?.recycle()
                velocity = null
                if (fingerAction == FingerAction.MANIPULATE) cancelManipulation()
                if (fingerAction == FingerAction.PAN || fingerAction == FingerAction.PINCH) endViewGesture()
                fingerAction = FingerAction.NONE
            }

            MotionEvent.ACTION_UP -> {
                cancelLinkHold()
                when (fingerAction) {
                    FingerAction.MANIPULATE -> {
                        updateManipulation(event.x, event.y)
                        endManipulation()
                    }
                    FingerAction.SWIPE, FingerAction.PAN -> {
                        if (fingerAction == FingerAction.PAN) {
                            velocity?.addMovement(event)
                            // Inercia: si el dedo iba rápido, la hoja sigue deslizándose y frena sola.
                            if (!startFling(event.getPointerId(event.actionIndex))) endViewGesture()
                        }
                        val dx = event.x - swipeX
                        val dy = event.y - swipeY
                        val isTap = hypot(dx, dy) < 12f * density && event.eventTime - downTime < 300
                        when {
                            fingerAction == FingerAction.SWIPE && abs(dx) > minSwipe && abs(dx) > 1.5f * abs(dy) ->
                                onSwipe?.invoke(dx < 0)
                            isTap -> onFingerTap(event.x, event.y, event.eventTime)
                        }
                    }
                    FingerAction.CROP -> finishCropRect(event.x, event.y)
                    else -> Unit
                }
                fingerAction = FingerAction.NONE
                velocity?.recycle()
                velocity = null
            }
        }
    }

    /**
     * Se levanta un dedo del pellizco. Arreglo: antes el gesto terminaba ahí y el dedo que quedaba
     * no hacía nada hasta soltarlo. Ahora, con 3 dedos sigue el pellizco con los otros dos; con
     * uno, sigue como desplazamiento (si hay zoom o es hoja continua).
     */
    private fun pinchFingerUp(event: MotionEvent) {
        if (event.pointerCount > 2) {
            startPinch(event, skipIndex = event.actionIndex)
            return
        }
        // Modo dedo: deslizar con dos dedos en el zoom de ajuste pasa de hoja.
        if (fingerMode && twoFingerAtFit && event.pointerCount >= 2) {
            val dx = (event.getX(0) + event.getX(1)) / 2 - twoFingerSwipeX
            val dy = (event.getY(0) + event.getY(1)) / 2 - twoFingerSwipeY
            if (abs(dx) > minSwipe && abs(dx) > 1.5f * abs(dy)) {
                endViewGesture()
                fingerAction = FingerAction.NONE
                resetToFit()
                onSwipe?.invoke(dx < 0)
                return
            }
        }
        if (event.pointerCount == 2 && (isZoomedIn() || continuous || canScrollVertically())) {
            val rest = if (event.actionIndex == 0) 1 else 0
            fingerLastX = event.getX(rest)
            fingerLastY = event.getY(rest)
            fingerAction = FingerAction.PAN
            return
        }
        endViewGesture()
        fingerAction = FingerAction.NONE
    }

    /** La hoja es más alta que la vista: hay hacia dónde desplazar en vertical. */
    private fun canScrollVertically(): Boolean = pageHeight * viewport.scale > height + 1f

    // ---- Inercia (fling) -------------------------------------------------------------------------

    private val scroller = OverScroller(context)
    private var flinging = false
    private val flingStep = object : Runnable {
        override fun run() {
            if (!flinging) return
            if (scroller.computeScrollOffset()) {
                updateViewGesture(viewport.scale, scroller.currX.toFloat(), scroller.currY.toFloat())
            }
            if (scroller.isFinished) {
                flinging = false
                endViewGesture()
            } else {
                postOnAnimation(this)
            }
        }
    }

    /** Empieza la inercia con la velocidad del dedo [pointerId]; false si iba lento. */
    private fun startFling(pointerId: Int): Boolean {
        val tracker = velocity ?: return false
        val config = ViewConfiguration.get(context)
        tracker.computeCurrentVelocity(1000, config.scaledMaximumFlingVelocity.toFloat())
        val vx = tracker.getXVelocity(pointerId)
        val vy = tracker.getYVelocity(pointerId)
        if (hypot(vx, vy) < config.scaledMinimumFlingVelocity * 4f) return false
        val pw = PageSize.WIDTH * viewport.scale
        val ph = pageHeight * viewport.scale
        val minX = if (pw > width) (width - pw).toInt() else viewport.tx.toInt()
        val minY = if (ph > height) (height - ph).toInt() else viewport.ty.toInt()
        scroller.fling(
            viewport.tx.toInt(), viewport.ty.toInt(), vx.toInt(), vy.toInt(),
            minX, if (pw > width) 0 else viewport.tx.toInt(),
            minY, if (ph > height) 0 else viewport.ty.toInt(),
        )
        flinging = true
        postOnAnimation(flingStep)
        return true
    }

    /** Frena la inercia (toque nuevo, cambio de hoja, giro): la hoja queda donde está, nítida. */
    private fun stopFling() {
        if (!flinging) return
        flinging = false
        scroller.forceFinished(true)
        removeCallbacks(flingStep)
        endViewGesture()
    }

    private fun lensSourceOnScreen(): RectF {
        val r = magnifier.source(RectF())
        viewport.pageToScreen.mapRect(r)
        return r
    }

    /** Al menos uno de los dos dedos toca la regla (o está pegado a ella). */
    private fun rulerUnderFingers(event: MotionEvent): Boolean {
        if (!ruler.visible) return false
        for (i in 0 until event.pointerCount) {
            val p = toScreenPage(event.getX(i), event.getY(i))
            if (ruler.edgeNear(p[0], p[1]) != 0) return true
        }
        return false
    }

    private fun startRulerGesture(event: MotionEvent) {
        val a = toScreenPage(event.getX(0), event.getY(0))
        val b = toScreenPage(event.getX(1), event.getY(1))
        rulerStartMidX = (a[0] + b[0]) / 2
        rulerStartMidY = (a[1] + b[1]) / 2
        rulerStartFingerAngle = atan2(b[1] - a[1], b[0] - a[0])
        rulerStartAngle = ruler.angleDeg
        rulerStartCx = ruler.cx
        rulerStartCy = ruler.cy
    }

    private fun updateRulerGesture(event: MotionEvent) {
        val a = toScreenPage(event.getX(0), event.getY(0))
        val b = toScreenPage(event.getX(1), event.getY(1))
        ruler.cx = rulerStartCx + (a[0] + b[0]) / 2 - rulerStartMidX
        ruler.cy = rulerStartCy + (a[1] + b[1]) / 2 - rulerStartMidY
        val turn = atan2(b[1] - a[1], b[0] - a[0]) - rulerStartFingerAngle
        ruler.setAngle(rulerStartAngle + Math.toDegrees(turn.toDouble()).toFloat())
        overlay.invalidate()
    }

    // ---- Lápiz -------------------------------------------------------------------------------

    private enum class StylusAction { NONE, INK, AUTOSHAPE, RULER_INK, ERASE, LASSO, MANIPULATE, SHAPE, LASER, TAPE, TAG, CROP, TEXT, DONE }

    private var stylusAction = StylusAction.NONE

    override fun onStylus(event: MotionEvent) {
        val index = event.actionIndex
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                if (strokePointerId != -1 || !isStylusPointer(event, index)) return
                // Cada muestra del lápiz llega al instante, sin esperar al siguiente cuadro.
                requestUnbufferedDispatch(event)
                strokePointerId = event.getPointerId(index)
                val eraserEnd = event.getToolType(index) == MotionEvent.TOOL_TYPE_ERASER
                val x = event.getX(index)
                val y = event.getY(index)
                val inLens = chooseInputSpace(x, y)
                val current = tool
                stylusDownTime = event.eventTime
                stylusDownX = x
                stylusDownY = y
                // Etapa 22: tocar fuera del cuadro que se edita lo termina (y ese toque no hace nada más).
                if (textEditor.active) {
                    finishTextEdit()
                    stylusAction = StylusAction.DONE
                    return
                }
                // Etapa 29a: en una capa oculta o bloqueada no se dibuja ni se escribe.
                if (activeLayerBlocked && !eraserEnd && !inLens &&
                    (current is Tool.Pen || current is Tool.Shape || current is Tool.Tape || current is Tool.Text)
                ) {
                    onBlocked?.invoke()
                    stylusAction = StylusAction.DONE
                    return
                }
                // Doble toque con el lápiz sobre un cuadro de texto: se vuelve a editar.
                if (!inLens && !eraserEnd && stylusDoubleTapOnBox(x, y, event.eventTime)) {
                    stylusAction = StylusAction.DONE
                    return
                }
                stylusAction = when {
                    cropping != null && !inLens -> { startCropRect(x, y); StylusAction.CROP }
                    eraserEnd -> { clearSelection(); startErasing(EraserMode.STROKE, x, y); StylusAction.ERASE }
                    current is Tool.Laser -> { overlay.laserStart(x, y, current.color); StylusAction.LASER }
                    current is Tool.Eraser -> { startErasing(current.mode, x, y); StylusAction.ERASE }
                    current is Tool.Lasso ->
                        if (!inLens && beginManipulation(x, y)) StylusAction.MANIPULATE
                        else { clearSelection(); startLasso(current.mode, x, y); StylusAction.LASSO }
                    current is Tool.Shape -> { startShape(x, y); StylusAction.SHAPE }
                    current is Tool.Tape -> { startTape(x, y); StylusAction.TAPE }
                    current is Tool.Tag -> { startCropRect(x, y); StylusAction.TAG }
                    current is Tool.Text -> if (inLens) StylusAction.DONE else { startCropRect(x, y); StylusAction.TEXT }
                    current is Tool.Pen -> {
                        val p = toPage(x, y)
                        val edge = if (inLens) 0 else ruler.edgeNear(p[0], p[1])
                        if (edge != 0) { startRulerInk(current, event, index, edge); StylusAction.RULER_INK }
                        else { startInk(current, event, x, y); StylusAction.INK }
                    }
                    else -> StylusAction.NONE
                }
            }

            MotionEvent.ACTION_MOVE -> {
                if (strokePointerId == -1) return
                val i = event.findPointerIndex(strokePointerId)
                if (i < 0) return
                when (stylusAction) {
                    StylusAction.INK -> continueInk(event, i)
                    StylusAction.AUTOSHAPE -> adjustAutoShape(event.getX(i), event.getY(i))
                    StylusAction.RULER_INK -> continueRulerInk(event, i)
                    StylusAction.ERASE -> continueErasing(event)
                    StylusAction.LASSO -> continueLasso(event, i)
                    StylusAction.MANIPULATE -> updateManipulation(event.getX(i), event.getY(i))
                    StylusAction.SHAPE -> updateShape(event.getX(i), event.getY(i))
                    StylusAction.TAPE -> updateTape(event.getX(i), event.getY(i))
                    StylusAction.TAG, StylusAction.CROP -> updateCropRect(event.getX(i), event.getY(i))
                    StylusAction.TEXT -> if (hypot(event.getX(i) - stylusDownX, event.getY(i) - stylusDownY) > 12f * density) {
                        updateCropRect(event.getX(i), event.getY(i))
                    }
                    StylusAction.LASER -> {
                        for (h in 0 until event.historySize) overlay.laserTo(event.getHistoricalX(i, h), event.getHistoricalY(i, h))
                        overlay.laserTo(event.getX(i), event.getY(i))
                    }
                    StylusAction.NONE, StylusAction.DONE -> Unit
                }
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                if (event.getPointerId(index) != strokePointerId) return
                when (stylusAction) {
                    StylusAction.INK -> {
                        cancelHold()
                        strokeId?.let {
                            if (curvedInk) {
                                recordInkPoint(event.getX(index), event.getY(index), event.getPressure(index),
                                    event.eventTime, event.getAxisValue(MotionEvent.AXIS_TILT, index))
                                inProgress.finishStroke(handInput, it)
                            } else {
                                inProgress.finishStroke(event, strokePointerId, it)
                            }
                        }
                        strokeId = null
                    }
                    StylusAction.AUTOSHAPE -> finishAutoShape(event.getX(index), event.getY(index))
                    StylusAction.RULER_INK -> finishRulerInk(event, index)
                    StylusAction.ERASE -> {
                        continueErasing(event)
                        finishErasing()
                    }
                    StylusAction.LASSO -> finishLasso()
                    StylusAction.MANIPULATE -> {
                        updateManipulation(event.getX(index), event.getY(index))
                        endManipulation()
                    }
                    StylusAction.SHAPE -> finishShape(event.getX(index), event.getY(index))
                    StylusAction.TAPE -> finishTape(event.getX(index), event.getY(index))
                    StylusAction.TAG -> finishTagRect(event.getX(index), event.getY(index))
                    StylusAction.CROP -> finishCropRect(event.getX(index), event.getY(index))
                    StylusAction.TEXT -> finishTextTap(event.getX(index), event.getY(index))
                    StylusAction.LASER -> overlay.laserEnd()
                    StylusAction.NONE, StylusAction.DONE -> Unit
                }
                rememberStylusTap(event)
                stylusAction = StylusAction.NONE
                strokePointerId = -1
            }

            MotionEvent.ACTION_CANCEL -> onStylusCanceled(event)
        }
    }

    override fun onStylusCanceled(event: MotionEvent) {
        cancelHold()
        strokeId?.let {
            inProgress.cancelStroke(it, event)
            trueColorOfStroke.remove(it)
            penOfStroke.remove(it)
        }
        strokeId = null
        when (stylusAction) {
            // Lo borrado en este gesto ya se vio; se confirma igual para no perder coherencia.
            StylusAction.ERASE -> finishErasing()
            StylusAction.LASSO -> overlay.setLasso(null)
            StylusAction.MANIPULATE -> cancelManipulation()
            StylusAction.SHAPE, StylusAction.AUTOSHAPE -> overlay.setShapePreview(null, 0, 0f)
            StylusAction.LASER -> overlay.laserEnd()
            StylusAction.TAPE -> overlay.setTapePreview(null)
            StylusAction.TAG, StylusAction.CROP, StylusAction.TEXT -> overlay.setLasso(null)
            else -> Unit
        }
        stylusAction = StylusAction.NONE
        strokePointerId = -1
    }

    private fun isStylusPointer(event: MotionEvent, index: Int): Boolean {
        val type = event.getToolType(index)
        return type == MotionEvent.TOOL_TYPE_STYLUS || type == MotionEvent.TOOL_TYPE_ERASER ||
            (fingerMode && type == MotionEvent.TOOL_TYPE_FINGER)
    }

    // ---- Tinta -------------------------------------------------------------------------------

    /** Píxeles por mm de esta pantalla (DisplayMetrics.xdpi). */
    private val pxPerMm = PenWidth.pxPerMm(resources.displayMetrics)

    /**
     * Etapa 36: escala de referencia para el grosor, fija en este equipo: la del zoom de ajuste con
     * la hoja a lo ancho del lado largo de la pantalla (en la Tab M11, horizontal = 1). Antes se
     * usaba el ancho de la vista, y el mismo grosor guardaba trazos 1.6 veces más gruesos en
     * vertical o más gruesos con el material al lado abierto.
     */
    private val penReferenceScale: Float = run {
        val bounds = context.getSystemService(android.view.WindowManager::class.java)?.maximumWindowMetrics?.bounds
        val longSide = bounds?.let { maxOf(it.width(), it.height()) }
            ?: maxOf(resources.displayMetrics.widthPixels, resources.displayMetrics.heightPixels)
        (longSide / PageSize.WIDTH).coerceAtLeast(0.1f)
    }

    /** Grosor de la pluma en unidades de la hoja (igual en horizontal, vertical o pantalla dividida). */
    private fun sizeOf(pen: Tool.Pen): Float = pen.pageSize(pxPerMm, penReferenceScale)

    private fun brushFor(pen: Tool.Pen) = Pens.brush(pen.type, sizeOf(pen), Colors.forPen(pen.type, inkColor))

    /**
     * Pincel del trazo EN CURSO: con la hoja oscura, en el color con que se ve (si no, la tinta
     * negra sería invisible mientras se escribe). Al terminar se guarda con el color de verdad
     * ([trueColorOfStroke]).
     */
    private fun liveBrushFor(pen: Tool.Pen): androidx.ink.brush.Brush {
        val brush = brushFor(pen)
        if (!committed.isDark) return brush
        val shown = Colors.onDarkPaper(brush.colorIntArgb)
        return if (shown == brush.colorIntArgb) brush else brush.copyWithColorIntArgb(shown)
    }

    /** Color real de cada trazo en curso que se dibuja con otro color (hoja oscura). */
    private val trueColorOfStroke = HashMap<InProgressStrokeId, Int>()

    /** El trazo terminado, con su color de verdad (deshace el cambio de [liveBrushFor]). */
    private fun storedStroke(id: InProgressStrokeId, stroke: Stroke): Stroke {
        val color = trueColorOfStroke.remove(id) ?: return stroke
        if (color == stroke.brush.colorIntArgb) return stroke
        return runCatching { stroke.copy(stroke.brush.copyWithColorIntArgb(color)) }.getOrDefault(stroke)
    }

    /**
     * El trazo en curso tal como entra (hoja, tiempo, presión, inclinación), para la autoforma:
     * sus puntos se usan para reconocer la figura y, al convertirla, el trazo a mano se guarda
     * igual que si se hubiera soltado el lápiz, para que deshacer lo devuelva.
     */
    private val strokePoints = ArrayList<Float>()
    private var handInputs = MutableStrokeInputBatch()
    private val handInput = StrokeInput()
    private var handDownTime = 0L
    private var lastHandTime = -1L
    private var pressureSum = 0f
    private var currentPen: Tool.Pen? = null

    /** Curva del trazo en curso (la de [pressureCurve] al apoyar el lápiz). */
    private var strokeCurve = PressureCurve.NORMAL

    /** El trazo en curso le pasa a androidx.ink los puntos ya convertidos (curva ≠ normal). */
    private var curvedInk = false
    private val predictionInput = StrokeInput()

    private fun startInk(pen: Tool.Pen, event: MotionEvent, x: Float, y: Float) {
        predictor.record(event)
        val live = liveBrushFor(pen)
        strokePoints.clear()
        handInputs = MutableStrokeInputBatch()
        handDownTime = event.eventTime
        lastHandTime = -1L
        pressureSum = 0f
        val idx = event.actionIndex
        // Etapa 47: la curva solo se aplica al lápiz (en modo dedo la presión no significa nada).
        strokeCurve = if (event.getToolType(idx) == MotionEvent.TOOL_TYPE_FINGER) PressureCurve.NORMAL else pressureCurve
        curvedInk = strokeCurve != PressureCurve.NORMAL
        recordInkPoint(x, y, event.getPressure(idx), event.eventTime, event.getAxisValue(MotionEvent.AXIS_TILT, idx))
        val id = if (curvedInk) {
            // Los puntos van en coordenadas de la hoja; pageToInput los lleva a la pantalla (o la lupa).
            inProgress.startStroke(handInput, live, Matrix(pageToInput))
        } else {
            inProgress.startStroke(event, strokePointerId, live, inputToPage)
        }
        penOfStroke[id] = pen.type
        brushFor(pen).colorIntArgb.let { if (it != live.colorIntArgb) trueColorOfStroke[id] = it }
        strokeId = id
        currentPen = pen
        armHold(x, y)
    }

    private fun continueInk(event: MotionEvent, i: Int) {
        val id = strokeId ?: return
        predictor.record(event)
        val predicted = predictor.predict()
        val batch = if (curvedInk) MutableStrokeInputBatch() else null
        try {
            if (batch == null) inProgress.addToStroke(event, strokePointerId, id, predicted)
            for (h in 0 until event.historySize) {
                recordInkPoint(
                    event.getHistoricalX(i, h), event.getHistoricalY(i, h), event.getHistoricalPressure(i, h),
                    event.getHistoricalEventTime(h), event.getHistoricalAxisValue(MotionEvent.AXIS_TILT, i, h),
                )
                batch?.let { runCatching { it.add(handInput) } }
            }
            recordInkPoint(event.getX(i), event.getY(i), event.getPressure(i), event.eventTime, event.getAxisValue(MotionEvent.AXIS_TILT, i))
            if (batch != null) {
                runCatching { batch.add(handInput) }
                inProgress.addToStroke(batch, id, predictionBatch(predicted))
            }
        } finally {
            predicted?.recycle()
        }
        val x = event.getX(i)
        val y = event.getY(i)
        // Si el lápiz se movió más de HOLD_SLOP_PX, vuelve a contar la espera desde cero.
        if (hypot(x - holdX, y - holdY) > HOLD_SLOP_PX) armHold(x, y)
    }

    /**
     * Etapa 47: la predicción (unos ms por delante, para que el trazo no se atrase) también con
     * la curva. Si algo no cuadra, se sigue sin predicción.
     */
    private fun predictionBatch(predicted: MotionEvent?): MutableStrokeInputBatch {
        val out = MutableStrokeInputBatch()
        val e = predicted ?: return out
        val i = e.findPointerIndex(strokePointerId).takeIf { it >= 0 } ?: return out
        runCatching {
            var last = lastHandTime.coerceAtLeast(0L)
            for (h in 0..e.historySize) {
                val now = h == e.historySize
                val x = if (now) e.getX(i) else e.getHistoricalX(i, h)
                val y = if (now) e.getY(i) else e.getHistoricalY(i, h)
                val pr = if (now) e.getPressure(i) else e.getHistoricalPressure(i, h)
                val t = if (now) e.eventTime else e.getHistoricalEventTime(h)
                val tilt = if (now) e.getAxisValue(MotionEvent.AXIS_TILT, i) else e.getHistoricalAxisValue(MotionEvent.AXIS_TILT, i, h)
                val p = toPage(x, y)
                last = (t - handDownTime).coerceAtLeast(last)
                predictionInput.update(
                    x = p[0],
                    y = p[1],
                    elapsedTimeMillis = last,
                    toolType = InputToolType.STYLUS,
                    pressure = strokeCurve.apply(pr).coerceIn(0f, 1f),
                    tiltRadians = tilt.coerceIn(0f, (PI / 2).toFloat()),
                )
                out.add(predictionInput)
            }
        }.onFailure { out.clear() }
        return out
    }

    private fun recordInkPoint(x: Float, y: Float, rawPressure: Float, time: Long, tilt: Float) {
        // Etapa 47: lo que se ve, lo que se guarda y la autoforma usan la presión con la curva.
        val pressure = strokeCurve.apply(rawPressure)
        val p = toPage(x, y)
        strokePoints += p[0]
        strokePoints += p[1]
        pressureSum += pressure
        val elapsed = (time - handDownTime).coerceAtLeast(lastHandTime.coerceAtLeast(0L))
        lastHandTime = elapsed
        handInput.update(
            x = p[0],
            y = p[1],
            elapsedTimeMillis = elapsed,
            toolType = InputToolType.STYLUS,
            pressure = pressure.coerceIn(0f, 1f),
            tiltRadians = tilt.coerceIn(0f, (PI / 2).toFloat()),
        )
        runCatching { handInputs.add(handInput) }
    }

    // Autoforma: lápiz APOYADO y quieto HOLD_MS → figura perfecta (solo plumas, no resaltador).
    private var holdX = 0f
    private var holdY = 0f
    private val holdRunnable = Runnable { onHold() }

    private fun armHold(x: Float, y: Float) {
        holdX = x
        holdY = y
        removeCallbacks(holdRunnable)
        postDelayed(holdRunnable, HOLD_MS)
    }

    private fun cancelHold() = removeCallbacks(holdRunnable)

    private var autoResult: AutoShape.Result? = null
    private var autoHoldX = 0f
    private var autoHoldY = 0f
    private var autoOutline: FloatArray? = null

    private fun onHold() {
        if (stylusAction != StylusAction.INK) return
        val id = strokeId ?: return
        val pen = currentPen ?: return
        if (pen.type.isHighlighter) return
        // Si no está seguro, no hace nada: el trazo sigue como lo dibujaste.
        val result = AutoShape.recognize(strokePoints.toFloatArray()) ?: return
        // El trazo a mano se deja de mostrar; la figura se ve como vista previa mientras el lápiz
        // sigue apoyado (se puede ajustar el tamaño) y se guarda al soltar.
        inProgress.cancelStroke(id, null)
        trueColorOfStroke.remove(id)
        penOfStroke.remove(id)
        strokeId = null
        autoResult = result
        val hold = toPage(holdX, holdY)
        autoHoldX = hold[0]
        autoHoldY = hold[1]
        stylusAction = StylusAction.AUTOSHAPE
        showAutoPreview(result.outline)
        overlay.flashShape()
        performHapticFeedback(HapticFeedbackConstants.CONFIRM)
    }

    private fun showAutoPreview(outline: FloatArray) {
        val pen = currentPen ?: return
        autoOutline = outline
        val pts = outline.copyOf()
        pageToInput.mapPoints(pts)
        val path = Path()
        path.moveTo(pts[0], pts[1])
        for (k in 1 until pts.size / 2) path.lineTo(pts[2 * k], pts[2 * k + 1])
        overlay.setShapePreview(path, Colors.forPen(pen.type, inkColor), sizeOf(pen) * pageToInput.mapRadius(1f))
    }

    private fun adjustAutoShape(x: Float, y: Float) {
        val result = autoResult ?: return
        val p = toPage(x, y)
        showAutoPreview(AutoShape.adjusted(result, autoHoldX, autoHoldY, p[0], p[1]))
    }

    /**
     * Al soltar: se guarda primero el trazo a mano y enseguida se reemplaza por la figura, en dos
     * pasos de deshacer. Deshacer una vez devuelve el trazo a mano.
     */
    private fun finishAutoShape(x: Float, y: Float) {
        adjustAutoShape(x, y)
        overlay.setShapePreview(null, 0, 0f)
        val doc = document ?: return
        val pen = currentPen ?: return
        val outline = autoOutline ?: return
        autoResult = null
        val brush = brushFor(pen)
        val pressure = pressureSum / (strokePoints.size / 2).coerceAtLeast(1)
        val hand = runCatching { InkItem(doc.newId(), doc.nextZ(), pen.type, Stroke(brush, handInputs)) }.getOrNull()
        val shape = Shapes.toStroke(outline, brush, pressure)
        if (hand != null) {
            doc.commit(Change(emptyList(), listOf(hand)))
            doc.commit(Change(listOf(hand), listOf(InkItem(doc.newId(), hand.z, pen.type, shape, shape = true))))
        } else {
            doc.commit(Change(emptyList(), listOf(InkItem(doc.newId(), doc.nextZ(), pen.type, shape, shape = true))))
        }
    }

    /** androidx.ink entrega los trazos terminados: pasan a la hoja y se guardan. */
    private fun onInkFinished(strokes: Map<InProgressStrokeId, Stroke>) {
        val doc = document
        if (doc == null) {
            // Etapa 36: la hoja todavía carga. El trazo queda a la vista y entra al llegar la hoja.
            waitingInk.putAll(strokes)
            return
        }
        run {
            for ((id, stroke) in strokes) {
                val pen = penOfStroke.remove(id) ?: PenType.BALLPOINT
                val item = InkItem(doc.newId(), doc.nextZ(), pen, storedStroke(id, stroke))
                if (isLateDot(item)) continue
                appendingInk = item
                try {
                    doc.commit(Change(removed = emptyList(), added = listOf(item)))
                } finally {
                    appendingInk = null
                }
                // Un punto (un toque): si resulta ser el primero de un doble toque, se quita.
                val b = item.bounds
                lastDotId = if (b != null && maxOf(b.xMax - b.xMin, b.yMax - b.yMin) * viewport.scale < 24f * density) item.id else -1
            }
        }
        // En el mismo cuadro: la capa de trazos terminados ya los dibuja, así que no parpadean.
        inProgress.removeFinishedStrokes(strokes.keys)
    }

    // ---- Cuadro de texto (Etapa 22) -----------------------------------------------------------

    private var stylusDownTime = 0L
    private var stylusDownX = 0f
    private var stylusDownY = 0f
    private var lastStylusTapTime = 0L
    private var lastStylusTapX = 0f
    private var lastStylusTapY = 0f
    private var lastDotId = -1L
    private var discardDotNear: FloatArray? = null
    private var discardDotUntil = 0L

    /** ¿Es [item] el punto del primer toque de un doble toque, que llegó tarde? */
    private fun isLateDot(item: InkItem): Boolean {
        val p = discardDotNear ?: return false
        if (android.os.SystemClock.uptimeMillis() > discardDotUntil) {
            discardDotNear = null
            return false
        }
        val b = item.bounds ?: return false
        val small = maxOf(b.xMax - b.xMin, b.yMax - b.yMin) * viewport.scale < 24f * density
        val near = hypot((b.xMin + b.xMax) / 2 - p[0], (b.yMin + b.yMax) / 2 - p[1]) * viewport.scale < 30f * density
        if (small && near) discardDotNear = null
        return small && near
    }

    /** Anota si el gesto que termina fue un toque (corto y casi sin moverse). */
    private fun rememberStylusTap(event: MotionEvent) {
        val i = event.actionIndex
        val tap = event.eventTime - stylusDownTime < 300 &&
            hypot(event.getX(i) - stylusDownX, event.getY(i) - stylusDownY) < 12f * density
        if (tap) {
            lastStylusTapTime = event.eventTime
            lastStylusTapX = stylusDownX
            lastStylusTapY = stylusDownY
        } else {
            lastStylusTapTime = 0L
        }
    }

    /** Segundo toque de un doble toque sobre un cuadro: lo abre para editar. */
    private fun stylusDoubleTapOnBox(x: Float, y: Float, time: Long): Boolean {
        if (lastStylusTapTime == 0L || time - lastStylusTapTime > 400 ||
            hypot(x - lastStylusTapX, y - lastStylusTapY) > 30f * density
        ) return false
        val doc = document ?: return false
        val p = toPage(x, y)
        if (doc.textAt(p[0], p[1])?.isBox != true) return false
        lastStylusTapTime = 0L
        // El primer toque con una pluma dejó un punto: se quita. Si ese punto todavía no llegó
        // (androidx.ink lo entrega un instante después), se descarta al llegar.
        if (lastDotId == -1L || !doc.dropLastAdded(lastDotId)) {
            discardDotNear = toPage(lastStylusTapX, lastStylusTapY)
            discardDotUntil = android.os.SystemClock.uptimeMillis() + 800
        }
        lastDotId = -1L
        val box = doc.textAt(p[0], p[1])?.takeIf { it.isBox } ?: return true
        startTextEdit(box)
        return true
    }

    /** Herramienta Texto: un toque crea un cuadro (o abre el que está ahí); arrastrar fija su ancho. */
    private fun finishTextTap(x: Float, y: Float) {
        overlay.setLasso(null)
        val doc = document ?: return
        val dragged = hypot(x - stylusDownX, y - stylusDownY) > 12f * density
        val start = toPage(stylusDownX, stylusDownY)
        if (!dragged) {
            val box = doc.textAt(start[0], start[1])?.takeIf { it.isBox }
            if (box != null) {
                startTextEdit(box)
                return
            }
            startNewText(start[0], start[1] - textStyle.pageSize * 0.6f, null)
        } else {
            val end = toPage(x, y)
            startNewText(minOf(start[0], end[0]), minOf(start[1], end[1]), abs(end[0] - start[0]))
        }
    }

    /** Cuadro nuevo con su esquina de arriba a la izquierda en ([px], [py]) de la hoja. */
    private fun startNewText(px: Float, py: Float, width: Float?) {
        val doc = document ?: return
        clearSelection()
        val style = textStyle
        val w = width?.coerceAtLeast(TextBoxEditor.MIN_WIDTH)
            ?: minOf(PageSize.WIDTH * 0.45f, PageSize.WIDTH - 40f - px).coerceAtLeast(TextBoxEditor.MIN_WIDTH * 2)
        textEditor.start(null, doc.newId(), doc.nextZ(), "", px, py, 0f, w, style, inkColor)
        onTextEditing?.invoke(style)
    }

    /** Abre [item] (un cuadro que ya está en la hoja) para seguir escribiendo. */
    private fun startTextEdit(item: TextItem) {
        clearSelection()
        val rad = Math.toRadians(item.rotation.toDouble())
        val hx = -item.w / 2
        val hy = -item.h / 2
        val ax = item.cx + (hx * kotlin.math.cos(rad) - hy * kotlin.math.sin(rad)).toFloat()
        val ay = item.cy + (hx * kotlin.math.sin(rad) + hy * kotlin.math.cos(rad)).toFloat()
        val style = TextBoxStyle(item.font, TextBoxStyle.ptOf(item.size), item.bold)
        committed.hiddenTextId = item.id
        textEditor.start(item, item.id, item.z, item.text, ax, ay, item.rotation, item.boxWidth, style, item.color)
        onTextEditing?.invoke(style)
    }

    /** Termina la edición: lo escrito pasa a la hoja como un solo paso de deshacer. */
    fun finishTextEdit() {
        if (!::textEditor.isInitialized || !textEditor.active) return
        val change = textEditor.finish()
        committed.hiddenTextId = -1
        if (change != null) document?.commit(change)
        onTextEditing?.invoke(null)
    }

    // ---- Tinta con la regla: cada punto se proyecta sobre el borde --------------------------

    private var rulerEdge = 0
    private var rulerDownTime = 0L
    private val rulerInput = StrokeInput()
    private val projected = FloatArray(2)

    private fun fillRulerInput(x: Float, y: Float, time: Long, pressure: Float, tilt: Float) {
        val p = toPage(x, y)
        ruler.project(p[0], p[1], rulerEdge, projected)
        rulerInput.update(
            x = projected[0],
            y = projected[1],
            elapsedTimeMillis = (time - rulerDownTime).coerceAtLeast(0L),
            toolType = InputToolType.STYLUS,
            pressure = pressureCurve.apply(pressure).coerceIn(0f, 1f),
            tiltRadians = tilt.coerceIn(0f, (PI / 2).toFloat()),
        )
    }

    private fun startRulerInk(pen: Tool.Pen, event: MotionEvent, index: Int, edge: Int) {
        rulerEdge = edge
        rulerDownTime = event.eventTime
        fillRulerInput(event.getX(index), event.getY(index), event.eventTime, event.getPressure(index),
            event.getAxisValue(MotionEvent.AXIS_TILT, index))
        val live = liveBrushFor(pen)
        val id = inProgress.startStroke(rulerInput, live, viewport.pageToScreen)
        brushFor(pen).colorIntArgb.let { if (it != live.colorIntArgb) trueColorOfStroke[id] = it }
        penOfStroke[id] = pen.type
        strokeId = id
    }

    private fun continueRulerInk(event: MotionEvent, i: Int) {
        val id = strokeId ?: return
        val batch = MutableStrokeInputBatch()
        for (h in 0 until event.historySize) {
            fillRulerInput(event.getHistoricalX(i, h), event.getHistoricalY(i, h), event.getHistoricalEventTime(h),
                event.getHistoricalPressure(i, h), event.getHistoricalAxisValue(MotionEvent.AXIS_TILT, i, h))
            batch.add(rulerInput)
        }
        fillRulerInput(event.getX(i), event.getY(i), event.eventTime, event.getPressure(i),
            event.getAxisValue(MotionEvent.AXIS_TILT, i))
        batch.add(rulerInput)
        inProgress.addToStroke(batch, id)
    }

    private fun finishRulerInk(event: MotionEvent, index: Int) {
        val id = strokeId ?: return
        fillRulerInput(event.getX(index), event.getY(index), event.eventTime, event.getPressure(index),
            event.getAxisValue(MotionEvent.AXIS_TILT, index))
        inProgress.finishStroke(rulerInput, id)
        strokeId = null
    }

    // ---- Formas ------------------------------------------------------------------------------

    private var shapeX0 = 0f
    private var shapeY0 = 0f

    private fun currentShapeKind(): ShapeKind = (tool as? Tool.Shape)?.kind ?: ShapeKind.LINE

    private fun startShape(x: Float, y: Float) {
        val p = toPage(x, y)
        shapeX0 = p[0]
        shapeY0 = p[1]
    }

    private fun updateShape(x: Float, y: Float) {
        val p = toPage(x, y)
        val pts = Shapes.outline(currentShapeKind(), shapeX0, shapeY0, p[0], p[1])
        pageToInput.mapPoints(pts)
        val path = Path()
        path.moveTo(pts[0], pts[1])
        for (k in 1 until pts.size / 2) path.lineTo(pts[2 * k], pts[2 * k + 1])
        val scale = hypot(pageToInput.mapRadius(1f), 0f)
        overlay.setShapePreview(path, Colors.forPen(shapePen.type, inkColor), sizeOf(shapePen) * scale)
    }

    private fun finishShape(x: Float, y: Float) {
        overlay.setShapePreview(null, 0, 0f)
        val doc = document ?: return
        val p = toPage(x, y)
        if (hypot(p[0] - shapeX0, p[1] - shapeY0) < 6f) return // un toque no crea nada
        val outline = Shapes.outline(currentShapeKind(), shapeX0, shapeY0, p[0], p[1])
        val stroke = Shapes.toStroke(outline, brushFor(shapePen))
        doc.commit(Change(emptyList(), listOf(InkItem(doc.newId(), doc.nextZ(), shapePen.type, stroke, shape = true))))
    }

    // ---- Borrador ----------------------------------------------------------------------------

    private fun eraserRadius(mode: EraserMode) = when (mode) {
        EraserMode.STROKE -> 10f
        EraserMode.AREA -> 18f
    }

    private fun startErasing(mode: EraserMode, x: Float, y: Float) {
        val doc = document ?: return
        erasing = mode
        val p = toPage(x, y)
        lastX = p[0]
        lastY = p[1]
        doc.beginGesture()
        eraseSegment(lastX, lastY, lastX, lastY)
        committed.showEraser(x, y, eraserRadius(mode))
    }

    private fun continueErasing(event: MotionEvent) {
        val index = event.findPointerIndex(strokePointerId)
        if (index < 0 || erasing == null) return
        val pts = FloatArray(2)
        // Incluye las muestras intermedias del lote para no saltarse trazos al ir rápido.
        for (h in 0..event.historySize) {
            if (h < event.historySize) {
                pts[0] = event.getHistoricalX(index, h)
                pts[1] = event.getHistoricalY(index, h)
            } else {
                pts[0] = event.getX(index)
                pts[1] = event.getY(index)
            }
            inputToPage.mapPoints(pts)
            eraseSegment(lastX, lastY, pts[0], pts[1])
            lastX = pts[0]
            lastY = pts[1]
        }
        committed.showEraser(event.getX(index), event.getY(index), eraserRadius(erasing ?: return))
    }

    private fun eraseSegment(x0: Float, y0: Float, x1: Float, y1: Float) {
        val doc = document ?: return
        val mode = erasing ?: return
        // El círculo se ve siempre igual en pantalla; en la hoja es más chico cuanto más zoom.
        val radius = inputToPage.mapRadius(eraserRadius(mode))
        when (mode) {
            // Etapa 42: solo los trazos de la zona del borrador (antes, todos los de la hoja en cada
            // muestra del lápiz). El margen cubre lo que mira Erasers: radio + grosor del pincel.
            EraserMode.STROKE -> {
                val near = eraserCandidates(doc, x0, y0, x1, y1, radius)
                val hits = Erasers.strokesHit(near, x0, y0, x1, y1, radius)
                if (hits.isNotEmpty()) doc.applyLive(removed = hits, added = emptyList())
            }
            EraserMode.AREA -> {
                val near = eraserCandidates(doc, x0, y0, x1, y1, radius)
                val (removed, added) = Erasers.cut(near, x0, y0, x1, y1, radius, doc::newId)
                if (removed.isNotEmpty()) doc.applyLive(removed, added)
            }
        }
    }

    private fun eraserCandidates(doc: PageDocument, x0: Float, y0: Float, x1: Float, y1: Float, radius: Float): List<InkItem> {
        val pad = radius + doc.maxBrushSize + 1f
        return doc.editableInksNear(minOf(x0, x1) - pad, minOf(y0, y1) - pad, maxOf(x0, x1) + pad, maxOf(y0, y1) + pad)
    }

    private fun finishErasing() {
        if (erasing == null) return
        erasing = null
        committed.showEraser(0f, 0f, 0f)
        document?.endGesture()
    }

    // ---- Lazo --------------------------------------------------------------------------------

    private var lassoMode = LassoMode.FREE
    private val lassoPage = ArrayList<Float>()   // puntos del lazo en la hoja
    private val lassoScreen = Path()
    private var lassoStartX = 0f
    private var lassoStartY = 0f

    private fun startLasso(mode: LassoMode, x: Float, y: Float) {
        lassoMode = mode
        lassoPage.clear()
        lassoScreen.reset()
        lassoStartX = x
        lassoStartY = y
        addLassoPoint(x, y)
    }

    private fun continueLasso(event: MotionEvent, index: Int) {
        if (lassoMode == LassoMode.RECT) {
            val x = event.getX(index)
            val y = event.getY(index)
            lassoScreen.reset()
            lassoScreen.addRect(
                minOf(lassoStartX, x), minOf(lassoStartY, y), maxOf(lassoStartX, x), maxOf(lassoStartY, y),
                Path.Direction.CW,
            )
            lassoPage.clear()
            for ((px, py) in listOf(lassoStartX to lassoStartY, x to lassoStartY, x to y, lassoStartX to y)) {
                val p = toPage(px, py)
                lassoPage += p[0]
                lassoPage += p[1]
            }
        } else {
            for (h in 0 until event.historySize) addLassoPoint(event.getHistoricalX(index, h), event.getHistoricalY(index, h))
            addLassoPoint(event.getX(index), event.getY(index))
        }
        overlay.setLasso(lassoScreen)
    }

    private fun addLassoPoint(x: Float, y: Float) {
        if (lassoScreen.isEmpty) lassoScreen.moveTo(x, y) else lassoScreen.lineTo(x, y)
        val p = toPage(x, y)
        lassoPage += p[0]
        lassoPage += p[1]
    }

    private fun finishLasso() {
        overlay.setLasso(null)
        val doc = document ?: return
        val polygon = lassoPage.toFloatArray()
        val rect = if (lassoMode == LassoMode.RECT && polygon.size >= 8) {
            RectF(minOf(polygon[0], polygon[4]), minOf(polygon[1], polygon[5]),
                maxOf(polygon[0], polygon[4]), maxOf(polygon[1], polygon[5]))
        } else null
        // Un toque (lazo minúsculo) selecciona la foto, sticker o cinta que esté debajo.
        val area = boundsOf(polygon)
        if (area.width() < 12f && area.height() < 12f) {
            val x = polygon[0]
            val y = polygon[1]
            val hit = doc.tapeAt(x, y) ?: doc.textAt(x, y) ?: doc.imageAt(x, y)
            setSelection(listOfNotNull(hit))
            return
        }
        // Etapa 42: solo lo que toca la caja del lazo (Selection hace igual su prueba exacta).
        val near = doc.itemsNear(area.left, area.top, area.right, area.bottom).filter(doc.editable)
        val picked = Selection.select(near, polygon, lassoMode, rect)
        setSelection(picked)
    }

    // ---- Selección: mover, escalar, rotar, copiar, borrar --------------------------------------

    private var selected: List<PageItem> = emptyList()
    private var target = SelectionOverlayView.Target.NONE
    private var startPage = FloatArray(2)
    private var pivot = FloatArray(2)
    private val transform = Matrix()

    /** true mientras la propia selección cambia la hoja (para no soltarla en onChanged). */
    private var changingSelection = false

    private fun setSelection(items: List<PageItem>) {
        selected = items
        refreshSelection(null, menu = true)
    }

    /** Redibuja el recuadro; "Recortar" solo aparece con una sola foto o sticker. */
    private fun refreshSelection(inProgress: Matrix?, menu: Boolean) {
        val canCrop = selected.size == 1 && selected[0] is ImageItem
        // Embellecer: solo si todo lo seleccionado es escritura (sin resaltador, formas ni fotos).
        val canBeautify = selected.isNotEmpty() &&
            selected.all { it is InkItem && !it.pen.isHighlighter && !it.shape }
        overlay.setSelection(
            Selection.bounds(selected), inProgress, menu && selected.isNotEmpty(), crop = canCrop, beautify = canBeautify,
            layer = layers.size > 1,
        )
    }

    fun clearSelection() {
        if (cropping != null) endCrop()
        if (selected.isEmpty() && target == SelectionOverlayView.Target.NONE) {
            overlay.setSelection(null, null, menu = false)
            return
        }
        selected = emptyList()
        target = SelectionOverlayView.Target.NONE
        committed.previewTransform(emptySet(), null)
        overlay.setSelection(null, null, menu = false)
    }

    /** Toque sobre la selección (lápiz o dedo). Devuelve false si no tocó nada de ella. */
    private fun beginManipulation(x: Float, y: Float): Boolean {
        if (selected.isEmpty()) return false
        val hit = overlay.hitTest(x, y)
        when (hit) {
            SelectionOverlayView.Target.NONE -> return false
            SelectionOverlayView.Target.COPY, SelectionOverlayView.Target.DUPLICATE,
            SelectionOverlayView.Target.LINK, SelectionOverlayView.Target.LAYER, SelectionOverlayView.Target.DELETE,
            SelectionOverlayView.Target.CROP, SelectionOverlayView.Target.BEAUTIFY -> {
                // Se ejecuta al soltar; si se mantiene presionado, solo se ve su nombre.
                pendingMenu = hit
                menuLongPressed = false
                postDelayed(menuTooltip, 500)
                return true
            }
            else -> Unit
        }
        target = hit
        inputToPage.set(viewport.screenToPage)
        inputToPage.invert(pageToInput)
        startPage = toPage(x, y)
        pivot = when (hit) {
            SelectionOverlayView.Target.ROTATE -> overlay.boxCenter()
            SelectionOverlayView.Target.SCALE -> overlay.boxAnchor()
            else -> null
        } ?: startPage
        transform.reset()
        return true
    }

    private fun updateManipulation(x: Float, y: Float) {
        if (target == SelectionOverlayView.Target.NONE || selected.isEmpty()) return
        val p = toPage(x, y)
        transform.reset()
        when (target) {
            SelectionOverlayView.Target.MOVE -> transform.setTranslate(p[0] - startPage[0], p[1] - startPage[1])
            SelectionOverlayView.Target.SCALE -> {
                val d0 = hypot(startPage[0] - pivot[0], startPage[1] - pivot[1]).coerceAtLeast(1f)
                val d1 = hypot(p[0] - pivot[0], p[1] - pivot[1])
                val s = (d1 / d0).coerceIn(0.1f, 10f)
                transform.setScale(s, s, pivot[0], pivot[1])
            }
            SelectionOverlayView.Target.ROTATE -> {
                val a0 = atan2(startPage[1] - pivot[1], startPage[0] - pivot[0])
                val a1 = atan2(p[1] - pivot[1], p[0] - pivot[0])
                transform.setRotate(Math.toDegrees((a1 - a0).toDouble()).toFloat(), pivot[0], pivot[1])
            }
            else -> return
        }
        // Vista previa: se dibuja con la matriz; los trazos de verdad se recalculan al soltar.
        committed.previewTransform(selected.mapTo(HashSet()) { it.id }, transform)
        refreshSelection(transform, menu = false)
    }

    /** Botón del menú tocado, a la espera de soltar. */
    private var pendingMenu: SelectionOverlayView.Target? = null
    private var menuLongPressed = false
    private val menuTooltip = Runnable {
        menuLongPressed = true
        overlay.showTooltip(pendingMenu)
    }

    /** Si había un botón del menú presionado, lo resuelve (y devuelve true). */
    private fun releaseMenu(perform: Boolean): Boolean {
        val menu = pendingMenu ?: return false
        pendingMenu = null
        removeCallbacks(menuTooltip)
        overlay.showTooltip(null)
        if (perform && !menuLongPressed) {
            when (menu) {
                SelectionOverlayView.Target.COPY -> onCopy?.invoke(selected.toList())
                SelectionOverlayView.Target.DUPLICATE -> duplicateSelection()
                SelectionOverlayView.Target.LINK -> Selection.bounds(selected)?.let { zone ->
                    clearSelection()
                    onLinkZone?.invoke(zone)
                }
                SelectionOverlayView.Target.LAYER -> selected.toList().takeIf { it.isNotEmpty() }?.let { items ->
                    clearSelection()
                    onMoveToLayer?.invoke(items)
                }
                SelectionOverlayView.Target.DELETE -> deleteSelection()
                SelectionOverlayView.Target.CROP -> beginCrop()
                SelectionOverlayView.Target.BEAUTIFY -> beautifySelection()
                else -> Unit
            }
        }
        return true
    }

    /** ✨ Letra bonita sobre la escritura seleccionada. Devuelve false si no hay escritura. */
    fun beautifySelection(): Boolean {
        val strokes = selected.filterIsInstance<InkItem>().filter { !it.pen.isHighlighter && !it.shape }
        if (strokes.isEmpty() || strokes.size != selected.size) return false
        val area = Selection.bounds(strokes) ?: return false
        onBeautify?.invoke(strokes, area)
        return true
    }

    private fun endManipulation() {
        if (releaseMenu(perform = true)) return
        val doc = document
        val moved = target != SelectionOverlayView.Target.NONE && !transform.isIdentity
        target = SelectionOverlayView.Target.NONE
        if (doc == null || !moved) {
            committed.previewTransform(emptySet(), null)
            refreshSelection(null, menu = true)
            return
        }
        val baked = Selection.bake(selected, transform)
        changingSelection = true
        // Mismos ids: deshacer devuelve los trazos originales a su lugar.
        doc.commit(Change(removed = selected, added = baked))
        changingSelection = false
        committed.previewTransform(emptySet(), null)
        setSelection(baked)
    }

    private fun cancelManipulation() {
        releaseMenu(perform = false)
        target = SelectionOverlayView.Target.NONE
        transform.reset()
        committed.previewTransform(emptySet(), null)
        refreshSelection(null, menu = true)
    }

    /** Duplicar (lo que antes era "Copiar"): copias en la misma hoja, un poco corridas. */
    private fun duplicateSelection() {
        val doc = document ?: return
        val copies = Selection.duplicate(selected, 40f, 40f, doc::newId, doc.nextZ())
        changingSelection = true
        doc.commit(Change(removed = emptyList(), added = copies))
        changingSelection = false
        setSelection(copies)
    }

    private fun deleteSelection() {
        val doc = document ?: return
        val toDelete = selected
        clearSelection()
        doc.commit(Change(removed = toDelete, added = emptyList()))
    }

    // ---- Cinta -------------------------------------------------------------------------------

    private var tapeX0 = 0f
    private var tapeY0 = 0f
    private val tapeWidth = 46f

    private fun currentTapeDesign() = (tool as? Tool.Tape)?.design ?: 0

    private fun startTape(x: Float, y: Float) {
        val p = toPage(x, y)
        tapeX0 = p[0]
        tapeY0 = p[1]
    }

    /**
     * Punto final de la cinta, enderezado: vertical si está elegido ↕ o si se arrastró más en
     * vertical que en horizontal; si no, horizontal.
     */
    private fun tapeEnd(x: Float, y: Float): FloatArray {
        val vertical = (tool as? Tool.Tape)?.vertical == true || abs(y - tapeY0) > abs(x - tapeX0)
        return if (vertical) floatArrayOf(tapeX0, y) else floatArrayOf(x, tapeY0)
    }

    private fun updateTape(x: Float, y: Float) {
        val p = toPage(x, y)
        val end = tapeEnd(p[0], p[1])
        overlay.setTapePreview(TapeItem(-1, 0, tapeX0, tapeY0, end[0], end[1], tapeWidth, currentTapeDesign()))
    }

    private fun finishTape(x: Float, y: Float) {
        overlay.setTapePreview(null)
        val doc = document ?: return
        val p = toPage(x, y)
        if (hypot(p[0] - tapeX0, p[1] - tapeY0) < 12f) {
            // Un toque con la herramienta Cinta: tapa o destapa la que esté debajo.
            toggleTapeAtPage(p[0], p[1])
            return
        }
        val end = tapeEnd(p[0], p[1])
        val tape = TapeItem(doc.newId(), doc.nextZ(), tapeX0, tapeY0, end[0], end[1], tapeWidth, currentTapeDesign())
        doc.commit(Change(emptyList(), listOf(tape)))
    }

    private fun toggleTapeAt(x: Float, y: Float) {
        val p = toScreenPage(x, y)
        toggleTapeAtPage(p[0], p[1])
    }

    /** Destapa o vuelve a tapar (no se guarda: al reabrir la hoja, todas las cintas tapan). */
    private fun toggleTapeAtPage(x: Float, y: Float) {
        val tape = document?.tapeAt(x, y) ?: return
        if (!committed.revealedTapes.remove(tape.id)) committed.revealedTapes.add(tape.id)
        committed.invalidate()
    }

    // ---- Rectángulo para recortar una foto o marcar una etiqueta ------------------------------

    private var rectX0 = 0f
    private var rectY0 = 0f
    private var cropping: ImageItem? = null

    private fun startCropRect(x: Float, y: Float) {
        rectX0 = x
        rectY0 = y
    }

    private fun updateCropRect(x: Float, y: Float) {
        val path = Path().apply {
            addRect(minOf(rectX0, x), minOf(rectY0, y), maxOf(rectX0, x), maxOf(rectY0, y), Path.Direction.CW)
        }
        overlay.setLasso(path)
    }

    /** Rectángulo en la hoja a partir de dos esquinas en pantalla. */
    private fun pageRect(x: Float, y: Float): RectF {
        val r = RectF(minOf(rectX0, x), minOf(rectY0, y), maxOf(rectX0, x), maxOf(rectY0, y))
        inputToPage.mapRect(r)
        return r
    }

    private fun beginCrop() {
        val image = selected.singleOrNull() as? ImageItem ?: return
        cropping = image
        inputToPage.set(viewport.screenToPage)
        inputToPage.invert(pageToInput)
        overlay.setHint("Arrastra un rectángulo sobre la parte que quieres conservar")
    }

    private fun endCrop() {
        cropping = null
        overlay.setHint(null)
        overlay.setLasso(null)
    }

    private fun finishCropRect(x: Float, y: Float) {
        val image = cropping ?: return
        val doc = document ?: return
        val r = pageRect(x, y)
        endCrop()
        val cropped = image.croppedTo(r) ?: return // rectángulo fuera de la foto: no cambia
        changingSelection = true
        doc.commit(Change(listOf(image), listOf(cropped))) // mismo id: deshacer la devuelve entera
        changingSelection = false
        setSelection(listOf(cropped))
    }

    private fun finishTagRect(x: Float, y: Float) {
        overlay.setLasso(null)
        val zone = pageRect(x, y)
        if (zone.width() < 20f || zone.height() < 20f) return
        // Miniatura: lo que se ve en pantalla dentro del rectángulo.
        val screen = RectF(minOf(rectX0, x), minOf(rectY0, y), maxOf(rectX0, x), maxOf(rectY0, y))
        onTagZone?.invoke(zone, captureThumbnail(screen))
    }

    private fun captureThumbnail(r: RectF): Bitmap? = runCatching {
        val maxSide = 360f
        val scale = minOf(1f, maxSide / maxOf(r.width(), r.height()))
        val bmp = Bitmap.createBitmap(
            (r.width() * scale).toInt().coerceAtLeast(1),
            (r.height() * scale).toInt().coerceAtLeast(1),
            Bitmap.Config.ARGB_8888,
        )
        val c = android.graphics.Canvas(bmp)
        c.drawColor(Color.WHITE)
        c.scale(scale, scale)
        c.translate(-r.left, -r.top)
        committed.draw(c)
        bmp
    }.getOrNull()

    // ---- Zoom de la hoja ---------------------------------------------------------------------

    // ---- Dónde me quedé (etapa 37) ----------------------------------------------------------

    /**
     * Lo que se ve, independiente del tamaño de la pantalla: el zoom relativo al de ajuste y el
     * punto de la hoja en la esquina de arriba a la izquierda.
     */
    data class SavedView(val zoom: Float, val left: Float, val top: Float)

    /** Avisa (sin recomponer nada) cada vez que cambia lo que se ve. */
    var onViewChanged: ((SavedView) -> Unit)? = null

    /** Vista a poner cuando el lienzo tenga tamaño (si se pidió antes de medirlo). */
    private var pendingView: SavedView? = null

    /** Lleva la vista a [view]; si el lienzo todavía no tiene tamaño, lo hace al medirlo. */
    fun restoreView(view: SavedView) {
        stopFling()
        if (width <= 0 || height <= 0) {
            pendingView = view
            return
        }
        applySavedView(view)
        committed.invalidate()
    }

    private fun applySavedView(view: SavedView) {
        val s = fitScale() * view.zoom
        applyViewport(s, -view.left * s, -view.top * s)
    }

    private fun currentView(): SavedView {
        val corner = toScreenPage(0f, 0f)
        return SavedView(zoomRatio(), corner[0].coerceAtLeast(0f), corner[1].coerceAtLeast(0f))
    }

    /** Escala del zoom de ajuste: la hoja entera a lo ancho de la pantalla. */
    private fun growIfNeeded(change: Change) {
        if (!continuous) return
        var bottom = 0f
        for (item in change.added) {
            val b = if (item is InkItem) item.bounds?.yMax else item.boundsRect()?.bottom
            if (b != null && b > bottom) bottom = b
        }
        if (bottom > pageHeight - PageSize.HEIGHT / 4) onGrow?.invoke(pageHeight + PageSize.HEIGHT / 2)
    }

    private fun fitScale(): Float = width / PageSize.WIDTH

    /** Zoom relativo al de ajuste (1 = 100 %). */
    private fun zoomRatio(): Float = viewport.scale / fitScale()

    private fun isZoomedIn(): Boolean = zoomRatio() > 1.01f

    fun resetToFit() {
        stopFling()
        applyViewport(fitScale(), 0f, 0f)
    }

    /** Aplica escala y desplazamiento sin salirse de la hoja (y la centra si es más chica que la vista). */
    private fun applyViewport(scale: Float, tx: Float, ty: Float) {
        val fit = fitScale()
        val s = scale.coerceIn(fit * MIN_ZOOM, fit * MAX_ZOOM)
        val pw = PageSize.WIDTH * s
        val ph = pageHeight * s
        val x = if (pw <= width) (width - pw) / 2 else tx.coerceIn(width - pw, 0f)
        val y = if (ph <= height) (height - ph) / 2 else ty.coerceIn(height - ph, 0f)
        viewport.set(s, x, y)
        overlay.invalidate()
        if (::textEditor.isInitialized) textEditor.reposition()
        if (width > 0 && fit > 0f) onViewChanged?.invoke(currentView())
    }

    // Gesto en curso (desplazar o pellizcar): la capa de la hoja se mueve como imagen.
    private var gestureActive = false
    private var gestureStartScale = 1f
    private var gestureStartTx = 0f
    private var gestureStartTy = 0f

    private fun beginViewGesture() {
        if (gestureActive) return
        gestureActive = true
        gestureStartScale = viewport.scale
        gestureStartTx = viewport.tx
        gestureStartTy = viewport.ty
        committed.freeze()
        committed.pivotX = 0f
        committed.pivotY = 0f
        // Capa de hardware: escalar y mover la imagen ya dibujada cuesta casi nada.
        committed.setLayerType(LAYER_TYPE_HARDWARE, null)
    }

    private fun updateViewGesture(scale: Float, tx: Float, ty: Float, badge: Boolean = false) {
        applyViewport(scale, tx, ty)
        // Llevar la imagen congelada (dibujada con la matriz inicial) a la matriz actual.
        val k = viewport.scale / gestureStartScale
        committed.scaleX = k
        committed.scaleY = k
        committed.translationX = viewport.tx - gestureStartTx * k
        committed.translationY = viewport.ty - gestureStartTy * k
        if (badge) showZoomBadge()
    }

    private fun endViewGesture() {
        if (!gestureActive) return
        gestureActive = false
        committed.scaleX = 1f
        committed.scaleY = 1f
        committed.translationX = 0f
        committed.translationY = 0f
        committed.setLayerType(LAYER_TYPE_NONE, null)
        // Al soltar: se redibuja todo nítido (vectorial) con la matriz final.
        committed.unfreeze()
    }

    // Pellizco: el punto de la hoja que estaba entre los dedos sigue entre los dedos.
    private var pinchStartSpan = 1f
    private var pinchStartScale = 1f
    private var pinchPageX = 0f
    private var pinchPageY = 0f

    /** Dedos del pellizco (por id: los índices cambian cuando entra o sale otro dedo). */
    private var pinchIdA = 0
    private var pinchIdB = 1

    private fun startPinch(event: MotionEvent, skipIndex: Int = -1) {
        var a = -1
        var b = -1
        for (i in 0 until event.pointerCount) {
            if (i == skipIndex) continue
            if (a < 0) a = i else if (b < 0) b = i
        }
        if (a < 0 || b < 0) return
        pinchIdA = event.getPointerId(a)
        pinchIdB = event.getPointerId(b)
        pinchStartSpan = hypot(event.getX(b) - event.getX(a), event.getY(b) - event.getY(a)).coerceAtLeast(1f)
        pinchStartScale = viewport.scale
        val p = toScreenPage((event.getX(a) + event.getX(b)) / 2, (event.getY(a) + event.getY(b)) / 2)
        pinchPageX = p[0]
        pinchPageY = p[1]
    }

    private fun updatePinch(event: MotionEvent) {
        val a = event.findPointerIndex(pinchIdA)
        val b = event.findPointerIndex(pinchIdB)
        if (a < 0 || b < 0) return
        val span = hypot(event.getX(b) - event.getX(a), event.getY(b) - event.getY(a))
        val fx = (event.getX(a) + event.getX(b)) / 2
        val fy = (event.getY(a) + event.getY(b)) / 2
        val fit = fitScale()
        val s = (pinchStartScale * span / pinchStartSpan).coerceIn(fit * MIN_ZOOM, fit * MAX_ZOOM)
        updateViewGesture(s, fx - pinchPageX * s, fy - pinchPageY * s, badge = true)
    }

    // Toque y doble toque con el dedo.
    private var downTime = 0L
    private var lastTapTime = 0L
    private var lastTapX = 0f
    private var lastTapY = 0f

    private fun onFingerTap(x: Float, y: Float, time: Long) {
        // Etapa 28: un toque sobre un enlace lo abre.
        linkAt(x, y)?.let { link ->
            lastTapTime = 0L
            onOpenLink?.invoke(link)
            return
        }
        // Etapa 30b: con el reproductor abierto, un trazo con audio salta a su momento.
        onAudioStroke?.let { jump ->
            audioStrokeAt(x, y)?.let { stamp ->
                if (jump(stamp)) {
                    lastTapTime = 0L
                    return
                }
            }
        }
        val isDouble = time - lastTapTime < 300 && hypot(x - lastTapX, y - lastTapY) < 40f * density
        if (isDouble) {
            // Doble toque: vuelve al zoom de ajuste (deshace también el toque de la cinta).
            toggleTapeAt(x, y)
            lastTapTime = 0L
            resetToFit()
            committed.invalidate()
            showZoomBadge()
            return
        }
        lastTapTime = time
        lastTapX = x
        lastTapY = y
        // Un toque sobre una cinta la tapa o destapa.
        toggleTapeAt(x, y)
    }

    // Indicador de porcentaje: aparece con el zoom y se oculta a los 2 s.
    private var badgeVisible = false
    private val hideBadge = Runnable {
        badgeVisible = false
        invalidate()
    }
    private val badgeBg = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = 0xE61F2330.toInt() }
    private val badgeText = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 18f * density
        textAlign = android.graphics.Paint.Align.CENTER
        isFakeBoldText = true
    }

    private fun showZoomBadge() {
        badgeVisible = true
        removeCallbacks(hideBadge)
        postDelayed(hideBadge, 2000)
        invalidate()
    }

    override fun dispatchDraw(canvas: android.graphics.Canvas) {
        super.dispatchDraw(canvas)
        if (!badgeVisible) return
        val label = "${Math.round(zoomRatio() * 100)} %"
        val w = badgeText.measureText(label) + 36f * density
        val h = 40f * density
        val top = 84f * density
        val r = RectF(width / 2f - w / 2, top, width / 2f + w / 2, top + h)
        canvas.drawRoundRect(r, h / 2, h / 2, badgeBg)
        canvas.drawText(label, r.centerX(), r.centerY() - (badgeText.ascent() + badgeText.descent()) / 2, badgeText)
    }

    companion object {
        /** Gris de fuera de la hoja (al alejar) con la hoja clara. */
        private const val LIGHT_DESK = 0xFFE4E6EC.toInt()

        /** Fuera de la hoja con la interfaz oscura y la hoja blanca. */
        private const val DARK_UI_DESK = 0xFF2A2C33.toInt()

        /** Zoom mínimo y máximo, relativos al de ajuste (1 = la hoja a lo ancho de la pantalla). */
        const val MIN_ZOOM = 0.5f

        /**
         * Etapa 46: antes 4x. Con 8x la zona nítida del PDF no pesa más: se dibuja solo lo que se
         * ve, como mucho del tamaño de la pantalla (PdfBackground.detail).
         */
        const val MAX_ZOOM = 8f

        /** Autoforma: tiempo con el lápiz quieto y cuánto se puede mover sin reiniciar la espera. */
        private const val HOLD_MS = 600L
        private const val HOLD_SLOP_PX = 8f
    }
}

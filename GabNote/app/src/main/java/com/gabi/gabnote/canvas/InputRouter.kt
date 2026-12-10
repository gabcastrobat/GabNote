package com.gabi.gabnote.canvas

import android.view.MotionEvent

/** Quién recibe cada tipo de entrada. */
interface InputTarget {
    /** Evento del lápiz (punta o goma). */
    fun onStylus(event: MotionEvent) {}

    /** El sistema anuló el toque del lápiz (p. ej. detectó la palma): lo hecho no se guarda. */
    fun onStylusCanceled(event: MotionEvent) {}

    /** Evento de dedos: desplazar, zoom, pasar de hoja (etapa de navegación). */
    fun onFinger(event: MotionEvent) {}
}

/**
 * Separa el lápiz del dedo según el tipo de herramienta de cada puntero.
 *
 * Reglas:
 * - TOOL_TYPE_STYLUS y TOOL_TYPE_ERASER (goma del lápiz) → [InputTarget.onStylus].
 * - TOOL_TYPE_FINGER → [InputTarget.onFinger], salvo que el lápiz esté tocando o cerca de la
 *   pantalla, o se haya ido hace menos de [PALM_GUARD_MS] (etapa 36): en ese caso se ignora, para
 *   que la palma que se apoya al acomodar la mano no pase de hoja ni desplace.
 * - ACTION_CANCEL con FLAG_CANCELED → [InputTarget.onStylusCanceled].
 * - Los dedos NUNCA dibujan, salvo en "modo dedo" ([fingerDraws], Etapa 19: celular o sin
 *   lápiz). Ahí un dedo dibuja (va a [InputTarget.onStylus]) y dos dedos navegan: si el segundo
 *   dedo toca en menos de [TWO_FINGER_WINDOW_MS], el trazo recién empezado se cancela y el gesto
 *   pasa a [InputTarget.onFinger]. Un segundo dedo que llega más tarde se ignora.
 */
class InputRouter(private val target: InputTarget) {

    /** Modo dedo: un dedo dibuja, dos navegan. Apagado, todo es como siempre. */
    var fingerDraws = false

    /** El gesto en curso es un dedo dibujando (modo dedo). */
    private var fingerDrawing = false
    private var gestureStart = 0L

    /** El lápiz está sobre la pantalla sin tocarla (hover). */
    private var stylusHovering = false

    /** Último evento de hover (reloj de los eventos). */
    private var lastHoverTime = Long.MIN_VALUE / 2

    /**
     * Arreglo: si el sistema no manda HOVER_EXIT (el lápiz se fue por encima de la barra o salió de
     * alcance de golpe), [stylusHovering] quedaba en true para siempre y los dedos no hacían nada
     * (ni desplazar, ni zoom, ni pasar de hoja). Ahora el hover vence a los [HOVER_STALE_MS].
     */
    private fun hovering(eventTime: Long) = stylusHovering && eventTime - lastHoverTime < HOVER_STALE_MS

    /** El gesto en curso empezó con el lápiz. */
    private var stylusGesture = false

    /** El gesto en curso es de dedos. */
    private var fingerGesture = false

    /** Último momento (reloj de los eventos) en que el lápiz tocó o estuvo cerca. */
    private var lastStylusTime = Long.MIN_VALUE / 2

    private fun palmGuard(eventTime: Long) = eventTime - lastStylusTime < PALM_GUARD_MS

    fun onTouchEvent(event: MotionEvent): Boolean {
        val toolType = event.getToolType(event.actionIndex)
        if (isStylus(toolType)) lastStylusTime = event.eventTime

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                gestureStart = event.eventTime
                fingerDrawing = fingerDraws && toolType == MotionEvent.TOOL_TYPE_FINGER
                stylusGesture = isStylus(toolType) || fingerDrawing
                fingerGesture = !fingerDrawing && toolType == MotionEvent.TOOL_TYPE_FINGER &&
                    !hovering(event.eventTime) && (fingerDraws || !palmGuard(event.eventTime))
            }

            MotionEvent.ACTION_POINTER_DOWN -> if (
                fingerDrawing && toolType == MotionEvent.TOOL_TYPE_FINGER &&
                event.eventTime - gestureStart <= TWO_FINGER_WINDOW_MS
            ) {
                // Modo dedo: llegó el segundo dedo enseguida → no era escritura, es navegación.
                val cancel = MotionEvent.obtain(event).apply { action = MotionEvent.ACTION_CANCEL }
                target.onStylusCanceled(cancel)
                cancel.recycle()
                fingerDrawing = false
                stylusGesture = false
                fingerGesture = true
                // La navegación necesita ver el gesto desde el primer dedo.
                val first = if (event.actionIndex == 0) 1 else 0
                val down = MotionEvent.obtain(
                    event.downTime, event.eventTime, MotionEvent.ACTION_DOWN,
                    event.getX(first), event.getY(first), event.metaState,
                )
                target.onFinger(down)
                down.recycle()
            } else {
                // El lápiz toca con la palma (u otro dedo) ya apoyada: el lápiz gana y los dedos
                // se anulan. Así se puede escribir aunque la palma haya llegado primero.
                if (isStylus(toolType) && !stylusGesture) {
                    if (fingerGesture) {
                        val cancel = MotionEvent.obtain(event).apply { action = MotionEvent.ACTION_CANCEL }
                        target.onFinger(cancel)
                        cancel.recycle()
                        fingerGesture = false
                    }
                    stylusGesture = true
                    fingerDrawing = false
                }
            }
        }

        val canceled = event.actionMasked == MotionEvent.ACTION_CANCEL &&
            (event.flags and MotionEvent.FLAG_CANCELED) != 0

        when {
            stylusGesture && canceled -> target.onStylusCanceled(event)
            stylusGesture -> target.onStylus(event)
            fingerGesture -> target.onFinger(event)
        }

        if (event.actionMasked == MotionEvent.ACTION_UP ||
            event.actionMasked == MotionEvent.ACTION_CANCEL
        ) {
            stylusGesture = false
            fingerGesture = false
            fingerDrawing = false
        }
        return true
    }

    /** Eventos de hover: solo los usa el lápiz para avisar que está cerca. */
    fun onHoverEvent(event: MotionEvent): Boolean {
        if (!isStylus(event.getToolType(0))) return false
        lastStylusTime = event.eventTime
        lastHoverTime = event.eventTime
        stylusHovering = when (event.actionMasked) {
            MotionEvent.ACTION_HOVER_ENTER, MotionEvent.ACTION_HOVER_MOVE -> true
            else -> false
        }
        return true
    }

    private fun isStylus(toolType: Int) =
        toolType == MotionEvent.TOOL_TYPE_STYLUS || toolType == MotionEvent.TOOL_TYPE_ERASER

    companion object {
        /** Modo dedo: si el segundo dedo llega dentro de este tiempo, el gesto es de navegación. */
        const val TWO_FINGER_WINDOW_MS = 250L

        /**
         * Etapa 36: después de que el lápiz se levanta o se aleja, un toque de "dedo" que empieza en
         * este tiempo se toma como la palma y no hace nada.
         */
        const val PALM_GUARD_MS = 400L

        /** Sin eventos de hover en este tiempo, el lápiz ya no cuenta como "cerca". */
        const val HOVER_STALE_MS = 1_000L
    }
}

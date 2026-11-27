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
 *   pantalla: en ese caso se ignora, para que la palma no haga nada.
 * - ACTION_CANCEL con FLAG_CANCELED → [InputTarget.onStylusCanceled].
 * - Los dedos NUNCA dibujan.
 */
class InputRouter(private val target: InputTarget) {

    /** El lápiz está sobre la pantalla sin tocarla (hover). */
    private var stylusHovering = false

    /** El gesto en curso empezó con el lápiz. */
    private var stylusGesture = false

    /** El gesto en curso es de dedos. */
    private var fingerGesture = false

    fun onTouchEvent(event: MotionEvent): Boolean {
        val toolType = event.getToolType(event.actionIndex)

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                stylusGesture = isStylus(toolType)
                fingerGesture = toolType == MotionEvent.TOOL_TYPE_FINGER && !stylusHovering
            }

            MotionEvent.ACTION_POINTER_DOWN -> {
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
        }
        return true
    }

    /** Eventos de hover: solo los usa el lápiz para avisar que está cerca. */
    fun onHoverEvent(event: MotionEvent): Boolean {
        if (!isStylus(event.getToolType(0))) return false
        stylusHovering = when (event.actionMasked) {
            MotionEvent.ACTION_HOVER_ENTER, MotionEvent.ACTION_HOVER_MOVE -> true
            else -> false
        }
        return true
    }

    private fun isStylus(toolType: Int) =
        toolType == MotionEvent.TOOL_TYPE_STYLUS || toolType == MotionEvent.TOOL_TYPE_ERASER
}

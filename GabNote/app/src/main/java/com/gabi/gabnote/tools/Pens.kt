package com.gabi.gabnote.tools

import androidx.ink.brush.Brush
import androidx.ink.brush.BrushBehavior
import androidx.ink.brush.BrushCoat
import androidx.ink.brush.BrushFamily
import androidx.ink.brush.BrushPaint
import androidx.ink.brush.BrushTip
import androidx.ink.brush.InputToolType
import androidx.ink.brush.SelfOverlap
import androidx.ink.brush.StockBrushes
import androidx.ink.brush.behavior.DampingNode
import androidx.ink.brush.behavior.EasingFunction
import androidx.ink.brush.behavior.OutOfRange
import androidx.ink.brush.behavior.ProgressDomain
import androidx.ink.brush.behavior.ResponseNode
import androidx.ink.brush.behavior.SourceNode
import androidx.ink.brush.behavior.SourceNode.Source
import androidx.ink.brush.behavior.TargetNode
import androidx.ink.brush.behavior.TargetNode.Target
import androidx.ink.brush.behavior.ToolTypeFilterNode
import androidx.ink.brush.behavior.ValueNode

/**
 * Las 5 plumas. [id] es lo que se guarda en la base (columna brushFamily): no cambiarlo.
 * [defaultMm] es el grosor inicial en milímetros (ver PenWidth). El resaltador no usa mm:
 * tiene dos puntas fijas, [tips], en unidades de la hoja.
 */
enum class PenType(val id: String, val label: String, val defaultMm: Float, val tips: FloatArray = FloatArray(0)) {
    FOUNTAIN("fountain", "Pluma", 0.6f),
    CALLIGRAPHY("calligraphy", "Caligrafía", 1.2f),
    SOFT_PAINT("soft_paint", "Pintura", 1.8f),
    BALLPOINT("ballpoint", "Bolígrafo", 0.4f),
    PENCIL("pencil", "Lápiz", 0.5f),

    /** Resaltador: punta fina y gruesa. Se dibuja siempre debajo de la tinta. */
    HIGHLIGHTER("highlighter", "Resaltador", 0f, floatArrayOf(14f, 30f));

    val isHighlighter: Boolean get() = this == HIGHLIGHTER

    companion object {
        /** Las plumas de escritura (todo menos el resaltador), en el orden de la barra. */
        val writingPens: List<PenType> get() = entries.filter { !it.isHighlighter }

        fun fromId(id: String): PenType = entries.firstOrNull { it.id == id } ?: BALLPOINT
    }
}

object Pens {
    /** Color inicial de la tinta. */
    const val INK_COLOR: Int = 0xFF1A1A1A.toInt()

    /** Precisión de la forma del trazo, en unidades de la hoja. */
    private const val EPSILON = 0.1f

    private val families = HashMap<PenType, BrushFamily>()

    fun family(pen: PenType): BrushFamily = families.getOrPut(pen) {
        when (pen) {
            PenType.FOUNTAIN -> fountain()
            PenType.CALLIGRAPHY -> calligraphy()
            PenType.SOFT_PAINT -> softPaint()
            PenType.BALLPOINT -> ballpoint()
            PenType.PENCIL -> pencil()
            PenType.HIGHLIGHTER -> highlighter()
        }
    }

    fun brush(pen: PenType, size: Float, color: Int = INK_COLOR): Brush =
        Brush.createWithColorIntArgb(family(pen), color, size, EPSILON)

    // ---- Definición de cada pluma ----------------------------------------------------------

    /**
     * Estilográfica: punta elíptica inclinada (el grosor cambia con la dirección: más fino en
     * diagonal hacia arriba a la derecha) y mucha respuesta a la presión. Afina al empezar y terminar.
     */
    private fun fountain() = BrushFamily(
        tip = BrushTip(
            scaleX = 1f,
            scaleY = 0.5f,
            rotationDegrees = -40f,
            behaviors = listOf(
                fade(),
                behavior(Source.NORMALIZED_PRESSURE, 0f, 1f, Target.SIZE_MULTIPLIER, 0.4f, 1.35f,
                    curve = EasingFunction.Predefined.EASE_IN, dampSeconds = 0.015f, stylusOnly = true),
                behavior(Source.DISTANCE_TRAVELED_IN_MULTIPLES_OF_BRUSH_SIZE, 0f, 2f,
                    Target.SIZE_MULTIPLIER, 0.6f, 1f),
                behavior(Source.DISTANCE_REMAINING_IN_MULTIPLES_OF_BRUSH_SIZE, 3f, 0f,
                    Target.SIZE_MULTIPLIER, 1f, 0.55f),
            ),
        ),
    )

    /**
     * Caligrafía: punta biselada plana y fija a 45°. Al ir en la dirección del bisel el trazo es
     * finísimo; en perpendicular, ancho. La presión solo lo ajusta un poco.
     */
    private fun calligraphy() = BrushFamily(
        tip = BrushTip(
            scaleX = 1f,
            scaleY = 0.14f,
            cornerRounding = 0.15f,
            rotationDegrees = 45f,
            behaviors = listOf(
                fade(),
                behavior(Source.NORMALIZED_PRESSURE, 0f, 1f, Target.SIZE_MULTIPLIER, 0.75f, 1.15f,
                    dampSeconds = 0.02f, stylusOnly = true),
            ),
        ),
    )

    /**
     * Pintura suave: tres capas superpuestas (borde muy transparente, medio, centro denso)
     * que dan un degradado en el borde, con grano de textura. La presión cambia el ancho.
     */
    private fun softPaint(): BrushFamily {
        fun coat(scale: Float, opacity: Float) = BrushCoat(
            tip = BrushTip(
                scaleX = scale,
                scaleY = scale,
                behaviors = listOf(
                    fade(),
                    behavior(Source.NORMALIZED_PRESSURE, 0f, 1f, Target.SIZE_MULTIPLIER, 0.6f, 1.2f,
                        dampSeconds = 0.03f, stylusOnly = true),
                ),
            ),
            paint = BrushPaint(
                textureLayers = listOf(
                    BrushPaint.TilingTexture(Textures.SOFT_GRAIN, sizeX = 64f, sizeY = 64f),
                ),
                colorFunctions = listOf(BrushPaint.ColorFunction.OpacityMultiplier(opacity)),
                selfOverlap = SelfOverlap.DISCARD,
            ),
        )
        return BrushFamily(
            coats = listOf(coat(1f, 0.16f), coat(0.78f, 0.28f), coat(0.55f, 0.7f)),
        )
    }

    /** Bolígrafo: punta redonda, grosor casi constante, apenas sensible a la presión. */
    private fun ballpoint() = BrushFamily(
        tip = BrushTip(
            behaviors = listOf(
                fade(),
                behavior(Source.NORMALIZED_PRESSURE, 0f, 1f, Target.SIZE_MULTIPLIER, 0.88f, 1.05f,
                    dampSeconds = 0.03f, stylusOnly = true),
                behavior(Source.DISTANCE_REMAINING_IN_MULTIPLES_OF_BRUSH_SIZE, 2f, 0f,
                    Target.SIZE_MULTIPLIER, 1f, 0.85f),
            ),
        ),
    )

    /**
     * Lápiz: textura de grafito; la presión lo oscurece. Con el lápiz inclinado el trazo
     * se ensancha y se aclara, como al sombrear con la punta de lado.
     */
    private fun pencil() = BrushFamily(
        tip = BrushTip(
            behaviors = listOf(
                fade(),
                behavior(Source.NORMALIZED_PRESSURE, 0f, 1f, Target.OPACITY_MULTIPLIER, 0.35f, 1f,
                    dampSeconds = 0.02f, stylusOnly = true),
                behavior(Source.NORMALIZED_PRESSURE, 0f, 1f, Target.SIZE_MULTIPLIER, 0.85f, 1.1f,
                    dampSeconds = 0.02f, stylusOnly = true),
                behavior(Source.TILT_IN_RADIANS, 0.35f, 1.1f, Target.SIZE_MULTIPLIER, 1f, 2.8f,
                    dampSeconds = 0.05f, stylusOnly = true),
                behavior(Source.TILT_IN_RADIANS, 0.35f, 1.1f, Target.OPACITY_MULTIPLIER, 1f, 0.45f,
                    dampSeconds = 0.05f, stylusOnly = true),
            ),
        ),
        paint = BrushPaint(
            textureLayers = listOf(
                BrushPaint.TilingTexture(Textures.GRAPHITE, sizeX = 32f, sizeY = 32f),
            ),
            colorFunctions = listOf(BrushPaint.ColorFunction.OpacityMultiplier(0.9f)),
            selfOverlap = SelfOverlap.DISCARD,
        ),
    )

    /**
     * Resaltador: punta rectangular plana (gruesa en vertical, fina en horizontal), sin presión,
     * semitransparente. DISCARD evita que se oscurezca donde el trazo pasa sobre sí mismo.
     */
    private fun highlighter() = BrushFamily(
        tip = BrushTip(
            scaleX = 0.3f,
            scaleY = 1f,
            cornerRounding = 0.25f,
            behaviors = listOf(fade()),
        ),
        paint = BrushPaint(
            colorFunctions = listOf(BrushPaint.ColorFunction.OpacityMultiplier(0.7f)),
            selfOverlap = SelfOverlap.DISCARD,
        ),
    )

    // ---- Utilidades ------------------------------------------------------------------------

    /** Desvanece la parte "adivinada" del trazo (predicción de movimiento) para que no se note. */
    private fun fade(): BrushBehavior = StockBrushes.predictionFadeOutBehavior

    /**
     * Comportamiento simple: lleva [source] del rango [s0]..[s1] al modificador [t0]..[t1] de
     * [target]. [dampSeconds] suaviza cambios bruscos; [stylusOnly] lo limita al lápiz.
     */
    private fun behavior(
        source: Source,
        s0: Float,
        s1: Float,
        target: Target,
        t0: Float,
        t1: Float,
        curve: EasingFunction? = null,
        dampSeconds: Float = 0f,
        stylusOnly: Boolean = false,
    ): BrushBehavior {
        var node: ValueNode = SourceNode(source, s0, s1, OutOfRange.CLAMP)
        if (curve != null) node = ResponseNode(curve, node)
        if (dampSeconds > 0f) node = DampingNode(ProgressDomain.TIME_IN_SECONDS, dampSeconds, node)
        if (stylusOnly) node = ToolTypeFilterNode(setOf(InputToolType.STYLUS), node)
        return BrushBehavior(TargetNode(target, t0, t1, node))
    }
}

package com.gabi.gabnote.tools

enum class EraserMode(val label: String) {
    /** Borra el trazo entero que toca. */
    STROKE("Trazo"),

    /** Borra solo la zona por donde pasa; el trazo queda cortado en pedazos. */
    AREA("Área"),
}

enum class LassoMode(val label: String) {
    /** A mano alzada; toma todo lo que toque la zona. */
    FREE("Libre"),

    /** Rectángulo; toma todo lo que toque la zona. */
    RECT("Rectangular"),

    /** A mano alzada; solo toma lo que quede 100 % dentro. */
    PRECISE("Precisión"),
}

enum class ShapeKind(val label: String) {
    LINE("Línea"),
    ARROW("Flecha"),
    RECT("Rectángulo"),
    SQUARE("Cuadrado"),
    ELLIPSE("Elipse"),
    CIRCLE("Círculo"),
    TRIANGLE("Triángulo"),
    RHOMBUS("Rombo"),
    POLYGON("Polígono"),
    STAR("Estrella"),
    CLOUD("Nube"),
    BUBBLE("Globo"),
}

/** Colores del puntero láser. */
val LaserColors: List<Int> = listOf(0xFFFF3B30, 0xFF34C759, 0xFF0A84FF, 0xFFFF2D9A).map { it.toInt() }

/** Herramienta activa del lápiz. */
sealed interface Tool {
    /** Una pluma o el resaltador. El color va aparte: lo comparten todas. */
    /**
     * [mm]: grosor de las plumas de escritura (0.1–2.0 mm). [tip]: punta del resaltador
     * (0 fina, 1 gruesa), que no usa mm.
     */
    data class Pen(val type: PenType, val mm: Float, val tip: Int = 0) : Tool {
        /**
         * Grosor en unidades de la hoja. Los mm se miden en pantalla con la hoja a [fitScale]
         * (etapa 36: una escala fija del equipo, no la de la vista, para que el mismo grosor dé el
         * mismo trazo en horizontal, en vertical y con la pantalla dividida); con más zoom el trazo
         * crece igual que la hoja.
         */
        fun pageSize(pxPerMm: Float, fitScale: Float): Float =
            if (type.isHighlighter) type.tips[tip.coerceIn(0, type.tips.lastIndex)]
            else PenWidth.screenPx(mm, pxPerMm) / fitScale
    }

    data class Eraser(val mode: EraserMode) : Tool

    data class Lasso(val mode: LassoMode) : Tool

    /** Forma geométrica: se arrastra de una esquina a la otra (o de un extremo al otro). */
    data class Shape(val kind: ShapeKind) : Tool

    /** Puntero láser: no deja nada en la hoja. */
    data class Laser(val color: Int) : Tool

    /**
     * Cinta: se arrastra sobre lo que se quiere tapar. [design] es el índice en Tapes.designs.
     * Sale recta: horizontal, o vertical si [vertical] está activo o si se arrastra más en
     * vertical que en horizontal.
     */
    data class Tape(val design: Int, val vertical: Boolean = false) : Tool

    /** Etiqueta: se arrastra un rectángulo sobre la zona y luego se le pone nombre. */
    data object Tag : Tool

    /** Cuadro de texto (Etapa 22): se toca la hoja con el lápiz y se escribe con el teclado. */
    data object Text : Tool
}

/**
 * Estilo del cuadro de texto (Etapa 22). [font]: índice en TextFonts; [sizePt]: tamaño en puntos
 * de una hoja A4 (la hoja mide [com.gabi.gabnote.canvas.PageSize.WIDTH] unidades = 595 pt).
 */
data class TextBoxStyle(val font: Int, val sizePt: Float, val bold: Boolean) {
    /** Tamaño de letra en unidades de la hoja. */
    val pageSize: Float get() = sizePt * com.gabi.gabnote.canvas.PageSize.WIDTH / A4_PT

    companion object {
        const val A4_PT = 595f
        val SIZES_PT = listOf(8f, 10f, 12f, 14f, 16f, 18f, 20f, 24f, 28f, 32f, 40f, 48f, 60f, 72f)

        fun ptOf(pageSize: Float) = pageSize * A4_PT / com.gabi.gabnote.canvas.PageSize.WIDTH
    }
}

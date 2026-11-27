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
         * Grosor en unidades de la hoja. Los mm se miden en pantalla con la hoja en zoom de
         * ajuste ([fitScale]); con más zoom el trazo crece igual que la hoja.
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
}

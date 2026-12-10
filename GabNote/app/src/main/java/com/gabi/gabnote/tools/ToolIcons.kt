package com.gabi.gabnote.tools

/**
 * Mapa emoji → herramienta de toda la barra y los menús. Para cambiar un ícono, cambia solo
 * esta tabla. [label] es el nombre en español: lo leen el tooltip (mantener presionado) y
 * TalkBack (contentDescription).
 */
enum class ToolIcon(val emoji: String, val label: String) {
    // Escritura
    FOUNTAIN("✒️", "Estilográfica"),
    CALLIGRAPHY("🖋️", "Caligrafía"),
    SOFT_PAINT("🖌️", "Pintura suave"),
    BALLPOINT("🖊️", "Bolígrafo"),
    PENCIL("✏️", "Lápiz"),
    HIGHLIGHTER("🖍️", "Resaltador"),
    ERASER("🧽", "Borrador"),
    COLOR("🎨", "Color"),

    // Selección
    LASSO("➰", "Lazo"),
    BEAUTIFY("✨", "Letra bonita"),

    // Inserción
    SHAPES("🔷", "Formas"),
    PHOTOS("🖼️", "Fotos"),
    STICKERS("😀", "Stickers"),
    TAPE("🩹", "Cinta"),
    TAGS("🏷️", "Etiquetas"),
    TEXT("🔤", "Texto"),

    // Utilidades
    RULER("📏", "Regla"),
    MAGNIFIER("🔍", "Lupa"),
    LASER("🔴", "Láser"),
    PDF("📤", "Exportar o compartir"),
    SIDE("📖", "Abrir al lado"),
    UNDO("↩️", "Deshacer"),
    REDO("↪️", "Rehacer"),
    DARK_PAPER("🌙", "Hoja oscura (solo pantalla)"),
    PRESENT("📽️", "Modo presentación"),

    // Celular y modo dedo (Etapa 19)
    FINGER_MODE("☝️", "Modo dedo: un dedo escribe, dos dedos mueven"),
    PENS("✍️", "Plumas"),
    TOOL_OPTIONS("⚙️", "Opciones de la herramienta"),
    MORE("🧰", "Más herramientas"),

    // Opciones de cada herramienta (no venían en la lista; elegidos para no usar palabras)
    ERASER_STROKE("〰️", "Borrar trazo completo"),
    ERASER_AREA("⭕", "Borrar por área"),
    LASSO_FREE("➿", "Lazo libre"),
    LASSO_RECT("⬜", "Lazo rectangular"),
    LASSO_PRECISE("🎯", "Lazo de precisión"),
    PHOTO_GALLERY("🖼️", "Foto de la galería"),
    PHOTO_CAMERA("📷", "Foto con la cámara"),
    TAPE_HORIZONTAL("↔️", "Cinta horizontal"),
    TAPE_VERTICAL("↕️", "Cinta vertical"),

    // Menú de lo seleccionado
    COPY("📋", "Copiar"),
    DUPLICATE("👥", "Duplicar"),
    LINK("🔗", "Enlazar"),
    MOVE_LAYER("🗂️", "Mover a capa"),
    PASTE("📥", "Pegar"),
    DELETE("🗑️", "Borrar"),
    CROP("✂️", "Recortar"),

    // Formas
    SHAPE_LINE("➖", "Línea"),
    SHAPE_ARROW("➡️", "Flecha"),
    SHAPE_RECT("▬", "Rectángulo"),
    SHAPE_SQUARE("⬛", "Cuadrado"),
    SHAPE_ELLIPSE("⬭", "Elipse"),
    SHAPE_CIRCLE("⚪", "Círculo"),
    SHAPE_TRIANGLE("🔺", "Triángulo"),
    SHAPE_RHOMBUS("🔶", "Rombo"),
    SHAPE_POLYGON("⬡", "Polígono"),
    SHAPE_STAR("⭐", "Estrella"),
    SHAPE_CLOUD("☁️", "Nube"),
    SHAPE_BUBBLE("💬", "Globo de diálogo");

    companion object {
        fun of(pen: PenType): ToolIcon = when (pen) {
            PenType.FOUNTAIN -> FOUNTAIN
            PenType.CALLIGRAPHY -> CALLIGRAPHY
            PenType.SOFT_PAINT -> SOFT_PAINT
            PenType.BALLPOINT -> BALLPOINT
            PenType.PENCIL -> PENCIL
            PenType.HIGHLIGHTER -> HIGHLIGHTER
        }

        fun of(mode: EraserMode): ToolIcon = when (mode) {
            EraserMode.STROKE -> ERASER_STROKE
            EraserMode.AREA -> ERASER_AREA
        }

        fun of(mode: LassoMode): ToolIcon = when (mode) {
            LassoMode.FREE -> LASSO_FREE
            LassoMode.RECT -> LASSO_RECT
            LassoMode.PRECISE -> LASSO_PRECISE
        }

        fun of(kind: ShapeKind): ToolIcon = when (kind) {
            ShapeKind.LINE -> SHAPE_LINE
            ShapeKind.ARROW -> SHAPE_ARROW
            ShapeKind.RECT -> SHAPE_RECT
            ShapeKind.SQUARE -> SHAPE_SQUARE
            ShapeKind.ELLIPSE -> SHAPE_ELLIPSE
            ShapeKind.CIRCLE -> SHAPE_CIRCLE
            ShapeKind.TRIANGLE -> SHAPE_TRIANGLE
            ShapeKind.RHOMBUS -> SHAPE_RHOMBUS
            ShapeKind.POLYGON -> SHAPE_POLYGON
            ShapeKind.STAR -> SHAPE_STAR
            ShapeKind.CLOUD -> SHAPE_CLOUD
            ShapeKind.BUBBLE -> SHAPE_BUBBLE
        }
    }
}

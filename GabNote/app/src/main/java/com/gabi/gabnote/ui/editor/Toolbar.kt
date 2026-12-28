package com.gabi.gabnote.ui.editor

import androidx.compose.runtime.ReadOnlyComposable
import com.gabi.gabnote.ui.theme.Ui
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import com.gabi.gabnote.canvas.Tapes
import com.gabi.gabnote.tools.Colors
import com.gabi.gabnote.tools.EraserMode
import com.gabi.gabnote.tools.LaserColors
import com.gabi.gabnote.tools.LassoMode
import com.gabi.gabnote.tools.PenType
import com.gabi.gabnote.tools.PenWidth
import com.gabi.gabnote.tools.ShapeKind
import com.gabi.gabnote.tools.TextFonts
import com.gabi.gabnote.tools.Tool
import com.gabi.gabnote.tools.ToolIcon
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private val Accent: Color @Composable @ReadOnlyComposable get() = Ui.accent
private val ActiveBg: Color @Composable @ReadOnlyComposable get() = Ui.active
private val Ink: Color @Composable @ReadOnlyComposable get() = Ui.ink
private val Muted: Color @Composable @ReadOnlyComposable get() = Ui.faint
private val Divider: Color @Composable @ReadOnlyComposable get() = Ui.divider

/** Tamaño mínimo de cada botón, para tocarlo fácil con el dedo o el lápiz. */
private val ButtonSize = 48.dp

/** Etapa 19 (arreglo): en la barra del celular los botones son más angostos, para que quepa todo. */
private val LocalToolWidth = androidx.compose.runtime.compositionLocalOf { ButtonSize }
private val CompactButtonWidth = 42.dp

/**
 * Barra flotante solo con íconos (emojis), en cuatro grupos:
 * escritura · selección · inserción · utilidades, y al final las opciones de la herramienta
 * activa. Mantener presionado un botón muestra su nombre. El mapa de íconos está en ToolIcon.
 * Si no cabe (tablet en vertical) se desliza.
 */
@Composable
fun Toolbar(
    vm: EditorViewModel,
    onPhotoFromGallery: () -> Unit,
    onPhotoFromCamera: () -> Unit,
    onOpenStickers: () -> Unit,
    onBeautify: () -> Unit,
    onExportPdf: () -> Unit,
    onPaste: () -> Unit = {},
    onOpenSide: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val tool = vm.tool
    // Leer la revisión hace que la barra se actualice cuando cambia la hoja.
    @Suppress("UNUSED_VARIABLE") val revision = vm.revision
    val doc = vm.document

    Surface(
        modifier = modifier.padding(horizontal = 12.dp),
        shape = RoundedCornerShape(26.dp),
        color = Ui.surface,
        shadowElevation = 6.dp,
    ) {
        Row(
            modifier = Modifier
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 6.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            // ---- Escritura ----
            for (pen in PenType.entries) {
                EmojiButton(ToolIcon.of(pen), active = tool is Tool.Pen && tool.type == pen, onClick = { vm.selectPen(pen) })
            }
            EmojiButton(ToolIcon.ERASER, active = tool is Tool.Eraser, onClick = { vm.selectEraser() })
            ColorButton(vm)
            // Acceso rápido: 5 colores a un toque, sin abrir el selector.
            QuickColors(vm)

            Separator()

            // ---- Selección ----
            EmojiButton(ToolIcon.LASSO, active = tool is Tool.Lasso, onClick = vm::selectLasso)
            // Etapa 23: solo cuando hay algo copiado (en GabNote o en otra app).
            if (vm.canPaste) EmojiButton(ToolIcon.PASTE, onClick = onPaste)
            EmojiButton(ToolIcon.BEAUTIFY, onClick = onBeautify)

            Separator()

            // ---- Inserción ----
            EmojiButton(ToolIcon.SHAPES, active = tool is Tool.Shape, onClick = vm::selectShapes)
            PhotoMenu(onGallery = onPhotoFromGallery, onCamera = onPhotoFromCamera)
            EmojiButton(ToolIcon.STICKERS, onClick = onOpenStickers)
            EmojiButton(ToolIcon.TAPE, active = tool is Tool.Tape, onClick = { vm.selectTape() })
            EmojiButton(ToolIcon.TAGS, active = tool is Tool.Tag, onClick = vm::selectTag)
            EmojiButton(ToolIcon.TEXT, active = tool is Tool.Text, onClick = vm::selectText)

            Separator()

            // ---- Utilidades ----
            EmojiButton(ToolIcon.RULER, active = vm.rulerVisible, onClick = vm::toggleRuler)
            EmojiButton(ToolIcon.MAGNIFIER, active = vm.magnifierZoom > 0f, onClick = vm::toggleMagnifier)
            EmojiButton(ToolIcon.LASER, active = tool is Tool.Laser, onClick = { vm.selectLaser() })
            // Etapa 35: solo la hoja, el láser y pasar de hoja.
            EmojiButton(ToolIcon.PRESENT, onClick = vm::startPresenting)
            EmojiButton(ToolIcon.PDF, enabled = vm.exportProgress == null, onClick = onExportPdf)
            // Etapa 32: material al lado (tocarlo con el panel abierto lo cierra).
            EmojiButton(ToolIcon.SIDE, active = vm.side.source != null, onClick = onOpenSide)
            EmojiButton(ToolIcon.UNDO, enabled = doc?.canUndo == true, onClick = { vm.undo() })
            EmojiButton(ToolIcon.REDO, enabled = doc?.canRedo == true, onClick = { vm.redo() })
            EmojiButton(ToolIcon.DARK_PAPER, active = vm.darkPaper, onClick = vm::toggleDarkPaper)
            // Etapa 19: alternar modo dedo (en la tablet con lápiz viene apagado).
            EmojiButton(ToolIcon.FINGER_MODE, active = vm.fingerMode, onClick = vm::toggleFingerMode)

            // ---- Opciones de la herramienta activa ----
            val hasOptions = tool !is Tool.Tag || vm.magnifierZoom > 0f
            if (hasOptions) Separator()
            if (vm.magnifierZoom > 0f) {
                for (z in listOf(2f, 3f, 4f)) {
                    TextButton("${z.toInt()}×", "Aumento de la lupa ${z.toInt()}×", active = vm.magnifierZoom == z) {
                        vm.chooseMagnifierZoom(z)
                    }
                }
                if (tool !is Tool.Tag) Separator()
            }
            ToolOptions(vm, tool)
        }
    }
}

/** Qué hoja inferior está abierta en la barra compacta. */
private enum class CompactSheet { PENS, OPTIONS, MORE }

/**
 * Barra compacta del celular (Etapa 19): solo lo de todos los días (pluma, borrador, color,
 * opciones, deshacer, rehacer, modo dedo); el resto se abre en hojas inferiores.
 */
@OptIn(ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun CompactToolbar(
    vm: EditorViewModel,
    onPhotoFromGallery: () -> Unit,
    onPhotoFromCamera: () -> Unit,
    onOpenStickers: () -> Unit,
    onBeautify: () -> Unit,
    onExportPdf: () -> Unit,
    onPaste: () -> Unit = {},
    onOpenSide: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val tool = vm.tool
    @Suppress("UNUSED_VARIABLE") val revision = vm.revision
    val doc = vm.document
    var sheet by remember { mutableStateOf<CompactSheet?>(null) }
    val hasOptions = tool !is Tool.Tag || vm.magnifierZoom > 0f

    Surface(
        modifier = modifier.padding(horizontal = 8.dp),
        shape = RoundedCornerShape(26.dp),
        color = Ui.surface,
        shadowElevation = 6.dp,
    ) {
        Row(
            modifier = Modifier
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 4.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) { androidx.compose.runtime.CompositionLocalProvider(LocalToolWidth provides CompactButtonWidth) {
            val penIcon = if (tool is Tool.Pen) ToolIcon.of(tool.type) else ToolIcon.PENS
            EmojiButton(penIcon, active = tool is Tool.Pen, onClick = { sheet = CompactSheet.PENS })
            EmojiButton(ToolIcon.ERASER, active = tool is Tool.Eraser, onClick = { vm.selectEraser() })
            ColorButton(vm)
            if (hasOptions) EmojiButton(ToolIcon.TOOL_OPTIONS, onClick = { sheet = CompactSheet.OPTIONS })
            EmojiButton(ToolIcon.UNDO, enabled = doc?.canUndo == true, onClick = { vm.undo() })
            EmojiButton(ToolIcon.REDO, enabled = doc?.canRedo == true, onClick = { vm.redo() })
            EmojiButton(ToolIcon.FINGER_MODE, active = vm.fingerMode, onClick = vm::toggleFingerMode)
            EmojiButton(ToolIcon.MORE, onClick = { sheet = CompactSheet.MORE })
            // Etapa 19 (arreglo): en el celular los colores rápidos (Etapa 38) empujaban deshacer,
            // modo dedo y 🧰 fuera de la pantalla. Van al final: se ven deslizando la barra.
            QuickColors(vm, compact = true)
        } }
    }

    val open = sheet ?: return
    val close = { sheet = null }
    androidx.compose.material3.ModalBottomSheet(onDismissRequest = close, containerColor = Ui.surface) {
        androidx.compose.foundation.layout.FlowRow(
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 28.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            when (open) {
                CompactSheet.PENS -> for (pen in PenType.entries) {
                    EmojiButton(ToolIcon.of(pen), active = tool is Tool.Pen && tool.type == pen, onClick = {
                        vm.selectPen(pen)
                        close()
                    })
                }
                CompactSheet.OPTIONS -> {
                    if (vm.magnifierZoom > 0f) {
                        for (z in listOf(2f, 3f, 4f)) {
                            TextButton("${z.toInt()}×", "Aumento de la lupa ${z.toInt()}×", active = vm.magnifierZoom == z) {
                                vm.chooseMagnifierZoom(z)
                            }
                        }
                    }
                    ToolOptions(vm, tool)
                }
                CompactSheet.MORE -> {
                    EmojiButton(ToolIcon.LASSO, active = tool is Tool.Lasso, onClick = { vm.selectLasso(); close() })
                    if (vm.canPaste) EmojiButton(ToolIcon.PASTE, onClick = { close(); onPaste() })
                    EmojiButton(ToolIcon.BEAUTIFY, onClick = { close(); onBeautify() })
                    EmojiButton(ToolIcon.SHAPES, active = tool is Tool.Shape, onClick = { vm.selectShapes(); close() })
                    PhotoMenu(onGallery = { close(); onPhotoFromGallery() }, onCamera = { close(); onPhotoFromCamera() })
                    EmojiButton(ToolIcon.STICKERS, onClick = { close(); onOpenStickers() })
                    EmojiButton(ToolIcon.TAPE, active = tool is Tool.Tape, onClick = { vm.selectTape(); close() })
                    EmojiButton(ToolIcon.TAGS, active = tool is Tool.Tag, onClick = { vm.selectTag(); close() })
                    EmojiButton(ToolIcon.TEXT, active = tool is Tool.Text, onClick = { vm.selectText(); close() })
                    EmojiButton(ToolIcon.RULER, active = vm.rulerVisible, onClick = { vm.toggleRuler(); close() })
                    EmojiButton(ToolIcon.MAGNIFIER, active = vm.magnifierZoom > 0f, onClick = { vm.toggleMagnifier(); close() })
                    EmojiButton(ToolIcon.LASER, active = tool is Tool.Laser, onClick = { vm.selectLaser(); close() })
                    EmojiButton(ToolIcon.PRESENT, onClick = { close(); vm.startPresenting() })
                    EmojiButton(ToolIcon.PDF, enabled = vm.exportProgress == null, onClick = { close(); onExportPdf() })
                    EmojiButton(ToolIcon.SIDE, active = vm.side.source != null, onClick = { close(); onOpenSide() })
                    EmojiButton(ToolIcon.DARK_PAPER, active = vm.darkPaper, onClick = { vm.toggleDarkPaper(); close() })
                }
            }
        }
    }
}

@Composable
private fun ToolOptions(vm: EditorViewModel, tool: Tool) {
    when (tool) {
        is Tool.Pen ->
            if (tool.type.isHighlighter) HighlighterTips(tool.type, tool.tip, vm::selectHighlighterTip)
            else ThicknessButton(vm, tool)
        is Tool.Eraser -> for (mode in EraserMode.entries) {
            EmojiButton(ToolIcon.of(mode), active = tool.mode == mode, onClick = { vm.selectEraserMode(mode) })
        }
        is Tool.Lasso -> for (mode in LassoMode.entries) {
            EmojiButton(ToolIcon.of(mode), active = tool.mode == mode, onClick = { vm.selectLassoMode(mode) })
        }
        is Tool.Shape -> {
            ShapeMenu(current = tool.kind, onPick = vm::selectShape)
            // Grosor de la pluma con la que se dibujan las formas.
            val pen = vm.shapePen
            ThicknessButton(vm, pen)
        }
        is Tool.Laser -> for (c in LaserColors) {
            ColorSwatch(color = c, label = "Color del láser", selected = tool.color == c, onClick = { vm.selectLaser(c) })
        }
        is Tool.Tape -> {
            Tapes.designs.forEachIndexed { i, d ->
                TapeSwatch(base = d.base, motif = d.motif, label = "Cinta: ${d.name}", selected = tool.design == i) { vm.selectTape(i) }
            }
            Separator()
            EmojiButton(ToolIcon.TAPE_HORIZONTAL, active = !tool.vertical, onClick = { vm.setTapeVertical(false) })
            EmojiButton(ToolIcon.TAPE_VERTICAL, active = tool.vertical, onClick = { vm.setTapeVertical(true) })
        }
        Tool.Tag -> Unit
        Tool.Text -> TextOptions(vm)
    }
}

/** Etapa 22: fuente, tamaño y negrita del cuadro de texto (el color es el 🎨 de siempre). */
@Composable
private fun TextOptions(vm: EditorViewModel) {
    val style = vm.textStyle
    var fontsOpen by remember { mutableStateOf(false) }
    Box {
        ToolButton("Fuente: ${TextFonts.label(style.font)}", active = fontsOpen, width = 132.dp, onClick = { fontsOpen = true }) {
            Text(TextFonts.label(style.font), fontSize = 15.sp, color = Ink, fontFamily = familyOf(style.font), maxLines = 1)
        }
        DropdownMenu(expanded = fontsOpen, onDismissRequest = { fontsOpen = false }) {
            for ((index, label) in TextFonts.boxFonts) {
                androidx.compose.material3.DropdownMenuItem(
                    text = { Text(label, fontSize = 18.sp, fontFamily = familyOf(index)) },
                    onClick = {
                        vm.chooseTextStyle(style.copy(font = index))
                        fontsOpen = false
                    },
                )
            }
        }
    }
    ToolButton("Letra más chica", onClick = { vm.stepTextSize(-1) }) { Text("A−", fontSize = 15.sp, color = Ink) }
    ToolButton("Tamaño de letra: ${style.sizePt.roundToInt()} pt", width = 44.dp, onClick = {}) {
        Text("${style.sizePt.roundToInt()}", fontSize = 16.sp, color = Ink)
    }
    ToolButton("Letra más grande", onClick = { vm.stepTextSize(1) }) { Text("A+", fontSize = 19.sp, color = Ink) }
    ToolButton("Negrita", active = style.bold, onClick = { vm.chooseTextStyle(style.copy(bold = !style.bold)) }) {
        Text("B", fontSize = 20.sp, color = Ink, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
    }
}

@Composable
private fun familyOf(font: Int): androidx.compose.ui.text.font.FontFamily =
    if (font == TextFonts.SYSTEM) androidx.compose.ui.text.font.FontFamily.Default
    else androidx.compose.ui.text.font.FontFamily(androidx.compose.ui.text.font.Font(TextFonts.fonts[font].res))

// ---- Botones ---------------------------------------------------------------------------------

/**
 * Botón con tooltip: al mantenerlo presionado (dedo o lápiz) muestra el nombre y no se activa.
 * [active] lo resalta con fondo y borde de color.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
private fun ToolButton(
    label: String,
    active: Boolean = false,
    enabled: Boolean = true,
    width: Dp = LocalToolWidth.current,
    onClick: () -> Unit,
    content: @Composable () -> Unit,
) {
    val tooltip = rememberTooltipState()
    val scope = rememberCoroutineScope()
    TooltipBox(
        // La barra está arriba: el nombre aparece debajo del botón.
        positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Below),
        tooltip = { PlainTooltip { Text(label) } },
        state = tooltip,
    ) {
        Box(
            Modifier
                .size(width = width, height = ButtonSize)
                .clip(RoundedCornerShape(14.dp))
                .background(if (active) ActiveBg else Color.Transparent)
                .border(2.dp, if (active) Accent else Color.Transparent, RoundedCornerShape(14.dp))
                .combinedClickable(
                    enabled = enabled,
                    onClick = onClick,
                    // Mantener presionado: solo muestra el nombre.
                    onLongClick = { scope.launch { tooltip.show() } },
                )
                .semantics {
                    contentDescription = label
                    role = Role.Button
                    selected = active
                }
                .alpha(if (enabled) 1f else 0.3f),
            contentAlignment = Alignment.Center,
        ) { content() }
    }
}

@Composable
private fun EmojiButton(icon: ToolIcon, active: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    ToolButton(icon.label, active, enabled, onClick = onClick) {
        Text(icon.emoji, fontSize = 24.sp)
    }
}

/** Para los aumentos de la lupa (2×, 3×, 4×): números, no palabras. */
@Composable
private fun TextButton(text: String, label: String, active: Boolean, onClick: () -> Unit) {
    ToolButton(label, active, onClick = onClick) {
        Text(text, fontSize = 17.sp, color = Ink)
    }
}

/** 🎨 con un anillo del color actual (pastel si está el resaltador). Abre el selector. */
@Composable
private fun ColorButton(vm: EditorViewModel) {
    val tool = vm.tool
    val highlighter = tool is Tool.Pen && tool.type == PenType.HIGHLIGHTER
    val shown = if (highlighter) Colors.pastel(vm.inkColor) else vm.inkColor
    var open by remember { mutableStateOf(false) }
    Box {
        ToolButton(ToolIcon.COLOR.label, onClick = { open = true }) {
            Box(
                Modifier
                    .size(36.dp)
                    .border(3.dp, Color(shown), CircleShape),
                contentAlignment = Alignment.Center,
            ) { Text(ToolIcon.COLOR.emoji, fontSize = 20.sp) }
        }
        if (open) {
            Popup(
                alignment = Alignment.TopCenter,
                // Justo debajo de la barra.
                offset = with(LocalDensity.current) { IntOffset(0, 60.dp.roundToPx()) },
                onDismissRequest = { open = false },
                properties = PopupProperties(focusable = true),
            ) {
                Surface(shape = RoundedCornerShape(18.dp), color = Ui.surface, shadowElevation = 8.dp) {
                    ColorPicker(
                        current = vm.inkColor,
                        recent = vm.recentColors,
                        highlighter = highlighter,
                        onPick = {
                            vm.selectColor(it)
                            open = false
                        },
                    )
                }
            }
        }
    }
}

/**
 * Los 5 colores de acceso rápido, al lado de las plumas. Un toque cambia el color (y, si estaba
 * el borrador o el lazo, vuelve a la última pluma para escribir enseguida). Mantener presionado
 * guarda ahí el color actual. Con el resaltador se ven en su tono pastel.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun QuickColors(vm: EditorViewModel, compact: Boolean = false) {
    val tool = vm.tool
    val highlighter = tool is Tool.Pen && tool.type == PenType.HIGHLIGHTER
    val haptics = androidx.compose.ui.platform.LocalHapticFeedback.current
    val cell = if (compact) 34.dp else 38.dp
    Row(verticalAlignment = Alignment.CenterVertically) {
        vm.quickColors.forEachIndexed { slot, c ->
            val selected = (c or 0xFF000000.toInt()) == vm.inkColor
            val shown = if (highlighter) Colors.pastel(c) else c
            Box(
                Modifier
                    .size(width = cell, height = ButtonSize)
                    .clip(RoundedCornerShape(12.dp))
                    .combinedClickable(
                        onClick = { vm.pickQuickColor(c) },
                        onLongClick = {
                            haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
                            vm.saveQuickColor(slot, vm.inkColor)
                        },
                    )
                    .semantics {
                        contentDescription = "Color rápido ${slot + 1}"
                        role = Role.Button
                        this.selected = selected
                    },
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier
                        .size(if (selected) 30.dp else 26.dp)
                        .border(if (selected) 3.dp else 0.dp, if (selected) Accent else Color.Transparent, CircleShape)
                        .padding(if (selected) 4.dp else 0.dp)
                        .clip(CircleShape)
                        .background(Color(shown))
                        .border(1.dp, Ui.swatchEdge, CircleShape),
                )
            }
        }
    }
}

/** 🖼️ abre un menú con 🖼️ galería y 📷 cámara. */
@Composable
private fun PhotoMenu(onGallery: () -> Unit, onCamera: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        EmojiButton(ToolIcon.PHOTOS, onClick = { open = true })
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            Row(Modifier.padding(horizontal = 6.dp)) {
                EmojiButton(ToolIcon.PHOTO_GALLERY, onClick = { open = false; onGallery() })
                EmojiButton(ToolIcon.PHOTO_CAMERA, onClick = { open = false; onCamera() })
            }
        }
    }
}

/** La forma elegida; al tocarla se abre la grilla con las 12 formas. */
@Composable
private fun ShapeMenu(current: ShapeKind, onPick: (ShapeKind) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        EmojiButton(ToolIcon.of(current), active = true, onClick = { open = true })
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            for (row in ShapeKind.entries.chunked(4)) {
                Row(Modifier.padding(horizontal = 6.dp)) {
                    for (kind in row) {
                        EmojiButton(ToolIcon.of(kind), active = kind == current, onClick = {
                            onPick(kind)
                            open = false
                        })
                    }
                }
            }
        }
    }
}

/**
 * Grosor de la pluma: muestra el valor ("0.7") con un punto de tamaño real. Al tocarlo se abre
 * el panel con la vista previa, el slider y los accesos rápidos.
 */
@Composable
private fun ThicknessButton(vm: EditorViewModel, pen: Tool.Pen) {
    var open by remember { mutableStateOf(false) }
    val pxPerMm = rememberPxPerMm()
    val dot = with(LocalDensity.current) { PenWidth.screenPx(pen.mm, pxPerMm).toDp() }
    Box {
        ToolButton("Grosor: ${PenWidth.label(pen.mm)}", active = open, width = 84.dp, onClick = { open = true }) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(18.dp), contentAlignment = Alignment.Center) {
                    Box(Modifier.size(dot).clip(CircleShape).background(Ink))
                }
                Text(String.format(java.util.Locale.US, " %.1f", pen.mm), fontSize = 16.sp, color = Ink)
            }
        }
        if (open) {
            Popup(
                alignment = Alignment.TopCenter,
                offset = with(LocalDensity.current) { IntOffset(0, 60.dp.roundToPx()) },
                onDismissRequest = { open = false },
                properties = PopupProperties(focusable = true),
            ) {
                Surface(shape = RoundedCornerShape(22.dp), color = Ui.surface, shadowElevation = 10.dp) {
                    ThicknessPanel(
                        pen = pen.type,
                        mm = pen.mm,
                        color = Colors.forPen(pen.type, vm.inkColor),
                        slots = vm.thicknessSlots,
                        onChange = vm::selectMm,
                        onSaveSlot = { vm.saveThicknessSlot(it, pen.mm) },
                        curve = vm.pressureCurve,
                        onCurve = vm::selectPressureCurve,
                    )
                }
            }
        }
    }
}

/** Resaltador: sus dos puntas fijas (fina y gruesa); no usa el slider de mm. */
@Composable
private fun HighlighterTips(pen: PenType, selectedIndex: Int, onPick: (Int) -> Unit) {
    val sizes = pen.tips
    val max = sizes.last()
    val names = listOf("fina", "gruesa")
    sizes.forEachIndexed { index, size ->
        ToolButton("Punta ${names.getOrElse(index) { "${index + 1}" }}", active = selectedIndex == index, onClick = { onPick(index) }) {
            Box(
                Modifier
                    .size((6f + 16f * size / max).dp)
                    .clip(CircleShape)
                    .background(if (selectedIndex == index) Ink else Muted),
            )
        }
    }
}

@Composable
private fun ColorSwatch(color: Int, label: String, selected: Boolean, onClick: () -> Unit) {
    ToolButton(label, active = selected, onClick = onClick) {
        Box(
            Modifier
                .size(26.dp)
                .clip(CircleShape)
                .background(Color(color))
                .border(1.dp, Ui.swatchEdge, CircleShape),
        )
    }
}

/** Muestra de un diseño de cinta: base con un borde del motivo. */
@Composable
private fun TapeSwatch(base: Int, motif: Int, label: String, selected: Boolean, onClick: () -> Unit) {
    ToolButton(label, active = selected, onClick = onClick) {
        Box(
            Modifier
                .size(width = 30.dp, height = 16.dp)
                .background(Color(base))
                .border(2.dp, Color(motif)),
        )
    }
}

/** Separador entre grupos: escritura · selección · inserción · utilidades · opciones. */
@Composable
private fun Separator() {
    Box(
        Modifier
            .padding(horizontal = 6.dp)
            .width(1.5.dp)
            .height(30.dp)
            .background(Divider),
    )
}

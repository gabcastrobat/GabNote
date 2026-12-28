package com.gabi.gabnote.ui.editor

import androidx.compose.runtime.ReadOnlyComposable
import com.gabi.gabnote.ui.theme.Ui
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke as DrawStroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.ink.brush.InputToolType
import androidx.ink.rendering.android.canvas.CanvasStrokeRenderer
import androidx.ink.strokes.MutableStrokeInputBatch
import androidx.ink.strokes.Stroke
import androidx.ink.strokes.StrokeInput
import com.gabi.gabnote.tools.PenType
import com.gabi.gabnote.tools.PenWidth
import com.gabi.gabnote.tools.Pens
import com.gabi.gabnote.tools.PressureCurve
import com.gabi.gabnote.tools.Textures
import com.gabi.gabnote.tools.ToolIcon
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.sin

private val PanelAccent: Color @Composable @ReadOnlyComposable get() = Ui.accent
private val PanelTint: Color @Composable @ReadOnlyComposable get() = Ui.tint
// La muestra del trazo es papel: queda clara también en el tema oscuro.
private val PanelPaper = Color(0xFFFBFBF8)
private val PanelLine = Color(0xFFE3E7F2)
private val PanelMuted: Color @Composable @ReadOnlyComposable get() = Ui.faint
private val PanelInk: Color @Composable @ReadOnlyComposable get() = Ui.ink

/** Píxeles por mm de la pantalla (DisplayMetrics.xdpi), igual que el lienzo. */
@Composable
fun rememberPxPerMm(): Float {
    val metrics = LocalContext.current.resources.displayMetrics
    return remember(metrics) { PenWidth.pxPerMm(metrics) }
}

/**
 * Panel del grosor: vista previa en vivo, slider de 0.1 a 2.0 mm y 4 accesos rápidos.
 * Todo se dibuja a tamaño real: la hoja en zoom de ajuste muestra el mismo ancho.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ThicknessPanel(
    pen: PenType,
    mm: Float,
    color: Int,
    slots: List<Float>,
    onChange: (Float) -> Unit,
    onSaveSlot: (Int) -> Unit,
    curve: PressureCurve = PressureCurve.NORMAL,
    onCurve: (PressureCurve) -> Unit = {},
) {
    val pxPerMm = rememberPxPerMm()
    Column(
        Modifier
            .width(420.dp)
            .background(Brush.verticalGradient(listOf(PanelTint, Ui.surface)))
            .padding(18.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(ToolIcon.of(pen).emoji, fontSize = 26.sp)
            Spacer(Modifier.width(10.dp))
            Text(
                PenWidth.label(mm),
                fontSize = 28.sp,
                fontWeight = FontWeight.SemiBold,
                color = PanelAccent,
            )
        }
        Spacer(Modifier.height(12.dp))
        StrokePreview(pen, mm, color, pxPerMm, curve)
        Spacer(Modifier.height(6.dp))
        ThicknessSlider(mm, Color(color), pxPerMm, onChange)
        Spacer(Modifier.height(8.dp))
        QuickSlots(mm, slots, pxPerMm, Color(color), onPick = onChange, onSave = onSaveSlot)
        Spacer(Modifier.height(8.dp))
        Text(
            "Mantén presionado un acceso para guardar ahí el grosor actual",
            fontSize = 12.sp,
            color = PanelMuted,
        )
        Spacer(Modifier.height(14.dp))
        PressureCurvePicker(curve, onCurve)
    }
}

/**
 * Etapa 47: curva de presión del lápiz, para todas las plumas. Suave: con poca fuerza ya sale
 * grueso. Firme: hay que apretar más. La muestra de arriba se dibuja con la curva elegida.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PressureCurvePicker(curve: PressureCurve, onPick: (PressureCurve) -> Unit) {
    Column {
        Text("Presión del lápiz", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = PanelInk)
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PressureCurve.entries.forEach { c ->
                val selected = c == curve
                Box(
                    Modifier
                        .weight(1f)
                        .height(40.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (selected) PanelAccent else Ui.surface)
                        .border(1.dp, if (selected) PanelAccent else PanelLine, RoundedCornerShape(12.dp))
                        .combinedClickable(onClick = { onPick(c) })
                        .semantics {
                            contentDescription = "Presión ${c.label}"
                            stateDescription = if (selected) "elegida" else ""
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        c.label,
                        fontSize = 15.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (selected) (if (Ui.isDark) Color(0xFF151A3D) else Color.White) else PanelInk,
                    )
                }
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            when (curve) {
                PressureCurve.SOFT -> "Con poca fuerza ya sale grueso"
                PressureCurve.NORMAL -> "La presión del lápiz tal cual"
                PressureCurve.FIRM -> "Hay que apretar más para engrosar"
            },
            fontSize = 12.sp,
            color = PanelMuted,
        )
    }
}

/**
 * Línea ondulada de muestra con la pluma, el color y el grosor actuales. Usa el mismo pincel
 * y el mismo renderizador que la hoja, así que se ve igual que lo que sale al escribir.
 */
@Composable
private fun StrokePreview(pen: PenType, mm: Float, color: Int, pxPerMm: Float, curve: PressureCurve) {
    val renderer = remember { CanvasStrokeRenderer.create(Textures.store) }
    val identity = remember { Matrix() }
    val density = LocalDensity.current
    var widthPx by remember { mutableFloatStateOf(0f) }
    val heightPx = with(density) { 104.dp.toPx() }
    val stroke = remember(pen, mm, color, widthPx, curve) {
        if (widthPx <= 0f) null else wavyStroke(pen, mm, color, pxPerMm, widthPx, heightPx, with(density) { 22.dp.toPx() }, curve)
    }
    Canvas(
        Modifier
            .fillMaxWidth()
            .height(104.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(PanelPaper)
            .border(1.dp, PanelLine, RoundedCornerShape(16.dp))
            .semantics { contentDescription = "Vista previa del trazo: ${PenWidth.label(mm)}" },
    ) {
        if (size.width != widthPx) widthPx = size.width
        // Renglones tenues, como la hoja.
        val gap = 26.dp.toPx()
        var y = gap * 0.5f
        while (y < size.height) {
            drawLine(PanelLine, Offset(0f, y), Offset(size.width, y), strokeWidth = 1f)
            y += gap
        }
        stroke?.let { s -> drawIntoCanvas { renderer.draw(it.nativeCanvas, s, identity) } }
    }
}

/** Trazo de muestra en píxeles de pantalla, con presión pareja como un trazo tranquilo (con la curva). */
private fun wavyStroke(
    pen: PenType,
    mm: Float,
    color: Int,
    pxPerMm: Float,
    width: Float,
    height: Float,
    amplitude: Float,
    curve: PressureCurve,
): Stroke {
    val brush = Pens.brush(pen, PenWidth.screenPx(mm, pxPerMm), color)
    val batch = MutableStrokeInputBatch()
    val input = StrokeInput()
    val left = 28f
    val right = width - 28f
    val n = ((right - left) / 3f).toInt().coerceAtLeast(2)
    for (i in 0..n) {
        val t = i / n.toFloat()
        input.update(
            x = left + (right - left) * t,
            y = height / 2 + amplitude * sin(t * 2 * PI * 1.75).toFloat(),
            elapsedTimeMillis = i * 6L,
            toolType = InputToolType.STYLUS,
            pressure = curve.apply(0.6f),
        )
        batch.add(input)
    }
    return Stroke(brush, batch)
}

/**
 * Slider: la pista se ensancha de izquierda a derecha con el grosor real de cada punto, y el
 * pulgar lleva dentro un círculo del tamaño real del trazo. Al arrastrar, el pulgar sigue al
 * dedo (o al lápiz) y arriba aparece el valor.
 */
@Composable
private fun ThicknessSlider(mm: Float, inkColor: Color, pxPerMm: Float, onChange: (Float) -> Unit) {
    val sliderAccent = Ui.accent
    val sliderMuted = Ui.faint
    val sliderTrack = Ui.divider
    val sliderOnAccent = if (Ui.isDark) Color(0xFF151A3D) else Color.White
    val change by rememberUpdatedState(onChange)
    var dragging by remember { mutableStateOf(false) }
    var fingerX by remember { mutableFloatStateOf(0f) }
    val density = LocalDensity.current
    val pad = with(density) { 22.dp.toPx() }
    val labelPaint = remember(sliderMuted) {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            color = sliderMuted.toArgb()
        }
    }
    val bubblePaint = remember(sliderOnAccent) {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            color = sliderOnAccent.toArgb()
            typeface = Typeface.DEFAULT_BOLD
        }
    }
    val range = PenWidth.MAX_MM - PenWidth.MIN_MM

    Canvas(
        Modifier
            .fillMaxWidth()
            .height(104.dp)
            .semantics {
                contentDescription = "Grosor"
                stateDescription = PenWidth.label(mm)
            }
            .pointerInput(Unit) {
                fun update(x: Float) {
                    val clamped = x.coerceIn(pad, size.width - pad)
                    fingerX = clamped
                    val t = (clamped - pad) / (size.width - 2 * pad)
                    change(PenWidth.MIN_MM + t * range)
                }
                awaitEachGesture {
                    val down = awaitFirstDown()
                    down.consume()
                    dragging = true
                    update(down.position.x)
                    while (true) {
                        val event = awaitPointerEvent()
                        val c = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!c.pressed) break
                        update(c.position.x)
                        c.consume()
                    }
                    dragging = false
                }
            },
    ) {
        val cy = size.height - 34.dp.toPx()
        val x0 = pad
        val x1 = size.width - pad
        val minH = PenWidth.screenPx(PenWidth.MIN_MM, pxPerMm)
        val maxH = PenWidth.screenPx(PenWidth.MAX_MM, pxPerMm)
        val valueX = x0 + (x1 - x0) * (mm - PenWidth.MIN_MM) / range
        val thumbX = if (dragging) fingerX else valueX

        // Fondo de la pista.
        val bgH = 22.dp.toPx()
        drawRoundRect(
            sliderTrack.copy(alpha = 0.55f),
            topLeft = Offset(x0 - bgH / 2, cy - bgH / 2),
            size = Size(x1 - x0 + bgH, bgH),
            cornerRadius = CornerRadius(bgH / 2),
        )
        // Cuña: en cada x, la altura es el grosor real de ese valor.
        val wedge = Path().apply {
            moveTo(x0, cy - minH / 2)
            lineTo(x1, cy - maxH / 2)
            lineTo(x1, cy + maxH / 2)
            lineTo(x0, cy + minH / 2)
            close()
        }
        drawPath(wedge, sliderMuted.copy(alpha = 0.45f))
        clipPath(wedge) {
            drawRect(
                Brush.horizontalGradient(listOf(sliderAccent.copy(alpha = 0.55f), sliderAccent), startX = x0, endX = x1),
                topLeft = Offset(x0, cy - maxH),
                size = Size(thumbX - x0, maxH * 2),
            )
        }

        // Marcas cada 0.1 mm; números cada 0.5.
        labelPaint.textSize = 11.sp.toPx()
        for (i in 1..20) {
            val v = i / 10f
            val x = x0 + (x1 - x0) * (v - PenWidth.MIN_MM) / range
            val major = i % 5 == 0 || i == 1
            drawCircle(
                if (v <= mm + 0.001f) sliderAccent else sliderMuted.copy(alpha = 0.6f),
                radius = if (major) 2.2.dp.toPx() else 1.2.dp.toPx(),
                center = Offset(x, cy + 18.dp.toPx()),
            )
            if (major) {
                drawIntoCanvas {
                    it.nativeCanvas.drawText(String.format(java.util.Locale.US, "%.1f", v), x, cy + 32.dp.toPx(), labelPaint)
                }
            }
        }

        // Pulgar: anillo blanco con sombra y, dentro, el círculo a tamaño real.
        val r = (if (dragging) 20.dp else 17.dp).toPx()
        drawCircle(Color(0x33000000), radius = r + 1.5.dp.toPx(), center = Offset(thumbX, cy + 1.5.dp.toPx()))
        drawCircle(Color.White, radius = r, center = Offset(thumbX, cy))
        drawCircle(sliderAccent, radius = r, center = Offset(thumbX, cy), style = DrawStroke(2.5.dp.toPx()))
        drawCircle(inkColor, radius = PenWidth.screenPx(mm, pxPerMm) / 2, center = Offset(thumbX, cy))

        // Al arrastrar: globito con el valor encima del dedo.
        if (dragging) {
            bubblePaint.textSize = 15.sp.toPx()
            val text = PenWidth.label(mm)
            val bw = bubblePaint.measureText(text) + 20.dp.toPx()
            val bh = 28.dp.toPx()
            val left = (thumbX - bw / 2).coerceIn(0f, size.width - bw)
            val top = cy - r - bh - 8.dp.toPx()
            drawRoundRect(sliderAccent, Offset(left, top), Size(bw, bh), CornerRadius(bh / 2))
            val tip = Path().apply {
                moveTo(thumbX - 6.dp.toPx(), top + bh - 1f)
                lineTo(thumbX + 6.dp.toPx(), top + bh - 1f)
                lineTo(thumbX, top + bh + 6.dp.toPx())
                close()
            }
            drawPath(tip, sliderAccent)
            drawIntoCanvas {
                it.nativeCanvas.drawText(
                    text, left + bw / 2,
                    top + bh / 2 - (bubblePaint.ascent() + bubblePaint.descent()) / 2, bubblePaint,
                )
            }
        }
    }
}

/** 4 accesos rápidos: tocar aplica el grosor; mantener presionado guarda ahí el actual. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun QuickSlots(
    mm: Float,
    slots: List<Float>,
    pxPerMm: Float,
    inkColor: Color,
    onPick: (Float) -> Unit,
    onSave: (Int) -> Unit,
) {
    val haptic = LocalHapticFeedback.current
    var justSaved by remember { mutableStateOf(-1) }
    LaunchedEffect(justSaved) {
        if (justSaved >= 0) {
            delay(1000)
            justSaved = -1
        }
    }
    val density = LocalDensity.current
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        slots.forEachIndexed { i, value ->
            val active = PenWidth.same(value, mm)
            Column(
                Modifier
                    .weight(1f)
                    .height(64.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(if (active) PanelTint else Ui.surface)
                    .border(2.dp, if (active) PanelAccent else Ui.divider, RoundedCornerShape(16.dp))
                    .combinedClickable(
                        onClick = { onPick(value) },
                        onLongClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            onSave(i)
                            justSaved = i
                        },
                    )
                    .semantics {
                        contentDescription = "Acceso rápido ${i + 1}: ${PenWidth.label(value)}. " +
                            "Mantén presionado para guardar el grosor actual"
                    },
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Box(Modifier.height(20.dp), contentAlignment = Alignment.Center) {
                    // Círculo a tamaño real.
                    val d = with(density) { PenWidth.screenPx(value, pxPerMm).toDp() }
                    Box(Modifier.size(d).clip(CircleShape).background(inkColor))
                }
                Text(
                    if (justSaved == i) "✅" else String.format(java.util.Locale.US, "%.1f", value),
                    fontSize = 14.sp,
                    color = if (active) PanelAccent else PanelInk,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                )
            }
        }
    }
}

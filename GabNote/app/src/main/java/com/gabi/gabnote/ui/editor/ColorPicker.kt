package com.gabi.gabnote.ui.editor

import androidx.compose.runtime.ReadOnlyComposable
import com.gabi.gabnote.ui.theme.Ui
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gabi.gabnote.tools.Colors

private val Muted: Color @Composable @ReadOnlyComposable get() = Ui.muted
private val Ink: Color @Composable @ReadOnlyComposable get() = Ui.ink

/**
 * Selector de color: paleta base, últimos 8 usados y selector libre (tono + saturación/brillo).
 * Con el resaltador activo, cada muestra se ve en su tono pastel, que es el que se va a usar.
 */
@Composable
fun ColorPicker(
    current: Int,
    recent: List<Int>,
    highlighter: Boolean,
    onPick: (Int) -> Unit,
) {
    val shown: (Int) -> Int = { if (highlighter) Colors.pastel(it) else it }

    Column(Modifier.width(332.dp).padding(16.dp)) {
        if (highlighter) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Swatch(shown(current), selected = false, size = 28) {}
                Spacer(Modifier.width(10.dp))
                Text("Tono del resaltador (pastel)", fontSize = 13.sp, color = Ink)
            }
            Spacer(Modifier.height(14.dp))
        }

        SectionTitle("Paleta")
        SwatchGrid(Colors.palette, current, shown, onPick)

        if (recent.isNotEmpty()) {
            Spacer(Modifier.height(14.dp))
            SectionTitle("Recientes")
            SwatchGrid(recent, current, shown, onPick)
        }

        Spacer(Modifier.height(14.dp))
        SectionTitle("Libre")
        FreePicker(initial = current, onPick = onPick)
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(text, fontSize = 12.sp, color = Muted, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(bottom = 8.dp))
}

@Composable
private fun SwatchGrid(colors: List<Int>, current: Int, shown: (Int) -> Int, onPick: (Int) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (row in colors.chunked(6)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (c in row) Swatch(shown(c), selected = c == current) { onPick(c) }
            }
        }
    }
}

@Composable
private fun Swatch(color: Int, selected: Boolean, size: Int = 40, onClick: () -> Unit) {
    Box(
        Modifier
            .size(size.dp)
            .clip(CircleShape)
            .background(Color(color))
            .border(if (selected) 3.dp else 1.dp, if (selected) Ui.accent else Ui.swatchEdge, CircleShape)
            .clickable(onClick = onClick),
    )
}

/** Selector libre en HSV: un cuadro de saturación/brillo y una barra de tono. */
@Composable
private fun FreePicker(initial: Int, onPick: (Int) -> Unit) {
    val hsv = remember(initial) { FloatArray(3).also { android.graphics.Color.colorToHSV(initial, it) } }
    var hue by remember(initial) { mutableFloatStateOf(hsv[0]) }
    var sat by remember(initial) { mutableFloatStateOf(hsv[1]) }
    var value by remember(initial) { mutableFloatStateOf(hsv[2]) }
    val color = android.graphics.Color.HSVToColor(floatArrayOf(hue, sat, value))

    // Cuadro saturación (horizontal) / brillo (vertical).
    Canvas(
        Modifier
            .fillMaxWidth()
            .height(130.dp)
            .clip(RoundedCornerShape(8.dp))
            .pointerInput(Unit) {
                fun set(o: Offset) {
                    sat = (o.x / size.width).coerceIn(0f, 1f)
                    value = 1f - (o.y / size.height).coerceIn(0f, 1f)
                }
                detectTapGestures { set(it) }
            }
            .pointerInput(Unit) {
                detectDragGestures { change, _ ->
                    sat = (change.position.x / size.width).coerceIn(0f, 1f)
                    value = 1f - (change.position.y / size.height).coerceIn(0f, 1f)
                }
            },
    ) {
        val pure = Color(android.graphics.Color.HSVToColor(floatArrayOf(hue, 1f, 1f)))
        drawRect(Brush.horizontalGradient(listOf(Color.White, pure)))
        drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color.Black)))
        val c = Offset(sat * size.width, (1f - value) * size.height)
        drawCircle(Color.White, 9.dp.toPx(), c, style = Stroke(3.dp.toPx()))
    }
    Spacer(Modifier.height(10.dp))
    // Barra de tono.
    Canvas(
        Modifier
            .fillMaxWidth()
            .height(22.dp)
            .clip(RoundedCornerShape(11.dp))
            .pointerInput(Unit) { detectTapGestures { hue = (it.x / size.width).coerceIn(0f, 1f) * 360f } }
            .pointerInput(Unit) {
                detectDragGestures { change, _ -> hue = (change.position.x / size.width).coerceIn(0f, 1f) * 360f }
            },
    ) {
        val stops = (0..6).map { Color(android.graphics.Color.HSVToColor(floatArrayOf(it * 60f, 1f, 1f))) }
        drawRect(Brush.horizontalGradient(stops))
        drawCircle(Color.White, 9.dp.toPx(), Offset(hue / 360f * size.width, size.height / 2), style = Stroke(3.dp.toPx()))
    }
    Spacer(Modifier.height(10.dp))
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .size(32.dp)
                .clip(CircleShape)
                .background(Color(color))
                .border(1.dp, Ui.swatchEdge, CircleShape),
        )
        Spacer(Modifier.weight(1f))
        TextButton(onClick = { onPick(color) }) { Text("Usar este color") }
    }
}

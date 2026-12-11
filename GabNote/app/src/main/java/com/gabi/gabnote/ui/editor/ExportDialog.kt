package com.gabi.gabnote.ui.editor

import androidx.compose.runtime.ReadOnlyComposable
import com.gabi.gabnote.ui.theme.Ui
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val Muted: Color @Composable @ReadOnlyComposable get() = Ui.muted
private val Red: Color @Composable @ReadOnlyComposable get() = Ui.danger

private enum class Range { ALL, CURRENT, CUSTOM }

/**
 * Exportar (Etapas 15, 29b y 31): formato (PDF o PNG de la hoja actual), qué hojas van al PDF
 * (todas, la actual o desde–hasta), con o sin cintas y, si hay, con o sin capas ocultas. Después,
 * "Guardar…" (elige dónde con el selector de archivos) o "Compartir" (hoja de compartir de Android).
 */
@Composable
fun ExportDialog(vm: EditorViewModel, onSave: () -> Unit, onShare: () -> Unit) {
    val total = vm.pages.size.coerceAtLeast(1)
    val current = vm.pageIndex + 1
    var format by remember { mutableStateOf(EditorViewModel.ExportFormat.PDF) }
    var range by remember { mutableStateOf(Range.ALL) }
    var fromText by remember { mutableStateOf("1") }
    var toText by remember { mutableStateOf(total.toString()) }
    var tapes by remember { mutableStateOf(true) }
    var hidden by remember { mutableStateOf(false) }
    val hiddenCount = vm.hiddenLayerCount

    val (from, to) = when (range) {
        Range.ALL -> 1 to total
        Range.CURRENT -> current to current
        Range.CUSTOM -> (fromText.toIntOrNull() ?: 0) to (toText.toIntOrNull() ?: 0)
    }
    val rangeOk = format == EditorViewModel.ExportFormat.PNG || (from in 1..total && to in from..total)

    fun choose(): Boolean {
        if (!rangeOk) return false
        vm.exportOptions = EditorViewModel.ExportOptions(format, from, to, tapes, hidden && hiddenCount > 0)
        vm.askExport = false
        return true
    }

    AlertDialog(
        onDismissRequest = { vm.askExport = false },
        title = { Text("📤 Exportar") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text("Formato", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = format == EditorViewModel.ExportFormat.PDF,
                        onClick = { format = EditorViewModel.ExportFormat.PDF },
                        label = { Text("📄 PDF") },
                    )
                    FilterChip(
                        selected = format == EditorViewModel.ExportFormat.PNG,
                        onClick = { format = EditorViewModel.ExportFormat.PNG },
                        label = { Text("🖼️ Imagen PNG") },
                    )
                }
                Spacer(Modifier.height(8.dp))
                if (format == EditorViewModel.ExportFormat.PDF) {
                    Text("Hojas", fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                    RangeRow(range == Range.ALL, { range = Range.ALL }) {
                        Text("Todo el cuaderno ($total ${if (total == 1) "hoja" else "hojas"})")
                    }
                    RangeRow(range == Range.CURRENT, { range = Range.CURRENT }) { Text("Hoja actual ($current)") }
                    RangeRow(range == Range.CUSTOM, { range = Range.CUSTOM }) {
                        Text("Desde")
                        Spacer(Modifier.width(8.dp))
                        PageField(fromText, { fromText = it; range = Range.CUSTOM })
                        Spacer(Modifier.width(8.dp))
                        Text("hasta")
                        Spacer(Modifier.width(8.dp))
                        PageField(toText, { toText = it; range = Range.CUSTOM })
                    }
                    if (!rangeOk) Text("Elige hojas entre 1 y $total (la primera no puede ser mayor).", color = Red, fontSize = 12.sp)
                } else {
                    Text("La hoja actual ($current), al doble de resolución.", color = Muted, fontSize = 13.sp)
                }
                Spacer(Modifier.height(8.dp))
                CheckRow(tapes, { tapes = it }, "Incluir las cintas 🩹", "Tapan lo que cubren.")
                if (hiddenCount > 0) {
                    CheckRow(
                        hidden, { hidden = it }, "Incluir las capas ocultas 🗂️",
                        if (hiddenCount == 1) "Hay 1 capa oculta en el cuaderno." else "Hay $hiddenCount capas ocultas en el cuaderno.",
                    )
                }
                Spacer(Modifier.height(4.dp))
                Text("Se crea un archivo nuevo; el cuaderno no cambia.", color = Muted, fontSize = 12.sp)
            }
        },
        confirmButton = {
            Row {
                TextButton(onClick = { if (choose()) onShare() }, enabled = rangeOk) { Text("Compartir") }
                TextButton(onClick = { if (choose()) onSave() }, enabled = rangeOk) { Text("Guardar…") }
            }
        },
        dismissButton = { TextButton(onClick = { vm.askExport = false }) { Text("Cancelar") } },
    )
}

@Composable
private fun RangeRow(selected: Boolean, onSelect: () -> Unit, content: @Composable () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onSelect).padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = onSelect)
        content()
    }
}

@Composable
private fun PageField(value: String, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = { v -> onChange(v.filter(Char::isDigit).take(4)) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        modifier = Modifier.width(76.dp),
    )
}

/** Una casilla con título y detalle. */
@Composable
private fun CheckRow(checked: Boolean, onChange: (Boolean) -> Unit, title: String, detail: String) {
    Row(
        Modifier.fillMaxWidth().clickable { onChange(!checked) }.padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = checked, onCheckedChange = onChange)
        Column {
            Text(title, fontSize = 15.sp)
            Text(detail, fontSize = 12.sp, color = Muted)
        }
    }
}

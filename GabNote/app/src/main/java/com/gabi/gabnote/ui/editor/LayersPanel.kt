package com.gabi.gabnote.ui.editor

import androidx.compose.runtime.ReadOnlyComposable
import com.gabi.gabnote.ui.theme.Ui
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gabi.gabnote.canvas.LayerInfo

private val Ink: Color @Composable @ReadOnlyComposable get() = Ui.ink
private val Muted: Color @Composable @ReadOnlyComposable get() = Ui.muted
private val Accent: Color @Composable @ReadOnlyComposable get() = Ui.accent
private val Tile: Color @Composable @ReadOnlyComposable get() = Ui.tile

/**
 * Panel de capas de la hoja (Etapa 29a): la de arriba primero. Tocar una la hace activa (ahí se
 * dibuja); 👁 la muestra u oculta; 🔒 la bloquea; ⋮ renombrar, subir, bajar o borrar.
 */
@Composable
fun LayersPanel(vm: EditorViewModel, onClose: () -> Unit, modifier: Modifier = Modifier, inSheet: Boolean = false) {
    var renaming by remember { mutableStateOf<LayerInfo?>(null) }
    var deleting by remember { mutableStateOf<LayerInfo?>(null) }
    SidePanelFrame("Capas", onClose, modifier, inSheet) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = vm::addLayer) { Text("＋ Nueva capa", color = Accent, fontSize = 15.sp) }
            val top = vm.layers.lastIndex
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(vm.layers.asReversed(), key = { it.key ?: -1L }) { layer ->
                    val index = vm.layers.indexOf(layer)
                    LayerRow(
                        layer = layer,
                        active = layer.key == vm.activeLayer,
                        canUp = index < top,
                        canDown = index > 0,
                        onSelect = { vm.selectLayer(layer) },
                        onVisible = { vm.toggleLayerVisible(layer) },
                        onLocked = { vm.toggleLayerLocked(layer) },
                        onRename = { renaming = layer },
                        onMove = { up -> vm.moveLayer(layer, up) },
                        onDelete = { deleting = layer },
                    )
                }
            }
            Text(
                "Se dibuja en la capa marcada. Lo de una capa bloqueada no se borra ni se selecciona; " +
                    "una capa oculta no se ve ni sale en el PDF.",
                color = Muted, fontSize = 12.sp,
            )
        }
    }
    renaming?.let { layer ->
        var name by remember(layer) { mutableStateOf(layer.name) }
        AlertDialog(
            onDismissRequest = { renaming = null },
            title = { Text("Renombrar capa") },
            text = { OutlinedTextField(value = name, onValueChange = { name = it }, singleLine = true, modifier = Modifier.fillMaxWidth()) },
            confirmButton = {
                TextButton(onClick = { vm.renameLayer(layer, name); renaming = null }, enabled = name.isNotBlank()) { Text("Guardar") }
            },
            dismissButton = { TextButton(onClick = { renaming = null }) { Text("Cancelar") } },
        )
    }
    deleting?.let { layer ->
        val count = vm.layerItemCount(layer)
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("¿Borrar la capa \"${layer.name}\"?") },
            text = {
                Text(
                    if (count == 0) "Está vacía."
                    else "Se borra con lo que tiene ($count ${if (count == 1) "cosa" else "cosas"}). No se puede deshacer."
                )
            },
            confirmButton = {
                TextButton(onClick = { vm.deleteLayer(layer); deleting = null }) { Text("Borrar", color = Ui.danger) }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancelar") } },
        )
    }
}

@Composable
private fun LayerRow(
    layer: LayerInfo,
    active: Boolean,
    canUp: Boolean,
    canDown: Boolean,
    onSelect: () -> Unit,
    onVisible: () -> Unit,
    onLocked: () -> Unit,
    onRename: () -> Unit,
    onMove: (up: Boolean) -> Unit,
    onDelete: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(if (active) Ui.selected else Tile)
            .border(2.dp, if (active) Accent else Color.Transparent, RoundedCornerShape(12.dp))
            .clickable(onClick = onSelect)
            .padding(horizontal = 6.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TextButton(onClick = onVisible) { Text(if (layer.visible) "👁" else "🚫", fontSize = 18.sp) }
        Text(
            layer.name + if (active) "  ✏️" else "",
            color = Ink,
            fontSize = 15.sp,
            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).alpha(if (layer.visible) 1f else 0.5f),
        )
        TextButton(onClick = onLocked) { Text(if (layer.locked) "🔒" else "🔓", fontSize = 18.sp) }
        Box {
            TextButton(onClick = { menu = true }) { Text("⋮", fontSize = 20.sp, color = Muted) }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(text = { Text("Renombrar") }, onClick = { menu = false; onRename() })
                if (canUp) DropdownMenuItem(text = { Text("⬆️ Subir") }, onClick = { menu = false; onMove(true) })
                if (canDown) DropdownMenuItem(text = { Text("⬇️ Bajar") }, onClick = { menu = false; onMove(false) })
                if (!layer.isPrincipal) {
                    DropdownMenuItem(text = { Text("Borrar", color = Ui.danger) }, onClick = { menu = false; onDelete() })
                }
            }
        }
    }
}

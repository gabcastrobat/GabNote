package com.gabi.gabnote.ui.library

import androidx.compose.runtime.ReadOnlyComposable
import com.gabi.gabnote.ui.theme.Ui
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gabi.gabnote.data.entity.FolderEntity

private val Ink: Color @Composable @ReadOnlyComposable get() = Ui.ink
private val Muted: Color @Composable @ReadOnlyComposable get() = Ui.muted
private val Danger: Color @Composable @ReadOnlyComposable get() = Ui.danger

/** Título de una sección de la biblioteca ("⭐ Favoritos", "Carpetas"...). */
@Composable
internal fun SectionTitle(text: String) {
    Text(text, color = Muted, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 4.dp))
}

/** Botón del orden: muestra el elegido y abre la lista. */
@Composable
internal fun SortButton(current: LibrarySort, onPick: (LibrarySort) -> Unit, compact: Boolean = false) {
    var open by remember { mutableStateOf(false) }
    Box {
        // Etapa 19: en el celular solo la flecha, para que el título "Cuadernos" no se corte.
        TextButton(onClick = { open = true }) { Text(if (compact) "↕" else "↕ ${current.label}", color = Ink, fontSize = if (compact) 20.sp else 14.sp) }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            for (s in LibrarySort.entries) {
                DropdownMenuItem(
                    text = { Text((if (s == current) "✓  " else "     ") + s.label) },
                    onClick = { open = false; onPick(s) },
                )
            }
        }
    }
}

/** Menú de una carpeta (⋮ o mantener presionado). */
@Composable
private fun FolderMenu(open: Boolean, onDismiss: () -> Unit, onEdit: () -> Unit, onDelete: () -> Unit) {
    DropdownMenu(expanded = open, onDismissRequest = onDismiss) {
        DropdownMenuItem(text = { Text("Renombrar o cambiar color") }, onClick = { onDismiss(); onEdit() })
        DropdownMenuItem(text = { Text("Borrar carpeta", color = Danger) }, onClick = { onDismiss(); onDelete() })
    }
}

/** Carpeta en la cuadrícula de la tablet. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun FolderCard(folder: FolderEntity, count: Int, onOpen: () -> Unit, onEdit: () -> Unit, onDelete: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    Column {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(0.75f)
                .combinedClickable(onClick = onOpen, onLongClick = { menu = true }),
        ) {
            // Pestaña de la carpeta y su cuerpo.
            Box(
                Modifier
                    .padding(top = 14.dp)
                    .width(70.dp)
                    .height(26.dp)
                    .clip(RoundedCornerShape(topStart = 10.dp, topEnd = 10.dp))
                    .background(Color(folder.color).copy(alpha = 0.8f)),
            )
            Box(
                Modifier
                    .padding(top = 34.dp)
                    .fillMaxWidth()
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color(folder.color)),
                contentAlignment = Alignment.Center,
            ) {
                Text("📁", fontSize = 40.sp)
            }
        }
        Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(folder.name, color = Ink, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(cuadernos(count), color = Muted, fontSize = 12.sp)
            }
            Box {
                MenuDots { menu = true }
                FolderMenu(menu, { menu = false }, onEdit, onDelete)
            }
        }
    }
}

/** Carpeta en la lista del celular. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun FolderRow(
    folder: FolderEntity, count: Int, onOpen: () -> Unit, onEdit: () -> Unit, onDelete: () -> Unit,
    /** false en los resultados de búsqueda: solo abre. */
    menu: Boolean = true,
) {
    var open by remember { mutableStateOf(false) }
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(Ui.surface)
            .combinedClickable(onClick = onOpen, onLongClick = { if (menu) open = true })
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(width = 52.dp, height = 42.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(Color(folder.color)),
            contentAlignment = Alignment.Center,
        ) { Text("📁", fontSize = 20.sp) }
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(folder.name, color = Ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (count >= 0) Text(cuadernos(count), color = Muted, fontSize = 13.sp)
        }
        if (menu) Box {
            MenuDots { open = true }
            FolderMenu(open, { open = false }, onEdit, onDelete)
        }
    }
}

@Composable
internal fun MenuDots(onClick: () -> Unit) {
    Text(
        "⋮",
        fontSize = 22.sp,
        color = Muted,
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 4.dp),
    )
}

private fun cuadernos(n: Int) = if (n == 1) "1 cuaderno" else "$n cuadernos"

/** Crear o editar una carpeta: nombre y color. */
@Composable
internal fun FolderDialog(
    title: String,
    initialName: String,
    initialColor: Int,
    confirm: String,
    onDismiss: () -> Unit,
    onDone: (name: String, color: Int) -> Unit,
) {
    var name by remember { mutableStateOf(initialName) }
    var color by remember { mutableStateOf(initialColor) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Nombre (por ejemplo, la materia)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(16.dp))
                Text("Color", color = Muted, fontSize = 13.sp)
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    for (c in CoverColors) {
                        Box(
                            Modifier
                                .size(32.dp)
                                .clip(CircleShape)
                                .background(Color(c))
                                .border(if (c == color) 3.dp else 0.dp, Ink, CircleShape)
                                .clickable { color = c },
                        )
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onDone(name, color) }) { Text(confirm) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

/** "Mover a carpeta…": la raíz, las carpetas o una nueva. */
@Composable
internal fun MoveDialog(
    notebookTitle: String,
    current: Long?,
    folders: List<FolderEntity>,
    onDismiss: () -> Unit,
    onMove: (Long?) -> Unit,
    onNewFolder: () -> Unit,
) {
    var choice by remember { mutableStateOf(current) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Mover \"$notebookTitle\"") },
        text = {
            Column(Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState())) {
                FolderOption("Sin carpeta (en la raíz)", null, choice == null) { choice = null }
                for (f in folders) FolderOption("📁  ${f.name}", f.color, choice == f.id) { choice = f.id }
                TextButton(onClick = onNewFolder) { Text("+ Nueva carpeta…") }
            }
        },
        confirmButton = { TextButton(onClick = { onMove(choice) }) { Text("Mover") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

@Composable
private fun FolderOption(label: String, color: Int?, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = onClick)
        if (color != null) Box(Modifier.size(12.dp).clip(CircleShape).background(Color(color)))
        Text(label, color = Ink, fontSize = 15.sp, modifier = Modifier.padding(start = 8.dp))
    }
}

/** Borrar una carpeta: pregunta qué hacer con sus cuadernos. */
@Composable
internal fun DeleteFolderDialog(
    folder: FolderEntity,
    count: Int,
    onDismiss: () -> Unit,
    onDelete: (deleteNotebooks: Boolean) -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("¿Borrar la carpeta \"${folder.name}\"?") },
        text = {
            Text(
                if (count == 0) "Está vacía."
                else "Tiene ${cuadernos(count)}. Puedes pasarlos a la raíz de la biblioteca o borrarlos también " +
                    "(con todo lo escrito; eso no se puede deshacer)."
            )
        },
        confirmButton = {
            Column(horizontalAlignment = Alignment.End) {
                if (count == 0) {
                    TextButton(onClick = { onDelete(false) }) { Text("Borrar", color = Danger) }
                } else {
                    TextButton(onClick = { onDelete(false) }) { Text("Pasar los cuadernos a la raíz") }
                    TextButton(onClick = { onDelete(true) }) { Text("Borrar también los cuadernos", color = Danger) }
                }
                TextButton(onClick = onDismiss) { Text("Cancelar") }
            }
        },
    )
}

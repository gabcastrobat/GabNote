package com.gabi.gabnote.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import com.gabi.gabnote.model.Notebook
import com.gabi.gabnote.model.Template
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(vm: NotesViewModel, snackbar: SnackbarHostState) {
    var showNew by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<Notebook?>(null) }
    var deleting by remember { mutableStateOf<Notebook?>(null) }
    var menu by remember { mutableStateOf(false) }

    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) vm.exportBackup(uri)
    }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.importBackup(uri)
    }
    val folderLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) vm.setBackupFolder(uri)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("GabNote", fontWeight = FontWeight.Bold) },
                actions = {
                    Box {
                        IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, contentDescription = "Menú") }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            DropdownMenuItem(
                                text = { Text("Exportar backup (.zip)") },
                                onClick = {
                                    menu = false
                                    exportLauncher.launch("gabnote-backup-${today()}.zip")
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("Importar backup") },
                                onClick = {
                                    menu = false
                                    importLauncher.launch(
                                        arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream")
                                    )
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("Carpeta de backup automático") },
                                onClick = {
                                    menu = false
                                    folderLauncher.launch(null)
                                },
                            )
                        }
                    }
                },
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { showNew = true },
                icon = { Icon(Icons.Filled.Add, contentDescription = null) },
                text = { Text("Nuevo cuaderno") },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { pad ->
        Column(
            Modifier
                .padding(pad)
                .fillMaxSize()
        ) {
            BackupBanner(folder = vm.backupFolder, onChoose = { folderLauncher.launch(null) })

            when {
                !vm.loaded -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }

                vm.notebooks.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("📓", style = MaterialTheme.typography.displayMedium)
                        Spacer(Modifier.padding(6.dp))
                        Text("Todavía no tienes cuadernos", style = MaterialTheme.typography.titleMedium)
                        Text("Crea uno por materia con el botón de abajo", style = MaterialTheme.typography.bodyMedium)
                    }
                }

                else -> LazyVerticalGrid(
                    columns = GridCells.Adaptive(170.dp),
                    contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 96.dp),
                    horizontalArrangement = Arrangement.spacedBy(20.dp),
                    verticalArrangement = Arrangement.spacedBy(20.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    items(vm.notebooks, key = { it.id }) { nb ->
                        NotebookCard(
                            nb = nb,
                            onOpen = { vm.openNotebook(nb.id) },
                            onEdit = { editing = nb },
                            onDelete = { deleting = nb },
                        )
                    }
                }
            }
        }
    }

    if (showNew) {
        NotebookDialog(
            initial = null,
            onDismiss = { showNew = false },
            onSave = { title, color, template ->
                showNew = false
                vm.createNotebook(title, color, template)
            },
        )
    }

    editing?.let { nb ->
        NotebookDialog(
            initial = nb,
            onDismiss = { editing = null },
            onSave = { title, color, _ ->
                editing = null
                vm.editNotebook(nb.id, title, color)
            },
        )
    }

    deleting?.let { nb ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("¿Borrar \"${nb.title}\"?") },
            text = { Text("Se borran sus ${nb.pageIds.size} páginas. Solo podrás recuperarlo desde un backup.") },
            confirmButton = {
                TextButton(onClick = {
                    deleting = null
                    vm.deleteNotebook(nb.id)
                }) { Text("Borrar", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancelar") } },
        )
    }
}

@Composable
private fun BackupBanner(folder: String?, onChoose: () -> Unit) {
    if (folder == null) {
        Card(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 8.dp)
        ) {
            Row(
                Modifier.padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "🛟 Activa el backup automático para no perder nunca tus notas",
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.bodyMedium,
                )
                TextButton(onClick = onChoose) { Text("Elegir carpeta") }
            }
        }
    } else {
        Text(
            "🛟 Backup automático en: $folder",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
        )
    }
}

@Composable
private fun NotebookCard(nb: Notebook, onOpen: () -> Unit, onEdit: () -> Unit, onDelete: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(12.dp)
    Column(
        Modifier
            .clip(shape)
            .clickable(onClick = onOpen)
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(0.75f)
                .clip(shape)
                .background(Color(nb.color))
        ) {
            // lomo del cuaderno
            Box(
                Modifier
                    .fillMaxHeight()
                    .width(14.dp)
                    .background(Color.Black.copy(alpha = 0.18f))
            )
            Text(
                nb.title,
                color = Color.White,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(start = 26.dp, end = 12.dp, bottom = 16.dp),
            )
            Box(Modifier.align(Alignment.TopEnd)) {
                IconButton(onClick = { menu = true }) {
                    Icon(Icons.Filled.MoreVert, contentDescription = "Opciones", tint = Color.White)
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text("Editar") }, onClick = { menu = false; onEdit() })
                    DropdownMenuItem(text = { Text("Borrar") }, onClick = { menu = false; onDelete() })
                }
            }
        }
        Text(
            "${nb.pageIds.size} pág. · ${shortDate(nb.updatedAt)}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 4.dp, top = 6.dp, bottom = 4.dp),
        )
    }
}

@Composable
private fun NotebookDialog(
    initial: Notebook?,
    onDismiss: () -> Unit,
    onSave: (title: String, color: Int, template: Template) -> Unit,
) {
    var title by remember { mutableStateOf(initial?.title ?: "") }
    var color by remember { mutableIntStateOf(initial?.color ?: COVER_COLORS[0]) }
    var template by remember { mutableStateOf(initial?.template ?: Template.LINED) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "Nuevo cuaderno" else "Editar cuaderno") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("Nombre (ej. Ecuaciones Diferenciales)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text("Color", style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    COVER_COLORS.forEach { c -> ColorDot(c, selected = c == color) { color = c } }
                }
                if (initial == null) {
                    Text("Plantilla de las páginas", style = MaterialTheme.typography.labelLarge)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Template.entries.forEach { t ->
                            ChoiceChip(t.label, selected = t == template) { template = t }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onSave(title.trim(), color, template) }) { Text("Guardar") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

private fun today(): String = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())

private fun shortDate(millis: Long): String =
    SimpleDateFormat("d MMM", Locale.forLanguageTag("es")).format(Date(millis))

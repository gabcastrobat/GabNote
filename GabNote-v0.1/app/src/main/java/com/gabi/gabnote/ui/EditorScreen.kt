package com.gabi.gabnote.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.gabi.gabnote.model.Template
import com.gabi.gabnote.model.Tool

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditorScreen(vm: NotesViewModel, snackbar: SnackbarHostState) {
    val nb = vm.openNotebook ?: return
    var menu by remember { mutableStateOf(false) }
    var templateMenu by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }

    val pdfLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        if (uri != null) vm.exportPdf(uri)
    }

    BackHandler { vm.closeNotebook() }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(nb.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = { vm.closeNotebook() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Volver")
                    }
                },
                actions = {
                    Box {
                        TextButton(onClick = { templateMenu = true }) {
                            Text("Plantilla: ${vm.page?.template?.label ?: "…"}")
                        }
                        DropdownMenu(expanded = templateMenu, onDismissRequest = { templateMenu = false }) {
                            Template.entries.forEach { t ->
                                DropdownMenuItem(
                                    text = { Text(t.label) },
                                    onClick = {
                                        templateMenu = false
                                        vm.setTemplate(t)
                                    },
                                )
                            }
                        }
                    }
                    IconButton(onClick = { confirmDelete = true }) {
                        Icon(Icons.Filled.Delete, contentDescription = "Borrar página")
                    }
                    Box {
                        IconButton(onClick = { menu = true }) {
                            Icon(Icons.Filled.MoreVert, contentDescription = "Más opciones")
                        }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            DropdownMenuItem(
                                text = { Text("Exportar cuaderno a PDF") },
                                onClick = {
                                    menu = false
                                    pdfLauncher.launch("${safeFileName(nb.title)}.pdf")
                                },
                            )
                            DropdownMenuItem(
                                text = { Text("Limpiar página") },
                                onClick = {
                                    menu = false
                                    vm.clearPage()
                                },
                            )
                        }
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { pad ->
        Column(
            Modifier
                .padding(pad)
                .fillMaxSize()
        ) {
            Toolbar(vm)

            Box(
                Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                val page = vm.page
                if (page == null) {
                    CircularProgressIndicator(Modifier.align(Alignment.Center))
                } else {
                    PageCanvas(
                        page = page,
                        tool = vm.tool,
                        color = vm.currentColor,
                        width = vm.currentWidth,
                        stylusOnly = vm.stylusOnly,
                        onStroke = vm::addStroke,
                        onEraseStart = vm::eraseStart,
                        onErase = vm::eraseAt,
                        onEraseEnd = vm::eraseEnd,
                    )
                }
            }

            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = { vm.goToPage(vm.pageIndex - 1) }, enabled = vm.pageIndex > 0) {
                    Text("◀ Anterior")
                }
                Text(
                    "${vm.pageIndex + 1} / ${nb.pageIds.size}",
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
                TextButton(
                    onClick = { vm.goToPage(vm.pageIndex + 1) },
                    enabled = vm.pageIndex < nb.pageIds.size - 1,
                ) {
                    Text("Siguiente ▶")
                }
                Spacer(Modifier.width(24.dp))
                OutlinedButton(onClick = { vm.addPage() }) { Text("+ Página") }
            }
        }
    }

    if (confirmDelete) {
        val onlyOne = nb.pageIds.size <= 1
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(if (onlyOne) "¿Dejar la página en blanco?" else "¿Borrar esta página?") },
            text = {
                Text(
                    if (onlyOne) "Es la única página del cuaderno, así que solo se borra lo escrito. Puedes deshacerlo."
                    else "La página se elimina del cuaderno. Solo podrás recuperarla desde un backup."
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    vm.deletePage()
                }) { Text("Borrar", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancelar") } },
        )
    }
}

@Composable
private fun Toolbar(vm: NotesViewModel) {
    Surface(tonalElevation = 2.dp) {
        Row(
            Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ChoiceChip("✒️ Pluma", vm.tool == Tool.PEN) { vm.selectTool(Tool.PEN) }
            ChoiceChip("🖍️ Resaltador", vm.tool == Tool.HIGHLIGHTER) { vm.selectTool(Tool.HIGHLIGHTER) }
            ChoiceChip("🧽 Borrador", vm.tool == Tool.ERASER) { vm.selectTool(Tool.ERASER) }

            if (vm.tool != Tool.ERASER) {
                VerticalSeparator()
                val colors = if (vm.tool == Tool.HIGHLIGHTER) HL_COLORS else PEN_COLORS
                colors.forEach { c ->
                    ColorDot(c, selected = c == vm.currentColor) { vm.selectColor(c) }
                }
                VerticalSeparator()
                val widths = if (vm.tool == Tool.HIGHLIGHTER) HL_WIDTHS else PEN_WIDTHS
                widths.forEachIndexed { i, w ->
                    WidthDot(level = i, selected = w == vm.currentWidth) { vm.selectWidth(w) }
                }
            }

            VerticalSeparator()
            TextButton(onClick = { vm.undo() }, enabled = vm.canUndo) { Text("↶ Deshacer") }
            TextButton(onClick = { vm.redo() }, enabled = vm.canRedo) { Text("↷ Rehacer") }

            VerticalSeparator()
            Text("Solo lápiz", style = MaterialTheme.typography.labelLarge)
            Switch(checked = vm.stylusOnly, onCheckedChange = { vm.changeStylusOnly(it) })
        }
    }
}

private fun safeFileName(name: String) = name.replace(Regex("[\\\\/:*?\"<>|]"), "_").ifBlank { "cuaderno" }

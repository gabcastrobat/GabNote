package com.gabi.gabnote.ui.library

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items as lazyItems
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gabi.gabnote.data.dao.NotebookSummary
import com.gabi.gabnote.tools.PageTemplate
import com.gabi.gabnote.ui.account.AccountButton
import com.gabi.gabnote.ui.account.InitialUploadCard
import com.gabi.gabnote.ui.account.SyncStatusChip
import java.text.DateFormat
import java.util.Date

private val Background = Color(0xFFF4F5F8)
private val Ink = Color(0xFF1F2330)
private val Muted = Color(0xFF6B7180)
private val Accent = Color(0xFF3F51B5)

/** Pantalla de inicio: los cuadernos, con crear, renombrar y borrar. */
@Composable
fun LibraryScreen(vm: LibraryViewModel, onOpen: (Long) -> Unit, onAccount: () -> Unit = {}, onSettings: () -> Unit = {}) {
    val notebooks by vm.notebooks.collectAsState()
    var creating by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<NotebookSummary?>(null) }
    var deleting by remember { mutableStateOf<NotebookSummary?>(null) }
    // 📄 Selector de archivos de Android (ACTION_OPEN_DOCUMENT), solo PDF.
    val pickPdf = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.openPdf(uri, onOpen)
    }

    // Etapa 19: en el celular, una columna con filas compactas.
    val compact = androidx.compose.ui.platform.LocalConfiguration.current.smallestScreenWidthDp < 600
    Column(
        Modifier
            .fillMaxSize()
            .background(Background)
            .statusBarsPadding(),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "Cuadernos",
                fontSize = if (compact) 24.sp else 30.sp,
                fontWeight = FontWeight.Bold,
                color = Ink,
                modifier = Modifier.weight(1f).padding(
                    start = if (compact) 16.dp else 32.dp, top = if (compact) 16.dp else 28.dp, bottom = 8.dp,
                ),
            )
            // Etapa 16: cuenta para sincronizar.
            // Etapa 18: estado de la sincronización.
            Box(Modifier.padding(top = 20.dp)) { SyncStatusChip() }
            Box(Modifier.padding(top = 20.dp)) { AccountButton(onClick = onAccount) }
            // Etapa 21: ajustes (backup y restaurar).
            Box(Modifier.padding(top = 20.dp, end = if (compact) 8.dp else 24.dp)) {
                TextButton(onClick = onSettings) { Text("⚙️", fontSize = 20.sp) }
            }
        }
        RestoredNotice()
        InitialUploadCard()
        if (compact) {
            androidx.compose.foundation.lazy.LazyColumn(
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CompactAction("+  Nuevo cuaderno", Modifier.weight(1f)) { creating = true }
                        CompactAction(if (vm.openingPdf) "Abriendo PDF…" else "📄  Abrir PDF", Modifier.weight(1f)) {
                            if (!vm.openingPdf) {
                                runCatching { pickPdf.launch(arrayOf("application/pdf")) }
                                    .onFailure { vm.pdfError = "No hay un selector de archivos disponible." }
                            }
                        }
                    }
                }
                lazyItems(notebooks.orEmpty(), key = { it.id }) { notebook ->
                    NotebookRow(
                        notebook = notebook,
                        onOpen = { onOpen(notebook.id) },
                        onRename = { renaming = notebook },
                        onDelete = { deleting = notebook },
                    )
                }
            }
        } else LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = 180.dp),
            contentPadding = PaddingValues(24.dp),
            horizontalArrangement = Arrangement.spacedBy(20.dp),
            verticalArrangement = Arrangement.spacedBy(24.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            item { NewNotebookCard(onClick = { creating = true }) }
            item {
                OpenPdfCard(busy = vm.openingPdf, onClick = {
                    runCatching { pickPdf.launch(arrayOf("application/pdf")) }
                        .onFailure { vm.pdfError = "No hay un selector de archivos disponible." }
                })
            }
            items(notebooks.orEmpty(), key = { it.id }) { notebook ->
                NotebookCard(
                    notebook = notebook,
                    onOpen = { onOpen(notebook.id) },
                    onRename = { renaming = notebook },
                    onDelete = { deleting = notebook },
                )
            }
        }
    }

    if (creating) {
        CreateDialog(
            defaultTitle = "Cuaderno ${(notebooks?.size ?: 0) + 1}",
            onDismiss = { creating = false },
            onCreate = { title, template ->
                creating = false
                vm.create(title, template, onOpen)
            },
        )
    }
    renaming?.let { notebook ->
        RenameDialog(
            current = notebook.title,
            onDismiss = { renaming = null },
            onRename = {
                vm.rename(notebook.id, it)
                renaming = null
            },
        )
    }
    vm.pdfError?.let { message ->
        AlertDialog(
            onDismissRequest = { vm.pdfError = null },
            title = { Text("📄 No se pudo abrir el PDF") },
            text = { Text(message) },
            confirmButton = { TextButton(onClick = { vm.pdfError = null }) { Text("Entendido") } },
        )
    }
    deleting?.let { notebook ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("¿Borrar \"${notebook.title}\"?") },
            text = {
                val pdf = if (notebook.isPdf) " y la copia del PDF guardada en la app" else ""
                Text("Se borran sus ${notebook.pageCount} hojas, todo lo escrito$pdf. No se puede deshacer.")
            },
            confirmButton = {
                TextButton(onClick = {
                    vm.delete(notebook.id)
                    deleting = null
                }) { Text("Borrar", color = Color(0xFFC62828)) }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancelar") } },
        )
    }
}

@Composable
private fun NewNotebookCard(onClick: () -> Unit) {
    Column {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(0.75f)
                .clip(RoundedCornerShape(14.dp))
                .border(2.dp, Color(0xFFC5CAD6), RoundedCornerShape(14.dp))
                .clickable(onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Text("+", fontSize = 48.sp, color = Muted)
        }
        Text(
            "Nuevo cuaderno",
            color = Muted,
            fontSize = 15.sp,
            modifier = Modifier.padding(top = 10.dp),
        )
    }
}

/** 📄 Abrir PDF: crea un cuaderno con una hoja por página. */
@Composable
private fun OpenPdfCard(busy: Boolean, onClick: () -> Unit) {
    Column {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(0.75f)
                .clip(RoundedCornerShape(14.dp))
                .border(2.dp, Color(0xFFC5CAD6), RoundedCornerShape(14.dp))
                .clickable(enabled = !busy, onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            if (busy) CircularProgressIndicator(color = Accent)
            else Text("📄", fontSize = 48.sp)
        }
        Text(
            if (busy) "Abriendo PDF…" else "Abrir PDF",
            color = Muted,
            fontSize = 15.sp,
            modifier = Modifier.padding(top = 10.dp),
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun NotebookCard(
    notebook: NotebookSummary,
    onOpen: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }
    Column {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(0.75f)
                .clip(RoundedCornerShape(topStart = 6.dp, bottomStart = 6.dp, topEnd = 14.dp, bottomEnd = 14.dp))
                .background(Color(notebook.coverColor))
                .combinedClickable(onClick = onOpen, onLongClick = { menuOpen = true }),
        ) {
            // Lomo
            Box(
                Modifier
                    .width(14.dp)
                    .fillMaxHeight()
                    .background(Color.Black.copy(alpha = 0.15f)),
            )
            // Etiqueta de la portada
            Box(
                Modifier
                    .align(Alignment.Center)
                    .padding(horizontal = 24.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(Color.White.copy(alpha = 0.92f))
                    .padding(horizontal = 10.dp, vertical = 8.dp),
            ) {
                Text(
                    if (notebook.isPdf) "📄 ${notebook.title}" else notebook.title,
                    color = Ink,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Row(
            Modifier.padding(top = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(notebook.title, color = Ink, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val pages = if (notebook.pageCount == 1) "1 hoja" else "${notebook.pageCount} hojas"
                val date = DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(notebook.updatedAt))
                Text("$pages · $date", color = Muted, fontSize = 12.sp, maxLines = 1)
            }
            Box {
                Text(
                    "⋮",
                    fontSize = 22.sp,
                    color = Muted,
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { menuOpen = true }
                        .padding(horizontal = 12.dp, vertical = 4.dp),
                )
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    DropdownMenuItem(text = { Text("Renombrar") }, onClick = { menuOpen = false; onRename() })
                    DropdownMenuItem(
                        text = { Text("Borrar", color = Color(0xFFC62828)) },
                        onClick = { menuOpen = false; onDelete() },
                    )
                }
            }
        }
    }
}

@Composable
private fun CreateDialog(defaultTitle: String, onDismiss: () -> Unit, onCreate: (String, PageTemplate) -> Unit) {
    var title by remember { mutableStateOf(defaultTitle) }
    var template by remember { mutableStateOf(PageTemplate.LINED) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Nuevo cuaderno") },
        text = {
            Column {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("Nombre") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(20.dp))
                Text("Formato de las hojas", color = Muted, fontSize = 13.sp)
                Spacer(Modifier.height(10.dp))
                // 6 formatos en dos filas de tres.
                for (row in PageTemplate.entries.chunked(3)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        for (t in row) {
                            TemplateOption(t, selected = t == template, onClick = { template = t })
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                }
            }
        },
        confirmButton = { TextButton(onClick = { onCreate(title, template) }) { Text("Crear") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

@Composable
private fun TemplateOption(template: PageTemplate, selected: Boolean, onClick: () -> Unit) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(4.dp),
    ) {
        Canvas(
            Modifier
                .size(width = 64.dp, height = 84.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(Color.White)
                .border(
                    width = if (selected) 2.5.dp else 1.dp,
                    color = if (selected) Accent else Color(0xFFD3D7E0),
                    shape = RoundedCornerShape(6.dp),
                ),
        ) { drawTemplatePreview(template) }
        Text(
            template.label,
            fontSize = 12.sp,
            color = if (selected) Accent else Ink,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            modifier = Modifier.padding(top = 4.dp),
        )
    }
}

/** Miniatura del formato para el diálogo de creación. */
private fun DrawScope.drawTemplatePreview(template: PageTemplate) {
    val line = Color(0xFFC9D6E8)
    val accent = Color(0xFFE2A0A0)
    val w = size.width
    val h = size.height
    val gap = h / 12f
    when (template) {
        PageTemplate.BLANK -> Unit
        PageTemplate.LINED -> {
            var y = gap * 2
            while (y < h) { drawLine(line, Offset(0f, y), Offset(w, y), 2f); y += gap }
        }
        PageTemplate.GRID -> {
            val g = w / 6f
            var x = g
            while (x < w) { drawLine(line, Offset(x, 0f), Offset(x, h), 1.5f); x += g }
            var y = g
            while (y < h) { drawLine(line, Offset(0f, y), Offset(w, y), 1.5f); y += g }
        }
        PageTemplate.DOTTED -> {
            val g = w / 6f
            var y = g
            while (y < h) {
                var x = g
                while (x < w) { drawCircle(Color(0xFFAEB8C6), 1.8f, Offset(x, y)); x += g }
                y += g
            }
        }
        PageTemplate.CORNELL -> {
            val header = gap * 1.5f
            val summary = h * 0.78f
            var y = header + gap
            while (y < h) { drawLine(line, Offset(0f, y), Offset(w, y), 1.5f); y += gap }
            drawLine(accent, Offset(0f, header), Offset(w, header), 2.5f)
            drawLine(accent, Offset(w * 0.28f, header), Offset(w * 0.28f, summary), 2.5f)
            drawLine(accent, Offset(0f, summary), Offset(w, summary), 2.5f)
        }
        PageTemplate.STAFF -> {
            val lg = h / 40f
            var top = gap * 1.5f
            while (top + lg * 4 < h) {
                for (k in 0 until 5) drawLine(Color(0xFFA9B4C4), Offset(6f, top + k * lg), Offset(w - 6f, top + k * lg), 1.5f)
                top += lg * 4 + gap * 1.6f
            }
        }
    }
}

@Composable
private fun RenameDialog(current: String, onDismiss: () -> Unit, onRename: (String) -> Unit) {
    var title by remember { mutableStateOf(current) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Renombrar cuaderno") },
        text = {
            OutlinedTextField(
                value = title,
                onValueChange = { title = it },
                label = { Text("Nombre") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            TextButton(onClick = { onRename(title) }, enabled = title.isNotBlank()) { Text("Guardar") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

// ---- Celular (Etapa 19) -----------------------------------------------------------------------

@Composable
private fun CompactAction(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(
        modifier
            .clip(RoundedCornerShape(12.dp))
            .border(1.5.dp, Color(0xFFC5CAD6), RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = Ink, fontSize = 15.sp, maxLines = 1)
    }
}

/** Un cuaderno en una fila: portada chica, título, hojas y fecha. Mantener presionado: menú. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun NotebookRow(
    notebook: NotebookSummary,
    onOpen: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(Color.White)
            .combinedClickable(onClick = onOpen, onLongClick = { menuOpen = true })
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .width(44.dp)
                .height(58.dp)
                .clip(RoundedCornerShape(topStart = 3.dp, bottomStart = 3.dp, topEnd = 8.dp, bottomEnd = 8.dp))
                .background(Color(notebook.coverColor)),
        ) {
            Box(Modifier.width(6.dp).fillMaxHeight().background(Color.Black.copy(alpha = 0.15f)))
            if (notebook.isPdf) Text("📄", fontSize = 16.sp, modifier = Modifier.align(Alignment.Center))
        }
        Column(
            Modifier
                .weight(1f)
                .padding(horizontal = 12.dp),
        ) {
            Text(notebook.title, color = Ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val pages = if (notebook.pageCount == 1) "1 hoja" else "${notebook.pageCount} hojas"
            val date = DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(notebook.updatedAt))
            Text("$pages · $date", color = Muted, fontSize = 13.sp, maxLines = 1)
        }
        Box {
            Text(
                "⋮",
                fontSize = 22.sp,
                color = Muted,
                modifier = Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .clickable { menuOpen = true }
                    .padding(horizontal = 12.dp, vertical = 4.dp),
            )
            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                DropdownMenuItem(text = { Text("Renombrar") }, onClick = { menuOpen = false; onRename() })
                DropdownMenuItem(
                    text = { Text("Borrar", color = Color(0xFFC62828)) },
                    onClick = { menuOpen = false; onDelete() },
                )
            }
        }
    }
}

/** Aviso, una sola vez, de que se restauró un backup (Etapa 21). */
@Composable
private fun RestoredNotice() {
    val context = androidx.compose.ui.platform.LocalContext.current
    val prefs = remember { com.gabi.gabnote.backup.BackupPrefs(context) }
    var at by remember { mutableStateOf(prefs.restoredAt) }
    if (at == 0L) return
    androidx.compose.material3.AlertDialog(
        onDismissRequest = { prefs.restoredAt = 0; at = 0 },
        title = { Text("Backup restaurado") },
        text = { Text("GabNote quedó como estaba en el backup.") },
        confirmButton = { TextButton(onClick = { prefs.restoredAt = 0; at = 0 }) { Text("Entendido") } },
    )
}

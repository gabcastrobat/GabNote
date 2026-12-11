package com.gabi.gabnote.ui.library

import androidx.compose.runtime.ReadOnlyComposable
import com.gabi.gabnote.ui.theme.Ui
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
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gabi.gabnote.data.dao.NotebookSummary
import com.gabi.gabnote.data.entity.FolderEntity
import com.gabi.gabnote.data.entity.TagEntity
import androidx.compose.runtime.LaunchedEffect
import com.gabi.gabnote.tools.PageTemplate
import com.gabi.gabnote.ui.account.AccountButton
import com.gabi.gabnote.ui.account.InitialUploadCard
import com.gabi.gabnote.ui.account.SyncStatusChip
import java.text.DateFormat
import java.util.Date

private val Background: Color @Composable @ReadOnlyComposable get() = Ui.background
private val Ink: Color @Composable @ReadOnlyComposable get() = Ui.ink
private val Muted: Color @Composable @ReadOnlyComposable get() = Ui.muted
private val Accent: Color @Composable @ReadOnlyComposable get() = Ui.accent

/** Lo que se puede hacer con un cuaderno desde la biblioteca. */
private class NotebookActions(
    val open: () -> Unit,
    val rename: () -> Unit,
    val delete: () -> Unit,
    /** Etapa 24. */
    val move: () -> Unit,
    val toggleFavorite: () -> Unit,
    /** Etapa 27. */
    val toggleContinuous: () -> Unit = {},
    /** Portada propia: elegir una imagen o volver a la de color. */
    val changeCover: () -> Unit = {},
    val removeCover: (() -> Unit)? = null,
)

/**
 * Pantalla de inicio: los cuadernos, con crear, renombrar y borrar. Desde la Etapa 24, con
 * carpetas de un nivel, favoritos arriba de todo y orden elegible.
 */
@Composable
fun LibraryScreen(
    vm: LibraryViewModel,
    onOpen: (Long) -> Unit,
    onAccount: () -> Unit = {},
    onSettings: () -> Unit = {},
    /** Etapa 25a: abrir el cuaderno de una etiqueta, en su zona. */
    onOpenTag: (TagEntity) -> Unit = {},
    /** Etapa 25b: abrir una hoja encontrada por lo escrito a mano, marcando dónde está. */
    onOpenPage: (notebookId: Long, pageId: Long, zone: android.graphics.RectF?) -> Unit = { _, _, _ -> },
) {
    val notebooks by vm.notebooks.collectAsState()
    val loadedFolders by vm.folders.collectAsState()
    val folders = loadedFolders.orEmpty()
    var creating by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<NotebookSummary?>(null) }
    var deleting by remember { mutableStateOf<NotebookSummary?>(null) }
    // Etapa 24: carpetas.
    var moving by remember { mutableStateOf<NotebookSummary?>(null) }
    var newFolder by remember { mutableStateOf(false) }
    var moveIntoNewFolder by remember { mutableStateOf<NotebookSummary?>(null) }
    var editingFolder by remember { mutableStateOf<FolderEntity?>(null) }
    var deletingFolder by remember { mutableStateOf<FolderEntity?>(null) }
    // Portada propia: el cuaderno al que se le está eligiendo imagen.
    var coverFor by remember { mutableStateOf<NotebookSummary?>(null) }
    val pickCover = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        val nb = coverFor
        coverFor = null
        if (uri != null && nb != null) vm.setCover(nb.uid, uri)
    }
    // 📄 Selector de archivos de Android (ACTION_OPEN_DOCUMENT), solo PDF.
    val pickPdf = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.openPdf(uri, onOpen)
    }

    val all = notebooks.orEmpty()
    val counts = all.groupingBy { it.folderId }.eachCount()
    val openFolder = vm.openFolder?.let { id -> folders.firstOrNull { it.id == id } }
    // La carpeta abierta se borró (aquí o en otro dispositivo): de vuelta a la raíz.
    LaunchedEffect(vm.openFolder, loadedFolders) {
        if (vm.openFolder != null && loadedFolders != null && openFolder == null) vm.openFolder = null
    }
    androidx.activity.compose.BackHandler(enabled = vm.openFolder != null) { vm.openFolder = null }
    // Etapa 25a: con algo escrito en la búsqueda, atrás la borra (antes que salir de la carpeta).
    androidx.activity.compose.BackHandler(enabled = vm.query.isNotEmpty()) { vm.query = "" }
    val allTags by vm.tags.collectAsState()
    val results = vm.search(all, folders, allTags)

    // Lo que se muestra: en la raíz, favoritos, carpetas y los cuadernos sin carpeta; dentro de
    // una carpeta, sus cuadernos (los favoritos primero).
    val favorites = if (openFolder == null) vm.sorted(all.filter { it.favorite }) else emptyList()
    val shownFolders = if (openFolder == null) folders else emptyList()
    val shownNotebooks = if (openFolder == null) vm.sorted(all.filter { !it.favorite && it.folderId == null })
    else vm.sorted(all.filter { it.folderId == openFolder.id }).sortedBy { !it.favorite }
    val showTitles = openFolder == null && (favorites.isNotEmpty() || shownFolders.isNotEmpty())

    fun actions(nb: NotebookSummary) = NotebookActions(
        open = { onOpen(nb.id) },
        rename = { renaming = nb },
        delete = { deleting = nb },
        move = { moving = nb },
        toggleFavorite = { vm.setFavorite(nb.id, !nb.favorite) },
        toggleContinuous = { vm.setContinuous(nb.id, !nb.continuous) },
        changeCover = {
            coverFor = nb
            runCatching {
                pickCover.launch(
                    androidx.activity.result.PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                )
            }.onFailure { vm.pdfError = "No hay un selector de imágenes disponible." }
        },
        removeCover = if (vm.covers.has(nb.uid)) ({ vm.removeCover(nb.uid) }) else null,
    )
    val pickPdfAction = {
        runCatching { pickPdf.launch(arrayOf("application/pdf")) }
            .onFailure { vm.pdfError = "No hay un selector de archivos disponible." }
        Unit
    }

    // Etapa 19: en el celular, una columna con filas compactas.
    val compact = androidx.compose.ui.platform.LocalConfiguration.current.smallestScreenWidthDp < 600
    // Leer la versión hace que el menú sepa si el cuaderno ya tiene portada propia.
    @Suppress("UNUSED_VARIABLE") val coverVersion = vm.covers.version
    androidx.compose.runtime.CompositionLocalProvider(LocalCovers provides vm.covers) {
    Column(
        Modifier
            .fillMaxSize()
            .background(Background)
            .statusBarsPadding(),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier.weight(1f).padding(
                    start = if (compact) 8.dp else 24.dp, top = if (compact) 12.dp else 24.dp, bottom = 8.dp,
                ),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (openFolder != null) {
                    TextButton(onClick = { vm.openFolder = null }) { Text("←", fontSize = 24.sp, color = Ink) }
                }
                Text(
                    text = openFolder?.let { "📁 ${it.name}" } ?: "Cuadernos",
                    fontSize = if (compact) 24.sp else 30.sp,
                    fontWeight = FontWeight.Bold,
                    color = Ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(start = if (openFolder == null) 8.dp else 0.dp),
                )
            }
            // Etapa 24: orden.
            Box(Modifier.padding(top = 20.dp)) { SortButton(vm.sort, vm::chooseSort, compact = compact) }
            // Etapa 16: cuenta para sincronizar.
            // Etapa 18: estado de la sincronización.
            if (!compact) Box(Modifier.padding(top = 20.dp)) { SyncStatusChip() }
            Box(Modifier.padding(top = 20.dp)) { AccountButton(onClick = onAccount) }
            // Etapa 21: ajustes (backup y restaurar).
            Box(Modifier.padding(top = 20.dp, end = if (compact) 8.dp else 24.dp)) {
                TextButton(onClick = onSettings) { Text("⚙️", fontSize = 20.sp) }
            }
        }
        RestoredNotice()
        InitialUploadCard()
        SearchBar(vm.query, onChange = { vm.query = it }, compact = compact)
        if (results != null) {
            val progress by vm.indexProgress.collectAsState()
            SearchResultsList(
                results = results,
                compact = compact,
                notebookActions = ::actions,
                onOpenFolder = { id -> vm.query = ""; vm.openFolder = id },
                onOpenTag = onOpenTag,
                folderName = { id -> folders.firstOrNull { it.id == id }?.name },
                handwriting = HandwritingSearchState(
                    pages = vm.pageResults,
                    modelReady = vm.modelReady,
                    downloading = vm.downloadingModel,
                    error = vm.modelError,
                    indexed = progress.first,
                    total = progress.second,
                    onDownload = vm::downloadModel,
                    onOpen = { row -> onOpenPage(row.page.notebookId, row.page.id, vm.zoneOf(row)) },
                ),
            )
        } else if (compact) {
            androidx.compose.foundation.lazy.LazyColumn(
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                item(key = "actions") {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CompactAction("+  Cuaderno", Modifier.weight(1f)) { creating = true }
                        CompactAction(if (vm.openingPdf) "Abriendo…" else "📄  PDF", Modifier.weight(1f)) {
                            if (!vm.openingPdf) pickPdfAction()
                        }
                        if (openFolder == null) CompactAction("📁  Carpeta", Modifier.weight(1f)) { newFolder = true }
                    }
                }
                if (favorites.isNotEmpty()) {
                    item(key = "h-fav") { SectionTitle("⭐ Favoritos") }
                    lazyItems(favorites, key = { "fav-${it.id}" }) { NotebookRow(it, actions(it)) }
                }
                if (shownFolders.isNotEmpty()) {
                    item(key = "h-folders") { SectionTitle("Carpetas") }
                    lazyItems(shownFolders, key = { "f-${it.id}" }) { f ->
                        FolderRow(f, counts[f.id] ?: 0, { vm.openFolder = f.id }, { editingFolder = f }, { deletingFolder = f })
                    }
                }
                if (showTitles && shownNotebooks.isNotEmpty()) item(key = "h-nb") { SectionTitle("Cuadernos") }
                lazyItems(shownNotebooks, key = { "nb-${it.id}" }) { NotebookRow(it, actions(it)) }
            }
        } else LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = 180.dp),
            contentPadding = PaddingValues(24.dp),
            horizontalArrangement = Arrangement.spacedBy(20.dp),
            verticalArrangement = Arrangement.spacedBy(24.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            item(key = "new") { NewNotebookCard(onClick = { creating = true }) }
            item(key = "pdf") { OpenPdfCard(busy = vm.openingPdf, onClick = pickPdfAction) }
            if (openFolder == null) item(key = "new-folder") { NewFolderCard(onClick = { newFolder = true }) }
            val full: (androidx.compose.foundation.lazy.grid.LazyGridItemSpanScope) -> androidx.compose.foundation.lazy.grid.GridItemSpan =
                { androidx.compose.foundation.lazy.grid.GridItemSpan(it.maxLineSpan) }
            if (favorites.isNotEmpty()) {
                item(key = "h-fav", span = full) { SectionTitle("⭐ Favoritos") }
                items(favorites, key = { "fav-${it.id}" }) { NotebookCard(it, actions(it)) }
            }
            if (shownFolders.isNotEmpty()) {
                item(key = "h-folders", span = full) { SectionTitle("Carpetas") }
                items(shownFolders, key = { "f-${it.id}" }) { f ->
                    FolderCard(f, counts[f.id] ?: 0, { vm.openFolder = f.id }, { editingFolder = f }, { deletingFolder = f })
                }
            }
            if (showTitles && shownNotebooks.isNotEmpty()) item(key = "h-nb", span = full) { SectionTitle("Cuadernos") }
            items(shownNotebooks, key = { "nb-${it.id}" }) { NotebookCard(it, actions(it)) }
        }
    }
    }

    if (creating) {
        val templates by vm.templates.collectAsState()
        CreateDialog(
            defaultTitle = "Cuaderno ${(notebooks?.size ?: 0) + 1}",
            templates = templates,
            importing = vm.importingTemplate,
            onImport = vm::importTemplates,
            onDismiss = { creating = false },
            onCreate = { title, templateId, continuous ->
                creating = false
                vm.create(title, templateId, onOpen, continuous)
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
                }) { Text("Borrar", color = Ui.danger) }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancelar") } },
        )
    }
    // ---- Etapa 24 -----------------------------------------------------------------------------
    moving?.let { nb ->
        MoveDialog(
            notebookTitle = nb.title,
            current = nb.folderId,
            folders = folders,
            onDismiss = { moving = null },
            onMove = { target ->
                vm.moveNotebook(nb.id, target)
                moving = null
            },
            onNewFolder = {
                moveIntoNewFolder = nb
                moving = null
                newFolder = true
            },
        )
    }
    if (newFolder) {
        FolderDialog(
            title = "Nueva carpeta",
            initialName = "",
            initialColor = CoverColors[folders.size % CoverColors.size],
            confirm = "Crear",
            onDismiss = { newFolder = false; moveIntoNewFolder = null },
            onDone = { name, color ->
                val nb = moveIntoNewFolder
                newFolder = false
                moveIntoNewFolder = null
                vm.createFolder(name, color) { id -> if (nb != null) vm.moveNotebook(nb.id, id) }
            },
        )
    }
    editingFolder?.let { f ->
        FolderDialog(
            title = "Carpeta",
            initialName = f.name,
            initialColor = f.color,
            confirm = "Guardar",
            onDismiss = { editingFolder = null },
            onDone = { name, color ->
                vm.updateFolder(f.id, name, color)
                editingFolder = null
            },
        )
    }
    deletingFolder?.let { f ->
        DeleteFolderDialog(
            folder = f,
            count = counts[f.id] ?: 0,
            onDismiss = { deletingFolder = null },
            onDelete = { deleteNotebooks ->
                vm.deleteFolder(f.id, deleteNotebooks)
                deletingFolder = null
            },
        )
    }
}

@Composable
private fun NewFolderCard(onClick: () -> Unit) {
    Column {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(0.75f)
                .clip(RoundedCornerShape(14.dp))
                .border(2.dp, Ui.line, RoundedCornerShape(14.dp))
                .clickable(onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Text("📁", fontSize = 44.sp)
        }
        Text("Nueva carpeta", color = Muted, fontSize = 15.sp, modifier = Modifier.padding(top = 10.dp))
    }
}

/** Menú de un cuaderno: renombrar, mover, estrella y borrar. */
@Composable
private fun NotebookMenu(open: Boolean, favorite: Boolean, actions: NotebookActions, onDismiss: () -> Unit, continuous: Boolean = false) {
    DropdownMenu(expanded = open, onDismissRequest = onDismiss) {
        DropdownMenuItem(text = { Text("Renombrar") }, onClick = { onDismiss(); actions.rename() })
        DropdownMenuItem(text = { Text("Mover a carpeta…") }, onClick = { onDismiss(); actions.move() })
        DropdownMenuItem(
            text = { Text(if (favorite) "☆ Quitar de favoritos" else "⭐ Agregar a favoritos") },
            onClick = { onDismiss(); actions.toggleFavorite() },
        )
        // Etapa 27.
        DropdownMenuItem(
            text = { Text(if (continuous) "📄 Cambiar a hojas normales" else "📜 Cambiar a hoja continua") },
            onClick = { onDismiss(); actions.toggleContinuous() },
        )
        DropdownMenuItem(text = { Text("🖼️ Cambiar portada…") }, onClick = { onDismiss(); actions.changeCover() })
        actions.removeCover?.let { remove ->
            DropdownMenuItem(text = { Text("🎨 Volver a la portada de color") }, onClick = { onDismiss(); remove() })
        }
        DropdownMenuItem(text = { Text("Borrar", color = Ui.danger) }, onClick = { onDismiss(); actions.delete() })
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
                .border(2.dp, Ui.line, RoundedCornerShape(14.dp))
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
                .border(2.dp, Ui.line, RoundedCornerShape(14.dp))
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
private fun NotebookCard(notebook: NotebookSummary, actions: NotebookActions) {
    val onOpen = actions.open
    var menuOpen by remember { mutableStateOf(false) }
    val cover = rememberCover(notebook.uid)
    Column {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(0.75f)
                .shadow(3.dp, RoundedCornerShape(topStart = 6.dp, bottomStart = 6.dp, topEnd = 14.dp, bottomEnd = 14.dp))
                .clip(RoundedCornerShape(topStart = 6.dp, bottomStart = 6.dp, topEnd = 14.dp, bottomEnd = 14.dp))
                .background(Color(notebook.coverColor))
                .combinedClickable(onClick = onOpen, onLongClick = { menuOpen = true }),
        ) {
            // Portada propia: la imagen llena la tapa; el lomo y la etiqueta van encima.
            if (cover != null) {
                androidx.compose.foundation.Image(
                    bitmap = cover,
                    contentDescription = null,
                    contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            // Lomo
            Box(
                Modifier
                    .width(14.dp)
                    .fillMaxHeight()
                    .background(Color.Black.copy(alpha = 0.15f)),
            )
            // Etapa 24: favorito.
            if (notebook.favorite) Text("⭐", fontSize = 22.sp, modifier = Modifier.align(Alignment.TopEnd).padding(8.dp))
            // Etiqueta de la portada (con imagen propia, abajo, para no tapar el dibujo)
            Box(
                Modifier
                    .align(if (cover != null) Alignment.BottomCenter else Alignment.Center)
                    .padding(horizontal = 24.dp)
                    .padding(bottom = if (cover != null) 14.dp else 0.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(Color.White.copy(alpha = 0.92f))
                    .padding(horizontal = 10.dp, vertical = 8.dp),
            ) {
                Text(
                    if (notebook.isPdf) "📄 ${notebook.title}" else notebook.title,
                    color = com.gabi.gabnote.ui.theme.LightUi.ink, // la etiqueta es parte de la portada: siempre clara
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
                NotebookMenu(menuOpen, notebook.favorite, actions, onDismiss = { menuOpen = false }, continuous = notebook.continuous)
            }
        }
    }
}

@Composable
private fun CreateDialog(
    defaultTitle: String,
    /** Etapa 26: plantillas propias (también se pueden importar aquí). */
    templates: List<com.gabi.gabnote.data.entity.TemplateEntity>,
    importing: Boolean,
    onImport: (android.net.Uri, (com.gabi.gabnote.data.entity.TemplateEntity) -> Unit) -> Unit,
    onDismiss: () -> Unit,
    onCreate: (String, String, Boolean) -> Unit,
) {
    var title by remember { mutableStateOf(defaultTitle) }
    // Etapa 27: hojas normales o una hoja continua que crece.
    var continuous by remember { mutableStateOf(false) }
    // Lo que guardarán las hojas: un formato de siempre o "img:<id>".
    var templateId by remember { mutableStateOf(PageTemplate.LINED.id) }
    val import = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) onImport(uri) { templateId = it.templateId }
    }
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
                Spacer(Modifier.height(16.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for ((value, label) in listOf(false to "📄 Hojas normales", true to "📜 Hoja continua")) {
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (continuous == value) Ui.selected else Color.Transparent)
                                .border(1.5.dp, if (continuous == value) Accent else Ui.line, RoundedCornerShape(10.dp))
                                .clickable { continuous = value }
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                        ) { Text(label, fontSize = 14.sp, color = Ink) }
                    }
                }
                Spacer(Modifier.height(16.dp))
                Text("Formato de las hojas", color = Muted, fontSize = 13.sp)
                Spacer(Modifier.height(10.dp))
                // 6 formatos en dos filas de tres.
                for (row in PageTemplate.entries.chunked(3)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        for (t in row) {
                            TemplateOption(t, selected = t.id == templateId, onClick = { templateId = t.id })
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                }
                // Etapa 26: plantillas propias.
                Text("Mis plantillas", color = Muted, fontSize = 13.sp)
                Spacer(Modifier.height(8.dp))
                androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    lazyItems(templates, key = { it.id }) { t ->
                        TemplateOptionCustom(t, selected = t.templateId == templateId) { templateId = t.templateId }
                    }
                    item {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .clickable(enabled = !importing) {
                                    runCatching { import.launch(TemplateMimeTypes) }
                                }
                                .padding(4.dp),
                        ) {
                            Box(
                                Modifier
                                    .size(width = 64.dp, height = 84.dp)
                                    .clip(RoundedCornerShape(6.dp))
                                    .border(1.5.dp, Ui.line, RoundedCornerShape(6.dp)),
                                contentAlignment = Alignment.Center,
                            ) {
                                if (importing) CircularProgressIndicator(color = Accent, modifier = Modifier.size(24.dp))
                                else Text("📥", fontSize = 24.sp)
                            }
                            Text("Importar", fontSize = 12.sp, color = Ink, modifier = Modifier.padding(top = 4.dp))
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onCreate(title, templateId, continuous) }) { Text("Crear") } },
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
                    color = if (selected) Accent else Ui.divider,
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
            .border(1.5.dp, Ui.line, RoundedCornerShape(12.dp))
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
private fun NotebookRow(notebook: NotebookSummary, actions: NotebookActions) {
    val onOpen = actions.open
    var menuOpen by remember { mutableStateOf(false) }
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(Ui.surface)
            .combinedClickable(onClick = onOpen, onLongClick = { menuOpen = true })
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val cover = rememberCover(notebook.uid)
        Box(
            Modifier
                .width(44.dp)
                .height(58.dp)
                .clip(RoundedCornerShape(topStart = 3.dp, bottomStart = 3.dp, topEnd = 8.dp, bottomEnd = 8.dp))
                .background(Color(notebook.coverColor)),
        ) {
            if (cover != null) {
                androidx.compose.foundation.Image(
                    bitmap = cover,
                    contentDescription = null,
                    contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            Box(Modifier.width(6.dp).fillMaxHeight().background(Color.Black.copy(alpha = 0.15f)))
            if (notebook.isPdf) Text("📄", fontSize = 16.sp, modifier = Modifier.align(Alignment.Center))
        }
        Column(
            Modifier
                .weight(1f)
                .padding(horizontal = 12.dp),
        ) {
            Text(
                (if (notebook.favorite) "⭐ " else "") + notebook.title,
                color = Ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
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
            NotebookMenu(menuOpen, notebook.favorite, actions, onDismiss = { menuOpen = false }, continuous = notebook.continuous)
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

// ---- Búsqueda por título (Etapa 25a) ---------------------------------------------------------

/** Barra de búsqueda: filtra mientras se escribe, sin botón de buscar. */
@Composable
private fun SearchBar(query: String, onChange: (String) -> Unit, compact: Boolean) {
    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    OutlinedTextField(
        value = query,
        onValueChange = onChange,
        singleLine = true,
        placeholder = { Text("Buscar cuadernos, carpetas y etiquetas", color = Muted) },
        leadingIcon = { Text("🔍", fontSize = 18.sp) },
        trailingIcon = if (query.isEmpty()) null else {
            { TextButton(onClick = { onChange("") }) { Text("✕", fontSize = 18.sp, color = Muted) } }
        },
        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Search),
        keyboardActions = androidx.compose.foundation.text.KeyboardActions(onSearch = { keyboard?.hide() }),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = if (compact) 12.dp else 24.dp, vertical = 4.dp),
    )
}

/** Resultados: cuadernos, carpetas y etiquetas (en una lista, en la tablet y en el celular). */
@Composable
private fun SearchResultsList(
    results: LibraryViewModel.SearchResults,
    compact: Boolean,
    notebookActions: (NotebookSummary) -> NotebookActions,
    onOpenFolder: (Long) -> Unit,
    onOpenTag: (TagEntity) -> Unit,
    folderName: (Long) -> String?,
    handwriting: HandwritingSearchState,
) {
    androidx.compose.foundation.lazy.LazyColumn(
        contentPadding = PaddingValues(horizontal = if (compact) 12.dp else 24.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier
            .fillMaxSize()
            .then(if (compact) Modifier else Modifier.padding(end = 0.dp)),
    ) {
        if (results.isEmpty && handwriting.pages.isEmpty()) {
            item(key = "none") {
                Text("No hay nada con ese nombre.", color = Muted, fontSize = 15.sp, modifier = Modifier.padding(top = 24.dp))
            }
        }
        if (results.notebooks.isNotEmpty()) {
            item(key = "h-nb") { SectionTitle("Cuadernos") }
            lazyItems(results.notebooks, key = { "nb-${it.id}" }) { nb ->
                Column {
                    NotebookRow(nb, notebookActions(nb))
                    nb.folderId?.let(folderName)?.let { name ->
                        Text("📁 $name", color = Muted, fontSize = 12.sp, modifier = Modifier.padding(start = 66.dp, top = 2.dp))
                    }
                }
            }
        }
        if (results.folders.isNotEmpty()) {
            item(key = "h-f") { SectionTitle("Carpetas") }
            lazyItems(results.folders, key = { "f-${it.id}" }) { f ->
                FolderRow(f, count = -1, onOpen = { onOpenFolder(f.id) }, onEdit = {}, onDelete = {}, menu = false)
            }
        }
        if (results.tags.isNotEmpty()) {
            item(key = "h-t") { SectionTitle("Etiquetas") }
            lazyItems(results.tags, key = { "t-${it.tag.id}" }) { row -> TagResultRow(row) { onOpenTag(row.tag) } }
        }
        // ---- Etapa 25b: en lo escrito a mano ----
        item(key = "h-hw") { HandwritingHeader(handwriting) }
        lazyItems(handwriting.pages, key = { "p-${it.page.id}" }) { row -> PageResultRow(row) { handwriting.onOpen(row) } }
    }
}

/** Lo de la búsqueda en lo escrito a mano (Etapa 25b). */
private class HandwritingSearchState(
    val pages: List<com.gabi.gabnote.data.dao.PageSearchRow>,
    val modelReady: Boolean?,
    val downloading: Boolean,
    val error: String?,
    val indexed: Int,
    val total: Int,
    val onDownload: () -> Unit,
    val onOpen: (com.gabi.gabnote.data.dao.PageSearchRow) -> Unit,
)

/** Título de la sección y, si hace falta, el modelo por descargar o cuánto falta leer. */
@Composable
private fun HandwritingHeader(state: HandwritingSearchState) {
    Column(Modifier.padding(top = 4.dp)) {
        if (state.pages.isNotEmpty()) SectionTitle("✍️ En lo escrito a mano")
        when {
            state.modelReady == false -> Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(Ui.surface)
                    .padding(14.dp),
            ) {
                Text(
                    "Para buscar también en lo escrito a mano hace falta el reconocimiento de letra en español " +
                        "(se descarga una sola vez; después funciona sin internet).",
                    color = Ink, fontSize = 14.sp,
                )
                state.error?.let { Text(it, color = Ui.danger, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp)) }
                TextButton(onClick = state.onDownload, enabled = !state.downloading) {
                    Text(if (state.downloading) "Descargando…" else "Descargar el español", color = Accent)
                }
            }
            state.modelReady == true && state.total > 0 && state.indexed < state.total -> Text(
                "Leídas ${state.indexed} de ${state.total} hojas. Las demás se leen solas cuando GabNote " +
                    "no está en pantalla o la tablet está cargando.",
                color = Muted, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}

/** Una hoja encontrada: miniatura, cuaderno, número de hoja y el fragmento con lo buscado en negrita. */
@Composable
private fun PageResultRow(row: com.gabi.gabnote.data.dao.PageSearchRow, onOpen: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val thumbnails = (context.applicationContext as com.gabi.gabnote.GabNoteApp).thumbnails
    val thumb by androidx.compose.runtime.produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, row.page.id, row.page.updatedAt) {
        value = runCatching { thumbnails.get(row.page, row.pdfFile, null)?.asImageBitmap() }.getOrNull()
    }
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(Ui.surface)
            .clickable(onClick = onOpen)
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(width = 48.dp, height = 66.dp)
                .clip(RoundedCornerShape(4.dp))
                .background(Ui.pane)
                .border(1.dp, Ui.divider, RoundedCornerShape(4.dp)),
        ) {
            thumb?.let {
                androidx.compose.foundation.Image(
                    it, contentDescription = null,
                    contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(
                "${row.notebookTitle} · Hoja ${row.pageNumber}",
                color = Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Text(snippetText(row.snippet, Ink), color = Muted, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Text("›", fontSize = 22.sp, color = Muted)
    }
}

/** "…la «corriente» eléctrica…" → con lo encontrado en negrita y sin las comillas. */
private fun snippetText(snippet: String, boldColor: Color): androidx.compose.ui.text.AnnotatedString =
    androidx.compose.ui.text.buildAnnotatedString {
        var bold = false
        for (ch in snippet.replace('\n', ' ')) {
            when (ch) {
                '«' -> { pushStyle(androidx.compose.ui.text.SpanStyle(fontWeight = FontWeight.Bold, color = boldColor)); bold = true }
                '»' -> if (bold) { pop(); bold = false }
                else -> append(ch)
            }
        }
        if (bold) pop()
    }

/** Una etiqueta encontrada: su miniatura, su nombre, el cuaderno y la hoja. */
@Composable
private fun TagResultRow(row: com.gabi.gabnote.data.dao.TagSearchRow, onOpen: () -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val thumb by androidx.compose.runtime.produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, row.tag.thumbFile) {
        value = row.tag.thumbFile?.let { name ->
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching {
                    android.graphics.BitmapFactory.decodeFile(com.gabi.gabnote.data.media.MediaFiles.tagThumb(context, name).path)
                        ?.asImageBitmap()
                }.getOrNull()
            }
        }
    }
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(Ui.surface)
            .clickable(onClick = onOpen)
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .size(width = 64.dp, height = 48.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(Ui.pane),
            contentAlignment = Alignment.Center,
        ) {
            val image = thumb
            if (image != null) {
                androidx.compose.foundation.Image(
                    image, contentDescription = null,
                    contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else Text("🏷️", fontSize = 20.sp)
        }
        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
            Text(row.tag.name, color = Ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("${row.notebookTitle} · Hoja ${row.pageNumber}", color = Muted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Text("›", fontSize = 22.sp, color = Muted)
    }
}

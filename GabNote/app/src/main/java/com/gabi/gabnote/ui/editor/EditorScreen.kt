package com.gabi.gabnote.ui.editor

import com.gabi.gabnote.ui.theme.Ui
import android.content.Context
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import java.io.File
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.TextButton
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.gabi.gabnote.canvas.NoteCanvasView
import com.gabi.gabnote.tools.ToolIcon
import com.gabi.gabnote.tools.PageTemplate

/**
 * Pantalla del editor: lienzo a pantalla completa, la barra de herramientas arriba y abajo
 * la vuelta a los cuadernos y el indicador de hoja (que también cambia el formato).
 * El lienzo es una View: Compose solo le pasa lo que cambia.
 */
@Composable
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
fun EditorScreen(
    notebookId: Long,
    vm: EditorViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    /** Etapa 28: un enlace lleva a otro cuaderno. */
    onOpenNotebook: (Long) -> Unit = {},
) {
    LaunchedEffect(notebookId) { vm.open(notebookId) }
    BackHandler(onBack = onBack)
    // Etapa 19: celular (pantalla chica).
    // Disposición del celular (Etapa 19) si la ventana es angosta. Etapa 32: también si el editor
    // queda angosto por el material al lado (o por la pantalla dividida de Android).
    val config = androidx.compose.ui.platform.LocalConfiguration.current
    val editorWidthDp = config.screenWidthDp.toFloat().let { w ->
        if (vm.side.source != null) w * (1f - vm.side.fractionFor(w)) - SideMaterial.DIVIDER_DP else w
    }
    val compact = config.smallestScreenWidthDp < 600 || editorWidthDp < 600f
    LaunchedEffect(compact) { if (compact) vm.offerHandwritingModelOnce() }
    // Etapa 18: el cuaderno se borró en otro dispositivo (borrar gana): de vuelta a la biblioteca.
    val ctx = LocalContext.current
    LaunchedEffect(vm.deletedRemotely) {
        if (vm.deletedRemotely) {
            android.widget.Toast.makeText(ctx, "Este cuaderno se borró en otro dispositivo.", android.widget.Toast.LENGTH_LONG).show()
            onBack()
        }
    }

    val context = LocalContext.current
    // El lienzo, para insertar fotos y hacer parpadear zonas desde Compose.
    var canvasRef by remember { mutableStateOf<NoteCanvasView?>(null) }
    var panel by remember { mutableStateOf(SidePanel.NONE) }

    fun insert(uri: Uri, sticker: Boolean) {
        val canvas = canvasRef ?: return
        vm.insertImage(uri, sticker, canvas.visibleCenter()) { item -> canvas.insertItem(item) }
    }

    // Galería: Photo Picker del sistema (no pide permisos de almacenamiento).
    val pickPhoto = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) insert(uri, sticker = false)
    }
    // Cámara: la foto se guarda en un archivo temporal de la app y de ahí se copia comprimida.
    var cameraUri by remember { mutableStateOf<Uri?>(null) }
    val takePhoto = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val uri = cameraUri
        if (ok && uri != null) insert(uri, sticker = false)
    }
    // 📤 Exportar: el selector de archivos de Android elige dónde guardar el PDF o el PNG nuevo.
    val savePdf = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        if (uri != null) vm.exportTo(uri)
    }
    val savePng = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/png")) { uri ->
        if (uri != null) vm.exportTo(uri)
    }
    fun saveExport() {
        val launcher = if (vm.exportOptions.format == EditorViewModel.ExportFormat.PNG) savePng else savePdf
        runCatching { launcher.launch(vm.exportFileName) }
            .onFailure { vm.message = "No hay un selector de archivos disponible" }
    }
    // Etapa 31: "Compartir" arma el archivo en la caché; aquí se abre la hoja de compartir de Android.
    LaunchedEffect(vm.shareFile) {
        val file = vm.shareFile ?: return@LaunchedEffect
        vm.shareFile = null
        runCatching {
            val uri = androidx.core.content.FileProvider.getUriForFile(context, "${context.packageName}.files", file)
            val send = android.content.Intent(android.content.Intent.ACTION_SEND)
                .setType(vm.exportMime)
                .putExtra(android.content.Intent.EXTRA_STREAM, uri)
                .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
            send.clipData = android.content.ClipData.newRawUri(file.name, uri)
            context.startActivity(android.content.Intent.createChooser(send, "Compartir ${file.name}"))
        }.onFailure { vm.message = "No hay apps para compartir" }
    }
    // Etapa 30a: grabar pide el micrófono (y los avisos, para ver la grabación en curso) la primera vez.
    val recording by com.gabi.gabnote.audio.Recorder.active.collectAsState()
    val askMic = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        if (result[android.Manifest.permission.RECORD_AUDIO] == true) vm.startRecording()
        else vm.message = "Sin permiso de micrófono no se puede grabar (actívalo en Ajustes › Apps › GabNote)"
    }
    fun record() {
        val granted = androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.RECORD_AUDIO) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
        if (granted) vm.startRecording()
        else askMic.launch(arrayOf(android.Manifest.permission.RECORD_AUDIO, android.Manifest.permission.POST_NOTIFICATIONS))
    }
    // Carpeta de stickers: se elige una vez; el permiso queda guardado.
    val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) vm.chooseStickerFolder(uri)
    }

    // Etapa 30b: lo que suena va al lienzo sin recomponer la pantalla (avanza 4 veces por segundo).
    LaunchedEffect(Unit) {
        androidx.compose.runtime.snapshotFlow { canvasRef to vm.audioPlayback }.collect { (canvas, playback) -> canvas?.audio = playback }
    }

    // Llegar a una etiqueta: cuando la hoja ya está en pantalla, parpadea la zona.
    LaunchedEffect(vm.zoneToFlash, vm.document) {
        val zone = vm.zoneToFlash ?: return@LaunchedEffect
        if (vm.document != null && canvasRef?.document === vm.document) {
            canvasRef?.flashZone(zone)
            vm.zoneToFlash = null
        }
    }
    LaunchedEffect(vm.message) {
        vm.message?.let {
            Toast.makeText(context, it, Toast.LENGTH_SHORT).show()
            vm.message = null
        }
    }
    // Etapa 41: no se pudo guardar (más tiempo en pantalla que los avisos de siempre).
    LaunchedEffect(vm.saveWarning) {
        vm.saveWarning?.let {
            Toast.makeText(context, it, Toast.LENGTH_LONG).show()
            vm.saveWarning = null
        }
    }

    // Pegar (Etapa 23): lo de GabNote, o texto/imagen de otra app, centrado en lo que se ve.
    val paste: () -> Unit = paste@{
        val canvas = canvasRef ?: return@paste
        when (val source = vm.pasteSource()) {
            is com.gabi.gabnote.canvas.PageClipboard.Source.Items -> canvas.pasteItems(source.items)
            is com.gabi.gabnote.canvas.PageClipboard.Source.Text -> canvas.pasteText(source.text)
            is com.gabi.gabnote.canvas.PageClipboard.Source.Image ->
                vm.insertImage(source.uri, sticker = false, center = canvas.visibleCenter()) { canvas.insertItem(it) }
            null -> Unit
        }
    }
    // El portapapeles de Android pudo cambiar mientras GabNote estaba en segundo plano.
    androidx.lifecycle.compose.LifecycleResumeEffect(Unit) {
        vm.refreshPaste()
        onPauseOrDispose { }
    }

    // Etapa 32: elegir qué abrir al lado (un PDF con el selector de Android, o un cuaderno).
    val pickSidePdf = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.side.openPdf(uri)
    }
    if (vm.side.choosing) {
        val notebooks by vm.notebooksForLinks.collectAsState()
        SideSourceDialog(
            notebooks = notebooks,
            onPdf = {
                vm.side.choosing = false
                runCatching { pickSidePdf.launch(arrayOf("application/pdf")) }
                    .onFailure { vm.message = "No hay un selector de archivos disponible" }
            },
            onNotebook = vm.side::openNotebook,
            onDismiss = { vm.side.choosing = false },
        )
    }

    // Etapa 28: elegir o editar el destino de un enlace.
    if (vm.linkZone != null || vm.editingLink != null) {
        val notebooks by vm.notebooksForLinks.collectAsState()
        LinkDialog(
            pages = vm.pages,
            currentPageId = vm.currentPage?.id,
            notebooks = notebooks,
            currentNotebookId = vm.notebookId,
            initial = vm.editingLink,
            onSave = vm::saveLink,
            onDelete = if (vm.editingLink != null) vm::deleteLink else null,
            onDismiss = { vm.linkZone = null; vm.editingLink = null },
        )
    }

    // Atrás mientras se escribe en un cuadro: termina el cuadro (no sale del cuaderno).
    androidx.activity.compose.BackHandler(enabled = vm.textEditing) { canvasRef?.finishTextEdit() }

    // Etapa 35: modo presentación. Atrás sale de él (antes que salir del cuaderno); al entrar se
    // cierran los paneles, la hoja vuelve al zoom de ajuste (así un dedo pasa de hoja) y la
    // pantalla no se apaga.
    androidx.activity.compose.BackHandler(enabled = vm.presenting) { vm.stopPresenting() }
    LaunchedEffect(vm.presenting) {
        if (vm.presenting) {
            panel = SidePanel.NONE
            canvasRef?.resetToFit()
        }
    }
    // Etapa 35: si aparece otra pantalla (proyector, TV, pantalla inalámbrica), se ofrece una vez.
    var offerPresenting by remember { mutableStateOf(false) }
    androidx.compose.runtime.DisposableEffect(context) {
        val displays = context.getSystemService(android.hardware.display.DisplayManager::class.java)
        fun check() {
            if (ProjectionOffer.newExternal(displays) && !vm.presenting) offerPresenting = true
            if (!ProjectionOffer.any(displays)) offerPresenting = false
        }
        val listener = object : android.hardware.display.DisplayManager.DisplayListener {
            override fun onDisplayAdded(displayId: Int) = check()
            override fun onDisplayRemoved(displayId: Int) = check()
            override fun onDisplayChanged(displayId: Int) = Unit
        }
        check()
        displays.registerDisplayListener(listener, android.os.Handler(android.os.Looper.getMainLooper()))
        onDispose { displays.unregisterDisplayListener(listener) }
    }
    if (offerPresenting && !vm.presenting) {
        AlertDialog(
            onDismissRequest = { offerPresenting = false },
            title = { Text("📽️ ¿Modo presentación?") },
            text = { Text("Parece que estás proyectando la pantalla. El modo presentación deja solo la hoja y el láser.") },
            confirmButton = {
                TextButton(onClick = { offerPresenting = false; vm.startPresenting() }) { Text("Presentar") }
            },
            dismissButton = { TextButton(onClick = { offerPresenting = false }) { Text("Ahora no") } },
        )
    }

    // Etapa 34: el escritorio alrededor de la hoja sigue al tema de la interfaz.
    val darkUi = Ui.isDark

    // Etapa 32: el editor a la izquierda y, si hay, el material al lado a la derecha.
    SideBySide(vm.side, onChange = { vm.side.choosing = true }, modifier = modifier, hidden = vm.presenting) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { ctx ->
                NoteCanvasView(ctx).apply {
                    onDocumentChanged = vm::onDocumentChanged
                    onSwipe = { toNext -> if (toNext) vm.nextPage() else vm.previousPage() }
                    onTagZone = { zone, thumb -> vm.pendingTag = zone to thumb }
                    // Etapa 27: la hoja continua crece al escribir cerca del borde de abajo.
                    onGrow = vm::growPage
                    // Etapa 28: enlaces.
                    onLinkZone = { zone -> vm.linkZone = zone }
                    // Etapa 29b.
                    onMoveToLayer = { items -> vm.movingToLayer = items }
                    onOpenLink = { link -> vm.openLink(link, onOpenNotebook) }
                    onEditLink = { link -> vm.editingLink = link }
                    // Etapa 29a.
                    onBlocked = { vm.message = "La capa activa está oculta o bloqueada (🗂️ Capas)" }
                    // Etapa 30b.
                    onAudioStroke = vm::seekToStroke
                    onBeautify = { strokes, area -> vm.startBeautify(strokes, area) }
                    // Etapa 22: al abrir un cuadro de texto, la barra muestra su estilo.
                    onTextEditing = { style ->
                        if (style != null) vm.onTextEditStarted(style)
                        vm.textEditing = style != null
                    }
                    // Etapa 23: Copiar del lazo → portapapeles de GabNote.
                    onCopy = vm::copyToClipboard
                    // Etapa 37: lo que se ve, para volver ahí al reabrir el cuaderno.
                    onViewChanged = vm::onViewChanged
                    canvasRef = this
                }
            },
            update = { canvas ->
                canvas.tool = vm.tool
                canvas.inkColor = vm.inkColor
                canvas.textStyle = vm.textStyle
                canvas.shapePen = vm.shapePen
                // Etapa 35: la regla y la lupa no se muestran al presentar (siguen activas al salir).
                canvas.rulerVisible = vm.rulerVisible && !vm.presenting
                canvas.magnifierZoom = if (vm.presenting) 0f else vm.magnifierZoom
                canvas.keepScreenOn = vm.presenting
                canvas.template = vm.currentTemplate
                canvas.templateImage = vm.templateBitmap
                canvas.continuous = vm.continuous
                canvas.links = vm.links
                canvas.layers = vm.layers
                canvas.activeLayerBlocked = vm.activeLayerBlocked
                canvas.pageHeight = vm.currentPageHeight
                canvas.pdf = vm.pdf
                canvas.pdfDownloading = vm.pdfDownloading
                canvas.fingerMode = vm.fingerMode
                canvas.pressureCurve = vm.pressureCurve
                canvas.darkPaper = vm.darkPaper
                canvas.darkUi = darkUi
                canvas.setPdfPage(vm.currentPdfPage, vm.neighbourPdfPages)
                if (canvas.document !== vm.document) {
                    canvas.document = vm.document
                    vm.onDocumentChanged()
                    // Etapa 37: al volver al cuaderno, la hoja se abre con el zoom y el lugar de antes.
                    if (vm.document != null) vm.takeRestore(vm.currentPage?.id)?.let(canvas::restoreView)
                }
            },
        )

        // Etapa 20b: aviso de hoja borrada con "Deshacer"; a los 5 s se borra de verdad.
        LaunchedEffect(vm.pendingDelete) {
            if (vm.pendingDelete != null) {
                kotlinx.coroutines.delay(DELETE_UNDO_MS)
                vm.commitPendingDelete()
            }
        }

        // Etapa 35: al presentar solo queda la hoja y, en una esquina, la salida.
        if (vm.presenting) {
            PresentingExit(onExit = vm::stopPresenting, modifier = Modifier.align(Alignment.TopEnd))
            return@SideBySide
        }

        // Etapa 19: en el celular, barra compacta con hojas inferiores.
        if (compact) {
            CompactToolbar(
                vm = vm,
                onPhotoFromGallery = {
                    pickPhoto.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                },
                onPhotoFromCamera = {
                    val uri = cameraFileUri(context)
                    cameraUri = uri
                    runCatching { takePhoto.launch(uri) }.onFailure { vm.message = "No hay una app de cámara disponible" }
                },
                onBeautify = {
                    // Con escritura seleccionada, la embellece; si no, activa el lazo para elegirla.
                    if (canvasRef?.beautifySelection() != true) {
                        vm.selectLasso()
                        vm.message = "➰ Encierra la escritura y toca ✨"
                    }
                },
                onExportPdf = vm::startExport,
                onOpenSide = vm::toggleSide,
                onPaste = paste,
                onOpenStickers = {
                    panel = if (panel == SidePanel.STICKERS) SidePanel.NONE else SidePanel.STICKERS
                    if (vm.stickers.isEmpty()) vm.loadStickers()
                },
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 12.dp),
            )
        } else {
            Toolbar(
                vm = vm,
                onPhotoFromGallery = {
                    pickPhoto.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                },
                onPhotoFromCamera = {
                    val uri = cameraFileUri(context)
                    cameraUri = uri
                    runCatching { takePhoto.launch(uri) }.onFailure { vm.message = "No hay una app de cámara disponible" }
                },
                onBeautify = {
                    // Con escritura seleccionada, la embellece; si no, activa el lazo para elegirla.
                    if (canvasRef?.beautifySelection() != true) {
                        vm.selectLasso()
                        vm.message = "➰ Encierra la escritura y toca ✨"
                    }
                },
                onExportPdf = vm::startExport,
                onOpenSide = vm::toggleSide,
                onPaste = paste,
                onOpenStickers = {
                    panel = if (panel == SidePanel.STICKERS) SidePanel.NONE else SidePanel.STICKERS
                    if (vm.stickers.isEmpty()) vm.loadStickers()
                },
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 12.dp),
            )
        }

        // Etapa 19 (arreglo): en el celular las píldoras de abajo se encimaban (hojas, capas y
        // grabaciones se agregaron después); ahí van todas en una sola fila (ver CompactBottomBar).
        if (compact) {
            CompactBottomBar(
                vm = vm,
                recording = recording,
                onBack = onBack,
                onPanel = { p ->
                    if (p == SidePanel.PAGES && panel != SidePanel.PAGES) vm.refreshPages()
                    panel = if (panel == p) SidePanel.NONE else p
                },
                modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(8.dp),
            )
        } else {
        Pill(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(if (compact) 8.dp else 16.dp)
                .widthIn(max = if (compact) 110.dp else 220.dp),
            onClick = onBack,
        ) {
            Text(
                text = "‹  ${vm.notebookTitle.ifEmpty { "Cuadernos" }}",
                fontSize = 14.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        Row(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(if (compact) 8.dp else 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Etapa 20a: panel de hojas.
            Pill(onClick = {
                if (panel == SidePanel.PAGES) {
                    panel = SidePanel.NONE
                } else {
                    vm.refreshPages()
                    panel = SidePanel.PAGES
                }
            }) { Text("📑", fontSize = 16.sp) }
            Spacer(Modifier.width(8.dp))
            // Etapa 29a: panel de capas (muestra la activa si no es la Principal).
            Pill(onClick = { panel = if (panel == SidePanel.LAYERS) SidePanel.NONE else SidePanel.LAYERS }) {
                Text(
                    "🗂️" + (vm.activeLayerInfo?.takeIf { !it.isPrincipal }?.let { " ${it.name}" } ?: ""),
                    fontSize = 14.sp, maxLines = 1,
                )
            }
            Spacer(Modifier.width(8.dp))
            // Etapa 30a: grabaciones; mientras se graba muestra el tiempo.
            Pill(onClick = { panel = if (panel == SidePanel.RECORDINGS) SidePanel.NONE else SidePanel.RECORDINGS }) {
                val rec = recording
                if (rec == null) Text("🎙️", fontSize = 16.sp)
                else Text("⏺ ${com.gabi.gabnote.audio.Recorder.format(rememberRecordingElapsed(rec))}", fontSize = 14.sp, color = Ui.danger, fontWeight = FontWeight.SemiBold)
            }
            Spacer(Modifier.width(8.dp))
            PageIndicator(vm = vm, compact = compact)
            // Etapa 27: en la hoja continua deslizar no cambia de hoja; la nueva se pide aquí.
            if (vm.continuous) {
                Spacer(Modifier.width(8.dp))
                Pill(onClick = vm::newPageAtEnd) { Text("＋ Hoja", fontSize = 14.sp, fontWeight = FontWeight.SemiBold) }
            }
        }

        Pill(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(if (compact) 8.dp else 16.dp),
            onClick = { panel = if (panel == SidePanel.TAGS) SidePanel.NONE else SidePanel.TAGS },
        ) {
            Text("${ToolIcon.TAGS.emoji} ${vm.tags.size}", fontSize = 16.sp)
        }
        }

        if (!(compact && panel == SidePanel.PAGES)) {
            DeleteSnackbar(
                vm,
                Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = if (compact) 64.dp else 80.dp, start = 16.dp, end = 16.dp)
                    .widthIn(max = 420.dp),
            )
        }

        if (vm.importing) {
            Pill(modifier = Modifier.align(Alignment.Center), onClick = {}) { Text("Insertando…", fontSize = 14.sp) }
        }

        if (compact && panel != SidePanel.NONE) {
            androidx.compose.material3.ModalBottomSheet(
                onDismissRequest = { panel = SidePanel.NONE },
                containerColor = Ui.surface,
            ) {
                when (panel) {
                    SidePanel.STICKERS -> StickersPanel(
                        vm = vm,
                        onChooseFolder = { pickFolder.launch(vm.stickerFolder) },
                        onPick = {
                            insert(it.uri, sticker = true)
                            panel = SidePanel.NONE
                        },
                        onClose = { panel = SidePanel.NONE },
                        inSheet = true,
                    )
                    SidePanel.TAGS -> TagsPanel(
                        vm = vm,
                        onGo = {
                            vm.goToTag(it)
                            panel = SidePanel.NONE
                        },
                        onClose = { panel = SidePanel.NONE },
                        inSheet = true,
                    )
                    SidePanel.PAGES -> PagesPanel(
                        vm = vm,
                        onGo = {
                            vm.goToPage(it)
                            panel = SidePanel.NONE
                        },
                        onClose = { panel = SidePanel.NONE },
                        inSheet = true,
                    )
                    SidePanel.LAYERS -> LayersPanel(vm = vm, onClose = { panel = SidePanel.NONE }, inSheet = true)
                    SidePanel.RECORDINGS -> RecordingsPanel(
                        vm = vm, active = recording, onRecord = ::record, onClose = { panel = SidePanel.NONE }, inSheet = true,
                        onPasteText = { canvasRef?.pasteText(it); panel = SidePanel.NONE },
                    )
                    SidePanel.NONE -> Unit
                }
            }
        } else when (panel) {
            SidePanel.PAGES -> PagesPanel(
                vm = vm,
                onGo = {
                    vm.goToPage(it)
                    panel = SidePanel.NONE
                },
                onClose = { panel = SidePanel.NONE },
                modifier = Modifier.align(Alignment.CenterStart),
            )
            SidePanel.STICKERS -> StickersPanel(
                vm = vm,
                onChooseFolder = { pickFolder.launch(vm.stickerFolder) },
                onPick = { insert(it.uri, sticker = true) },
                onClose = { panel = SidePanel.NONE },
                modifier = Modifier.align(Alignment.CenterEnd),
            )
            SidePanel.TAGS -> TagsPanel(
                vm = vm,
                onGo = {
                    vm.goToTag(it)
                    panel = SidePanel.NONE
                },
                onClose = { panel = SidePanel.NONE },
                modifier = Modifier.align(Alignment.CenterEnd),
            )
            SidePanel.LAYERS -> LayersPanel(vm = vm, onClose = { panel = SidePanel.NONE }, modifier = Modifier.align(Alignment.CenterEnd))
            SidePanel.RECORDINGS -> RecordingsPanel(
                vm = vm, active = recording, onRecord = ::record, onClose = { panel = SidePanel.NONE },
                modifier = Modifier.align(Alignment.CenterEnd),
                onPasteText = { canvasRef?.pasteText(it) },
            )
            SidePanel.NONE -> Unit
        }
    }

    if (vm.askExport) ExportDialog(vm, onSave = ::saveExport, onShare = vm::exportAndShare)
    // Etapa 29b: "Mover a capa" del lazo.
    vm.movingToLayer?.let { items ->
        val current = vm.layersOfMoving()
        AlertDialog(
            onDismissRequest = { vm.movingToLayer = null },
            title = { Text("🗂️ Mover a capa") },
            text = {
                Column(verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(4.dp)) {
                    Text(
                        if (items.size == 1) "1 cosa seleccionada." else "${items.size} cosas seleccionadas.",
                        color = Ui.muted, fontSize = 13.sp,
                    )
                    // La de arriba primero, como en el panel.
                    for (layer in vm.layers.asReversed()) {
                        val here = current == setOf(layer.key)
                        TextButton(
                            onClick = { vm.moveToLayer(layer) },
                            enabled = !here,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                buildString {
                                    append(layer.name)
                                    if (!layer.visible) append("  🚫")
                                    if (layer.locked) append("  🔒")
                                    if (here) append("  (ya está aquí)")
                                },
                                modifier = Modifier.fillMaxWidth(),
                                fontSize = 16.sp,
                            )
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { vm.movingToLayer = null }) { Text("Cancelar") } },
        )
    }
    vm.exportProgress?.let { (done, total) ->
        AlertDialog(
            onDismissRequest = {},
            title = { Text("📤 Exportando…") },
            text = {
                Column {
                    Text("Hoja ${minOf(done + 1, total)} de $total")
                    Spacer(Modifier.height(12.dp))
                    LinearProgressIndicator(progress = { done / total.toFloat() }, modifier = Modifier.fillMaxWidth())
                }
            },
            confirmButton = {},
        )
    }

    BeautifyDialog(vm) { choice ->
        vm.buildText(choice)?.let { (strokes, text) -> canvasRef?.replaceWithText(strokes, text) }
    }

    vm.pendingTag?.let { (_, thumb) ->
        TagNameDialog(
            thumbnail = thumb,
            onSave = { vm.saveTag(it) },
            onDismiss = { vm.pendingTag = null },
        )
    }
}

private enum class SidePanel { NONE, STICKERS, TAGS, PAGES, LAYERS, RECORDINGS }

/**
 * Etapa 19 (arreglo): abajo en el celular, una sola fila que no se encima: ‹ (volver), 📑, 🗂️, 🎙️,
 * la hoja y 🏷️. Si aun así no cabe (p. ej. con "＋ Hoja"), la fila se desliza.
 */
@Composable
private fun CompactBottomBar(
    vm: EditorViewModel,
    recording: com.gabi.gabnote.audio.Recorder.Active?,
    onBack: () -> Unit,
    onPanel: (SidePanel) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier.horizontalScroll(androidx.compose.foundation.rememberScrollState()),
        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Pill(onClick = onBack, padding = 12.dp) { Text("‹", fontSize = 18.sp, fontWeight = FontWeight.SemiBold) }
        Pill(onClick = { onPanel(SidePanel.PAGES) }, padding = 12.dp) { Text("📑", fontSize = 16.sp) }
        Pill(onClick = { onPanel(SidePanel.LAYERS) }, padding = 12.dp) {
            Text(
                "🗂️" + (vm.activeLayerInfo?.takeIf { !it.isPrincipal }?.let { " ${it.name}" } ?: ""),
                fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 90.dp),
            )
        }
        Pill(onClick = { onPanel(SidePanel.RECORDINGS) }, padding = 12.dp) {
            if (recording == null) Text("🎙️", fontSize = 16.sp)
            else Text("⏺ ${com.gabi.gabnote.audio.Recorder.format(rememberRecordingElapsed(recording))}", fontSize = 14.sp, color = Ui.danger, fontWeight = FontWeight.SemiBold)
        }
        PageIndicator(vm = vm, compact = true)
        if (vm.continuous) Pill(onClick = vm::newPageAtEnd, padding = 12.dp) { Text("＋ Hoja", fontSize = 14.sp, fontWeight = FontWeight.SemiBold) }
        Pill(onClick = { onPanel(SidePanel.TAGS) }, padding = 12.dp) { Text("${ToolIcon.TAGS.emoji} ${vm.tags.size}", fontSize = 16.sp) }
    }
}

/** Cuánto dura "Deshacer" después de borrar una hoja. */
private const val DELETE_UNDO_MS = 5_000L

/** Archivo temporal para la foto de la cámara, compartido con la app de cámara vía FileProvider. */
private fun cameraFileUri(context: Context): Uri {
    val dir = File(context.cacheDir, "camera").apply { mkdirs() }
    val file = File(dir, "foto.jpg")
    return FileProvider.getUriForFile(context, "${context.packageName}.files", file)
}

/** "Hoja X de N · Formato". Al tocarlo se elige el formato de esta hoja. */
@Composable
private fun PageIndicator(vm: EditorViewModel, modifier: Modifier = Modifier, compact: Boolean = false) {
    val total = vm.pages.size
    if (total == 0) return
    var menuOpen by remember { mutableStateOf(false) }
    // Etapa 26: plantillas propias.
    val templates by vm.templates.collectAsState()
    val custom = vm.customTemplateOf(vm.currentPage?.templateId, templates)
    var managing by remember { mutableStateOf(false) }
    val importTemplate = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument(),
    ) { uri -> if (uri != null) vm.importTemplates(uri) }
    val launchImport = {
        runCatching { importTemplate.launch(com.gabi.gabnote.ui.library.TemplateMimeTypes) }
            .onFailure { vm.message = "No hay un selector de archivos disponible" }
        Unit
    }
    Box(modifier) {
        Pill(onClick = { menuOpen = true }) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = if (compact) "${vm.pageIndex + 1}/$total" else "Hoja ${vm.pageIndex + 1} de $total",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = if (compact) " ▾" else "  ·  ${custom?.name ?: vm.currentTemplate.label} ▾",
                    fontSize = 14.sp,
                    color = Ui.muted,
                )
            }
        }
        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
            for (template in PageTemplate.entries) {
                DropdownMenuItem(
                    text = {
                        Text(
                            text = template.label,
                            fontWeight = if (custom == null && template == vm.currentTemplate) FontWeight.SemiBold else FontWeight.Normal,
                        )
                    },
                    onClick = {
                        vm.setTemplate(template)
                        menuOpen = false
                    },
                )
            }
            // Etapa 26: plantillas propias, importar y administrar.
            if (templates.isNotEmpty()) androidx.compose.material3.HorizontalDivider()
            for (t in templates) {
                DropdownMenuItem(
                    leadingIcon = { com.gabi.gabnote.ui.library.TemplateThumb(t, width = 28.dp, height = 38.dp) },
                    text = { Text(t.name, fontWeight = if (t.id == custom?.id) FontWeight.SemiBold else FontWeight.Normal) },
                    onClick = {
                        vm.setTemplate(t.templateId)
                        menuOpen = false
                    },
                )
            }
            androidx.compose.material3.HorizontalDivider()
            DropdownMenuItem(
                text = { Text(if (vm.importingTemplate) "Importando…" else "📥 Importar plantilla…") },
                enabled = !vm.importingTemplate,
                onClick = { menuOpen = false; launchImport() },
            )
            if (templates.isNotEmpty()) DropdownMenuItem(
                text = { Text("Mis plantillas…") },
                onClick = { menuOpen = false; managing = true },
            )
        }
    }
    if (managing) {
        com.gabi.gabnote.ui.library.TemplatesDialog(
            templates = templates,
            onRename = vm::renameTemplate,
            onDelete = vm::deleteTemplate,
            onImport = { managing = false; launchImport() },
            onDismiss = { managing = false },
        )
    }
}

@Composable
private fun Pill(onClick: () -> Unit, modifier: Modifier = Modifier, padding: androidx.compose.ui.unit.Dp = 16.dp, content: @Composable () -> Unit) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(18.dp),
        color = Ui.surface,
        shadowElevation = 4.dp,
    ) {
        Box(
            Modifier
                .clickable(onClick = onClick)
                .padding(horizontal = padding, vertical = 10.dp),
        ) { content() }
    }
}

/**
 * Etapa 35: la salida del modo presentación, en la esquina de arriba a la derecha. Al entrar se ve
 * "✕ Salir" unos segundos y luego se desvanece; la esquina sigue respondiendo a un toque.
 */
@Composable
private fun PresentingExit(onExit: () -> Unit, modifier: Modifier = Modifier) {
    var hint by remember { mutableStateOf(true) }
    LaunchedEffect(Unit) {
        kotlinx.coroutines.delay(PRESENT_HINT_MS)
        hint = false
    }
    val alpha by androidx.compose.animation.core.animateFloatAsState(
        targetValue = if (hint) 1f else 0f,
        animationSpec = androidx.compose.animation.core.tween(600),
        label = "salir",
    )
    Box(
        modifier
            .width(PRESENT_CORNER_DP.dp)
            .height(PRESENT_CORNER_DP.dp)
            .clickable(
                interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                indication = null,
                onClickLabel = "Salir del modo presentación",
                onClick = onExit,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            modifier = Modifier.graphicsLayer { this.alpha = alpha },
            shape = RoundedCornerShape(18.dp),
            color = Ui.surface,
            shadowElevation = 4.dp,
        ) {
            Text("✕ Salir", fontSize = 13.sp, modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp))
        }
    }
}

/** Cuánto se ve "✕ Salir" al entrar al modo presentación. */
private const val PRESENT_HINT_MS = 3_000L

/** Tamaño de la esquina que sale del modo presentación. */
private const val PRESENT_CORNER_DP = 88

/**
 * Etapa 35: otras pantallas conectadas (proyector, TV, pantalla inalámbrica). Recuerda a cuáles ya
 * se les ofreció el modo presentación, para no volver a preguntar mientras sigan conectadas.
 */
private object ProjectionOffer {
    private val offered = mutableSetOf<Int>()

    private fun external(displays: android.hardware.display.DisplayManager): List<Int> =
        displays.displays
            .filter { it.displayId != android.view.Display.DEFAULT_DISPLAY && it.flags and android.view.Display.FLAG_PRIVATE == 0 }
            .map { it.displayId }

    fun any(displays: android.hardware.display.DisplayManager): Boolean = external(displays).isNotEmpty()

    /** true si hay una pantalla externa a la que todavía no se le ofreció (y la marca como ofrecida). */
    fun newExternal(displays: android.hardware.display.DisplayManager): Boolean {
        val now = external(displays)
        offered.retainAll(now.toSet())
        val fresh = now.filter { it !in offered }
        offered += fresh
        return fresh.isNotEmpty()
    }
}

package com.gabi.gabnote.ui.editor

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.ink.brush.Brush
import androidx.ink.strokes.Stroke
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.gabi.gabnote.GabNoteApp
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.RectF
import android.net.Uri
import java.io.File
import com.gabi.gabnote.canvas.ImageItem
import com.gabi.gabnote.canvas.InkItem
import com.gabi.gabnote.canvas.PageItem
import com.gabi.gabnote.canvas.TapeItem
import com.gabi.gabnote.canvas.TextItem
import com.gabi.gabnote.ml.Handwriting
import com.gabi.gabnote.tools.TextFonts
import com.gabi.gabnote.data.entity.ElementType
import com.gabi.gabnote.data.entity.TagEntity
import com.gabi.gabnote.data.media.MediaFiles
import com.gabi.gabnote.canvas.PageDocument
import com.gabi.gabnote.canvas.StrokeCodec
import com.gabi.gabnote.data.entity.PageEntity
import com.gabi.gabnote.tools.Colors
import com.gabi.gabnote.tools.EraserMode
import com.gabi.gabnote.tools.LassoMode
import com.gabi.gabnote.tools.LaserColors
import com.gabi.gabnote.tools.ShapeKind
import com.gabi.gabnote.tools.PageTemplate
import com.gabi.gabnote.tools.PenType
import com.gabi.gabnote.tools.PenWidth
import com.gabi.gabnote.tools.Pens
import com.gabi.gabnote.tools.Tool
import com.gabi.gabnote.canvas.PdfBackground
import com.gabi.gabnote.canvas.PdfExporter
import com.gabi.gabnote.data.media.PdfFiles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.flatMapLatest

class EditorViewModel(app: Application) : AndroidViewModel(app) {

    private val repository = (app as GabNoteApp).repository
    private val prefs = app.getSharedPreferences("gabnote", android.content.Context.MODE_PRIVATE)

    // ---- Cuaderno y hojas ---------------------------------------------------------------------

    var notebookId by mutableStateOf<Long?>(null)
        private set
    var notebookTitle by mutableStateOf("")
        private set

    /** Hojas del cuaderno, en orden. */
    var pages by mutableStateOf<List<PageEntity>>(emptyList())
        private set

    /** Índice de la hoja visible (desde 0). */
    var pageIndex by mutableIntStateOf(0)
        private set

    /** Trazos de la hoja visible; null mientras se carga. */
    var document by mutableStateOf<PageDocument?>(null)
        private set

    /**
     * Modo dedo (Etapa 19): un dedo dibuja y dos navegan. Por omisión, encendido en el celular o
     * si no hay lápiz; se recuerda lo que elija la persona en este dispositivo.
     */
    var fingerMode by mutableStateOf(
        prefs.getBoolean("finger_mode", com.gabi.gabnote.ui.DeviceKind.fingerModeByDefault(app))
    )
        private set

    /** Etapa 47: curva de presión del lápiz (suave, normal o firme), en este dispositivo. */
    var pressureCurve by mutableStateOf(
        com.gabi.gabnote.tools.PressureCurve.from(prefs.getString("pressure_curve", null))
    )
        private set

    fun selectPressureCurve(curve: com.gabi.gabnote.tools.PressureCurve) {
        pressureCurve = curve
        prefs.edit().putString("pressure_curve", curve.id).apply()
    }

    fun toggleFingerMode() {
        fingerMode = !fingerMode
        prefs.edit().putBoolean("finger_mode", fingerMode).apply()
        message = if (fingerMode) "☝️ Modo dedo: un dedo escribe, dos dedos mueven y pasan de hoja"
        else "✍️ Modo lápiz: el lápiz escribe, el dedo mueve y pasa de hoja"
    }

    /**
     * En el celular (Etapa 19): la primera vez que se abre un cuaderno se ofrece descargar el
     * modelo de escritura en español, con aviso. Si se dice "Ahora no", se vuelve a ofrecer al
     * usar ✨ como siempre.
     */
    fun offerHandwritingModelOnce() {
        if (prefs.getBoolean("model_offered", false)) return
        prefs.edit().putBoolean("model_offered", true).apply()
        viewModelScope.launch {
            val ready = runCatching { Handwriting.isModelReady() }.getOrDefault(true)
            if (!ready && beautify == null) beautify = Beautify.AskDownload(emptyList(), RectF())
        }
    }

    /** El cuaderno abierto se borró en otro dispositivo (Etapa 18): la pantalla vuelve a la biblioteca. */
    var deletedRemotely by mutableStateOf(false)
        private set

    val currentPage: PageEntity? get() = pages.getOrNull(pageIndex)
    val currentTemplate: PageTemplate get() = PageTemplate.fromId(currentPage?.templateId)

    // ---- Grabaciones (Etapa 30a) -----------------------------------------------------------------

    /** Grabaciones del cuaderno, la más nueva primero. */
    var recordings by mutableStateOf<List<com.gabi.gabnote.data.entity.RecordingEntity>>(emptyList())
        private set
    private var recordingsJob: Job? = null

    val player = com.gabi.gabnote.audio.RecordingPlayer(app, viewModelScope)

    /**
     * Etapa 41: aviso de que no se pudo guardar. Va aparte de [message] porque se muestra más
     * tiempo; sale como mucho uno cada SaveFailures.NOTICE_INTERVAL_MS aunque fallen muchos trazos.
     */
    var saveWarning by mutableStateOf<String?>(null)

    private val saveNotices = com.gabi.gabnote.data.repository.SaveFailures.Throttle()

    init {
        viewModelScope.launch {
            repository.saveFailures.collect { e ->
                if (saveNotices.shouldShow(android.os.SystemClock.uptimeMillis())) {
                    saveWarning = com.gabi.gabnote.data.repository.SaveFailures.messageFor(e)
                }
            }
        }
    }

    init {
        // Avisos del servicio de grabación (guardada, muy corta, sin micrófono…).
        viewModelScope.launch { com.gabi.gabnote.audio.Recorder.events.collect { message = it } }
    }

    /** ⏺ Grabar en este cuaderno (el permiso del micrófono ya está dado). */
    fun startRecording() {
        val id = notebookId ?: return
        if (com.gabi.gabnote.audio.Recorder.active.value != null) return
        player.pause()
        com.gabi.gabnote.audio.Recorder.start(getApplication(), id, notebookTitle)
    }

    fun stopRecording() = com.gabi.gabnote.audio.Recorder.stop(getApplication())

    fun playRecording(rec: com.gabi.gabnote.data.entity.RecordingEntity) {
        player.toggle(rec)?.let { message = it }
    }

    /** Borra la grabación aquí, en la nube y en el otro dispositivo. No se puede deshacer. */
    fun deleteRecording(rec: com.gabi.gabnote.data.entity.RecordingEntity) {
        player.closeIf(rec.id)
        val app = getApplication<Application>()
        viewModelScope.launch {
            val file = repository.deleteRecording(rec.id) ?: return@launch
            withContext(Dispatchers.IO) {
                com.gabi.gabnote.data.media.RecordingFiles.file(app, file).delete()
                com.gabi.gabnote.ai.RecordingSummaries.delete(app, rec.uid)
            }
            summaries = summaries - rec.uid
            message = "Grabación borrada"
        }
    }

    // ---- Resumen con IA (Etapa 33) ---------------------------------------------------------------

    /** Resúmenes guardados de las grabaciones del cuaderno (uid de la grabación → texto). */
    var summaries by mutableStateOf<Map<String, String>>(emptyMap())
        private set

    /** La grabación que se está resumiendo (una a la vez) y en qué paso va. */
    var summarizingUid by mutableStateOf<String?>(null)
        private set
    var summaryStage by mutableStateOf("")
        private set

    private val summarizer by lazy { com.gabi.gabnote.ai.GeminiSummarizer() }

    private fun loadSummaries(list: List<com.gabi.gabnote.data.entity.RecordingEntity>) {
        val app = getApplication<Application>()
        viewModelScope.launch {
            summaries = withContext(Dispatchers.IO) {
                list.mapNotNull { rec -> com.gabi.gabnote.ai.RecordingSummaries.read(app, rec.uid)?.let { rec.uid to it } }.toMap()
            }
        }
    }

    /** ✨ Resumir: manda la grabación a Gemini y guarda el resumen junto a ella. */
    fun summarize(rec: com.gabi.gabnote.data.entity.RecordingEntity) {
        if (summarizingUid != null) return
        val app = getApplication<Application>()
        val key = com.gabi.gabnote.ai.AiSettings.apiKey(app)
        if (key == null) {
            message = "Primero pon tu clave de Gemini en Ajustes › Resumen con IA"
            return
        }
        val file = com.gabi.gabnote.data.media.RecordingFiles.file(app, rec.file)
        if (!file.exists()) {
            com.gabi.gabnote.sync.FileFetcher.need(app, com.gabi.gabnote.sync.FileKind.RECORDINGS, rec.file)
            message = "La grabación está en la nube: se está bajando (necesita WiFi). Toca Resumir cuando termine."
            return
        }
        summarizingUid = rec.uid
        summaryStage = ""
        viewModelScope.launch {
            try {
                val text = summarizer.summarize(key, file) { summaryStage = it }
                withContext(Dispatchers.IO) { com.gabi.gabnote.ai.RecordingSummaries.write(app, rec.uid, text) }
                summaries = summaries + (rec.uid to text)
            } catch (e: com.gabi.gabnote.ai.GeminiSummarizer.Failure) {
                message = e.message
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w("GabNoteAI", "Resumen fallido", e)
                message = "No se pudo resumir: ${e.message ?: e.javaClass.simpleName}"
            } finally {
                summarizingUid = null
                summaryStage = ""
            }
        }
    }

    // ---- Trazos con audio (Etapa 30b) ------------------------------------------------------------

    /** Mientras se graba este cuaderno: la grabación y el momento actual (para los trazos nuevos). */
    private val audioClock: () -> com.gabi.gabnote.canvas.AudioStamp? = {
        val a = com.gabi.gabnote.audio.Recorder.active.value
        if (a != null && a.notebookId == notebookId) {
            com.gabi.gabnote.canvas.AudioStamp(a.uid, android.os.SystemClock.elapsedRealtime() - a.startedAt)
        } else {
            null
        }
    }

    /** Lo que suena ahora (para resaltar los trazos): grabación abierta y posición. */
    val audioPlayback: com.gabi.gabnote.canvas.AudioPlayback?
        get() {
            val id = player.currentId ?: return null
            val rec = recordings.firstOrNull { it.id == id } ?: return null
            return com.gabi.gabnote.canvas.AudioPlayback(rec.uid, player.positionMs)
        }

    /**
     * Toque con el dedo en un trazo con audio: con el reproductor abierto, salta a ese momento
     * (abre su grabación si era otra). Devuelve false si no hizo nada (el toque sigue su camino).
     */
    fun seekToStroke(stamp: com.gabi.gabnote.canvas.AudioStamp): Boolean {
        if (player.currentId == null && player.downloadingId == null) return false
        val rec = recordings.firstOrNull { it.uid == stamp.uid } ?: return false
        player.playAt(rec, stamp.ms)?.let { message = it }
        return true
    }

    // ---- Capas (Etapa 29a) -----------------------------------------------------------------------

    /** Capas de la hoja actual, de abajo arriba (siempre está la Principal). */
    var layers by mutableStateOf(listOf(com.gabi.gabnote.canvas.LayerInfo.DEFAULT_PRINCIPAL))
        private set

    /** Capa donde se dibuja (null = Principal). */
    var activeLayer by mutableStateOf<Long?>(null)
        private set

    val activeLayerInfo: com.gabi.gabnote.canvas.LayerInfo?
        get() = layers.firstOrNull { it.key == activeLayer }

    /** La capa activa está oculta o bloqueada. */
    val activeLayerBlocked: Boolean get() = activeLayerInfo?.editable == false

    init {
        @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
        viewModelScope.launch {
            androidx.compose.runtime.snapshotFlow { currentPage?.let { it.id to it.uid } }
                .flatMapLatest { p ->
                    if (p == null) kotlinx.coroutines.flow.flowOf(listOf(com.gabi.gabnote.canvas.LayerInfo.DEFAULT_PRINCIPAL))
                    else kotlinx.coroutines.flow.flow {
                        repository.observeLayers(p.first).collect { emit(com.gabi.gabnote.canvas.LayerInfo.of(it, p.second)) }
                    }
                }
                .collect { list ->
                    layers = list
                    // La capa activa ya no está (otra hoja, o se borró): de vuelta a la Principal.
                    if (list.none { it.key == activeLayer }) activeLayer = null
                    document?.let(::configureLayers)
                }
        }
    }

    /** Lo que la hoja necesita saber de las capas: dónde va lo nuevo y qué se puede tocar. */
    private fun configureLayers(doc: PageDocument) {
        doc.activeLayer = activeLayer
        val byKey = layers.associateBy { it.key }
        val principal = byKey[null]
        doc.editable = { item -> (byKey[doc.layerKey(item)] ?: principal)?.editable != false }
    }

    fun selectLayer(info: com.gabi.gabnote.canvas.LayerInfo) {
        activeLayer = info.key
        document?.let(::configureLayers)
        if (!info.editable) message = if (!info.visible) "Esa capa está oculta: muéstrala para dibujar en ella" else "Esa capa está bloqueada"
    }

    fun addLayer() {
        val nb = notebookId ?: return
        val page = currentPage ?: return
        val order = (layers.maxOfOrNull { it.order } ?: 0) + 1
        val name = "Capa ${layers.size + 1}"
        viewModelScope.launch {
            val id = repository.addLayer(nb, page.id, name, order)
            activeLayer = id
            document?.let(::configureLayers)
        }
    }

    private fun saveLayer(info: com.gabi.gabnote.canvas.LayerInfo, name: String = info.name, order: Int = info.order,
                          visible: Boolean = info.visible, locked: Boolean = info.locked) {
        val page = currentPage ?: return
        // rowId null solo en la Principal sin fila: el repositorio la crea.
        repository.updateLayer(page.id, info.rowId, name, order, visible, locked)
    }

    fun renameLayer(info: com.gabi.gabnote.canvas.LayerInfo, name: String) {
        val clean = name.trim()
        if (clean.isNotEmpty()) saveLayer(info, name = clean)
    }

    fun toggleLayerVisible(info: com.gabi.gabnote.canvas.LayerInfo) = saveLayer(info, visible = !info.visible)

    fun toggleLayerLocked(info: com.gabi.gabnote.canvas.LayerInfo) = saveLayer(info, locked = !info.locked)

    /** Sube ([up]) o baja la capa un lugar: intercambia el orden con la vecina. */
    fun moveLayer(info: com.gabi.gabnote.canvas.LayerInfo, up: Boolean) {
        val i = layers.indexOf(info)
        val j = if (up) i + 1 else i - 1
        val other = layers.getOrNull(j) ?: return
        // Órdenes distintos aunque fueran iguales.
        val a = info.order
        val b = if (other.order == a) a + (if (up) 1 else -1) else other.order
        saveLayer(info, order = b)
        saveLayer(other, order = a)
    }

    /** Etapa 29b: lo elegido con el lazo para "Mover a capa" (abre la lista de capas). */
    var movingToLayer by mutableStateOf<List<com.gabi.gabnote.canvas.PageItem>?>(null)

    /** Capas donde ya está todo lo elegido (para marcarlas en la lista). */
    fun layersOfMoving(): Set<Long?> {
        val doc = document ?: return emptySet()
        val known = layers.mapTo(HashSet()) { it.key }
        return movingToLayer.orEmpty().mapTo(HashSet()) { item -> doc.layerKey(item).takeIf { it in known } }
    }

    /** Pasa lo elegido a la capa [info]: un solo paso de deshacer. */
    fun moveToLayer(info: com.gabi.gabnote.canvas.LayerInfo) {
        val items = movingToLayer ?: return
        movingToLayer = null
        val doc = document ?: return
        val n = doc.moveToLayer(items, info.key)
        message = when {
            n == 0 -> "Ya estaba en \"${info.name}\""
            !info.visible -> "Movido a \"${info.name}\" (está oculta)"
            info.locked -> "Movido a \"${info.name}\" (está bloqueada)"
            else -> "Movido a \"${info.name}\""
        }
    }

    /** Cuántas cosas tiene la capa en la hoja actual (para el aviso de borrar). */
    fun layerItemCount(info: com.gabi.gabnote.canvas.LayerInfo): Int {
        val doc = document ?: return 0
        val known = layers.mapTo(HashSet()) { it.key }
        return doc.items.count { (doc.layerKey(it).takeIf { k -> k in known }) == info.key }
    }

    /** Borra la capa y lo que tiene (no la Principal). No se puede deshacer. */
    fun deleteLayer(info: com.gabi.gabnote.canvas.LayerInfo) {
        if (info.isPrincipal) return
        val doc = document ?: return
        val id = info.rowId ?: return
        val items = doc.items.filter { doc.layerKey(it) == info.key }
        if (items.isNotEmpty()) doc.commit(com.gabi.gabnote.canvas.Change(removed = items, added = emptyList()))
        doc.clearHistory()
        repository.deleteLayer(id)
        if (activeLayer == info.key) activeLayer = null
        configureLayers(doc)
    }

    // ---- Enlaces (Etapa 28) ----------------------------------------------------------------------

    /** Enlaces de la hoja actual. */
    var links by mutableStateOf<List<com.gabi.gabnote.data.entity.LinkEntity>>(emptyList())
        private set

    /** Zona recién elegida con el lazo para enlazar (muestra el diálogo). */
    var linkZone by mutableStateOf<RectF?>(null)

    /** Enlace que se está editando (mantener presionado). */
    var editingLink by mutableStateOf<com.gabi.gabnote.data.entity.LinkEntity?>(null)

    /** Cuadernos para elegir como destino. */
    val notebooksForLinks: StateFlow<List<com.gabi.gabnote.data.dao.NotebookSummary>> =
        repository.observeNotebooks().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    init {
        @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
        viewModelScope.launch {
            androidx.compose.runtime.snapshotFlow { currentPage?.id }
                .flatMapLatest { id -> if (id == null) kotlinx.coroutines.flow.flowOf(emptyList()) else repository.observeLinks(id) }
                .collect { links = it }
        }
    }

    /** Guarda el enlace nuevo ([linkZone]) o el editado ([editingLink]). */
    fun saveLink(type: com.gabi.gabnote.data.entity.LinkType, target: String) {
        val value = if (type == com.gabi.gabnote.data.entity.LinkType.URL) com.gabi.gabnote.ui.editor.normalizeUrl(target) else target
        editingLink?.let { repository.updateLink(it.id, type, value) }
        val zone = linkZone
        val nb = notebookId
        val page = currentPage
        if (editingLink == null && zone != null && nb != null && page != null) {
            repository.addLink(nb, page.id, zone, type, value)
            message = "🔗 Enlace listo. Tócalo con el dedo para abrirlo."
        }
        linkZone = null
        editingLink = null
    }

    fun deleteLink() {
        editingLink?.let { repository.deleteLink(it.id) }
        editingLink = null
    }

    /**
     * Abre lo que enlaza [link]: otra hoja de este cuaderno (va a ella), otro cuaderno (lo pide a
     * [openNotebook], en la hoja si es una hoja) o una página web (el navegador).
     */
    fun openLink(link: com.gabi.gabnote.data.entity.LinkEntity, openNotebook: (Long) -> Unit) {
        val app = getApplication<Application>()
        when (link.type) {
            com.gabi.gabnote.data.entity.LinkType.URL -> {
                val intent = android.content.Intent(android.content.Intent.ACTION_VIEW, Uri.parse(link.target))
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                runCatching { app.startActivity(intent) }.onFailure { message = "No hay una app para abrir ese enlace" }
            }
            com.gabi.gabnote.data.entity.LinkType.PAGE -> viewModelScope.launch {
                val page = repository.pageByUid(link.target)
                when {
                    page == null -> message = "La hoja de este enlace ya no existe"
                    page.notebookId == notebookId -> goToZone(page.id, null)
                    else -> {
                        openAtZone = page.id to null
                        openNotebook(page.notebookId)
                    }
                }
            }
            com.gabi.gabnote.data.entity.LinkType.NOTEBOOK -> viewModelScope.launch {
                val nb = repository.notebookByUid(link.target)
                when {
                    nb == null -> message = "El cuaderno de este enlace ya no existe"
                    nb.id == notebookId -> goToZone(pages.firstOrNull()?.id ?: return@launch, null)
                    else -> openNotebook(nb.id)
                }
            }
        }
    }

    // ---- Hoja que se alarga (Etapa 27) ---------------------------------------------------------

    /** El cuaderno es de hoja continua. */
    var continuous by mutableStateOf(false)
        private set

    /** Alto de la hoja actual (unidades de la hoja). */
    val currentPageHeight: Float
        get() = currentPage?.heightPt?.takeIf { it > 0f } ?: com.gabi.gabnote.canvas.PageSize.HEIGHT

    /** La hoja continua creció (se escribió cerca del borde de abajo). Nunca se achica. */
    fun growPage(height: Float) {
        val id = notebookId ?: return
        val page = currentPage ?: return
        if (!continuous || height <= page.heightPt) return
        repository.growPage(id, page.id, height)
        pages = pages.toMutableList().also { it[pageIndex] = page.copy(heightPt = height) }
    }

    /** "＋ Hoja" de la hoja continua: una hoja nueva al final, y se va a ella. */
    fun newPageAtEnd() {
        val id = notebookId ?: return
        if (busy || pages.isEmpty()) return
        commitPendingDelete()
        busy = true
        viewModelScope.launch {
            try {
                val page = repository.addPage(id, currentTemplateId)
                pages = pages + page
                showPage(pages.lastIndex)
            } finally {
                busy = false
            }
        }
    }

    // ---- Plantillas propias (Etapa 26) ---------------------------------------------------------

    /** Lo que guarda la hoja actual: un formato de siempre o "img:<id>". */
    val currentTemplateId: String get() = currentPage?.templateId ?: PageTemplate.BLANK.id

    val templates: StateFlow<List<com.gabi.gabnote.data.entity.TemplateEntity>> =
        repository.observeTemplates().stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** La plantilla propia de la hoja actual (null si es un formato de siempre o se borró). */
    fun customTemplateOf(templateId: String?, list: List<com.gabi.gabnote.data.entity.TemplateEntity>) =
        com.gabi.gabnote.data.entity.TemplateEntity.idOf(templateId)?.let { id -> list.firstOrNull { it.id == id } }

    /** Imagen de la plantilla propia de la hoja actual (null: no tiene, o todavía no bajó). */
    var templateBitmap by mutableStateOf<android.graphics.Bitmap?>(null)
        private set

    private var templateFilesVersion by mutableIntStateOf(0)
    private val templateArrived: (com.gabi.gabnote.sync.FileKind, String) -> Unit = { kind, _ ->
        if (kind == com.gabi.gabnote.sync.FileKind.TEMPLATES) templateFilesVersion++
    }

    init {
        com.gabi.gabnote.sync.FileFetcher.addListener(templateArrived)
        viewModelScope.launch {
            kotlinx.coroutines.flow.combine(
                androidx.compose.runtime.snapshotFlow { currentPage?.takeIf { it.pdfPage == null }?.templateId to templateFilesVersion },
                templates,
            ) { (templateId, _), list -> customTemplateOf(templateId, list) to templateFilesVersion }
                .collectLatest { (t, _) ->
                    if (t == null) {
                        templateBitmap = null
                        return@collectLatest
                    }
                    val app = getApplication<Application>()
                    val bmp = withContext(Dispatchers.IO) { com.gabi.gabnote.data.media.TemplateFiles.load(app, t.file, maxSide = 2048) }
                    // Todavía no bajó de la nube: se pide y se redibuja al llegar.
                    if (bmp == null) com.gabi.gabnote.sync.FileFetcher.need(app, com.gabi.gabnote.sync.FileKind.TEMPLATES, t.file)
                    templateBitmap = bmp
                }
        }
    }

    /** Se está importando una plantilla. */
    var importingTemplate by mutableStateOf(false)
        private set

    /** Importa una imagen o un PDF como plantilla(s) y la(s) pone en la hoja actual (la primera). */
    fun importTemplates(uri: Uri) {
        if (importingTemplate) return
        importingTemplate = true
        viewModelScope.launch {
            try {
                when (val r = withContext(Dispatchers.IO) { com.gabi.gabnote.data.media.TemplateFiles.import(getApplication(), uri) }) {
                    is com.gabi.gabnote.data.media.TemplateFiles.Result.Failed -> message = r.message
                    is com.gabi.gabnote.data.media.TemplateFiles.Result.Ok -> {
                        val rows = repository.addTemplates(r.templates)
                        rows.firstOrNull()?.let { setTemplate(it.templateId) }
                        message = if (rows.size == 1) "Plantilla \"${rows[0].name}\" lista" else "${rows.size} plantillas listas (una por página)"
                    }
                }
            } finally {
                importingTemplate = false
            }
        }
    }

    fun renameTemplate(id: String, name: String) {
        val clean = name.trim()
        if (clean.isNotEmpty()) repository.renameTemplate(id, clean)
    }

    fun deleteTemplate(id: String) = repository.deleteTemplate(id)

    /**
     * Hojas ya cargadas, para volver rápido y conservar su deshacer/rehacer.
     * Se guardan las últimas 8 (cada una ocupa memoria): 6 visitadas más las 2 vecinas precargadas
     * (etapa 40), para que precargar no eche de la memoria una hoja con su deshacer.
     */
    private val loaded = object : LinkedHashMap<Long, PageDocument>(12, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, PageDocument>) = size > MAX_LOADED_PAGES
    }

    /** Etapa 40: hojas que se están leyendo de la base (la que se abre o una vecina). Una lectura por hoja. */
    private val inFlight = HashMap<Long, Deferred<PageDocument>>()

    /** Etapa 40: la precarga de las hojas vecinas de la que se ve. */
    private var preloadJob: Job? = null

    private var loadJob: Job? = null
    private var busy = false

    /** Etapa 36: la carga del cuaderno que se está abriendo (se cancela si se abre otro). */
    private var openJob: Job? = null

    /**
     * Etapa 36: hojas creadas al deslizar más allá de la última. Si siguen en blanco al salir del
     * cuaderno, se quitan (un roce de la palma no deja hojas vacías).
     */
    private val autoPages = HashSet<Long>()

    // ---- Dónde me quedé (etapa 37) ------------------------------------------------------------

    private val positions = ReadingPositions(app)

    /** Lo último que se vio en el lienzo y de qué hoja era. No es estado de Compose: no recompone. */
    private var lastView: com.gabi.gabnote.canvas.NoteCanvasView.SavedView? = null
    private var lastViewPage: Long? = null

    /** Vista a poner cuando el lienzo muestre la hoja [first] (al volver a un cuaderno). */
    private var pendingRestore: Pair<Long, com.gabi.gabnote.canvas.NoteCanvasView.SavedView>? = null

    /** El lienzo avisa qué se ve (zoom y desplazamiento). */
    fun onViewChanged(view: com.gabi.gabnote.canvas.NoteCanvasView.SavedView) {
        lastView = view
        lastViewPage = currentPage?.id
        saveSoon()
    }

    /**
     * Guarda un momento después del último cambio (no a cada cuadro de un gesto). Así la posición
     * queda guardada aunque la app se cierre de golpe desde recientes.
     */
    private var saveJob: Job? = null

    /** Hora (uptime) del último pedido de guardar; el trabajo pendiente la vuelve a mirar. */
    private var saveRequestedAt = 0L

    private fun saveSoon() {
        // Antes se cancelaba y se lanzaba una corrutina nueva por cada evento del dedo (cientos por
        // gesto). Ahora hay una sola en espera: si llegó otro pedido, espera lo que falta.
        saveRequestedAt = android.os.SystemClock.uptimeMillis()
        if (saveJob?.isActive == true) return
        saveJob = viewModelScope.launch {
            while (true) {
                val wait = saveRequestedAt + SAVE_DELAY_MS - android.os.SystemClock.uptimeMillis()
                if (wait <= 0) break
                kotlinx.coroutines.delay(wait)
            }
            saveReadingPosition()
        }
    }

    /** La vista guardada de [pageId], si hay una pendiente para esa hoja (se entrega una vez). */
    fun takeRestore(pageId: Long?): com.gabi.gabnote.canvas.NoteCanvasView.SavedView? {
        val pending = pendingRestore ?: return null
        if (pageId == null || pending.first != pageId) return null
        pendingRestore = null
        return pending.second
    }

    /** Guarda la hoja y lo que se veía de ella, para volver ahí la próxima vez. */
    fun saveReadingPosition() {
        val nb = notebookId ?: return
        if (pages.isEmpty()) return
        var index = pageIndex.coerceIn(0, pages.lastIndex)
        var page = pages[index]
        var view = lastView.takeIf { lastViewPage == page.id }
        // Todavía no se puso la vista guardada: se conserva la de antes.
        pendingRestore?.let { (pageId, saved) -> if (pageId == page.id) view = saved }
        // Hoja en blanco recién creada al deslizar: se quita al salir, así que me quedo en la anterior.
        if (page.id in autoPages && loaded[page.id]?.items?.isEmpty() == true && index > 0) {
            index -= 1
            page = pages[index]
            view = null
        }
        val position = ReadingPositions.Position(page.id, index, view?.zoom, view?.left ?: 0f, view?.top ?: 0f)
        positions.saveNotebook(nb, position)
        android.util.Log.i("GabNote", "Dónde me quedé: cuaderno $nb → $position")
    }

    /** Hoja donde retomar este cuaderno (y la vista a poner en ella), según lo guardado. */
    private fun resumeIndex(id: Long): Int {
        val saved = positions.notebook(id)
        android.util.Log.i("GabNote", "Dónde me quedé: abro cuaderno $id con $saved")
        if (saved == null) return 0
        val byId = pages.indexOfFirst { it.id == saved.pageId }
        if (byId >= 0) {
            val zoom = saved.zoom
            if (zoom != null) {
                pendingRestore = saved.pageId to com.gabi.gabnote.canvas.NoteCanvasView.SavedView(zoom, saved.left, saved.top)
            }
            return byId
        }
        // La hoja ya no está (se borró): la que quedó en su lugar, arriba.
        android.util.Log.i("GabNote", "Dónde me quedé: la hoja ${saved.pageId} ya no está; voy a la ${saved.index + 1}")
        return saved.index.coerceIn(0, (pages.size - 1).coerceAtLeast(0))
    }

    /** Al salir de un cuaderno: quita las hojas en blanco que se crearon al deslizar. */
    private fun cleanUpBlankPages() {
        val nb = notebookId ?: return
        val ids = autoPages.toList()
        autoPages.clear()
        for (pageId in ids) {
            repository.deletePageIfEmpty(nb, pageId) { deleted ->
                if (deleted) thumbnails.invalidate(listOf(pageId))
            }
        }
    }

    /** Todo lo que hay que hacer al dejar el cuaderno abierto (salir, abrir otro o cerrar la app). */
    private fun leaveNotebook() {
        saveJob?.cancel()
        saveReadingPosition()
        commitPendingDelete()
        cleanUpBlankPages()
        pendingRestore = null
        lastView = null
        lastViewPage = null
    }

    /** Fondo PDF del cuaderno abierto (Etapa 14); null en los cuadernos normales. */
    var pdf by mutableStateOf<PdfBackground?>(null)
        private set

    /** El PDF del cuaderno no está en este dispositivo y se está bajando (Etapa 17). */
    var pdfDownloading by mutableStateOf(false)
        private set

    /** Se guarda aquí: FileFetcher solo tiene una referencia débil. */
    private val pdfArrival: (com.gabi.gabnote.sync.FileKind, String) -> Unit = { kind, name ->
        if (kind == com.gabi.gabnote.sync.FileKind.PDF && name == pdfFileName && pdf == null && notebookId != null) {
            pdfDownloading = false
            pdf = PdfBackground(PdfFiles.file(getApplication(), name))
        }
    }

    init {
        com.gabi.gabnote.sync.FileFetcher.addListener(pdfArrival)
        viewModelScope.launch {
            (getApplication<Application>() as GabNoteApp).sync.remoteChanges.collect { onRemoteChanges(it) }
        }
    }

    /** Copia del PDF del cuaderno (en filesDir/pdf), o null. */
    private var pdfFileName: String? = null

    /** Página del PDF de la hoja actual, o null. */
    val currentPdfPage: Int? get() = currentPage?.pdfPage

    /** Páginas del PDF de las hojas vecinas: se preparan antes de llegar a ellas. */
    val neighbourPdfPages: List<Int>
        get() = listOfNotNull(pages.getOrNull(pageIndex + 1)?.pdfPage, pages.getOrNull(pageIndex - 1)?.pdfPage)

    /** Etapa 25a: al abrir este cuaderno, ir a esta etiqueta en vez de a la primera hoja. */
    var openAtTag: TagEntity? = null

    /** Etapa 25b: o a esta hoja, marcando esta zona (lo encontrado en lo escrito a mano). */
    var openAtZone: Pair<Long, RectF?>? = null

    /** Hoja (y zona) donde abrir, si se pidió para este cuaderno. */
    private fun takeOpenTarget(): Pair<Long, RectF?>? {
        val tag = openAtTag
        val zone = openAtZone
        openAtTag = null
        openAtZone = null
        return tag?.let { it.pageId to RectF(it.left, it.top, it.right, it.bottom) } ?: zone
    }

    /** Va a la hoja [pageId] y marca un momento [zone]. */
    fun goToZone(pageId: Long, zone: RectF?) {
        val index = pages.indexOfFirst { it.id == pageId }
        if (index < 0) return
        showPage(index)
        zoneToFlash = zone
    }

    fun open(id: Long) {
        if (notebookId == id) {
            // Ya estaba abierto (p. ej. al volver de la búsqueda): solo ir a la hoja.
            takeOpenTarget()?.let { (page, zone) -> goToZone(page, zone) }
            return
        }
        leaveNotebook()
        stopPresenting()
        openJob?.cancel()
        loadJob?.cancel()
        cancelLoads()
        notebookId = id
        deletedRemotely = false
        pages = emptyList()
        pageIndex = 0
        document = null
        loaded.clear()
        pdf?.close()
        pdf = null
        thumbnails.releasePdf()
        openJob = viewModelScope.launch {
            repository.prepareIds()
            val notebook = repository.notebook(id)
            // Etapa 36: si mientras tanto se abrió otro cuaderno, esta carga ya no sirve.
            if (notebookId != id) return@launch
            notebookTitle = notebook?.title.orEmpty()
            continuous = notebook?.continuous == true
            pdfFileName = notebook?.pdfFile
            pdfDownloading = false
            notebook?.pdfFile?.let { name ->
                val file = PdfFiles.file(getApplication(), name)
                if (file.exists()) {
                    pdf = PdfBackground(file)
                } else {
                    // Descarga perezosa: el PDF baja al abrir el cuaderno, solo con WiFi.
                    pdfDownloading = true
                    com.gabi.gabnote.sync.FileFetcher.need(getApplication(), com.gabi.gabnote.sync.FileKind.PDF, name)
                }
            }
            val fresh = repository.pagesOf(id)
            if (notebookId != id) return@launch
            pages = fresh
            // Una etiqueta, un enlace o un resultado de búsqueda mandan; si no, donde me quedé (etapa 37).
            val target = takeOpenTarget()
            if (target != null && pages.any { it.id == target.first }) goToZone(target.first, target.second)
            else {
                val index = resumeIndex(id)
                showPage(index)
                // Etapa 37: aviso visible de que retomó (y en qué hoja).
                if (index > 0) message = "📍 Hoja ${index + 1} de ${pages.size}: donde te quedaste"
            }
        }
        tagsJob?.cancel()
        tagsJob = viewModelScope.launch { repository.observeTags(id).collect { tags = it } }
        // Etapa 30a.
        recordingsJob?.cancel()
        recordingsJob = viewModelScope.launch {
            repository.observeRecordings(id).collect {
                recordings = it
                loadSummaries(it)
            }
        }
    }

    fun close() {
        player.release()
        side.close()
        leaveNotebook()
        openJob?.cancel()
        loadJob?.cancel()
        cancelLoads()
        notebookId = null
        document = null
        loaded.clear()
        pdf?.close()
        pdf = null
        thumbnails.releasePdf()
        pdfDownloading = false
    }

    override fun onCleared() {
        player.release()
        side.close()
        clipboard.removeListener(clipListener)
        leaveNotebook()
        androidx.lifecycle.ProcessLifecycleOwner.get().lifecycle.removeObserver(stopObserver)
        pdf?.close()
        super.onCleared()
    }

    /**
     * Dedo a la izquierda: siguiente hoja, o una nueva si es la última. En un cuaderno PDF la
     * hoja nueva sale en blanco (sin página del PDF) y va al final.
     */
    fun nextPage() {
        val id = notebookId ?: return
        if (busy || pages.isEmpty()) return
        if (pageIndex < pages.lastIndex) {
            showPage(pageIndex + 1)
            return
        }
        busy = true
        viewModelScope.launch {
            try {
                val page = repository.addPage(id, currentTemplateId)
                if (notebookId != id) return@launch
                autoPages += page.id
                pages = pages + page
                showPage(pages.lastIndex)
            } finally {
                busy = false
            }
        }
    }

    // ---- Panel de hojas (Etapa 20a) -----------------------------------------------------------

    val thumbnails = (app as GabNoteApp).thumbnails

    /** Copia del PDF del cuaderno (para dibujar las miniaturas de sus hojas), o null. */
    val pdfFile: String? get() = pdfFileName

    /** Lleva a la hoja [index] (desde el panel de hojas). */
    fun goToPage(index: Int) {
        if (!busy && index in pages.indices && index != pageIndex) showPage(index)
    }

    /**
     * Al abrir el panel: relee las hojas para tener su updatedAt al día (dibujar lo sube en la
     * base, no en esta lista). La lectura va después de lo pendiente de guardar.
     */
    fun refreshPages() {
        val id = notebookId ?: return
        viewModelScope.launch { reloadPages(id) }
    }

    /** Elementos de la hoja si ya está abierta (más rápido que leerlos de la base), o null. */
    fun itemsInMemory(pageId: Long): List<PageItem>? = loaded[pageId]?.items?.toList()

    // ---- Acciones del panel de hojas (Etapa 20b) ------------------------------------------

    /**
     * Ejecuta [block] (una acción sobre las hojas) de a una; al terminar relee las hojas y, si
     * [block] devuelve una hoja, lleva a ella.
     */
    private fun pageAction(block: suspend (notebook: Long) -> PageEntity?) {
        val id = notebookId ?: return
        if (busy) return
        commitPendingDelete()
        busy = true
        viewModelScope.launch {
            try {
                val goTo = block(id)
                if (notebookId != id) return@launch
                reloadPages(id)
                goTo?.let { page -> pages.indexOfFirst { it.id == page.id }.takeIf { it >= 0 }?.let(::showPage) }
            } catch (e: Exception) {
                android.util.Log.e("GabNote", "Acción de hojas", e)
                message = "No se pudo cambiar las hojas"
            } finally {
                busy = false
            }
        }
    }

    /** Hoja nueva en el lugar [index], con el formato de la hoja que está abierta. */
    fun insertPageAt(index: Int) {
        val template = currentTemplateId
        pageAction { nb -> repository.insertPage(nb, index, template) }
    }

    fun duplicatePage(page: PageEntity) = pageAction { nb ->
        repository.duplicatePage(nb, page.id).also { if (it != null) message = "Hoja duplicada" }
    }

    /** Lleva la hoja [pageId] al lugar [toIndex]. Se ve enseguida; la base se pone al día después. */
    fun movePage(pageId: Long, toIndex: Int) {
        val from = pages.indexOfFirst { it.id == pageId }
        if (from < 0 || busy || from == toIndex) return
        val currentId = currentPage?.id
        pages = pages.toMutableList().apply { add(toIndex.coerceIn(0, lastIndex), removeAt(from)) }
        pages.indexOfFirst { it.id == currentId }.takeIf { it >= 0 }?.let { pageIndex = it }
        pageAction { nb -> repository.movePage(nb, pageId, toIndex); null }
    }

    /** Hoja borrada que todavía se puede recuperar con "Deshacer" (5 s). [number]: era la hoja N. */
    class PendingDelete(val notebookId: Long, val page: PageEntity, val number: Int, val wasCurrent: Boolean)

    var pendingDelete by mutableStateOf<PendingDelete?>(null)
        private set

    /**
     * Borrar: la hoja sale de la lista enseguida, pero se borra de verdad al vencer el aviso (o al
     * salir del cuaderno o de la app). Así "Deshacer" no tiene que pelear con una lápida ya subida.
     */
    fun deletePage(page: PageEntity) {
        val id = notebookId ?: return
        if (busy) return
        if (pages.size <= 1) {
            message = "Un cuaderno necesita al menos una hoja"
            return
        }
        commitPendingDelete()
        val index = pages.indexOfFirst { it.id == page.id }
        if (index < 0) return
        val currentId = currentPage?.id
        pendingDelete = PendingDelete(id, page, index + 1, wasCurrent = currentId == page.id)
        pages = pages.filter { it.id != page.id }
        if (currentId == page.id) showPage(index.coerceAtMost(pages.lastIndex))
        else pages.indexOfFirst { it.id == currentId }.takeIf { it >= 0 }?.let { pageIndex = it }
    }

    fun undoDelete() {
        val pending = pendingDelete ?: return
        pendingDelete = null
        if (notebookId != pending.notebookId) return
        viewModelScope.launch {
            reloadPages(pending.notebookId)
            if (pending.wasCurrent) pages.indexOfFirst { it.id == pending.page.id }.takeIf { it >= 0 }?.let(::showPage)
        }
    }

    /** Borra de verdad la hoja pendiente, si hay. Lo de la cola del repositorio sigue aunque se cierre la pantalla. */
    fun commitPendingDelete() {
        val pending = pendingDelete ?: return
        pendingDelete = null
        loaded.remove(pending.page.id)
        val app = getApplication<GabNoteApp>()
        repository.deletePageQueued(pending.notebookId, pending.page.id) { deleted ->
            if (deleted) {
                thumbnails.invalidate(listOf(pending.page.id))
                // Fotos y stickers que solo estaban en esa hoja (Etapa 17: con sus protecciones).
                app.sync.cleanUpMediaSoon()
            }
        }
    }

    /** Al pasar la app a segundo plano, lo pendiente se borra (si la cierran, no vuelve sola). */
    private val stopObserver = object : androidx.lifecycle.DefaultLifecycleObserver {
        override fun onStop(owner: androidx.lifecycle.LifecycleOwner) {
            commitPendingDelete()
            // Etapa 37: si cierran la app desde aquí, al volver abre donde me quedé.
            saveReadingPosition()
        }
    }

    init {
        // Aquí y no arriba: stopObserver ya tiene que existir.
        androidx.lifecycle.ProcessLifecycleOwner.get().lifecycle.addObserver(stopObserver)
    }

    /** Dedo a la derecha: hoja anterior. */
    fun previousPage() {
        if (!busy && pageIndex > 0) showPage(pageIndex - 1)
    }

    fun setTemplate(template: PageTemplate) = setTemplate(template.id)

    /** Formato de siempre o plantilla propia ("img:<id>", Etapa 26) para la hoja actual. */
    fun setTemplate(templateId: String) {
        val id = notebookId ?: return
        val page = currentPage ?: return
        repository.setTemplate(id, page.id, templateId)
        pages = pages.toMutableList().also { it[pageIndex] = page.copy(templateId = templateId) }
    }

    private fun showPage(index: Int) {
        val page = pages.getOrNull(index) ?: return
        val notebook = notebookId ?: return
        pageIndex = index
        // Etapa 37: la hoja nueva queda guardada enseguida (su zoom, cuando el lienzo lo avise).
        saveSoon()
        loaded[page.id]?.let {
            document = it
            configureLayers(it)
            preloadNeighbours(index)
            return
        }
        document = null
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            // Si ya se estaba precargando (etapa 40), se espera esa misma lectura.
            val doc = loadDocument(notebook, page).await()
            if (notebookId != notebook) return@launch
            if (currentPage?.id == page.id) {
                configureLayers(doc)
                document = doc
            }
            preloadNeighbours(pageIndex)
        }
    }

    /**
     * Lee la hoja [page] de la base y arma su documento, sin mostrarlo; queda en [loaded]. Si la
     * hoja ya se está leyendo, devuelve esa misma lectura. Cancelar a quien espera no corta la
     * lectura: la hoja queda en memoria para cuando se llegue a ella.
     */
    private fun loadDocument(notebook: Long, page: PageEntity): Deferred<PageDocument> {
        inFlight[page.id]?.let { return it }
        lateinit var job: Deferred<PageDocument>
        job = viewModelScope.async(start = CoroutineStart.LAZY) {
            try {
                val items = loadItems(page.id)
                val layerMap = repository.elementLayers(page.id)
                val audioMap = repository.elementAudio(page.id)
                lateinit var doc: PageDocument
                doc = PageDocument(items, idSource = repository::newElementId) { change ->
                    repository.persist(notebook, page.id, change, doc.layerOf, doc.audioOf)
                }
                // Etapa 29a: la capa de cada elemento.
                doc.layerOf.putAll(layerMap)
                // Etapa 30b: el momento de la grabación de cada trazo, y el reloj mientras se graba.
                doc.audioOf.putAll(audioMap)
                doc.audioClock = audioClock
                // Si mientras tanto se cambió de cuaderno, no se guarda (la memoria ya se vació).
                if (notebookId == notebook) loaded[page.id] = doc
                doc
            } finally {
                if (inFlight[page.id] === job) inFlight.remove(page.id)
            }
        }
        inFlight[page.id] = job
        job.start()
        return job
    }

    /**
     * Etapa 40: deja en memoria la hoja siguiente y la anterior a la [index], para que pasar de
     * hoja sea instantáneo. Espera [PRELOAD_DELAY_MS] para que primero se dibuje la hoja actual, y
     * va de a una (primero la siguiente, que es hacia donde se suele ir). La lectura pasa por la
     * misma cola que el guardado y el armado de los trazos va en otro hilo: no traba la escritura.
     */
    private fun preloadNeighbours(index: Int) {
        val notebook = notebookId ?: return
        preloadJob?.cancel()
        preloadJob = viewModelScope.launch {
            kotlinx.coroutines.delay(PRELOAD_DELAY_MS)
            for (i in intArrayOf(index + 1, index - 1)) {
                val page = pages.getOrNull(i) ?: continue
                if (notebookId != notebook || page.id in loaded) continue
                try {
                    loadDocument(notebook, page).await()
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // Una vecina que no se pudo leer se lee normal al llegar a ella.
                    android.util.Log.w("GabNote", "No se pudo precargar la hoja ${page.id}", e)
                }
            }
        }
    }

    /** Etapa 40: corta las lecturas de hojas en curso (al abrir otro cuaderno o salir). */
    private fun cancelLoads() {
        preloadJob?.cancel()
        preloadJob = null
        for (job in inFlight.values.toList()) job.cancel()
        inFlight.clear()
    }

    // ---- Cambios de otro dispositivo (Etapa 18) ------------------------------------------------

    /**
     * Pone al día lo que está abierto sin perder el zoom, el trazo en curso ni el deshacer: en las
     * hojas cargadas solo entra lo nuevo y sale lo borrado; la lista de hojas se recarga si cambió.
     */
    private fun onRemoteChanges(c: com.gabi.gabnote.sync.RemoteChanges) {
        val id = notebookId ?: return
        if (id in c.deletedNotebooks) {
            deletedRemotely = true
            return
        }
        for ((pageId, doc) in loaded.entries.toList()) {
            val removed = c.removed[pageId].orEmpty()
            val added = c.added[pageId].orEmpty()
            if (removed.isEmpty() && added.isEmpty()) continue
            viewModelScope.launch {
                val items = if (added.isEmpty()) emptyList() else loadItems(pageId).filter { it.id in added }
                // Etapa 29a: lo que llegó, en su capa.
                if (items.isNotEmpty()) doc.layerOf.putAll(repository.elementLayers(pageId).filterKeys { it in added })
                if (items.isNotEmpty()) doc.audioOf.putAll(repository.elementAudio(pageId).filterKeys { it in added })
                doc.applyRemote(removed, items)
            }
        }
        if (id in c.notebooks) viewModelScope.launch { reloadPages(id) }
    }

    private suspend fun reloadPages(id: Long) {
        val currentId = currentPage?.id
        val hidden = pendingDelete?.page?.id
        val fresh = repository.pagesOf(id).filter { it.id != hidden }
        if (notebookId != id) return
        repository.notebook(id)?.let {
            notebookTitle = it.title
            continuous = it.continuous
        }
        pages = fresh
        val index = fresh.indexOfFirst { it.id == currentId }
        if (index >= 0) pageIndex = index
    }

    /** Lee de la base todos los elementos de la hoja [pageId] y los reconstruye. */
    private suspend fun loadItems(pageId: Long): List<PageItem> = repository.itemsForPage(pageId)

    // ---- Material al lado (Etapa 32) ------------------------------------------------------------

    /** Un PDF u otro cuaderno, solo para leer, en un panel a la derecha. */
    val side = SideMaterial(app, repository, viewModelScope) { templates.value.associate { it.id to it.file } }
        .also { it.onError = { msg -> message = msg } }

    /** 📖: abre la lista para elegir o, si ya hay algo al lado, lo cierra. */
    fun toggleSide() {
        if (side.source != null) side.close() else side.choosing = true
    }

    // ---- Exportar (Etapas 15 y 31) ------------------------------------------------------------

    enum class ExportFormat { PDF, PNG }

    companion object {
        /** Etapa 37: espera antes de guardar dónde me quedé (después del último cambio). */
        const val SAVE_DELAY_MS = 500L

        /** Etapa 40: hojas en memoria (6 visitadas + 2 vecinas precargadas). */
        const val MAX_LOADED_PAGES = 8

        /** Etapa 40: espera antes de precargar las vecinas, para que primero se dibuje la hoja actual. */
        const val PRELOAD_DELAY_MS = 300L

        /** Etapa 31: carpeta de la caché para compartir (la abre el FileProvider). */
        const val EXPORT_DIR = "exports"
    }

    /**
     * Lo elegido en el diálogo de exportar. [from]–[to]: hojas (desde 1) que van al PDF; el PNG
     * es siempre la hoja actual. [hidden]: incluir las capas ocultas (Etapa 29b).
     */
    data class ExportOptions(val format: ExportFormat, val from: Int, val to: Int, val tapes: Boolean, val hidden: Boolean)

    /** Diálogo de exportar abierto. */
    var askExport by mutableStateOf(false)

    /** Lo elegido, para cuando vuelva el selector de archivos. */
    var exportOptions = ExportOptions(ExportFormat.PDF, 1, 1, tapes = true, hidden = false)

    /** Etapa 29b: capas ocultas en el cuaderno (0 = no se pregunta). */
    var hiddenLayerCount by mutableStateOf(0)
        private set

    /** 📤 Exportar: antes de preguntar, cuenta las capas ocultas. */
    fun startExport() {
        val nb = notebookId ?: return
        viewModelScope.launch {
            hiddenLayerCount = repository.hiddenLayers(nb)
            askExport = true
        }
    }

    /** Avance de la exportación: (hoja actual, total); null si no se está exportando. */
    var exportProgress by mutableStateOf<Pair<Int, Int>?>(null)
        private set

    /** Etapa 31: archivo listo para la hoja de compartir de Android (la pantalla la abre y lo vuelve a null). */
    var shareFile by mutableStateOf<File?>(null)

    /** Nombre que se propone al guardar (o con el que se comparte). */
    val exportFileName: String
        get() {
            val title = notebookTitle.ifBlank { "Cuaderno" }
            val o = exportOptions
            return when {
                o.format == ExportFormat.PNG -> "$title - hoja ${pageIndex + 1}.png"
                o.from == 1 && o.to >= pages.size -> "$title (anotado).pdf"
                o.from == o.to -> "$title (hoja ${o.from}).pdf"
                else -> "$title (hojas ${o.from}-${o.to}).pdf"
            }
        }

    val exportMime: String get() = if (exportOptions.format == ExportFormat.PNG) "image/png" else "application/pdf"

    /** Guarda lo elegido en [uri] (el lugar que eligió el selector de archivos). */
    fun exportTo(uri: Uri) = runExport(uri)

    /** Etapa 43a: lo reconocido de la letra a mano de la hoja, si está leída y al día. */
    private suspend fun recognizedLines(pageId: Long): List<com.gabi.gabnote.canvas.PdfTextLayer.Line> {
        val json = repository.freshSegments(pageId) ?: return emptyList()
        return withContext(Dispatchers.Default) {
            com.gabi.gabnote.ml.HandwritingIndex.segmentsOf(json).map {
                com.gabi.gabnote.canvas.PdfTextLayer.Line(it.t, it.l, it.tp, it.r, it.b)
            }
        }
    }

    /** Arma lo elegido en la caché y abre la hoja de compartir. */
    fun exportAndShare() = runExport(null)

    /**
     * PDF nuevo con las hojas elegidas (cada una con su página original de fondo, si tiene, y
     * todas las anotaciones encima) o PNG de la hoja actual. El PDF original no se toca.
     */
    private fun runExport(uri: Uri?) {
        if (exportProgress != null) return
        val o = exportOptions
        val all = pages
        if (all.isEmpty()) return
        val chosen = if (o.format == ExportFormat.PNG) {
            listOfNotNull(currentPage)
        } else {
            val from = o.from.coerceIn(1, all.size)
            all.subList(from - 1, o.to.coerceIn(from, all.size))
        }
        if (chosen.isEmpty()) return
        val app = getApplication<Application>()
        val withHidden = o.hidden && hiddenLayerCount > 0
        val pdfName = pdfFileName
        val name = exportFileName.replace(Regex("[\\\\/:*?\"<>|]"), "_")
        // Fuentes listas en este hilo (su caché no es para varios hilos).
        TextFonts.fonts.indices.forEach { TextFonts.typeface(app, it) }
        exportProgress = 0 to chosen.size
        viewModelScope.launch {
            try {
                val templateFiles = templates.value.associate { it.id to it.file }
                val exportPages = chosen.map { page ->
                    // Lo que está abierto se toma de memoria (ya guardado o por guardarse).
                    val items = loaded[page.id]?.items?.toList() ?: loadItems(page.id)
                    PdfExporter.Page(
                        items, PageTemplate.fromId(page.templateId), page.pdfPage,
                        templateFile = com.gabi.gabnote.data.entity.TemplateEntity.idOf(page.templateId)?.let(templateFiles::get),
                        heightPt = page.heightPt,
                        uid = page.uid,
                        links = repository.linksOf(page.id),
                        layers = com.gabi.gabnote.canvas.LayerInfo.of(repository.layersOf(page.id), page.uid)
                            .map { if (withHidden) it.copy(visible = true) else it },
                        itemLayers = loaded[page.id]?.layerOf?.toMap() ?: repository.elementLayers(page.id),
                        textLines = if (o.format == ExportFormat.PNG) emptyList() else recognizedLines(page.id),
                    )
                }
                val shared = withContext(Dispatchers.IO) {
                    // Para compartir: un solo archivo en caché/exports (el anterior se borra).
                    val file = if (uri == null) {
                        File(File(app.cacheDir, EXPORT_DIR).apply { deleteRecursively(); mkdirs() }, name)
                    } else {
                        null
                    }
                    val out = file?.outputStream()
                        ?: app.contentResolver.openOutputStream(uri!!, "wt")
                        ?: error("No se pudo escribir en ese lugar")
                    out.use {
                        val exporter = PdfExporter(app)
                        val pdf = pdfName?.let { n -> PdfFiles.file(app, n) }
                        if (o.format == ExportFormat.PNG) {
                            exporter.exportPng(exportPages.single(), pdf, o.tapes, it)
                        } else {
                            exporter.export(exportPages, pdf, o.tapes, it) { done ->
                                launch(Dispatchers.Main) { exportProgress = done to chosen.size }
                            }
                        }
                    }
                    file
                }
                if (shared != null) {
                    shareFile = shared
                } else {
                    message = if (o.format == ExportFormat.PNG) "🖼️ Imagen exportada"
                    else "📄 PDF exportado (${chosen.size} ${if (chosen.size == 1) "hoja" else "hojas"})"
                }
            } catch (e: Throwable) {
                android.util.Log.e("GabNote", "No se pudo exportar", e)
                if (uri != null) runCatching { android.provider.DocumentsContract.deleteDocument(app.contentResolver, uri) }
                message = "No se pudo exportar"
            } finally {
                exportProgress = null
            }
        }
    }

    // ---- Fotos y stickers ---------------------------------------------------------------------

    /** Hay una imagen copiándose a la app (para mostrar "Insertando…"). */
    var importing by mutableStateOf(false)
        private set

    /**
     * Copia la imagen dentro de la app y arma el elemento centrado en [center] (hoja).
     * Las fotos entran con su lado mayor en 600 unidades; los stickers, en 220.
     * Deja activo el lazo para poder moverla enseguida.
     */
    fun insertImage(uri: Uri, sticker: Boolean, center: FloatArray, onReady: (ImageItem) -> Unit) {
        val doc = document ?: return
        importing = true
        viewModelScope.launch {
            try {
                val imported = repository.importImage(getApplication(), uri)
                val maxSide = if (sticker) 220f else 600f
                val scale = maxSide / maxOf(imported.width, imported.height)
                val item = ImageItem(
                    id = doc.newId(), z = doc.nextZ(), file = imported.file, sticker = sticker,
                    cx = center[0], cy = center[1],
                    w = imported.width * scale, h = imported.height * scale, rotation = 0f,
                )
                tool = Tool.Lasso(lastLassoMode)
                onReady(item)
            } catch (e: Exception) {
                android.util.Log.e("GabNote", "No se pudo insertar la imagen", e)
                message = "No se pudo abrir esa imagen"
            } finally {
                importing = false
            }
        }
    }

    /** Aviso corto para la persona (se muestra y se borra). */
    var message by mutableStateOf<String?>(null)

    // Carpeta de stickers: se elige una vez y el permiso queda guardado.
    var stickerFolder by mutableStateOf(prefs.getString("sticker_folder", null)?.let(Uri::parse))
        private set
    var stickers by mutableStateOf<List<StickerFile>>(emptyList())
        private set

    fun chooseStickerFolder(uri: Uri) {
        val resolver = getApplication<Application>().contentResolver
        runCatching { resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        prefs.edit().putString("sticker_folder", uri.toString()).apply()
        stickerFolder = uri
        loadStickers()
    }

    fun loadStickers() {
        val folder = stickerFolder ?: return
        viewModelScope.launch {
            stickers = withContext(Dispatchers.IO) { StickerFolder.list(getApplication(), folder) }
            if (stickers.isEmpty()) message = "No encontré imágenes en esa carpeta"
        }
    }

    // ---- Embellecer (ML Kit) -------------------------------------------------------------------

    sealed interface Beautify {
        class AskDownload(val strokes: List<InkItem>, val area: RectF) : Beautify
        data object Downloading : Beautify
        data object Recognizing : Beautify
        class Choices(val strokes: List<InkItem>, val area: RectF, val options: List<String>) : Beautify
    }

    /** Paso actual del flujo "Embellecer" (null = nada en pantalla). */
    var beautify by mutableStateOf<Beautify?>(null)
        private set

    /** Fuente elegida (índice en TextFonts); se recuerda. */
    var beautifyFont by mutableIntStateOf(prefs.getInt("beautify_font", 0))
        private set

    fun chooseBeautifyFont(index: Int) {
        beautifyFont = index
        prefs.edit().putInt("beautify_font", index).apply()
    }

    fun startBeautify(strokes: List<InkItem>, area: RectF) {
        viewModelScope.launch {
            val ready = runCatching { Handwriting.isModelReady() }.getOrDefault(false)
            if (ready) recognize(strokes, area) else beautify = Beautify.AskDownload(strokes, area)
        }
    }

    fun downloadModel() {
        val ask = beautify as? Beautify.AskDownload ?: return
        beautify = Beautify.Downloading
        viewModelScope.launch {
            try {
                Handwriting.download()
                if (ask.strokes.isEmpty()) {
                    // Descarga ofrecida al abrir (celular): no hay nada que reconocer todavía.
                    beautify = null
                    message = "Listo: ✨ ya reconoce tu letra, también sin internet."
                    return@launch
                }
                recognize(ask.strokes, ask.area)
            } catch (e: Exception) {
                android.util.Log.e("GabNote", "Descarga del modelo", e)
                beautify = null
                message = "No se pudo descargar el modelo. Revisa la conexión a internet."
            }
        }
    }

    private suspend fun recognize(strokes: List<InkItem>, area: RectF) {
        beautify = Beautify.Recognizing
        val options = try {
            Handwriting.recognize(strokes, area)
        } catch (e: Exception) {
            android.util.Log.e("GabNote", "Reconocimiento", e)
            emptyList()
        }
        if (options.isEmpty()) {
            beautify = null
            message = "No pude reconocer esa escritura"
        } else {
            beautify = Beautify.Choices(strokes, area, options)
        }
    }

    fun cancelBeautify() {
        beautify = null
    }

    /**
     * Arma el texto elegido en el lugar de la escritura: centrado en la misma zona, con un tamaño
     * parecido y el color de la tinta. Queda en la capa del trazo más bajo.
     */
    fun buildText(choice: String): Pair<List<InkItem>, TextItem>? {
        val state = beautify as? Beautify.Choices ?: return null
        val doc = document ?: return null
        beautify = null
        val fit = TextFonts.fit(getApplication(), beautifyFont, choice, state.area)
        val color = state.strokes.first().stroke.brush.colorIntArgb
        val text = TextItem(
            id = doc.newId(),
            z = state.strokes.minOf { it.z },
            text = choice,
            font = beautifyFont,
            color = color,
            cx = state.area.centerX(),
            cy = state.area.centerY(),
            size = fit.size,
            rotation = 0f,
            w = fit.width,
            h = fit.height,
        )
        return state.strokes to text
    }

    // ---- Etiquetas ----------------------------------------------------------------------------

    var tags by mutableStateOf<List<TagEntity>>(emptyList())
        private set
    private var tagsJob: Job? = null

    /** Zona recién marcada que espera nombre (muestra el diálogo). */
    var pendingTag by mutableStateOf<Pair<RectF, Bitmap?>?>(null)

    fun saveTag(name: String) {
        val (zone, thumb) = pendingTag ?: return
        pendingTag = null
        val notebook = notebookId ?: return
        val page = currentPage ?: return
        val clean = name.trim().ifEmpty { "Etiqueta ${tags.size + 1}" }
        viewModelScope.launch {
            val thumbFile = thumb?.let { withContext(Dispatchers.IO) { MediaFiles.saveTagThumb(getApplication(), it) } }
            repository.addTag(
                TagEntity(
                    notebookId = notebook, pageId = page.id, name = clean,
                    left = zone.left, top = zone.top, right = zone.right, bottom = zone.bottom,
                    thumbFile = thumbFile, createdAt = System.currentTimeMillis(),
                )
            )
        }
    }

    fun deleteTag(tag: TagEntity) = repository.deleteTag(tag.id)

    /** Zona que hay que hacer parpadear cuando la hoja termine de cargar. */
    var zoneToFlash by mutableStateOf<RectF?>(null)

    fun goToTag(tag: TagEntity) {
        val index = pages.indexOfFirst { it.id == tag.pageId }
        if (index < 0) return
        showPage(index)
        zoneToFlash = RectF(tag.left, tag.top, tag.right, tag.bottom)
    }

    /** Orientación elegida para la cinta (↔ = false, ↕ = true); se recuerda. */
    private var tapeVertical = false

    fun setTapeVertical(vertical: Boolean) {
        tapeVertical = vertical
        tool = Tool.Tape(lastTapeDesign, vertical)
    }

    fun selectTape(design: Int = lastTapeDesign) {
        lastTapeDesign = design
        tool = Tool.Tape(design, tapeVertical)
    }

    private var lastTapeDesign = 0

    fun selectTag() {
        tool = Tool.Tag
    }

    // ---- Cuadro de texto (Etapa 22) ------------------------------------------------------------

    /** Estilo de los cuadros nuevos y del que se está editando. Se recuerda. */
    var textStyle by mutableStateOf(
        com.gabi.gabnote.tools.TextBoxStyle(
            font = prefs.getInt("text_font", TextFonts.SYSTEM),
            sizePt = prefs.getFloat("text_size_pt", 16f),
            bold = prefs.getBoolean("text_bold", false),
        )
    )
        private set

    fun selectText() {
        tool = Tool.Text
    }

    // ---- Copiar y pegar (Etapa 23) ------------------------------------------------------------

    private val clipboard = (app as com.gabi.gabnote.GabNoteApp).clipboard

    /** Hay algo para pegar (de GabNote o de otra app): muestra el botón Pegar. */
    var canPaste by mutableStateOf(false)
        private set

    private val clipListener = android.content.ClipboardManager.OnPrimaryClipChangedListener { refreshPaste() }

    fun refreshPaste() {
        canPaste = clipboard.canPaste()
    }

    init {
        clipboard.addListener(clipListener)
        refreshPaste()
    }

    /** "Copiar" del lazo: la selección queda en el portapapeles de GabNote. */
    fun copyToClipboard(items: List<com.gabi.gabnote.canvas.PageItem>) {
        if (items.isEmpty()) return
        clipboard.copy(items)
        refreshPaste()
        message = if (items.size == 1) "📋 Copiado. Toca 📥 Pegar en cualquier hoja." else "📋 ${items.size} elementos copiados. Toca 📥 Pegar en cualquier hoja."
    }

    /** Qué pegar ahora (lo más reciente entre GabNote y otras apps). Deja el lazo activo. */
    fun pasteSource(): com.gabi.gabnote.canvas.PageClipboard.Source? {
        val source = clipboard.source(getApplication())
        if (source == null) message = "No hay nada para pegar"
        else if (source !is com.gabi.gabnote.canvas.PageClipboard.Source.Image) tool = Tool.Lasso(lastLassoMode)
        return source
    }

    /** Hay un cuadro de texto abierto con el teclado (atrás lo cierra). */
    var textEditing by mutableStateOf(false)

    fun chooseTextStyle(style: com.gabi.gabnote.tools.TextBoxStyle) {
        if (style == textStyle) return
        textStyle = style
        prefs.edit()
            .putInt("text_font", style.font)
            .putFloat("text_size_pt", style.sizePt)
            .putBoolean("text_bold", style.bold)
            .apply()
    }

    /** Un paso más grande ([step] = 1) o más chico (-1) en la lista de tamaños. */
    fun stepTextSize(step: Int) {
        val sizes = com.gabi.gabnote.tools.TextBoxStyle.SIZES_PT
        val current = textStyle.sizePt
        val next = if (step > 0) sizes.firstOrNull { it > current + 0.5f } ?: sizes.last()
        else sizes.lastOrNull { it < current - 0.5f } ?: sizes.first()
        chooseTextStyle(textStyle.copy(sizePt = next))
    }

    /** Se abrió un cuadro para editar: la barra muestra su estilo. */
    fun onTextEditStarted(style: com.gabi.gabnote.tools.TextBoxStyle) {
        if (tool != Tool.Text) tool = Tool.Text
        chooseTextStyle(style)
    }

    // ---- Herramientas -------------------------------------------------------------------------

    /** Último grosor de cada pluma de escritura, en mm. Se recuerda al cerrar la app. */
    private val mmOfPen = mutableStateMapOf<PenType, Float>().apply {
        PenType.writingPens.forEach { put(it, PenWidth.snap(prefs.getFloat("pen_mm_${it.id}", it.defaultMm))) }
    }

    /** Punta del resaltador: 0 fina, 1 gruesa. */
    private var highlighterTip by mutableIntStateOf(prefs.getInt("highlighter_tip", 0))

    var tool by mutableStateOf<Tool>(penTool(PenType.BALLPOINT))
        private set

    /** Los 4 accesos rápidos de grosor (mm), compartidos por todas las plumas. */
    var thicknessSlots by mutableStateOf(
        prefs.getString("thickness_slots", null)
            ?.split(',')?.mapNotNull { it.toFloatOrNull()?.let(PenWidth::snap) }
            ?.takeIf { it.size == PenWidth.DEFAULT_SLOTS.size }
            ?: PenWidth.DEFAULT_SLOTS
    )
        private set

    private var lastEraserMode = EraserMode.STROKE
    private var lastLassoMode = LassoMode.FREE

    // ---- Color (compartido por plumas y resaltador) ---------------------------------------------


    var inkColor by mutableIntStateOf(prefs.getInt("ink_color", Pens.INK_COLOR))
        private set

    /** Últimos colores usados, el más reciente primero. Se recuerdan al cerrar la app. */
    var recentColors by mutableStateOf(
        prefs.getString("recent_colors", "").orEmpty().split(',').mapNotNull { it.toLongOrNull()?.toInt() }
    )
        private set

    fun selectColor(color: Int) {
        val opaque = color or 0xFF000000.toInt()
        inkColor = opaque
        recentColors = (listOf(opaque) + recentColors.filter { it != opaque }).take(Colors.RECENT_LIMIT)
        prefs.edit()
            .putInt("ink_color", opaque)
            .putString("recent_colors", recentColors.joinToString(",") { (it.toLong() and 0xFFFFFFFFL).toString() })
            .apply()
    }

    /**
     * Los 5 colores de acceso rápido junto a las plumas (un toque para cambiar). Mantener
     * presionado uno lo reemplaza por el color actual. Se recuerdan al cerrar la app.
     */
    var quickColors by mutableStateOf(
        prefs.getString("quick_colors", null)?.split(',')?.mapNotNull { it.toLongOrNull()?.toInt() }
            ?.takeIf { it.size == Colors.QUICK_COUNT }
            ?: Colors.quickDefaults
    )
        private set

    /**
     * Toque en un color rápido: lo elige y, si la herramienta activa no escribe (borrador, lazo,
     * láser…), vuelve a la última pluma para que el siguiente trazo ya salga de ese color.
     */
    fun pickQuickColor(color: Int) {
        selectColor(color)
        if (tool !is Tool.Pen && tool !is Tool.Shape && tool !is Tool.Text) selectPen(lastWritingPen)
    }

    fun saveQuickColor(slot: Int, color: Int) {
        if (slot !in quickColors.indices) return
        val opaque = color or 0xFF000000.toInt()
        quickColors = quickColors.toMutableList().also { it[slot] = opaque }
        prefs.edit()
            .putString("quick_colors", quickColors.joinToString(",") { (it.toLong() and 0xFFFFFFFFL).toString() })
            .apply()
        message = "Color guardado en el acceso rápido ${slot + 1}"
    }

    /** Hoja oscura: solo cambia cómo se ve en pantalla (lo guardado y lo exportado, igual). */
    var darkPaper by mutableStateOf(prefs.getBoolean("dark_paper", false))
        private set

    fun toggleDarkPaper() {
        darkPaper = !darkPaper
        prefs.edit().putBoolean("dark_paper", darkPaper).apply()
    }

    /**
     * Etapa 35: modo presentación. Solo quedan la hoja, el láser y pasar de hoja; al salir vuelve
     * la herramienta de antes. No se guarda: al reabrir el cuaderno se está editando.
     */
    var presenting by mutableStateOf(false)
        private set
    private var toolBeforePresenting: Tool? = null

    fun startPresenting() {
        if (presenting) return
        toolBeforePresenting = tool
        selectLaser()
        presenting = true
    }

    fun stopPresenting() {
        if (!presenting) return
        presenting = false
        toolBeforePresenting?.let { tool = it }
        toolBeforePresenting = null
    }

    fun selectHighlighter() = selectPen(PenType.HIGHLIGHTER)

    /** Activa el lazo con el último modo usado. */
    fun selectLasso() {
        tool = Tool.Lasso(lastLassoMode)
    }

    fun selectLassoMode(mode: LassoMode) {
        lastLassoMode = mode
        tool = Tool.Lasso(mode)
    }

    /** Sube con cada cambio de la hoja; la barra lo lee para refrescar deshacer/rehacer. */
    var revision by mutableIntStateOf(0)
        private set

    private fun penTool(pen: PenType): Tool.Pen =
        if (pen.isHighlighter) Tool.Pen(pen, 0f, highlighterTip)
        else Tool.Pen(pen, mmOfPen[pen] ?: pen.defaultMm)

    fun selectPen(pen: PenType) {
        if (!pen.isHighlighter) lastWritingPen = pen
        tool = penTool(pen)
    }

    /** Grosor en mm: de la pluma activa o, con formas, de la pluma que usan las formas. */
    fun selectMm(mm: Float) {
        val value = PenWidth.snap(mm)
        val pen = when (val current = tool) {
            is Tool.Pen -> current.type.takeIf { !it.isHighlighter }
            is Tool.Shape -> lastWritingPen
            else -> null
        } ?: return
        if (mmOfPen[pen]?.let { PenWidth.same(it, value) } == true) return
        mmOfPen[pen] = value
        if (tool is Tool.Pen) tool = penTool(pen)
        prefs.edit().putFloat("pen_mm_${pen.id}", value).apply()
    }

    /** Punta del resaltador (fina o gruesa). */
    fun selectHighlighterTip(index: Int) {
        highlighterTip = index
        if ((tool as? Tool.Pen)?.type?.isHighlighter == true) tool = penTool(PenType.HIGHLIGHTER)
        prefs.edit().putInt("highlighter_tip", index).apply()
    }

    /** Guarda [mm] en el acceso rápido [index] (mantener presionado). */
    fun saveThicknessSlot(index: Int, mm: Float) {
        thicknessSlots = thicknessSlots.toMutableList().also { it[index] = PenWidth.snap(mm) }
        prefs.edit().putString("thickness_slots", thicknessSlots.joinToString(",")).apply()
    }

    // ---- Formas, láser, regla y lupa ---------------------------------------------------------

    /** Última pluma de escritura elegida: la usan las formas (con su grosor y el color actual). */
    private var lastWritingPen by mutableStateOf(PenType.BALLPOINT)

    val shapePen: Tool.Pen get() = penTool(lastWritingPen)

    private var lastShape = ShapeKind.CIRCLE
    private var lastLaserColor = LaserColors.first()

    fun selectShapes() {
        tool = Tool.Shape(lastShape)
    }

    fun selectShape(kind: ShapeKind) {
        lastShape = kind
        tool = Tool.Shape(kind)
    }

    fun selectLaser(color: Int = lastLaserColor) {
        lastLaserColor = color
        tool = Tool.Laser(color)
    }

    var rulerVisible by mutableStateOf(false)
        private set

    fun toggleRuler() {
        rulerVisible = !rulerVisible
    }

    /** 0 = lupa apagada. */
    var magnifierZoom by mutableStateOf(0f)
        private set

    fun toggleMagnifier() {
        magnifierZoom = if (magnifierZoom > 0f) 0f else 2f
    }

    fun chooseMagnifierZoom(zoom: Float) {
        magnifierZoom = zoom
    }

    /** Activa el borrador con el último modo usado. */
    fun selectEraser() {
        tool = Tool.Eraser(lastEraserMode)
    }

    fun selectEraserMode(mode: EraserMode) {
        lastEraserMode = mode
        tool = Tool.Eraser(mode)
    }

    fun undo() = document?.undo()
    fun redo() = document?.redo()

    fun onDocumentChanged() {
        revision++
    }
}

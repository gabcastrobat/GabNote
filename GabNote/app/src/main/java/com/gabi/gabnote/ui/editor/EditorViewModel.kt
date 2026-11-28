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
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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

    /**
     * Hojas ya cargadas, para volver rápido y conservar su deshacer/rehacer.
     * Se guardan las últimas 6 visitadas (cada una ocupa memoria).
     */
    private val loaded = object : LinkedHashMap<Long, PageDocument>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, PageDocument>) = size > 6
    }

    private var loadJob: Job? = null
    private var busy = false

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

    fun open(id: Long) {
        if (notebookId == id) return
        notebookId = id
        deletedRemotely = false
        pages = emptyList()
        pageIndex = 0
        document = null
        loaded.clear()
        pdf?.close()
        pdf = null
        viewModelScope.launch {
            repository.prepareIds()
            val notebook = repository.notebook(id)
            notebookTitle = notebook?.title.orEmpty()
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
            pages = repository.pagesOf(id)
            showPage(0)
        }
        tagsJob?.cancel()
        tagsJob = viewModelScope.launch { repository.observeTags(id).collect { tags = it } }
    }

    fun close() {
        notebookId = null
        document = null
        loaded.clear()
        pdf?.close()
        pdf = null
        pdfDownloading = false
    }

    override fun onCleared() {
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
                val page = repository.addPage(id, currentTemplate)
                pages = pages + page
                showPage(pages.lastIndex)
            } finally {
                busy = false
            }
        }
    }

    /** Dedo a la derecha: hoja anterior. */
    fun previousPage() {
        if (!busy && pageIndex > 0) showPage(pageIndex - 1)
    }

    fun setTemplate(template: PageTemplate) {
        val id = notebookId ?: return
        val page = currentPage ?: return
        repository.setTemplate(id, page.id, template)
        pages = pages.toMutableList().also { it[pageIndex] = page.copy(templateId = template.id) }
    }

    private fun showPage(index: Int) {
        val page = pages.getOrNull(index) ?: return
        val notebook = notebookId ?: return
        pageIndex = index
        loaded[page.id]?.let {
            document = it
            return
        }
        document = null
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            val items = loadItems(page.id)
            val doc = PageDocument(items, idSource = repository::newElementId) { change ->
                repository.persist(notebook, page.id, change)
            }
            loaded[page.id] = doc
            if (currentPage?.id == page.id) document = doc
        }
    }

    /** Lee de la base todos los elementos de la hoja [pageId] y los reconstruye. */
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
                doc.applyRemote(removed, items)
            }
        }
        if (id in c.notebooks) viewModelScope.launch { reloadPages(id) }
    }

    private suspend fun reloadPages(id: Long) {
        val currentId = currentPage?.id
        val fresh = repository.pagesOf(id)
        if (notebookId != id) return
        repository.notebook(id)?.let { notebookTitle = it.title }
        pages = fresh
        val index = fresh.indexOfFirst { it.id == currentId }
        if (index >= 0) pageIndex = index
    }

    private suspend fun loadItems(pageId: Long): List<PageItem> {
        run {
            val page = pageId
            val rows = repository.strokesForPage(page)
            val imageRows = repository.imagesForPage(page)
            val tapeRows = repository.tapesForPage(page)
            val textRows = repository.textsForPage(page)
            // Reconstruir los trazos (decodificar y calcular su forma) fuera del hilo principal.
            val strokes = withContext(Dispatchers.Default) {
                rows.mapNotNull { row ->
                    runCatching {
                        val pen = PenType.fromId(row.brushFamily)
                        val brush = Brush.createWithColorIntArgb(Pens.family(pen), row.colorArgb, row.size, row.epsilon)
                        InkItem(row.id, row.zIndex, pen, Stroke(brush, StrokeCodec.decode(row.inputs)),
                            shape = row.type == com.gabi.gabnote.data.entity.ElementType.SHAPE)
                    }.getOrNull()
                }
            }
            val images = imageRows.map { r ->
                val d = r.data
                ImageItem(
                    r.id, r.zIndex, d.file, sticker = r.type == ElementType.STICKER,
                    cx = d.centerX, cy = d.centerY, w = d.width, h = d.height, rotation = d.rotation,
                    crop = RectF(d.cropLeft, d.cropTop, d.cropRight, d.cropBottom),
                )
            }
            val tapes = tapeRows.map { r ->
                val d = r.data
                TapeItem(r.id, r.zIndex, d.x0, d.y0, d.x1, d.y1, d.width, d.design)
            }
            val texts = textRows.map { r ->
                val d = r.data
                TextItem(r.id, r.zIndex, d.text, d.font, d.colorArgb, d.centerX, d.centerY, d.size, d.rotation, d.width, d.height)
            }
            return strokes + images + tapes + texts
        }
    }

    // ---- Exportar PDF (Etapa 15) ---------------------------------------------------------------

    /** Pregunta de las cintas abierta (paso 1 de exportar). */
    var askExport by mutableStateOf(false)

    /** Lo elegido en la pregunta, para cuando vuelva el selector de archivos. */
    var exportWithTapes = true

    /** Avance de la exportación: (hoja actual, total); null si no se está exportando. */
    var exportProgress by mutableStateOf<Pair<Int, Int>?>(null)
        private set

    /** Nombre que se propone al guardar. */
    val exportFileName: String get() = "${notebookTitle.ifBlank { "Cuaderno" }} (anotado).pdf"

    /**
     * Genera el PDF nuevo en [uri]: cada hoja con su página original de fondo (si tiene) y todas
     * las anotaciones encima. El PDF original no se toca.
     */
    fun exportPdf(uri: Uri) {
        if (exportProgress != null) return
        val all = pages
        if (all.isEmpty()) return
        val app = getApplication<Application>()
        val withTapes = exportWithTapes
        val pdfName = pdfFileName
        // Fuentes listas en este hilo (su caché no es para varios hilos).
        TextFonts.fonts.indices.forEach { TextFonts.typeface(app, it) }
        exportProgress = 0 to all.size
        viewModelScope.launch {
            try {
                val exportPages = all.map { page ->
                    // Lo que está abierto se toma de memoria (ya guardado o por guardarse).
                    val items = loaded[page.id]?.items?.toList() ?: loadItems(page.id)
                    PdfExporter.Page(items, PageTemplate.fromId(page.templateId), page.pdfPage)
                }
                withContext(Dispatchers.IO) {
                    val out = app.contentResolver.openOutputStream(uri, "wt")
                        ?: error("No se pudo escribir en ese lugar")
                    out.use {
                        PdfExporter(app).export(
                            pages = exportPages,
                            pdf = pdfName?.let { PdfFiles.file(app, it) },
                            includeTapes = withTapes,
                            out = it,
                        ) { done -> launch(Dispatchers.Main) { exportProgress = done to all.size } }
                    }
                }
                message = "📄 PDF exportado (${all.size} hojas)"
            } catch (e: Throwable) {
                android.util.Log.e("GabNote", "No se pudo exportar el PDF", e)
                runCatching { android.provider.DocumentsContract.deleteDocument(app.contentResolver, uri) }
                message = "No se pudo exportar el PDF"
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

package com.gabi.gabnote.ui.library

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.gabi.gabnote.GabNoteApp
import com.gabi.gabnote.data.dao.NotebookSummary
import com.gabi.gabnote.tools.PageTemplate
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.gabi.gabnote.data.media.PdfFiles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class LibraryViewModel(app: Application) : AndroidViewModel(app) {

    private val repository = (app as GabNoteApp).repository

    /** null mientras se lee la base por primera vez. */
    val notebooks: StateFlow<List<NotebookSummary>?> =
        repository.observeNotebooks().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    // ---- Carpetas, favoritos y orden (Etapa 24) -------------------------------------------------

    private val prefs = app.getSharedPreferences("library", android.content.Context.MODE_PRIVATE)

    /** null mientras se leen por primera vez. */
    val folders: StateFlow<List<com.gabi.gabnote.data.entity.FolderEntity>?> =
        repository.observeFolders().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    // ---- Búsqueda por título (Etapa 25a) --------------------------------------------------------

    /** Lo que se escribe en la barra de búsqueda; filtra mientras se escribe. */
    var query by mutableStateOf("")

    val tags: StateFlow<List<com.gabi.gabnote.data.dao.TagSearchRow>> =
        repository.observeAllTags().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    // ---- Búsqueda en lo escrito a mano (Etapa 25b) -----------------------------------------------

    /** Hojas cuyo texto escrito a mano tiene lo buscado (se actualiza poco después de escribir). */
    var pageResults by mutableStateOf<List<com.gabi.gabnote.data.dao.PageSearchRow>>(emptyList())
        private set

    /** Hojas leídas / hojas en total. */
    val indexProgress: StateFlow<Pair<Int, Int>> =
        repository.observeIndexProgress().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0 to 0)

    /** null mientras se averigua; false: falta descargar el modelo de español. */
    var modelReady by mutableStateOf<Boolean?>(null)
        private set
    var downloadingModel by mutableStateOf(false)
        private set

    /** Portadas propias de los cuadernos (solo en este dispositivo). */
    val covers = CoverStore(app)

    /** Portada nueva desde la galería para el cuaderno [uid]. */
    fun setCover(uid: String, uri: Uri) {
        viewModelScope.launch {
            if (!covers.set(uid, uri)) pdfError = "No se pudo usar esa imagen como portada."
        }
    }

    /** Vuelve a la portada de color de siempre. */
    fun removeCover(uid: String) {
        viewModelScope.launch { covers.remove(uid) }
    }

    init {
        // Portadas de cuadernos borrados (aquí o en otro dispositivo): se limpian una vez al abrir.
        viewModelScope.launch {
            val list = notebooks.first { it != null }.orEmpty()
            com.gabi.gabnote.data.media.CoverFiles.prune(getApplication(), list.mapTo(HashSet()) { it.uid })
        }
        viewModelScope.launch {
            modelReady = runCatching { com.gabi.gabnote.ml.Handwriting.isModelReady() }.getOrDefault(false)
        }
        @OptIn(kotlinx.coroutines.FlowPreview::class)
        viewModelScope.launch {
            androidx.compose.runtime.snapshotFlow { query }
                .debounce(150)
                .collectLatest { q ->
                    val words = TitleSearch.words(q)
                    pageResults = if (words.isEmpty()) emptyList()
                    else runCatching { repository.searchPages(words) }.getOrDefault(emptyList())
                }
        }
    }

    /** Descarga el modelo de español; después las hojas se leen solas (en segundo plano o cargando). */
    fun downloadModel() {
        if (downloadingModel) return
        downloadingModel = true
        viewModelScope.launch {
            try {
                com.gabi.gabnote.ml.Handwriting.download()
                modelReady = true
                com.gabi.gabnote.ml.HandwritingIndex.scheduleBackground(getApplication())
                com.gabi.gabnote.ml.HandwritingIndex.scheduleCharging(getApplication())
            } catch (e: Exception) {
                android.util.Log.e("GabNote", "Descarga del modelo", e)
                pdfError = null
                modelError = "No se pudo descargar. Revisa la conexión a internet."
            } finally {
                downloadingModel = false
            }
        }
    }

    var modelError by mutableStateOf<String?>(null)

    /** Zona de la hoja donde está lo buscado (para marcarla al abrir). */
    fun zoneOf(row: com.gabi.gabnote.data.dao.PageSearchRow): android.graphics.RectF? =
        com.gabi.gabnote.ml.HandwritingIndex.zoneOf(
            com.gabi.gabnote.ml.HandwritingIndex.segmentsOf(row.segments), TitleSearch.words(query), TitleSearch::normalize,
        )

    /** Resultados de la búsqueda: cuadernos, carpetas y etiquetas cuyo nombre tiene todas las palabras. */
    class SearchResults(
        val notebooks: List<NotebookSummary>,
        val folders: List<com.gabi.gabnote.data.entity.FolderEntity>,
        val tags: List<com.gabi.gabnote.data.dao.TagSearchRow>,
    ) {
        val isEmpty get() = notebooks.isEmpty() && folders.isEmpty() && tags.isEmpty()
    }

    fun search(
        notebooks: List<NotebookSummary>,
        folders: List<com.gabi.gabnote.data.entity.FolderEntity>,
        tags: List<com.gabi.gabnote.data.dao.TagSearchRow>,
    ): SearchResults? {
        val words = TitleSearch.words(query)
        if (words.isEmpty()) return null
        return SearchResults(
            notebooks = sorted(notebooks.filter { TitleSearch.matches(it.title, words) }).sortedBy { !it.favorite },
            folders = folders.filter { TitleSearch.matches(it.name, words) },
            tags = tags.filter { TitleSearch.matches(it.tag.name, words) },
        )
    }

    /** Carpeta abierta (null = raíz). Se conserva al entrar y salir de un cuaderno. */
    var openFolder by mutableStateOf<Long?>(null)

    /** Orden de los cuadernos; se recuerda. */
    var sort by mutableStateOf(
        runCatching { LibrarySort.valueOf(prefs.getString("sort", null) ?: "") }.getOrDefault(LibrarySort.EDITED)
    )
        private set

    fun chooseSort(value: LibrarySort) {
        sort = value
        prefs.edit().putString("sort", value.name).apply()
    }

    /** Sin importar tildes ni mayúsculas. */
    private val collator = java.text.Collator.getInstance(java.util.Locale.forLanguageTag("es")).apply {
        strength = java.text.Collator.PRIMARY
    }

    /** [list] en el orden elegido. */
    fun sorted(list: List<NotebookSummary>): List<NotebookSummary> = when (sort) {
        LibrarySort.EDITED -> list.sortedByDescending { it.updatedAt }
        LibrarySort.NAME -> list.sortedWith { a, b -> collator.compare(a.title, b.title) }
        LibrarySort.CREATED -> list.sortedByDescending { it.createdAt }
    }

    fun createFolder(name: String, color: Int, then: (Long) -> Unit = {}) {
        val clean = name.trim().ifEmpty { "Carpeta ${(folders.value?.size ?: 0) + 1}" }
        viewModelScope.launch { then(repository.createFolder(clean, color)) }
    }

    fun updateFolder(id: Long, name: String, color: Int) {
        val clean = name.trim()
        if (clean.isNotEmpty()) repository.updateFolder(id, clean, color)
    }

    fun deleteFolder(id: Long, deleteNotebooks: Boolean) {
        if (openFolder == id) openFolder = null
        repository.deleteFolder(getApplication(), id, deleteNotebooks)
    }

    fun moveNotebook(id: Long, folderId: Long?) = repository.moveNotebook(id, folderId)

    fun setFavorite(id: Long, favorite: Boolean) = repository.setFavorite(id, favorite)

    /** Etapa 27: "Hoja continua" u "Hojas normales". */
    fun setContinuous(id: Long, continuous: Boolean) = repository.setContinuous(id, continuous)

    // ---- Plantillas propias (Etapa 26) ---------------------------------------------------------

    val templates: StateFlow<List<com.gabi.gabnote.data.entity.TemplateEntity>> =
        repository.observeTemplates().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    var importingTemplate by mutableStateOf(false)
        private set
    var templateError by mutableStateOf<String?>(null)

    /** Importa una imagen o un PDF como plantilla(s); avisa la primera para elegirla. */
    fun importTemplates(uri: Uri, then: (com.gabi.gabnote.data.entity.TemplateEntity) -> Unit) {
        if (importingTemplate) return
        importingTemplate = true
        viewModelScope.launch {
            try {
                when (val r = withContext(Dispatchers.IO) { com.gabi.gabnote.data.media.TemplateFiles.import(getApplication(), uri) }) {
                    is com.gabi.gabnote.data.media.TemplateFiles.Result.Failed -> templateError = r.message
                    is com.gabi.gabnote.data.media.TemplateFiles.Result.Ok -> repository.addTemplates(r.templates).firstOrNull()?.let(then)
                }
            } finally {
                importingTemplate = false
            }
        }
    }

    /** Crea el cuaderno (en la carpeta abierta) y avisa su id para abrirlo. */
    fun create(title: String, template: PageTemplate, onCreated: (Long) -> Unit) = create(title, template.id, onCreated)

    /** [templateId]: formato de siempre o plantilla propia ("img:<id>"): la usan todas sus hojas. */
    fun create(title: String, templateId: String, onCreated: (Long) -> Unit, continuous: Boolean = false) {
        val count = notebooks.value?.size ?: 0
        val folder = openFolder
        viewModelScope.launch {
            val id = repository.createNotebook(
                title = title.trim().ifEmpty { "Cuaderno ${count + 1}" },
                coverColor = CoverColors[count % CoverColors.size],
                templateId = templateId,
                folderId = folder,
                continuous = continuous,
            )
            onCreated(id)
        }
    }

    fun rename(id: Long, title: String) {
        val clean = title.trim()
        if (clean.isNotEmpty()) repository.renameNotebook(id, clean)
    }

    fun delete(id: Long) = repository.deleteNotebook(getApplication(), id)

    /** Se está copiando un PDF (muestra "Abriendo PDF…"). */
    var openingPdf by mutableStateOf(false)
        private set

    /** Error al abrir un PDF, para mostrarlo en un aviso; null si no hay. */
    var pdfError by mutableStateOf<String?>(null)

    /** Copia el PDF a la app y crea su cuaderno (una hoja por página); avisa su id para abrirlo. */
    fun openPdf(uri: Uri, onCreated: (Long) -> Unit) {
        if (openingPdf) return
        val count = notebooks.value?.size ?: 0
        openingPdf = true
        viewModelScope.launch {
            try {
                when (val r = withContext(Dispatchers.IO) { PdfFiles.import(getApplication(), uri) }) {
                    is PdfFiles.Imported.Failed -> pdfError = r.message
                    // Etapa 37: si ese PDF ya tiene cuaderno, se abre ese (donde me quedé) en vez de
                    // crear otro igual que empezaría en la página 1.
                    is PdfFiles.Imported.Ok -> onCreated(
                        repository.notebookWithPdf(r.file)
                            ?: repository.createPdfNotebook(r.title, CoverColors[count % CoverColors.size], r.file, r.pageCount, openFolder)
                    )
                }
            } catch (e: Exception) {
                android.util.Log.e("GabNote", "No se pudo abrir el PDF", e)
                pdfError = "No se pudo abrir el PDF."
            } finally {
                openingPdf = false
            }
        }
    }
}

/** Colores de portada; se asignan en orden. */
val CoverColors = listOf(
    0xFF3F51B5.toInt(), 0xFF00897B.toInt(), 0xFFE07A5F.toInt(), 0xFF6D597A.toInt(),
    0xFF3D5A80.toInt(), 0xFF81B29A.toInt(), 0xFFB56576.toInt(), 0xFFF2A541.toInt(),
)

/** Cómo se ordenan los cuadernos (Etapa 24). */
enum class LibrarySort(val label: String) {
    EDITED("Última edición"),
    NAME("Nombre"),
    CREATED("Creación"),
}

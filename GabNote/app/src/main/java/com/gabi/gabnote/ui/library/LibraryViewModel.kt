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

    /** Crea el cuaderno (en la carpeta abierta) y avisa su id para abrirlo. */
    fun create(title: String, template: PageTemplate, onCreated: (Long) -> Unit) {
        val count = notebooks.value?.size ?: 0
        val folder = openFolder
        viewModelScope.launch {
            val id = repository.createNotebook(
                title = title.trim().ifEmpty { "Cuaderno ${count + 1}" },
                coverColor = CoverColors[count % CoverColors.size],
                template = template,
                folderId = folder,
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
                    is PdfFiles.Imported.Ok -> onCreated(
                        repository.createPdfNotebook(r.title, CoverColors[count % CoverColors.size], r.file, r.pageCount, openFolder)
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

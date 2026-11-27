package com.gabi.gabnote.ui

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.gabi.gabnote.data.NoteRepository
import com.gabi.gabnote.model.Notebook
import com.gabi.gabnote.model.Page
import com.gabi.gabnote.model.Stroke
import com.gabi.gabnote.model.Template
import com.gabi.gabnote.model.Tool
import com.gabi.gabnote.render.PdfExporter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.Executors

/**
 * Cerebro de la app. La UI solo lee estos estados y llama funciones.
 * Todo lo que toca disco va por UN solo hilo (`io`), así los guardados nunca se pisan
 * y una lectura siempre ve lo último que se guardó.
 */
class NotesViewModel(app: Application) : AndroidViewModel(app) {

    private val repo = NoteRepository(app)
    private val resolver = app.contentResolver
    private val prefs = app.getSharedPreferences("gabnote", Context.MODE_PRIVATE)
    private val ioExecutor = Executors.newSingleThreadExecutor()
    private val io = ioExecutor.asCoroutineDispatcher()
    private val ioScope = CoroutineScope(SupervisorJob() + io)

    // ---------- Estado de la biblioteca ----------
    var loaded by mutableStateOf(false); private set
    var notebooks by mutableStateOf<List<Notebook>>(emptyList()); private set
    var backupFolder by mutableStateOf(prefs.getString(KEY_TREE_LABEL, null)); private set
    var message by mutableStateOf<String?>(null)

    // ---------- Estado del editor ----------
    var openNotebookId by mutableStateOf<String?>(null); private set
    var pageIndex by mutableIntStateOf(0); private set
    var page by mutableStateOf<Page?>(null); private set
    var canUndo by mutableStateOf(false); private set
    var canRedo by mutableStateOf(false); private set

    // ---------- Herramientas ----------
    var tool by mutableStateOf(Tool.PEN); private set
    var penColor by mutableIntStateOf(prefs.getInt("penColor", PEN_COLORS[0])); private set
    var hlColor by mutableIntStateOf(prefs.getInt("hlColor", HL_COLORS[0])); private set
    var penWidth by mutableFloatStateOf(prefs.getFloat("penWidth", PEN_WIDTHS[1])); private set
    var hlWidth by mutableFloatStateOf(prefs.getFloat("hlWidth", HL_WIDTHS[1])); private set
    var stylusOnly by mutableStateOf(prefs.getBoolean("stylusOnly", false)); private set

    val openNotebook: Notebook? get() = notebooks.find { it.id == openNotebookId }
    val currentColor: Int get() = if (tool == Tool.HIGHLIGHTER) hlColor else penColor
    val currentWidth: Float get() = if (tool == Tool.HIGHLIGHTER) hlWidth else penWidth

    private val undoStack = ArrayDeque<List<Stroke>>()
    private val redoStack = ArrayDeque<List<Stroke>>()
    private var eraseSnapshot: List<Stroke>? = null
    @Volatile private var dirtySinceBackup = false

    init {
        viewModelScope.launch {
            notebooks = try {
                withContext(io) { repo.loadNotebooks() }
            } catch (e: Exception) {
                message = "No pude leer tus cuadernos. Se guardó una copia; importa un backup para recuperarlos."
                emptyList()
            }
            loaded = true
        }
    }

    // =====================================================================
    // Cuadernos
    // =====================================================================

    fun createNotebook(title: String, color: Int, template: Template) {
        val now = System.currentTimeMillis()
        val nb = Notebook(
            id = newId(),
            title = title.ifBlank { "Sin título" },
            color = color,
            template = template,
            pageIds = listOf(newId()),
            createdAt = now,
            updatedAt = now,
        )
        notebooks = listOf(nb) + notebooks
        persistIndex()
        openNotebook(nb.id)
    }

    fun editNotebook(id: String, title: String, color: Int) {
        val nb = notebooks.find { it.id == id } ?: return
        replaceNotebook(nb.copy(title = title.ifBlank { nb.title }, color = color, updatedAt = now()))
    }

    fun deleteNotebook(id: String) {
        val nb = notebooks.find { it.id == id } ?: return
        notebooks = notebooks.filter { it.id != id }
        persistIndex()
        background { nb.pageIds.forEach { repo.deletePage(it) } }
    }

    fun openNotebook(id: String) {
        openNotebookId = id
        goToPage(0)
    }

    fun closeNotebook() {
        openNotebookId = null
        page = null
        resetHistory()
    }

    // =====================================================================
    // Páginas
    // =====================================================================

    fun goToPage(index: Int) {
        val nb = openNotebook ?: return
        if (index !in nb.pageIds.indices) return
        val pid = nb.pageIds[index]
        pageIndex = index
        page = null
        resetHistory()
        viewModelScope.launch {
            val loadedPage = withContext(io) { repo.loadPage(pid, nb.template) }
            // Si mientras cargaba cambiaste de página, ignoramos este resultado.
            if (openNotebook?.pageIds?.getOrNull(pageIndex) == pid) page = loadedPage
        }
    }

    fun addPage() {
        val nb = openNotebook ?: return
        val pid = newId()
        val insertAt = (pageIndex + 1).coerceAtMost(nb.pageIds.size)
        val ids = nb.pageIds.toMutableList().apply { add(insertAt, pid) }
        replaceNotebook(nb.copy(pageIds = ids, updatedAt = now()))
        val newPage = Page(pid, page?.template ?: nb.template, emptyList())
        background { repo.savePage(newPage) }
        pageIndex = insertAt
        page = newPage
        resetHistory()
    }

    /** Borra la página actual. Si es la única, solo la deja en blanco. */
    fun deletePage() {
        val nb = openNotebook ?: return
        if (nb.pageIds.size <= 1) {
            clearPage(); return
        }
        val pid = nb.pageIds[pageIndex]
        val ids = nb.pageIds.filterIndexed { i, _ -> i != pageIndex }
        replaceNotebook(nb.copy(pageIds = ids, updatedAt = now()))
        background { repo.deletePage(pid) }
        goToPage(pageIndex.coerceAtMost(ids.size - 1))
    }

    fun clearPage() {
        val p = page ?: return
        if (p.strokes.isEmpty()) return
        pushUndo(p.strokes)
        setStrokes(emptyList())
    }

    fun setTemplate(template: Template) {
        val p = page ?: return
        page = p.copy(template = template)
        savePage()
    }

    // =====================================================================
    // Trazos
    // =====================================================================

    fun addStroke(stroke: Stroke) {
        val p = page ?: return
        pushUndo(p.strokes)
        setStrokes(p.strokes + stroke)
    }

    fun eraseStart() {
        eraseSnapshot = page?.strokes
    }

    fun eraseAt(x: Float, y: Float) {
        val p = page ?: return
        if (p.strokes.none { it.hits(x, y, ERASER_RADIUS) }) return
        page = p.copy(strokes = p.strokes.filterNot { it.hits(x, y, ERASER_RADIUS) })
    }

    fun eraseEnd() {
        val snapshot = eraseSnapshot ?: return
        eraseSnapshot = null
        val p = page ?: return
        if (p.strokes !== snapshot) {
            pushUndo(snapshot)
            savePage()
        }
    }

    fun undo() {
        val p = page ?: return
        val previous = undoStack.removeLastOrNull() ?: return
        redoStack.addLast(p.strokes)
        page = p.copy(strokes = previous)
        savePage()
        refreshHistory()
    }

    fun redo() {
        val p = page ?: return
        val next = redoStack.removeLastOrNull() ?: return
        undoStack.addLast(p.strokes)
        page = p.copy(strokes = next)
        savePage()
        refreshHistory()
    }

    private fun setStrokes(list: List<Stroke>) {
        val p = page ?: return
        page = p.copy(strokes = list)
        savePage()
    }

    private fun pushUndo(previous: List<Stroke>) {
        undoStack.addLast(previous)
        if (undoStack.size > MAX_UNDO) undoStack.removeFirst()
        redoStack.clear()
        refreshHistory()
    }

    private fun resetHistory() {
        undoStack.clear(); redoStack.clear(); eraseSnapshot = null
        refreshHistory()
    }

    private fun refreshHistory() {
        canUndo = undoStack.isNotEmpty()
        canRedo = redoStack.isNotEmpty()
    }

    // =====================================================================
    // Herramientas
    // =====================================================================

    fun selectTool(t: Tool) {
        tool = t
    }

    fun selectColor(c: Int) {
        if (tool == Tool.HIGHLIGHTER) {
            hlColor = c; prefs.edit().putInt("hlColor", c).apply()
        } else {
            penColor = c; prefs.edit().putInt("penColor", c).apply()
        }
    }

    fun selectWidth(w: Float) {
        if (tool == Tool.HIGHLIGHTER) {
            hlWidth = w; prefs.edit().putFloat("hlWidth", w).apply()
        } else {
            penWidth = w; prefs.edit().putFloat("penWidth", w).apply()
        }
    }

    fun changeStylusOnly(on: Boolean) {
        stylusOnly = on
        prefs.edit().putBoolean("stylusOnly", on).apply()
    }

    // =====================================================================
    // Exportar / backup
    // =====================================================================

    fun exportBackup(uri: Uri) = background {
        resolver.openOutputStream(uri)?.use { repo.exportBackup(it) }
            ?: throw IOException("No se pudo abrir el archivo")
        toast("Backup exportado ✅")
    }

    fun importBackup(uri: Uri) {
        val current = notebooks
        background {
            val (list, count) = resolver.openInputStream(uri)?.use { repo.importBackup(it, current) }
                ?: throw IOException("No se pudo abrir el archivo")
            withContext(Dispatchers.Main) {
                notebooks = list
                message = if (count == 0) "No había nada nuevo en ese backup" else "Se importaron $count cuadernos ✅"
            }
        }
    }

    fun exportPdf(uri: Uri) {
        val nb = openNotebook ?: return
        val current = page
        background {
            val pages = nb.pageIds.map { pid ->
                if (current?.id == pid) current else repo.loadPage(pid, nb.template)
            }
            resolver.openOutputStream(uri)?.use { PdfExporter.export(it, pages) }
                ?: throw IOException("No se pudo abrir el archivo")
            toast("PDF exportado ✅")
        }
    }

    /** El usuario eligió una carpeta (ej. Documentos o una carpeta sincronizada con Drive). */
    fun setBackupFolder(tree: Uri) {
        try {
            resolver.takePersistableUriPermission(
                tree,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
        } catch (e: SecurityException) {
            message = "No pude obtener permiso sobre esa carpeta"
            return
        }
        val label = DocumentsContract.getTreeDocumentId(tree).substringAfter(':').ifBlank { "Almacenamiento" }
        prefs.edit().putString(KEY_TREE, tree.toString()).putString(KEY_TREE_LABEL, label).apply()
        backupFolder = label
        background {
            autoBackup()
            toast("Backup automático activado en \"$label\" ✅")
        }
    }

    /** Se llama cuando la app pasa a segundo plano. */
    fun onAppBackground() {
        background {
            if (dirtySinceBackup) autoBackup()
        }
    }

    /**
     * Escribe gabnote-auto-AAAA-MM-DD.zip en la carpeta elegida (un archivo por día,
     * se sobrescribe durante el día) y conserva solo los últimos [KEEP_AUTO_BACKUPS].
     * Corre en el hilo de IO.
     */
    private fun autoBackup() {
        val tree = prefs.getString(KEY_TREE, null)?.let(Uri::parse) ?: return
        val treeDocId = DocumentsContract.getTreeDocumentId(tree)
        val parent = DocumentsContract.buildDocumentUriUsingTree(tree, treeDocId)
        val today = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
        val name = "$AUTO_PREFIX$today.zip"

        // Listamos lo que ya hay en la carpeta.
        val existing = HashMap<String, String>() // nombre -> documentId
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, treeDocId)
        resolver.query(
            children,
            arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME
            ),
            null, null, null
        )?.use { c ->
            while (c.moveToNext()) {
                val docId = c.getString(0) ?: continue
                val docName = c.getString(1) ?: continue
                if (docName.startsWith(AUTO_PREFIX)) existing[docName] = docId
            }
        }

        val target = existing[name]?.let { DocumentsContract.buildDocumentUriUsingTree(tree, it) }
            ?: DocumentsContract.createDocument(resolver, parent, "application/zip", name)
            ?: throw IOException("No se pudo crear el backup en la carpeta")

        // Lo marcamos "limpio" ANTES de copiar: si guardas algo mientras tanto, vuelve a quedar pendiente.
        dirtySinceBackup = false
        try {
            resolver.openOutputStream(target, "wt")?.use { repo.exportBackup(it) }
                ?: throw IOException("No se pudo escribir el backup")
        } catch (e: Exception) {
            dirtySinceBackup = true
            throw e
        }

        // Limpieza: dejamos solo los más recientes.
        existing.keys.plus(name).distinct().sortedDescending().drop(KEEP_AUTO_BACKUPS).forEach { old ->
            val id = existing[old] ?: return@forEach
            runCatching {
                DocumentsContract.deleteDocument(resolver, DocumentsContract.buildDocumentUriUsingTree(tree, id))
            }
        }
    }

    // =====================================================================
    // Persistencia
    // =====================================================================

    private fun replaceNotebook(nb: Notebook) {
        notebooks = notebooks.map { if (it.id == nb.id) nb else it }
        persistIndex()
    }

    private fun savePage() {
        val p = page ?: return
        dirtySinceBackup = true
        background { repo.savePage(p) }
        openNotebook?.let { replaceNotebook(it.copy(updatedAt = now())) }
    }

    private fun persistIndex() {
        val snapshot = notebooks
        dirtySinceBackup = true
        background { repo.saveNotebooks(snapshot) }
    }

    /**
     * Ejecuta en el hilo de IO, en orden. Si algo falla, se muestra un mensaje.
     * Usa su propio scope (no viewModelScope) para que un guardado pendiente
     * no se cancele si cierras la app justo después de escribir.
     */
    private fun background(block: suspend () -> Unit) {
        ioScope.launch {
            try {
                block()
            } catch (e: Exception) {
                Log.e("GabNote", "Error en segundo plano", e)
                toast("Error: ${e.message ?: e.javaClass.simpleName}")
            }
        }
    }

    private suspend fun toast(text: String) = withContext(Dispatchers.Main) { message = text }

    override fun onCleared() {
        ioExecutor.shutdown()
    }

    private fun newId() = UUID.randomUUID().toString()
    private fun now() = System.currentTimeMillis()

    companion object {
        private const val MAX_UNDO = 100
        private const val KEEP_AUTO_BACKUPS = 7
        private const val AUTO_PREFIX = "gabnote-auto-"
        private const val KEY_TREE = "backupTree"
        private const val KEY_TREE_LABEL = "backupTreeLabel"
    }
}

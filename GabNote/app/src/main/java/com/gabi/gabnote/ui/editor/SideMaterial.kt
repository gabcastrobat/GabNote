package com.gabi.gabnote.ui.editor

import androidx.compose.runtime.ReadOnlyComposable
import com.gabi.gabnote.ui.theme.Ui
import android.app.Application
import android.graphics.Bitmap
import android.graphics.Color as AColor
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.util.Log
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gabi.gabnote.canvas.LayerInfo
import com.gabi.gabnote.canvas.PageSize
import com.gabi.gabnote.canvas.PdfExporter
import com.gabi.gabnote.data.dao.NotebookSummary
import com.gabi.gabnote.data.entity.PageEntity
import com.gabi.gabnote.data.entity.TemplateEntity
import com.gabi.gabnote.data.media.PdfFiles
import com.gabi.gabnote.data.repository.NoteRepository
import com.gabi.gabnote.tools.PageTemplate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Material al lado (Etapa 32): un PDF del dispositivo u otro cuaderno, solo para leer, en un
 * panel a la derecha del editor. No se sincroniza y dura mientras el editor está abierto; solo
 * se recuerda en qué página quedó cada material (etapa 37). Todo el dibujo de páginas va por un solo hilo (PdfRenderer no admite varios).
 */
class SideMaterial(
    private val app: Application,
    private val repository: NoteRepository,
    private val scope: CoroutineScope,
    /** Archivo de cada plantilla propia (id → nombre), para dibujar las hojas de un cuaderno. */
    private val templateFiles: () -> Map<String, String>,
) {
    sealed interface Source {
        val title: String

        data class Pdf(val uri: Uri, override val title: String) : Source
        data class Notebook(val id: Long, override val title: String) : Source
    }

    private val prefs = app.getSharedPreferences("gabnote", android.content.Context.MODE_PRIVATE)

    /** Etapa 37: la página donde quedó cada PDF o cuaderno abierto al lado. */
    private val positions = ReadingPositions(app)

    private fun Source.key(): String = when (this) {
        is Source.Pdf -> "pdf:$uri"
        is Source.Notebook -> "nb:$id"
    }

    var source by mutableStateOf<Source?>(null)
        private set
    var pageCount by mutableIntStateOf(0)
        private set
    var page by mutableIntStateOf(0)
        private set

    /** La página a la vista (dibujada al ancho del panel). */
    var bitmap by mutableStateOf<Bitmap?>(null)
        private set
    var loading by mutableStateOf(false)
        private set

    /** Fracción del ancho que ocupa el panel (se cambia con el divisor y se recuerda). */
    var fraction by mutableFloatStateOf(prefs.getFloat(PREF_FRACTION, 0.4f).coerceIn(MIN_FRACTION, MAX_FRACTION))
        private set

    /** Abre la lista para elegir (lo muestra la pantalla). */
    var choosing by mutableStateOf(false)

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private val worker = Dispatchers.IO.limitedParallelism(1)
    private var fd: ParcelFileDescriptor? = null
    private var pdf: PdfRenderer? = null
    private var pages: List<PageEntity> = emptyList()
    private var notebookPdf: File? = null
    private var widthPx = 0
    private var renderJob: Job? = null
    private var openJob: Job? = null

    /** Páginas ya dibujadas a este ancho (la actual y sus vecinas). */
    private val cache = LinkedHashMap<Int, Bitmap>()

    fun openPdf(uri: Uri) {
        val name = runCatching {
            app.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() } ?: "PDF"
        open(Source.Pdf(uri, name.removeSuffix(".pdf"))) {
            val f = app.contentResolver.openFileDescriptor(uri, "r") ?: error("No se pudo abrir el PDF")
            fd = f
            PdfRenderer(f).also { pdf = it }.pageCount
        }
    }

    fun openNotebook(nb: NotebookSummary) {
        open(Source.Notebook(nb.id, nb.title)) {
            pages = repository.pagesOf(nb.id)
            notebookPdf = repository.notebook(nb.id)?.pdfFile?.let { PdfFiles.file(app, it) }?.takeIf { it.exists() }
            pages.size
        }
    }

    private fun open(src: Source, load: suspend () -> Int) {
        close()
        choosing = false
        source = src
        loading = true
        openJob = scope.launch {
            try {
                pageCount = withContext(worker) { load() }
                // Etapa 37: vuelve a la página donde quedó este material.
                page = positions.sidePage(src.key()).coerceIn(0, (pageCount - 1).coerceAtLeast(0))
                render()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "No se pudo abrir el material", e)
                close()
                onError?.invoke("No se pudo abrir: ${src.title}")
            }
        }
    }

    /** Avisos para la pantalla. */
    var onError: ((String) -> Unit)? = null

    fun go(index: Int) {
        if (pageCount == 0) return
        val i = index.coerceIn(0, pageCount - 1)
        if (i == page && bitmap != null) return
        page = i
        source?.let { positions.saveSidePage(it.key(), i) }
        render()
    }

    /** Ancho del panel en píxeles: se vuelve a dibujar si cambió bastante. */
    fun setWidth(px: Int) {
        if (px <= 0 || abs(px - widthPx) < 48) return
        widthPx = px
        cache.clear()
        if (source != null && pageCount > 0) render()
    }

    fun setFraction(f: Float, totalDp: Float, save: Boolean = false) {
        fraction = f.coerceIn(MIN_FRACTION, maxFraction(totalDp))
        if (save) prefs.edit().putFloat(PREF_FRACTION, fraction).apply()
    }

    /** Lo que ocupa el panel en una ventana de [totalDp] de ancho (la hoja nunca queda más angosta que un celular). */
    fun fractionFor(totalDp: Float): Float = fraction.coerceAtMost(maxFraction(totalDp))

    private fun render() {
        val src = source ?: return
        if (widthPx <= 0) return
        renderJob?.cancel()
        val index = page
        cache[index]?.let {
            bitmap = it
            loading = false
            prefetch(index + 1)
            return
        }
        loading = true
        renderJob = scope.launch {
            try {
                val bmp = withContext(worker) { draw(src, index) }
                keep(index, bmp)
                if (page == index) {
                    bitmap = bmp
                    loading = false
                }
                prefetch(index + 1)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "No se pudo dibujar la página $index", e)
                loading = false
            }
        }
    }

    private fun prefetch(index: Int) {
        val src = source ?: return
        if (index !in 0 until pageCount || cache.containsKey(index)) return
        scope.launch {
            runCatching { withContext(worker) { draw(src, index) } }.getOrNull()?.let { keep(index, it) }
        }
    }

    private fun keep(index: Int, bmp: Bitmap) {
        cache[index] = bmp
        // Se quedan la actual y sus vecinas; el resto lo libera el recolector cuando ya no se ve.
        while (cache.size > CACHE_SIZE) cache.remove(cache.keys.first())
    }

    /** Ancho al que se dibuja: algo más que el panel, para que el zoom no se vea borroso. */
    private fun targetWidth() = min((widthPx * 1.5f).toInt(), MAX_RENDER_WIDTH).coerceAtLeast(200)

    private suspend fun draw(src: Source, index: Int): Bitmap = when (src) {
        is Source.Pdf -> {
            val r = pdf ?: error("PDF cerrado")
            r.openPage(index).use { p ->
                val w = targetWidth()
                val h = (w.toFloat() * p.height / p.width).toInt().coerceAtLeast(1)
                Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
                    eraseColor(AColor.WHITE)
                    p.render(this, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                }
            }
        }
        is Source.Notebook -> {
            val p = pages[index]
            val files = templateFiles()
            val page = PdfExporter.Page(
                items = repository.itemsForPage(p.id),
                template = PageTemplate.fromId(p.templateId),
                pdfPage = p.pdfPage,
                templateFile = TemplateEntity.idOf(p.templateId)?.let(files::get),
                heightPt = p.heightPt,
                layers = LayerInfo.of(repository.layersOf(p.id), p.uid),
                itemLayers = repository.elementLayers(p.id),
            )
            PdfExporter(app).renderPage(page, notebookPdf, includeTapes = true, scale = targetWidth() / PageSize.WIDTH)
        }
    }

    fun close() {
        openJob?.cancel()
        renderJob?.cancel()
        source = null
        pageCount = 0
        page = 0
        bitmap = null
        loading = false
        cache.clear()
        pages = emptyList()
        notebookPdf = null
        val r = pdf
        val f = fd
        pdf = null
        fd = null
        if (r != null || f != null) scope.launch(worker) { runCatching { r?.close() }; runCatching { f?.close() } }
    }

    companion object {
        private const val TAG = "GabNoteSide"
        private const val PREF_FRACTION = "sideFraction"
        const val MIN_FRACTION = 0.25f
        const val MAX_FRACTION = 0.7f

        /** Ancho mínimo de la hoja con el panel abierto (el de un celular). */
        const val EDITOR_MIN_DP = 400f

        fun maxFraction(totalDp: Float): Float =
            (1f - (EDITOR_MIN_DP + DIVIDER_DP) / totalDp).coerceIn(MIN_FRACTION, MAX_FRACTION)

        const val DIVIDER_DP = 16f
        private const val CACHE_SIZE = 4
        private const val MAX_RENDER_WIDTH = 2400
    }
}

private val Ink: Color @Composable @ReadOnlyComposable get() = Ui.ink
private val Muted: Color @Composable @ReadOnlyComposable get() = Ui.muted
private val PaneBg: Color @Composable @ReadOnlyComposable get() = Ui.pane

/**
 * El editor a la izquierda y, si hay material abierto, el divisor y el panel a la derecha.
 * [content] es todo el editor (hoja, barras, paneles); el lienzo se ajusta solo al nuevo ancho.
 */
@Composable
fun SideBySide(
    side: SideMaterial,
    onChange: () -> Unit,
    modifier: Modifier = Modifier,
    /** Etapa 35: en el modo presentación el material se esconde (sigue abierto al salir). */
    hidden: Boolean = false,
    content: @Composable BoxScope.() -> Unit,
) {
    BoxWithConstraints(modifier.fillMaxSize()) {
        val total = constraints.maxWidth.toFloat()
        val totalDp = maxWidth.value
        val open = side.source != null && !hidden
        Row(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f).fillMaxHeight(), content = content)
            if (open) {
                val paneWidth = with(LocalDensity.current) { (total * side.fractionFor(totalDp)).toDp() }
                Divider(
                    total,
                    onDrag = { dx -> side.setFraction(side.fractionFor(totalDp) - dx / total, totalDp) },
                    onEnd = { side.setFraction(side.fractionFor(totalDp), totalDp, save = true) },
                )
                SidePane(side, onChange = onChange, modifier = Modifier.width(paneWidth).fillMaxHeight())
            }
        }
    }
}

/** El divisor: se arrastra (dedo o lápiz) para cambiar el ancho del panel. */
@Composable
private fun Divider(total: Float, onDrag: (Float) -> Unit, onEnd: () -> Unit) {
    Box(
        Modifier
            .fillMaxHeight()
            .width(SideMaterial.DIVIDER_DP.dp)
            .background(Ui.divider)
            .pointerInput(total) {
                detectHorizontalDragGestures(onDragEnd = onEnd, onDragCancel = onEnd) { change, dx ->
                    change.consume()
                    onDrag(dx)
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.width(4.dp).height(48.dp).clip(RoundedCornerShape(2.dp)).background(Ui.faint))
    }
}

/** Zoom y desplazamiento de la página del panel (vuelven a cero al cambiar de página). */
private class PaneZoom {
    var scale by mutableFloatStateOf(1f)
    var offset by mutableStateOf(Offset.Zero)
}

@Composable
private fun SidePane(side: SideMaterial, onChange: () -> Unit, modifier: Modifier) {
    Column(modifier.background(PaneBg)) {
        Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                (if (side.source is SideMaterial.Source.Pdf) "📄 " else "📓 ") + side.source?.title.orEmpty(),
                color = Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onChange) { Text("🔄", fontSize = 16.sp) }
            TextButton(onClick = side::close) { Text("✕", fontSize = 18.sp, color = Muted) }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { side.go(side.page - 1) }, enabled = side.page > 0) { Text("◀", fontSize = 16.sp) }
            Text(
                if (side.pageCount > 0) "Página ${side.page + 1} de ${side.pageCount}" else "",
                color = Muted, fontSize = 13.sp, modifier = Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            )
            TextButton(onClick = { side.go(side.page + 1) }, enabled = side.page < side.pageCount - 1) { Text("▶", fontSize = 16.sp) }
        }
        PageView(side, Modifier.weight(1f).fillMaxWidth())
    }
}

/**
 * La página: el dedo desliza a los lados para pasar de página (sin zoom), con dos dedos hace
 * zoom y con zoom un dedo la mueve. El lápiz no hace nada aquí: sigue siendo para la hoja.
 */
@Composable
private fun PageView(side: SideMaterial, modifier: Modifier) {
    val zoom = remember(side.source, side.page) { PaneZoom() }
    var box by remember { mutableStateOf(IntSize.Zero) }
    val bmp = side.bitmap
    Box(
        modifier
            .clipToBounds()
            .onSizeChanged { box = it; side.setWidth(it.width) }
            .pointerInput(zoom, bmp) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    if (down.type != PointerType.Touch) return@awaitEachGesture
                    val imageH = if (bmp == null) 0f else size.width.toFloat() * bmp.height / bmp.width
                    fun clamp() {
                        val cw = size.width * zoom.scale
                        val ch = imageH * zoom.scale
                        val x = zoom.offset.x.coerceIn(min(0f, size.width - cw), 0f)
                        val y = if (ch <= size.height) (size.height - ch) / 2f else zoom.offset.y.coerceIn(size.height - ch, 0f)
                        zoom.offset = Offset(x, y)
                    }
                    var dragX = 0f
                    var dragY = 0f
                    var multi = false
                    while (true) {
                        val event = awaitPointerEvent()
                        val touches = event.changes.filter { it.type == PointerType.Touch && it.pressed }
                        if (touches.isEmpty()) break
                        if (touches.size >= 2) {
                            multi = true
                            val factor = event.calculateZoom()
                            val pan = event.calculatePan()
                            val centroid = event.calculateCentroid(useCurrent = true)
                            val newScale = (zoom.scale * factor).coerceIn(1f, MAX_ZOOM)
                            val k = newScale / zoom.scale
                            zoom.offset = (zoom.offset - centroid) * k + centroid + pan
                            zoom.scale = newScale
                            clamp()
                        } else {
                            val d = touches[0].positionChange()
                            dragX += d.x
                            dragY += d.y
                            if (zoom.scale > 1.01f || imageH > size.height) {
                                zoom.offset += if (zoom.scale > 1.01f) d else Offset(0f, d.y)
                                clamp()
                            }
                        }
                        event.changes.forEach { it.consume() }
                    }
                    if (!multi && zoom.scale <= 1.01f && abs(dragX) > SWIPE_PX && abs(dragX) > 2 * abs(dragY)) {
                        side.go(if (dragX < 0) side.page + 1 else side.page - 1)
                    }
                }
            },
    ) {
        if (bmp != null && box.width > 0) {
            // Centrada a lo alto si es más baja que el panel (la primera vez, antes de tocarla).
            val imageH = box.width.toFloat() * bmp.height / bmp.width
            val baseY = if (zoom.offset == Offset.Zero && zoom.scale == 1f && imageH < box.height) (box.height - imageH) / 2f else 0f
            Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = "Página ${side.page + 1}",
                contentScale = ContentScale.FillWidth,
                alignment = Alignment.TopStart,
                modifier = Modifier
                    .fillMaxWidth()
                    .graphicsLayer {
                        transformOrigin = TransformOrigin(0f, 0f)
                        scaleX = zoom.scale
                        scaleY = zoom.scale
                        translationX = zoom.offset.x
                        translationY = zoom.offset.y + baseY
                    },
            )
        }
        if (side.loading) CircularProgressIndicator(Modifier.align(Alignment.Center).size(36.dp))
    }
}

private const val MAX_ZOOM = 5f
private const val SWIPE_PX = 120f

/** Elegir qué abrir al lado: un PDF del dispositivo o un cuaderno. */
@Composable
fun SideSourceDialog(notebooks: List<NotebookSummary>, onPdf: () -> Unit, onNotebook: (NotebookSummary) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("📖 Abrir al lado") },
        text = {
            Column {
                Text("Solo para leer: el lápiz sigue escribiendo en tu hoja.", color = Muted, fontSize = 13.sp)
                TextButton(onClick = onPdf, modifier = Modifier.fillMaxWidth()) {
                    Text("📄  Un PDF del dispositivo…", fontSize = 16.sp, modifier = Modifier.fillMaxWidth())
                }
                Text("Cuadernos", fontWeight = FontWeight.SemiBold, fontSize = 14.sp, modifier = Modifier.padding(top = 8.dp, bottom = 4.dp))
                LazyColumn(Modifier.height(320.dp)) {
                    items(notebooks, key = { it.id }) { nb ->
                        Row(
                            Modifier.fillMaxWidth().clickable { onNotebook(nb) }.padding(vertical = 10.dp, horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(Modifier.size(14.dp, 20.dp).clip(RoundedCornerShape(3.dp)).background(Color(nb.coverColor)))
                            Text(
                                (if (nb.isPdf) "📄 " else "") + nb.title,
                                fontSize = 15.sp, color = Ink, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f).padding(start = 10.dp),
                            )
                            Text("${nb.pageCount} ${if (nb.pageCount == 1) "hoja" else "hojas"}", color = Muted, fontSize = 12.sp)
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

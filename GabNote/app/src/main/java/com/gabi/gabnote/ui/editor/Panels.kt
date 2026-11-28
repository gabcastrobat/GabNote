package com.gabi.gabnote.ui.editor

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gabi.gabnote.data.entity.TagEntity
import com.gabi.gabnote.data.entity.PageEntity
import com.gabi.gabnote.canvas.PageSize
import androidx.compose.foundation.border
import androidx.compose.foundation.lazy.grid.itemsIndexed
import com.gabi.gabnote.data.media.MediaFiles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val Ink = Color(0xFF1F2330)
private val Muted = Color(0xFF6B7180)
private val Tile = Color(0xFFF1F3F7)

/** Miniaturas ya cargadas (stickers y etiquetas). */
private val thumbCache = LruCache<String, Bitmap>(80)

/**
 * Panel lateral derecho con título y botón para cerrar. En el celular ([inSheet], Etapa 19) va
 * dentro de una hoja inferior: ocupa el ancho y no lleva marco propio.
 */
@Composable
private fun SidePanelFrame(
    title: String,
    onClose: () -> Unit,
    modifier: Modifier,
    inSheet: Boolean = false,
    width: androidx.compose.ui.unit.Dp = 300.dp,
    atStart: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    if (inSheet) {
        Column(modifier.fillMaxWidth().fillMaxHeight(0.7f).padding(horizontal = 16.dp, vertical = 4.dp)) {
            Text(title, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = Ink)
            Spacer(Modifier.height(12.dp))
            content()
        }
        return
    }
    Surface(
        modifier = modifier
            .fillMaxHeight()
            .width(width)
            .padding(top = 76.dp, bottom = 76.dp, start = if (atStart) 12.dp else 0.dp, end = if (atStart) 0.dp else 12.dp),
        shape = RoundedCornerShape(20.dp),
        color = Color.White,
        shadowElevation = 8.dp,
    ) {
        Column(Modifier.fillMaxSize().padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = Ink, modifier = Modifier.weight(1f))
                Text(
                    "✕",
                    fontSize = 18.sp,
                    color = Muted,
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .clickable(onClick = onClose)
                        .padding(8.dp),
                )
            }
            Spacer(Modifier.height(12.dp))
            content()
        }
    }
}

@Composable
fun StickersPanel(
    vm: EditorViewModel,
    onChooseFolder: () -> Unit,
    onPick: (StickerFile) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    inSheet: Boolean = false,
) {
    SidePanelFrame("Stickers", onClose, modifier, inSheet) {
        if (vm.stickerFolder == null) {
            Text(
                "Elige tu carpeta de stickers. Solo se pide una vez: después se abre sola.",
                color = Muted,
                fontSize = 14.sp,
            )
            Spacer(Modifier.height(16.dp))
            TextButton(onClick = onChooseFolder) { Text("Elegir carpeta") }
            return@SidePanelFrame
        }
        LazyVerticalGrid(
            columns = GridCells.Fixed(3),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(bottom = 8.dp),
            modifier = Modifier.weight(1f),
        ) {
            items(vm.stickers, key = { it.uri.toString() }) { sticker ->
                Box(
                    Modifier
                        .aspectRatio(1f)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Tile)
                        .clickable { onPick(sticker) }
                        .padding(6.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    UriThumb(sticker.uri)
                }
            }
        }
        TextButton(onClick = onChooseFolder) { Text("Cambiar carpeta") }
    }
}

@Composable
private fun UriThumb(uri: Uri) {
    val context = LocalContext.current
    val key = uri.toString()
    val bitmap by produceState(initialValue = thumbCache.get(key), key) {
        if (value == null) {
            value = withContext(Dispatchers.IO) { MediaFiles.thumbnail(context, uri, 200) }?.also { thumbCache.put(key, it) }
        }
    }
    bitmap?.let {
        Image(it.asImageBitmap(), contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
    }
}

@Composable
fun TagsPanel(
    vm: EditorViewModel,
    onGo: (TagEntity) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    inSheet: Boolean = false,
) {
    SidePanelFrame("Etiquetas", onClose, modifier, inSheet) {
        if (vm.tags.isEmpty()) {
            Text(
                "Todavía no hay etiquetas. Elige \"Etiqueta\" en la barra y arrastra un rectángulo sobre la zona.",
                color = Muted,
                fontSize = 14.sp,
            )
            return@SidePanelFrame
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(vm.tags, key = { it.id }) { tag ->
                val pageNumber = vm.pages.indexOfFirst { it.id == tag.pageId } + 1
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(Tile)
                        .clickable { onGo(tag) }
                        .padding(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier
                            .size(64.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color.White),
                        contentAlignment = Alignment.Center,
                    ) { tag.thumbFile?.let { TagThumb(it) } }
                    Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                        Text(tag.name, color = Ink, fontSize = 15.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        if (pageNumber > 0) Text("Hoja $pageNumber", color = Muted, fontSize = 12.sp)
                    }
                    Text(
                        "✕",
                        color = Muted,
                        fontSize = 14.sp,
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { vm.deleteTag(tag) }
                            .padding(8.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun TagThumb(file: String) {
    val context = LocalContext.current
    val bitmap by produceState(initialValue = thumbCache.get("tag:$file"), file) {
        if (value != null) return@produceState
        val path = MediaFiles.tagThumb(context, file)
        if (!withContext(Dispatchers.IO) { path.exists() }) {
            // Falta en este dispositivo (Etapa 17): se pide y se espera a que llegue.
            val arrived = kotlinx.coroutines.CompletableDeferred<Unit>()
            val listener: (com.gabi.gabnote.sync.FileKind, String) -> Unit = { kind, name ->
                if (kind == com.gabi.gabnote.sync.FileKind.TAGS && name == file) arrived.complete(Unit)
            }
            com.gabi.gabnote.sync.FileFetcher.addListener(listener)
            com.gabi.gabnote.sync.FileFetcher.need(context, com.gabi.gabnote.sync.FileKind.TAGS, file)
            arrived.await()
            listener.hashCode() // mantiene viva la referencia mientras se espera
        }
        value = withContext(Dispatchers.IO) {
            BitmapFactory.decodeFile(path.path)
        }?.also { thumbCache.put("tag:$file", it) }
    }
    val current = bitmap
    if (current == null) {
        // Marcador gris mientras carga o baja.
        Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color(0xFFEDEFF3)))
    } else {
        Image(current.asImageBitmap(), contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
    }
}

/** Nombre para una etiqueta nueva, con la miniatura de la zona. */
@Composable
fun TagNameDialog(thumbnail: Bitmap?, onSave: (String) -> Unit, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Nueva etiqueta") },
        text = {
            Column {
                thumbnail?.let {
                    Image(
                        it.asImageBitmap(),
                        contentDescription = null,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(120.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(Tile),
                    )
                    Spacer(Modifier.height(12.dp))
                }
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Nombre") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = { TextButton(onClick = { onSave(name) }) { Text("Guardar") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

// ---- Panel de hojas (Etapa 20a) ---------------------------------------------------------------

private val Accent = Color(0xFF3F51B5)
private val Edge = Color(0xFFD9DCE4)

/**
 * Todas las hojas del cuaderno en cuadrícula: miniatura y número; la actual va marcada.
 * Solo se componen las celdas a la vista (LazyVerticalGrid) y cada una pide su miniatura al
 * aparecer; si sale de la pantalla antes de tenerla, el pedido se cancela.
 */
@Composable
fun PagesPanel(
    vm: EditorViewModel,
    onGo: (Int) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    inSheet: Boolean = false,
) {
    SidePanelFrame("Hojas (${vm.pages.size})", onClose, modifier, inSheet, width = 400.dp, atStart = true) {
        // Abre con la hoja actual a la vista (dos filas más arriba, si hay).
        val grid = androidx.compose.foundation.lazy.grid.rememberLazyGridState(
            initialFirstVisibleItemIndex = (vm.pageIndex - 6).coerceAtLeast(0),
        )
        LazyVerticalGrid(
            state = grid,
            columns = GridCells.Adaptive(104.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = PaddingValues(bottom = 8.dp),
            modifier = Modifier.weight(1f),
        ) {
            itemsIndexed(vm.pages, key = { _, page -> page.id }) { index, page ->
                PageCell(
                    vm = vm,
                    page = page,
                    number = index + 1,
                    current = index == vm.pageIndex,
                    onClick = { onGo(index) },
                )
            }
        }
    }
}

@Composable
private fun PageCell(vm: EditorViewModel, page: PageEntity, number: Int, current: Boolean, onClick: () -> Unit) {
    val thumbs = vm.thumbnails
    // Lo que haya en memoria se ve enseguida; si la hoja cambió, se rehace.
    val bitmap by produceState(initialValue = thumbs.cached(page), page.id, page.updatedAt) {
        thumbs.get(page, vm.pdfFile, vm.itemsInMemory(page.id))?.let { value = it }
    }
    val shape = RoundedCornerShape(6.dp)
    Column(
        Modifier
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(PageSize.WIDTH / PageSize.HEIGHT)
                .border(if (current) 3.dp else 1.dp, if (current) Accent else Edge, shape)
                .padding(if (current) 3.dp else 1.dp)
                .clip(shape)
                .background(Color.White),
        ) {
            bitmap?.let {
                val image = remember(it) { it.asImageBitmap() }
                Image(image, contentDescription = "Hoja $number", contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            "$number",
            fontSize = 13.sp,
            fontWeight = if (current) FontWeight.Bold else FontWeight.Normal,
            color = if (current) Accent else Muted,
        )
    }
}

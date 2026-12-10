package com.gabi.gabnote.ui.editor

import androidx.compose.runtime.ReadOnlyComposable
import com.gabi.gabnote.ui.theme.Ui
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridItemInfo
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Snackbar
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.toOffset
import androidx.compose.ui.zIndex
import com.gabi.gabnote.canvas.PageSize
import com.gabi.gabnote.data.entity.PageEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

private val Accent: Color @Composable @ReadOnlyComposable get() = Ui.accent
private val Edge: Color @Composable @ReadOnlyComposable get() = Ui.divider
private val Muted: Color @Composable @ReadOnlyComposable get() = Ui.muted

/**
 * Panel de hojas (Etapas 20a y 20b): todas las hojas en cuadrícula con miniatura y número; la
 * actual va marcada.
 *
 * - Tocar una miniatura lleva a esa hoja.
 * - Mantenerla presionada abre el menú (insertar antes/después, duplicar, borrar).
 * - Mantenerla presionada y arrastrar la mueve; cerca del borde, la lista se desplaza sola.
 *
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
        val grid = rememberLazyGridState(initialFirstVisibleItemIndex = (vm.pageIndex - 6).coerceAtLeast(0))
        val scope = rememberCoroutineScope()
        val density = LocalDensity.current
        val haptics = LocalHapticFeedback.current
        val drag = remember(grid) {
            PageDrag(grid, scope, slopPx = with(density) { 12.dp.toPx() }, edgePx = with(density) { 72.dp.toPx() })
        }
        var menuFor by remember { mutableStateOf<Long?>(null) }
        val go by androidx.compose.runtime.rememberUpdatedState(onGo)
        val shown = if (drag.draggingId != null) drag.order else vm.pages
        val currentId = vm.currentPage?.id

        LazyVerticalGrid(
            state = grid,
            columns = GridCells.Adaptive(104.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = PaddingValues(bottom = 8.dp),
            modifier = Modifier
                .weight(1f)
                // Tocar: ir a la hoja. (El "mantener presionado" lo atiende el detector de abajo;
                // el onLongPress vacío evita que soltar después cuente como toque.)
                .pointerInput(Unit) {
                    detectTapGestures(onLongPress = {}) { at ->
                        val id = grid.layoutInfo.visibleItemsInfo.firstOrNull { it.contains(at) }?.key ?: return@detectTapGestures
                        vm.pages.indexOfFirst { it.id == id }.takeIf { it >= 0 }?.let { go(it) }
                    }
                }
                .pointerInput(Unit) {
                    detectDragGesturesAfterLongPress(
                        onDragStart = { at ->
                            if (drag.start(at, vm.pages)) {
                                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                menuFor = drag.draggingId
                            }
                        },
                        onDrag = { change, amount ->
                            change.consume()
                            drag.drag(amount)
                            if (drag.moved) menuFor = null
                        },
                        onDragEnd = { drag.end(onMove = vm::movePage) },
                        onDragCancel = { drag.end(onMove = vm::movePage) },
                    )
                },
        ) {
            itemsIndexed(shown, key = { _, page -> page.id }) { index, page ->
                val dragging = page.id == drag.draggingId && drag.moved
                Box(
                    if (dragging) {
                        Modifier
                            .zIndex(1f)
                            .graphicsLayer {
                                translationX = drag.offset.x
                                translationY = drag.offset.y
                                scaleX = 1.06f
                                scaleY = 1.06f
                            }
                    } else {
                        Modifier.animateItem()
                    },
                ) {
                    PageCell(vm = vm, page = page, number = index + 1, current = page.id == currentId, lifted = dragging)
                    DropdownMenu(expanded = menuFor == page.id && !drag.moved, onDismissRequest = { menuFor = null }) {
                        val at = vm.pages.indexOfFirst { it.id == page.id }
                        fun act(block: () -> Unit) {
                            menuFor = null
                            block()
                        }
                        DropdownMenuItem(text = { Text("Insertar hoja antes") }, onClick = { act { vm.insertPageAt(at) } })
                        DropdownMenuItem(text = { Text("Insertar hoja después") }, onClick = { act { vm.insertPageAt(at + 1) } })
                        DropdownMenuItem(text = { Text("Duplicar") }, onClick = { act { vm.duplicatePage(page) } })
                        DropdownMenuItem(
                            text = { Text("Borrar", color = Ui.danger) },
                            onClick = { act { vm.deletePage(page) } },
                        )
                    }
                }
            }
        }
        // En el celular el panel va en una hoja inferior, encima de todo: el aviso va adentro.
        if (inSheet) DeleteSnackbar(vm, Modifier.padding(top = 8.dp))
    }
}

@Composable
private fun PageCell(vm: EditorViewModel, page: PageEntity, number: Int, current: Boolean, lifted: Boolean) {
    val thumbs = vm.thumbnails
    // Lo que haya en memoria se ve enseguida; si la hoja cambió, se rehace.
    val bitmap by produceState(initialValue = thumbs.cached(page), page.id, page.updatedAt) {
        thumbs.get(page, vm.pdfFile, vm.itemsInMemory(page.id))?.let { value = it }
    }
    val shape = RoundedCornerShape(6.dp)
    Column(Modifier.padding(4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(PageSize.WIDTH / PageSize.HEIGHT)
                .then(if (lifted) Modifier.shadow(10.dp, shape) else Modifier)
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

/** "Hoja N borrada · Deshacer" mientras se puede deshacer (5 s; el tiempo lo lleva el editor). */
@Composable
fun DeleteSnackbar(vm: EditorViewModel, modifier: Modifier = Modifier) {
    val pending = vm.pendingDelete ?: return
    Snackbar(
        modifier = modifier,
        action = { TextButton(onClick = vm::undoDelete) { Text("Deshacer", color = androidx.compose.material3.MaterialTheme.colorScheme.inversePrimary) } },
    ) { Text("Hoja ${pending.number} borrada") }
}

private fun LazyGridItemInfo.contains(p: Offset): Boolean =
    p.x >= offset.x && p.x < offset.x + size.width && p.y >= offset.y && p.y < offset.y + size.height

/**
 * Arrastre de una miniatura. Mientras dura, la cuadrícula muestra [order] (el orden nuevo); al
 * soltar se avisa una sola vez dónde quedó. La miniatura levantada sigue al dedo con
 * [offset], que solo se lee al dibujar (no recompone).
 */
@Stable
private class PageDrag(
    private val grid: LazyGridState,
    private val scope: CoroutineScope,
    private val slopPx: Float,
    private val edgePx: Float,
) {
    var order by mutableStateOf<List<PageEntity>>(emptyList())
        private set
    var draggingId by mutableStateOf<Long?>(null)
        private set
    var offset by mutableStateOf(Offset.Zero)
        private set

    /** Ya se movió más que un toque: es un arrastre, no el menú. */
    var moved by mutableStateOf(false)
        private set

    private var startIndex = -1
    private var pointer = Offset.Zero
    private var speed = 0f
    private var scrollJob: Job? = null

    fun start(at: Offset, pages: List<PageEntity>): Boolean {
        val item = grid.layoutInfo.visibleItemsInfo.firstOrNull { it.contains(at) } ?: return false
        val id = item.key as? Long ?: return false
        order = pages
        startIndex = pages.indexOfFirst { it.id == id }
        if (startIndex < 0) return false
        draggingId = id
        offset = Offset.Zero
        pointer = at
        moved = false
        return true
    }

    fun drag(delta: Offset) {
        if (draggingId == null) return
        offset += delta
        pointer += delta
        if (!moved && offset.getDistance() > slopPx) moved = true
        if (!moved) return
        swapIfOver()
        autoScroll()
    }

    fun end(onMove: (pageId: Long, toIndex: Int) -> Unit) {
        val id = draggingId ?: return
        scrollJob?.cancel()
        speed = 0f
        if (moved) {
            val to = order.indexOfFirst { it.id == id }
            if (to >= 0 && to != startIndex) onMove(id, to)
        }
        draggingId = null
        offset = Offset.Zero
        moved = false
    }

    /** Si el centro de la miniatura levantada está sobre otra, toma su lugar. */
    private fun swapIfOver() {
        val info = grid.layoutInfo.visibleItemsInfo
        val current = info.firstOrNull { it.key == draggingId } ?: return
        val center = current.offset.toOffset() + offset + Offset(current.size.width / 2f, current.size.height / 2f)
        val target = info.firstOrNull { it.key != draggingId && it.contains(center) } ?: return
        val from = order.indexOfFirst { it.id == draggingId }
        val to = order.indexOfFirst { it.id == target.key }
        if (from < 0 || to < 0) return
        val first = grid.firstVisibleItemIndex
        val firstOffset = grid.firstVisibleItemScrollOffset
        order = order.toMutableList().apply { add(to, removeAt(from)) }
        // Queda en el lugar de la otra: el desplazamiento se corrige para que no salte del dedo.
        offset += (current.offset - target.offset).toOffset()
        // La cuadrícula seguiría a la primera hoja visible si es la que se movió: se queda quieta.
        if (from == first || to == first) scope.launch { grid.scrollToItem(first, firstOffset) }
    }

    /** Cerca del borde de arriba o de abajo, la lista se desplaza sola (más rápido cuanto más cerca). */
    private fun autoScroll() {
        val height = grid.layoutInfo.viewportSize.height
        speed = when {
            pointer.y < edgePx -> -(edgePx - pointer.y)
            pointer.y > height - edgePx -> pointer.y - (height - edgePx)
            else -> 0f
        } * 0.3f
        if (speed == 0f || scrollJob?.isActive == true) return
        scrollJob = scope.launch {
            while (isActive && draggingId != null && speed != 0f) {
                val consumed = grid.scrollBy(speed)
                if (consumed == 0f) break
                // La miniatura se queda bajo el dedo mientras la lista corre.
                offset += Offset(0f, consumed)
                swapIfOver()
                delay(16)
            }
        }
    }
}

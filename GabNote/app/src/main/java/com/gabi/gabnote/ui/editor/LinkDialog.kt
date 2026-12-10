package com.gabi.gabnote.ui.editor

import androidx.compose.runtime.ReadOnlyComposable
import com.gabi.gabnote.ui.theme.Ui
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gabi.gabnote.data.dao.NotebookSummary
import com.gabi.gabnote.data.entity.LinkEntity
import com.gabi.gabnote.data.entity.LinkType
import com.gabi.gabnote.data.entity.PageEntity

private val Ink: Color @Composable @ReadOnlyComposable get() = Ui.ink
private val Muted: Color @Composable @ReadOnlyComposable get() = Ui.muted
private val Accent: Color @Composable @ReadOnlyComposable get() = Ui.accent

/**
 * Elegir adónde lleva un enlace (Etapa 28): una hoja de este cuaderno, otro cuaderno o una página
 * web. [initial] != null: se está editando (y se puede quitar).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LinkDialog(
    pages: List<PageEntity>,
    currentPageId: Long?,
    notebooks: List<NotebookSummary>,
    currentNotebookId: Long?,
    initial: LinkEntity?,
    onSave: (LinkType, String) -> Unit,
    onDelete: (() -> Unit)?,
    onDismiss: () -> Unit,
) {
    var type by remember { mutableStateOf(initial?.type ?: LinkType.PAGE) }
    var pageUid by remember { mutableStateOf(initial?.target?.takeIf { initial.type == LinkType.PAGE }) }
    var notebookUid by remember { mutableStateOf(initial?.target?.takeIf { initial.type == LinkType.NOTEBOOK }) }
    var url by remember { mutableStateOf(initial?.target?.takeIf { initial.type == LinkType.URL } ?: "") }
    val target = when (type) {
        LinkType.PAGE -> pageUid
        LinkType.NOTEBOOK -> notebookUid
        LinkType.URL -> url.trim().takeIf { it.contains('.') }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "🔗 Enlazar" else "🔗 Enlace") },
        text = {
            Column(Modifier.heightIn(max = 460.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for ((t, label) in listOf(LinkType.PAGE to "Una hoja", LinkType.NOTEBOOK to "Otro cuaderno", LinkType.URL to "Página web")) {
                        Choice(label, selected = type == t) { type = t }
                    }
                }
                Column(Modifier.padding(top = 14.dp).verticalScroll(rememberScrollState())) {
                    when (type) {
                        LinkType.PAGE -> FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            pages.forEachIndexed { i, p ->
                                if (p.id != currentPageId) Choice("Hoja ${i + 1}", selected = pageUid == p.uid) { pageUid = p.uid }
                            }
                            if (pages.size <= 1) Text("Este cuaderno tiene una sola hoja.", color = Muted)
                        }
                        LinkType.NOTEBOOK -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            for (n in notebooks) if (n.id != currentNotebookId) {
                                Choice(n.title, selected = notebookUid == n.uid, fill = true) { notebookUid = n.uid }
                            }
                        }
                        LinkType.URL -> OutlinedTextField(
                            value = url,
                            onValueChange = { url = it },
                            singleLine = true,
                            label = { Text("Dirección (por ejemplo, wikipedia.org)") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        },
        confirmButton = {
            Row {
                if (onDelete != null) TextButton(onClick = onDelete) { Text("Quitar enlace", color = Ui.danger) }
                TextButton(onClick = { target?.let { onSave(type, it) } }, enabled = target != null) { Text("Guardar") }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancelar") } },
    )
}

@Composable
private fun Choice(label: String, selected: Boolean, fill: Boolean = false, onClick: () -> Unit) {
    Box(
        Modifier
            .then(if (fill) Modifier.fillMaxWidth() else Modifier)
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) Ui.selected else Color.Transparent)
            .border(1.5.dp, if (selected) Accent else Ui.line, RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) { Text(label, fontSize = 14.sp, color = Ink, maxLines = 1, overflow = TextOverflow.Ellipsis) }
}

/** "wikipedia.org" → "https://wikipedia.org" (las que ya traen esquema quedan igual). */
fun normalizeUrl(text: String): String {
    val t = text.trim()
    return if (Regex("^[a-zA-Z][a-zA-Z0-9+.-]*://").containsMatchIn(t)) t else "https://$t"
}

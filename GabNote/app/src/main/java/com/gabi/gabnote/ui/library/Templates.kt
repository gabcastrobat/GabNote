package com.gabi.gabnote.ui.library

import androidx.compose.runtime.ReadOnlyComposable
import com.gabi.gabnote.ui.theme.Ui
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gabi.gabnote.data.entity.TemplateEntity
import com.gabi.gabnote.data.media.TemplateFiles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val Ink: Color @Composable @ReadOnlyComposable get() = Ui.ink
private val Muted: Color @Composable @ReadOnlyComposable get() = Ui.muted
private val Accent: Color @Composable @ReadOnlyComposable get() = Ui.accent

/** Miniatura de una plantilla propia (Etapa 26), con la forma de la hoja. */
@Composable
internal fun TemplateThumb(template: TemplateEntity, width: Dp = 64.dp, height: Dp = 84.dp, selected: Boolean = false) {
    val context = LocalContext.current
    val image by produceState<ImageBitmap?>(null, template.file) {
        value = withContext(Dispatchers.IO) { TemplateFiles.load(context, template.file, maxSide = 240)?.asImageBitmap() }
    }
    Box(
        Modifier
            .size(width = width, height = height)
            .clip(RoundedCornerShape(6.dp))
            .background(Color.White)
            .border(if (selected) 2.5.dp else 1.dp, if (selected) Accent else Ui.divider, RoundedCornerShape(6.dp)),
        contentAlignment = Alignment.Center,
    ) {
        val img = image
        if (img != null) Image(img, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
        else Text("🖼️", fontSize = 18.sp)
    }
}

/** Una plantilla propia para elegir (diálogo de cuaderno nuevo). */
@Composable
internal fun TemplateOptionCustom(template: TemplateEntity, selected: Boolean, onClick: () -> Unit) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(4.dp),
    ) {
        TemplateThumb(template, selected = selected)
        Text(
            template.name,
            fontSize = 12.sp,
            color = if (selected) Accent else Ink,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 4.dp).size(width = 72.dp, height = 18.dp),
        )
    }
}

/** "Mis plantillas": renombrar y borrar (las hojas que la usan quedan en blanco). */
@Composable
fun TemplatesDialog(
    templates: List<TemplateEntity>,
    onRename: (String, String) -> Unit,
    onDelete: (String) -> Unit,
    onImport: () -> Unit,
    onDismiss: () -> Unit,
) {
    var renaming by remember { mutableStateOf<TemplateEntity?>(null) }
    var deleting by remember { mutableStateOf<TemplateEntity?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Mis plantillas") },
        text = {
            Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (templates.isEmpty()) Text("Todavía no hay plantillas propias. Importa una imagen o un PDF.", color = Muted)
                for (t in templates) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TemplateThumb(t, width = 44.dp, height = 58.dp)
                        Text(t.name, color = Ink, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f).padding(horizontal = 12.dp))
                        TextButton(onClick = { renaming = t }) { Text("✏️") }
                        TextButton(onClick = { deleting = t }) { Text("🗑️") }
                    }
                }
                TextButton(onClick = onImport) { Text("📥 Importar plantilla…", color = Accent) }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Listo") } },
    )
    renaming?.let { t ->
        var name by remember(t.id) { mutableStateOf(t.name) }
        AlertDialog(
            onDismissRequest = { renaming = null },
            title = { Text("Renombrar plantilla") },
            text = {
                OutlinedTextField(value = name, onValueChange = { name = it }, singleLine = true, label = { Text("Nombre") },
                    modifier = Modifier.fillMaxWidth())
            },
            confirmButton = {
                TextButton(onClick = { onRename(t.id, name); renaming = null }, enabled = name.isNotBlank()) { Text("Guardar") }
            },
            dismissButton = { TextButton(onClick = { renaming = null }) { Text("Cancelar") } },
        )
    }
    deleting?.let { t ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("¿Borrar \"${t.name}\"?") },
            text = { Text("Las hojas que la usan quedan en blanco (lo escrito en ellas no se toca).") },
            confirmButton = {
                TextButton(onClick = { onDelete(t.id); deleting = null }) { Text("Borrar", color = Ui.danger) }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancelar") } },
        )
    }
}

/** Tipos de archivo que se pueden importar como plantilla. */
val TemplateMimeTypes = arrayOf("image/*", "application/pdf")

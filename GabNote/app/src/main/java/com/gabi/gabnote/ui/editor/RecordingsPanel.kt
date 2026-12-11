package com.gabi.gabnote.ui.editor

import androidx.compose.runtime.ReadOnlyComposable
import com.gabi.gabnote.ui.theme.Ui
import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gabi.gabnote.audio.Recorder
import com.gabi.gabnote.audio.RecordingPlayer
import com.gabi.gabnote.data.entity.RecordingEntity
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val Ink: Color @Composable @ReadOnlyComposable get() = Ui.ink
private val Muted: Color @Composable @ReadOnlyComposable get() = Ui.muted
private val Accent: Color @Composable @ReadOnlyComposable get() = Ui.accent
private val Tile: Color @Composable @ReadOnlyComposable get() = Ui.tile
private val Red: Color @Composable @ReadOnlyComposable get() = Ui.danger

/** Tiempo que lleva la grabación en curso, al segundo. */
@Composable
internal fun rememberRecordingElapsed(active: Recorder.Active?): Long {
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(active) {
        while (active != null) {
            now = SystemClock.elapsedRealtime()
            delay(500)
        }
    }
    return if (active == null) 0L else now - active.startedAt
}

/**
 * Panel de grabaciones del cuaderno (Etapa 30a): grabar o detener arriba y, debajo, la lista con
 * ▶️/⏸, ⏩ 10 s, velocidad y 🗑️ (con aviso).
 */
@Composable
fun RecordingsPanel(
    vm: EditorViewModel,
    active: Recorder.Active?,
    onRecord: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    inSheet: Boolean = false,
    /** Etapa 33: pegar un resumen en la hoja como cuadro de texto. */
    onPasteText: (String) -> Unit = {},
) {
    var deleting by remember { mutableStateOf<RecordingEntity?>(null) }
    val elapsed = rememberRecordingElapsed(active)
    SidePanelFrame("Grabaciones", onClose, modifier, inSheet, width = 320.dp) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (active == null) {
                Button(onClick = onRecord, modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = Red)) {
                    Text("⏺  Grabar", fontSize = 16.sp)
                }
            } else {
                Button(onClick = vm::stopRecording, modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = Ink)) {
                    Text("⏹  Detener   ${Recorder.format(elapsed)}", fontSize = 16.sp)
                }
                if (active.notebookId != vm.notebookId) {
                    Text("Se está grabando en «${active.notebookTitle}».", color = Muted, fontSize = 12.sp)
                }
            }
            Text(
                "Máximo 120 min. Sigue grabando con la pantalla apagada, en otra hoja o en otro cuaderno.",
                color = Muted, fontSize = 12.sp,
            )
            if (vm.recordings.isEmpty()) {
                Text("Todavía no hay grabaciones en este cuaderno.", color = Muted, fontSize = 14.sp, modifier = Modifier.padding(top = 8.dp))
            }
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(vm.recordings, key = { it.id }) { rec ->
                    Column {
                        RecordingRow(rec, vm.player, onPlay = { vm.playRecording(rec) }, onDelete = { deleting = rec })
                        // Etapa 33: resumen con IA.
                        SummaryActions(
                            summary = vm.summaries[rec.uid],
                            busy = vm.summarizingUid == rec.uid,
                            otherBusy = vm.summarizingUid != null && vm.summarizingUid != rec.uid,
                            stage = vm.summaryStage,
                            onSummarize = { vm.summarize(rec) },
                            onPaste = onPasteText,
                        )
                    }
                }
            }
        }
    }
    deleting?.let { rec ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("¿Borrar la grabación?") },
            text = { Text("${dateOf(rec)} · ${Recorder.format(rec.durationMs)}\nSe borra también del otro dispositivo. No se puede deshacer.") },
            confirmButton = {
                TextButton(onClick = { vm.deleteRecording(rec); deleting = null }) { Text("Borrar", color = Red) }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancelar") } },
        )
    }
}

private val dateFormat = SimpleDateFormat("d MMM yyyy, HH:mm", Locale.forLanguageTag("es"))

private fun dateOf(rec: RecordingEntity): String = dateFormat.format(Date(rec.createdAt))

@Composable
private fun RecordingRow(rec: RecordingEntity, player: RecordingPlayer, onPlay: () -> Unit, onDelete: () -> Unit) {
    val open = player.currentId == rec.id
    val downloading = player.downloadingId == rec.id
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(if (open) Ui.selected else Tile)
            .padding(horizontal = 10.dp, vertical = 8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("🎙️ ${dateOf(rec)}", color = Ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            Text(Recorder.format(rec.durationMs), color = Muted, fontSize = 13.sp)
        }
        if (open) {
            Spacer(Modifier.height(6.dp))
            LinearProgressIndicator(
                progress = { if (player.durationMs > 0) (player.positionMs.toFloat() / player.durationMs).coerceIn(0f, 1f) else 0f },
                modifier = Modifier.fillMaxWidth(),
                color = Accent,
            )
            Text(
                "${Recorder.format(player.positionMs)} / ${Recorder.format(player.durationMs)}",
                color = Muted, fontSize = 12.sp,
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onPlay, enabled = !downloading) {
                Text(
                    when {
                        downloading -> "⏳"
                        open && player.playing -> "⏸"
                        else -> "▶️"
                    },
                    fontSize = 20.sp,
                )
            }
            TextButton(onClick = player::forward, enabled = open) { Text("⏩ 10 s", fontSize = 14.sp) }
            TextButton(onClick = player::nextSpeed) { Text(RecordingPlayer.speedLabel(player.speed), fontSize = 14.sp, color = Accent) }
            Spacer(Modifier.weight(1f))
            TextButton(onClick = onDelete) { Text("🗑️", fontSize = 18.sp) }
        }
    }
}

/**
 * Etapa 33: debajo de cada grabación, "✨ Resumir con IA" o, si ya hay resumen, "📝 Resumen" que se
 * abre con Pegar en la hoja, Copiar y Volver a resumir.
 */
@Composable
private fun SummaryActions(
    summary: String?,
    busy: Boolean,
    otherBusy: Boolean,
    stage: String,
    onSummarize: () -> Unit,
    onPaste: (String) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    Column(Modifier.fillMaxWidth().padding(start = 4.dp)) {
        when {
            busy -> Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 6.dp)) {
                androidx.compose.material3.CircularProgressIndicator(color = Accent, strokeWidth = 2.dp, modifier = Modifier.padding(end = 8.dp).size(18.dp))
                Text(stage.ifEmpty { "Resumiendo…" }, color = Muted, fontSize = 13.sp)
            }
            summary == null -> TextButton(onClick = onSummarize, enabled = !otherBusy) {
                Text("✨ Resumir con IA", fontSize = 14.sp, color = if (otherBusy) Muted else Accent)
            }
            else -> {
                TextButton(onClick = { open = !open }) {
                    Text(if (open) "📝 Resumen ▴" else "📝 Resumen ▾", fontSize = 14.sp, color = Accent)
                }
                if (open) {
                    Text(
                        summary,
                        color = Ink,
                        fontSize = 13.sp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(Ui.surface)
                            .padding(10.dp),
                    )
                    Row {
                        TextButton(onClick = { onPaste(summary) }) { Text("Pegar en la hoja", fontSize = 13.sp, color = Accent) }
                        TextButton(onClick = { clipboard.setText(androidx.compose.ui.text.AnnotatedString(summary)) }) {
                            Text("Copiar", fontSize = 13.sp, color = Accent)
                        }
                        TextButton(onClick = onSummarize, enabled = !otherBusy) { Text("Rehacer", fontSize = 13.sp, color = Muted) }
                    }
                }
            }
        }
    }
}

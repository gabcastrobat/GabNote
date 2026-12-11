package com.gabi.gabnote.ui.editor

import androidx.compose.runtime.ReadOnlyComposable
import com.gabi.gabnote.ui.theme.Ui
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.gabi.gabnote.tools.TextFonts

private val Muted: Color @Composable @ReadOnlyComposable get() = Ui.muted
private val Ink: Color @Composable @ReadOnlyComposable get() = Ui.ink
private val Tile: Color @Composable @ReadOnlyComposable get() = Ui.tile
private val Selected: Color @Composable @ReadOnlyComposable get() = Ui.selected

/** Ventanas del flujo "Embellecer": aviso de descarga, progreso y elección entre 3 opciones. */
@Composable
fun BeautifyDialog(vm: EditorViewModel, onApply: (String) -> Unit) {
    when (val state = vm.beautify ?: return) {
        is EditorViewModel.Beautify.AskDownload -> AlertDialog(
            onDismissRequest = vm::cancelBeautify,
            title = { Text("Descargar el reconocimiento de español") },
            text = {
                Text(
                    "Para reconocer tu letra (✨ embellecer), GabNote necesita descargar una sola vez " +
                        "el modelo de escritura en español de ML Kit (Google). Hace falta internet solo " +
                        "para esta descarga (mejor con WiFi); después funciona sin conexión.",
                )
            },
            confirmButton = { TextButton(onClick = vm::downloadModel) { Text("Descargar") } },
            dismissButton = { TextButton(onClick = vm::cancelBeautify) { Text("Ahora no") } },
        )

        EditorViewModel.Beautify.Downloading -> Progress(
            title = "Descargando el modelo de español…",
            detail = "Puede tardar un poco. No cierres la app.",
        )

        EditorViewModel.Beautify.Recognizing -> Progress(title = "Reconociendo tu letra…", detail = null)

        is EditorViewModel.Beautify.Choices -> AlertDialog(
            onDismissRequest = vm::cancelBeautify,
            title = { Text("Elige el texto") },
            text = {
                Column {
                    // Fuente: se recuerda para la próxima vez.
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextFonts.fonts.forEachIndexed { i, f ->
                            Text(
                                f.label,
                                fontSize = 14.sp,
                                fontWeight = if (vm.beautifyFont == i) FontWeight.SemiBold else FontWeight.Normal,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(if (vm.beautifyFont == i) Selected else Tile)
                                    .clickable { vm.chooseBeautifyFont(i) }
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                            )
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                    val family = FontFamily(Font(TextFonts.fonts[vm.beautifyFont].res))
                    state.options.forEachIndexed { i, option ->
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(Tile)
                                .clickable { onApply(option) }
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                        ) {
                            Text(if (i == 0) "Más probable" else "Opción ${i + 1}", fontSize = 11.sp, color = Muted)
                            Text(option, fontFamily = family, fontSize = 28.sp, color = Ink)
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = vm::cancelBeautify) { Text("Cancelar") } },
        )
    }
}

@Composable
private fun Progress(title: String, detail: String?) {
    AlertDialog(
        onDismissRequest = {},
        title = { Text(title) },
        text = {
            Column {
                // ML Kit no informa el porcentaje de la descarga: la barra indica que sigue trabajando.
                LinearProgressIndicator(Modifier.fillMaxWidth())
                if (detail != null) {
                    Spacer(Modifier.height(12.dp))
                    Text(detail, color = Muted, fontSize = 13.sp)
                }
            }
        },
        confirmButton = {},
    )
}

package com.gabi.gabnote.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import com.gabi.gabnote.ui.theme.ThemeSettings
import com.gabi.gabnote.ui.theme.ThemeMode
import androidx.compose.runtime.ReadOnlyComposable
import com.gabi.gabnote.ui.theme.Ui
import android.app.Application
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.provider.DocumentsContract
import android.text.format.Formatter
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.gabi.gabnote.GabNoteApp
import com.gabi.gabnote.backup.AutoBackup
import com.gabi.gabnote.backup.Backup
import com.gabi.gabnote.backup.BackupPrefs
import com.gabi.gabnote.backup.SharedFiles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.DateFormat
import java.util.Date

private val Background: Color @Composable @ReadOnlyComposable get() = Ui.background
private val Ink: Color @Composable @ReadOnlyComposable get() = Ui.ink
private val Muted: Color @Composable @ReadOnlyComposable get() = Ui.muted
private val Accent: Color @Composable @ReadOnlyComposable get() = Ui.accent
private val Danger: Color @Composable @ReadOnlyComposable get() = Ui.danger

class SettingsViewModel(app: Application) : AndroidViewModel(app) {

    private val gab = app as GabNoteApp
    private val prefs = BackupPrefs(app)
    private val raw = app.getSharedPreferences("backup", android.content.Context.MODE_PRIVATE)

    var lastAt by mutableStateOf(0L); private set
    var lastAuto by mutableStateOf(false); private set
    var lastBytes by mutableStateOf(0L); private set
    var lastMissing by mutableStateOf(0); private set
    var folderName by mutableStateOf<String?>(null); private set
    var autoError by mutableStateOf<String?>(null); private set

    /** Lo que se está haciendo ("Haciendo el backup…"), o null. */
    var busy by mutableStateOf<String?>(null); private set

    /** Aviso para mostrar en un diálogo, o null. */
    var message by mutableStateOf<String?>(null)

    /** Backup revisado y listo para restaurar: se pide confirmar. */
    var staged by mutableStateOf<Backup.Manifest?>(null); private set
    var stagedMigrated by mutableStateOf<Int?>(null); private set

    /**
     * Etapa 48: el backup elegido guarda sus archivos grandes aparte y no se encontraron. Mientras
     * no sea null se pide la carpeta; [missingShared] dice cuántos faltan.
     */
    var waitingShared by mutableStateOf<Uri?>(null); private set
    var missingShared by mutableStateOf(0); private set

    /** Se abrió el selector de carpetas para buscarlos (el aviso se esconde mientras tanto). */
    var pickingShared by mutableStateOf(false)

    val signedIn get() = gab.sync.session.value != null

    // Lo cambia también el Worker diario: se escucha para que la pantalla se ponga al día.
    private val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> refresh() }

    init {
        raw.registerOnSharedPreferenceChangeListener(listener)
        refresh()
    }

    override fun onCleared() {
        raw.unregisterOnSharedPreferenceChangeListener(listener)
    }

    private fun refresh() {
        lastAt = prefs.lastAt
        lastAuto = prefs.lastAuto
        lastBytes = prefs.lastBytes
        lastMissing = prefs.lastMissing
        autoError = prefs.autoError
        val folder = prefs.autoFolder
        if (folder == null) folderName = null
        else viewModelScope.launch { folderName = withContext(Dispatchers.IO) { displayName(Uri.parse(folder)) } }
    }

    private fun displayName(tree: Uri): String = runCatching {
        val doc = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        getApplication<Application>().contentResolver
            .query(doc, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)
            ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
    }.getOrNull() ?: "Carpeta elegida"

    fun defaultFileName() = AutoBackup.fileName()

    /** "Hacer backup ahora": al archivo elegido con el selector. */
    fun exportTo(uri: Uri) {
        if (busy != null) return
        busy = "Haciendo el backup…"
        viewModelScope.launch {
            try {
                val made = withContext(Dispatchers.IO) {
                    getApplication<Application>().contentResolver.openOutputStream(uri, "wt")!!
                        .use { Backup.export(getApplication(), it) }
                }
                prefs.recordSuccess(made, auto = false)
                val size = Formatter.formatShortFileSize(getApplication(), made.bytes)
                message = "Backup listo ($size): ${made.manifest.notebooks} cuadernos y ${made.manifest.files} archivos." +
                    missingNote(made.manifest.missingFiles)
            } catch (e: Exception) {
                Log.e(Backup.TAG, "Falló el backup", e)
                runCatching { DocumentsContract.deleteDocument(getApplication<Application>().contentResolver, uri) }
                message = "No se pudo hacer el backup. ¿Hay espacio libre donde lo guardaste?"
            } finally {
                busy = null
            }
        }
    }

    /** Carpeta del backup automático elegida con el selector. */
    fun chooseFolder(tree: Uri) {
        val resolver = getApplication<Application>().contentResolver
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        try {
            resolver.takePersistableUriPermission(tree, flags)
        } catch (e: SecurityException) {
            message = "Esa carpeta no se puede usar para el backup automático. Elige otra (por ejemplo, Documentos)."
            return
        }
        prefs.autoFolder?.let { old ->
            if (old != tree.toString()) runCatching { resolver.releasePersistableUriPermission(Uri.parse(old), flags) }
        }
        prefs.autoFolder = tree.toString()
        prefs.autoError = null
        AutoBackup.schedule(getApplication())
        AutoBackup.runSoon(getApplication())
        message = "Listo: cada día se hará un backup en esa carpeta y se guardarán los últimos ${AutoBackup.KEEP}. " +
            "El primero empieza ahora."
    }

    fun turnOffAuto() {
        val resolver = getApplication<Application>().contentResolver
        prefs.autoFolder?.let { old ->
            runCatching {
                resolver.releasePersistableUriPermission(
                    Uri.parse(old), Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                )
            }
        }
        prefs.autoFolder = null
        prefs.autoError = null
        AutoBackup.schedule(getApplication())
    }

    /**
     * Paso 1 de restaurar: descomprimir y revisar el .zip. Etapa 48: [sharedTree] es la carpeta
     * donde buscar los archivos que el backup guarda aparte (si la eligió la persona).
     */
    fun pickRestore(uri: Uri, sharedTree: Uri? = null) {
        if (busy != null) return
        busy = "Revisando el backup…"
        viewModelScope.launch {
            when (val r = withContext(Dispatchers.IO) { Backup.stageRestore(getApplication(), uri, sharedTree) }) {
                is Backup.Staged.Failed -> message = r.message
                is Backup.Staged.Ok -> {
                    staged = r.manifest
                    stagedMigrated = r.migratedFrom
                }
                is Backup.Staged.NeedsFolder -> {
                    waitingShared = uri
                    missingShared = r.missing
                }
            }
            busy = null
        }
    }

    /** Etapa 48: la persona eligió (o no) la carpeta de los archivos guardados aparte. */
    fun sharedFolderPicked(tree: Uri?) {
        val zip = waitingShared
        waitingShared = null
        pickingShared = false
        if (zip == null) return
        if (tree == null) {
            message = "Sin la carpeta ${SharedFiles.FOLDER} no se puede restaurar ese backup: no se cambió nada."
        } else {
            pickRestore(zip, tree)
        }
    }

    fun cancelSharedFolder() {
        waitingShared = null
        pickingShared = false
    }

    fun cancelRestore() {
        staged = null
        viewModelScope.launch(Dispatchers.IO) { Backup.discardStaged(getApplication()) }
    }

    /** Paso 2: copia de seguridad de lo actual, marcar como listo y reiniciar la app. */
    fun confirmRestore() {
        if (busy != null) return
        staged = null
        busy = "Guardando una copia de lo que hay ahora…"
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { safetyCopy() }
            } catch (e: Exception) {
                Log.e(Backup.TAG, "No se pudo guardar la copia de antes de restaurar", e)
                busy = null
                Backup.discardStaged(getApplication())
                message = "No se pudo guardar una copia de lo actual, así que no se restauró nada. ¿Hay espacio libre?"
                return@launch
            }
            busy = "Restaurando… la app se va a reiniciar."
            Backup.commitRestore(getApplication())
            Backup.restartApp(getApplication())
        }
    }

    /**
     * Antes de reemplazar todo, un backup de lo actual en la carpeta de la app
     * (Android/data/com.gabi.gabnote/files/respaldos, se ve conectando la tablet por USB).
     * Se guardan las últimas 3.
     */
    private suspend fun safetyCopy() {
        val dir = File(getApplication<Application>().getExternalFilesDir(null), "respaldos").apply { mkdirs() }
        val file = File(dir, AutoBackup.fileName("GabNote-antes-de-restaurar-"))
        try {
            file.outputStream().use { Backup.export(getApplication(), it) }
        } catch (e: Exception) {
            file.delete()
            throw e
        }
        dir.listFiles { f -> f.name.startsWith("GabNote-antes-de-restaurar-") }
            ?.sortedByDescending { it.name }?.drop(3)?.forEach { it.delete() }
    }

    fun format(at: Long): String = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(at))

    fun formatSize(bytes: Long): String = Formatter.formatShortFileSize(getApplication(), bytes)

    private fun missingNote(n: Int) =
        if (n == 0) "" else "\n\n$n archivos están solo en la nube y no se pudieron bajar: no entraron al backup."
}

/** Ajustes (Etapa 21): por ahora, el backup. */
@Composable
fun SettingsScreen(onBack: () -> Unit, vm: SettingsViewModel = viewModel()) {
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) vm.exportTo(uri)
    }
    val folder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) vm.chooseFolder(uri)
    }
    val restore = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.pickRestore(uri)
    }
    // Etapa 48: la carpeta donde están los archivos que el backup guarda aparte.
    val sharedFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree ->
        vm.sharedFolderPicked(tree)
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Background)
            .statusBarsPadding(),
        contentAlignment = Alignment.TopCenter,
    ) {
        Column(
            Modifier
                .widthIn(max = 620.dp)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onBack) { Text("← Cuadernos", color = Accent, fontSize = 15.sp) }
            }
            Text("⚙️ Ajustes", fontSize = 28.sp, fontWeight = FontWeight.Bold, color = Ink)

            Card { Appearance() }

            Card { AiKey() }

            Card {
                Text("Backup", fontSize = 19.sp, fontWeight = FontWeight.SemiBold, color = Ink)
                Text(
                    "Una copia completa en un .zip: cuadernos, hojas, fotos, stickers, PDF, etiquetas y miniaturas.",
                    color = Muted, fontSize = 14.sp,
                )
                val last = if (vm.lastAt == 0L) "Último backup: todavía ninguno."
                else "Último backup: ${vm.format(vm.lastAt)} (${if (vm.lastAuto) "automático" else "a mano"}, ${vm.formatSize(vm.lastBytes)})."
                Text(last, color = Ink, fontSize = 15.sp)
                if (vm.lastAt != 0L && vm.lastMissing > 0) {
                    Text("${vm.lastMissing} archivos estaban solo en la nube y no entraron.", color = Danger, fontSize = 13.sp)
                }
                Button(
                    onClick = { export.launch(vm.defaultFileName()) },
                    enabled = vm.busy == null,
                    colors = ButtonDefaults.buttonColors(containerColor = Accent),
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Hacer backup ahora") }
            }

            Card {
                Text("Backup automático", fontSize = 19.sp, fontWeight = FontWeight.SemiBold, color = Ink)
                Text(
                    "Una vez al día en la carpeta que elijas. Se guardan los últimos ${AutoBackup.KEEP}; los más viejos se borran solos.",
                    color = Muted, fontSize = 14.sp,
                )
                Text(
                    "Los audios, PDF y fotos se guardan una sola vez en la subcarpeta ${SharedFiles.FOLDER}, " +
                        "junto a los .zip. Si copias un backup a otro lado, llévala también.",
                    color = Muted, fontSize = 13.sp,
                )
                val name = vm.folderName
                Text(if (name == null) "Carpeta: apagado" else "Carpeta: $name", color = Ink, fontSize = 15.sp)
                vm.autoError?.let { Text(it, color = Danger, fontSize = 13.sp) }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedButton(onClick = { folder.launch(null) }, enabled = vm.busy == null) {
                        Text(if (name == null) "Elegir carpeta" else "Cambiar carpeta", color = Accent)
                    }
                    if (name != null) TextButton(onClick = { vm.turnOffAuto() }) { Text("Apagar", color = Danger) }
                }
            }

            Card {
                Text("Restaurar", fontSize = 19.sp, fontWeight = FontWeight.SemiBold, color = Ink)
                Text(
                    "Reemplaza todo lo que hay en GabNote por lo que trae un backup. Antes se guarda solo una copia de lo actual.",
                    color = Muted, fontSize = 14.sp,
                )
                OutlinedButton(
                    onClick = { restore.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream")) },
                    enabled = vm.busy == null,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Restaurar desde un backup…", color = Danger) }
            }

            // Para saber qué versión está instalada en la tablet.
            Text("GabNote ${com.gabi.gabnote.BuildConfig.VERSION_NAME}", color = Muted, fontSize = 13.sp)
        }

        vm.busy?.let { BusyDialog(it) }
        vm.message?.let { text ->
            AlertDialog(
                onDismissRequest = { vm.message = null },
                text = { Text(text) },
                confirmButton = { TextButton(onClick = { vm.message = null }) { Text("Entendido") } },
            )
        }
        vm.staged?.let { m -> ConfirmRestore(m, vm) }
        if (vm.waitingShared != null && !vm.pickingShared) {
            AlertDialog(
                onDismissRequest = { vm.cancelSharedFolder() },
                title = { Text("Falta la carpeta de archivos") },
                text = {
                    Text(
                        "Este backup automático guarda los audios, PDF y fotos aparte, en la carpeta " +
                            "${SharedFiles.FOLDER} que está junto a los .zip (no se encontraron ${vm.missingShared}).\n\n" +
                            "Elige la carpeta donde están los backups (o la misma ${SharedFiles.FOLDER}). No se cambia nada hasta que confirmes.",
                    )
                },
                confirmButton = {
                    TextButton(onClick = {
                        vm.pickingShared = true
                        sharedFolder.launch(null)
                    }) { Text("Elegir carpeta") }
                },
                dismissButton = { TextButton(onClick = { vm.cancelSharedFolder() }) { Text("Cancelar") } },
            )
        }
    }
}

@Composable
private fun ConfirmRestore(m: Backup.Manifest, vm: SettingsViewModel) {
    val cloud = if (vm.signedIn) {
        "\n\nCon la nube activa, la nube y tus otros dispositivos también vuelven a como estaban en el backup: " +
            "lo que hiciste después en cualquier dispositivo se borra."
    } else ""
    val old = vm.stagedMigrated?.let { "\n\nEs de una versión anterior de GabNote: se actualizó al formato de ahora." } ?: ""
    AlertDialog(
        onDismissRequest = { vm.cancelRestore() },
        title = { Text("¿Restaurar este backup?") },
        text = {
            Text(
                "Backup del ${vm.format(m.createdAt)}: ${m.notebooks} cuadernos, ${m.pages} hojas y ${m.files} archivos." +
                    "\n\nEsto reemplaza TODO lo que hay ahora en GabNote. Antes se guarda una copia de lo actual " +
                    "(Android/data/com.gabi.gabnote/files/respaldos). La app se reinicia al terminar." + cloud + old,
            )
        },
        confirmButton = { TextButton(onClick = { vm.confirmRestore() }) { Text("Reemplazar todo", color = Danger) } },
        dismissButton = { TextButton(onClick = { vm.cancelRestore() }) { Text("Cancelar") } },
    )
}

@Composable
private fun BusyDialog(text: String) {
    AlertDialog(
        onDismissRequest = {},
        text = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                CircularProgressIndicator(color = Accent, strokeWidth = 3.dp, modifier = Modifier.size(28.dp))
                Text(text)
            }
        },
        confirmButton = {},
    )
}

/** Etapa 34: tema de la interfaz. La hoja oscura es aparte (🌙 en la barra del cuaderno). */
@Composable
private fun ColumnScope.Appearance() {
    val context = androidx.compose.ui.platform.LocalContext.current
    val current = ThemeSettings.mode(context)
    Text("Apariencia", fontSize = 19.sp, fontWeight = FontWeight.SemiBold, color = Ink)
    Text(
        "Colores de la biblioteca, las barras y los paneles. La hoja no cambia: para verla oscura usa 🌙 en la barra del cuaderno.",
        color = Muted, fontSize = 14.sp,
    )
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        ThemeMode.entries.forEach { mode ->
            val selected = mode == current
            Text(
                mode.label,
                color = if (selected) Accent else Ink,
                fontSize = 15.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (selected) Ui.selected else androidx.compose.ui.graphics.Color.Transparent)
                    .border(1.5.dp, if (selected) Accent else Ui.line, RoundedCornerShape(10.dp))
                    .clickable { ThemeSettings.set(context, mode) }
                    .padding(horizontal = 14.dp, vertical = 10.dp),
            )
        }
    }
}

@Composable
private fun Card(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(Ui.surface)
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        content = content,
    )
}

/**
 * Etapa 33: clave de la API de Gemini para "✨ Resumir con IA" en las grabaciones. Se guarda solo en
 * este dispositivo; no entra en el backup ni en la copia de Android, y nunca va al repo.
 */
@Composable
private fun ColumnScope.AiKey() {
    val context = androidx.compose.ui.platform.LocalContext.current
    var saved by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(com.gabi.gabnote.ai.AiSettings.apiKey(context)) }
    var draft by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf("") }
    Text("Resumen con IA", fontSize = 19.sp, fontWeight = FontWeight.SemiBold, color = Ink)
    Text(
        "En el panel 🎙️ de un cuaderno, \"✨ Resumir con IA\" manda la grabación a Gemini (Google) y guarda el resumen junto a ella. " +
            "Necesita internet y tu clave de la API de Gemini (se saca gratis en aistudio.google.com → Get API key). " +
            "Con la cuota gratis, Google puede usar el audio para mejorar sus productos; con la facturación activada, no.",
        color = Muted, fontSize = 14.sp,
    )
    val current = saved
    Text(
        if (current == null) "Clave: no hay." else "Clave guardada: …${current.takeLast(4)}",
        color = Ink, fontSize = 15.sp,
    )
    androidx.compose.material3.OutlinedTextField(
        value = draft,
        onValueChange = { draft = it.trim() },
        label = { Text(if (current == null) "Pegar la clave" else "Pegar una clave nueva") },
        singleLine = true,
        visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
        modifier = Modifier.fillMaxWidth(),
    )
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Button(
            onClick = {
                com.gabi.gabnote.ai.AiSettings.setApiKey(context, draft)
                saved = com.gabi.gabnote.ai.AiSettings.apiKey(context)
                draft = ""
            },
            enabled = draft.isNotEmpty(),
            colors = ButtonDefaults.buttonColors(containerColor = Accent),
        ) { Text("Guardar clave") }
        if (current != null) TextButton(onClick = {
            com.gabi.gabnote.ai.AiSettings.setApiKey(context, null)
            saved = null
        }) { Text("Borrar clave", color = Danger) }
    }
    Text("Modelo: ${com.gabi.gabnote.ai.GeminiSummarizer.MODEL}. Cada hora de audio cuesta unos centavos de dólar.", color = Muted, fontSize = 12.sp)
}

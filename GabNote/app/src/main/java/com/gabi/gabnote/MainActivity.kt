package com.gabi.gabnote

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import com.gabi.gabnote.ui.account.AccountScreen
import com.gabi.gabnote.ui.editor.EditorScreen
import com.gabi.gabnote.ui.editor.EditorViewModel
import com.gabi.gabnote.ui.library.LibraryScreen
import com.gabi.gabnote.ui.library.LibraryViewModel
import com.gabi.gabnote.ui.settings.SettingsScreen
import com.gabi.gabnote.ui.theme.GabNoteTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        hideSystemBars()
        // Etapa 34: fondo de la ventana con el tema elegido (sin destello blanco en oscuro).
        window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(com.gabi.gabnote.ui.theme.ThemeSettings.windowBackground(this)))
        setContent {
            GabNoteTheme {
                // Navegación simple: la lista de cuadernos o un cuaderno abierto.
                var openNotebook by rememberSaveable { mutableLongStateOrNull() }
                // Etapa 16: la cuenta aparece sola una vez; después, desde el botón de la biblioteca.
                var showAccount by rememberSaveable { androidx.compose.runtime.mutableStateOf((application as GabNoteApp).sync.shouldPromptSignIn) }
                // Etapa 21: ajustes (backup), desde la biblioteca.
                var showSettings by rememberSaveable { androidx.compose.runtime.mutableStateOf(false) }
                val editorVm: EditorViewModel = viewModel()
                val libraryVm: LibraryViewModel = viewModel()
                val id = openNotebook
                if (showAccount) {
                    val closeAccount = {
                        (application as GabNoteApp).sync.markSignInPrompted()
                        showAccount = false
                    }
                    androidx.activity.compose.BackHandler(onBack = closeAccount)
                    AccountScreen(onDone = closeAccount)
                } else if (showSettings) {
                    androidx.activity.compose.BackHandler { showSettings = false }
                    SettingsScreen(onBack = { showSettings = false })
                } else if (id == null) {
                    LibraryScreen(
                        vm = libraryVm,
                        onOpen = { openNotebook = it },
                        onAccount = { showAccount = true },
                        onSettings = { showSettings = true },
                        // Etapa 25a: resultado de etiqueta → el cuaderno, en esa zona.
                        onOpenTag = { tag ->
                            editorVm.openAtTag = tag
                            openNotebook = tag.notebookId
                        },
                        // Etapa 25b: hoja encontrada por lo escrito a mano.
                        onOpenPage = { notebook, page, zone ->
                            editorVm.openAtZone = page to zone
                            openNotebook = notebook
                        },
                    )
                } else {
                    EditorScreen(
                        notebookId = id,
                        vm = editorVm,
                        onBack = {
                            editorVm.close()
                            openNotebook = null
                        },
                        // Etapa 28: un enlace a otro cuaderno.
                        onOpenNotebook = { other ->
                            editorVm.close()
                            openNotebook = other
                        },
                    )
                }
            }
        }
    }

    /**
     * Etapa 37: al salir de la app (inicio, recientes, apagar la pantalla) se guarda dónde me
     * quedé enseguida, sin esperar el aviso del proceso, que llega tarde y no llega si la cierran.
     */
    override fun onPause() {
        super.onPause()
        androidx.lifecycle.ViewModelProvider(this)[EditorViewModel::class.java].saveReadingPosition()
    }

    /** Pantalla completa: las barras del sistema aparecen al deslizar desde el borde y se vuelven a ocultar. */
    private fun hideSystemBars() {
        WindowCompat.getInsetsController(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
    }
}

private fun mutableLongStateOrNull() = androidx.compose.runtime.mutableStateOf<Long?>(null)

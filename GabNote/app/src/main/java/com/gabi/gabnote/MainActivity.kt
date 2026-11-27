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
import com.gabi.gabnote.ui.editor.EditorScreen
import com.gabi.gabnote.ui.editor.EditorViewModel
import com.gabi.gabnote.ui.library.LibraryScreen
import com.gabi.gabnote.ui.library.LibraryViewModel
import com.gabi.gabnote.ui.theme.GabNoteTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        hideSystemBars()
        setContent {
            GabNoteTheme {
                // Navegación simple: la lista de cuadernos o un cuaderno abierto.
                var openNotebook by rememberSaveable { mutableLongStateOrNull() }
                val editorVm: EditorViewModel = viewModel()
                val libraryVm: LibraryViewModel = viewModel()
                val id = openNotebook
                if (id == null) {
                    LibraryScreen(vm = libraryVm, onOpen = { openNotebook = it })
                } else {
                    EditorScreen(
                        notebookId = id,
                        vm = editorVm,
                        onBack = {
                            editorVm.close()
                            openNotebook = null
                        },
                    )
                }
            }
        }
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

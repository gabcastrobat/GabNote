package com.gabi.gabnote

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import com.gabi.gabnote.ui.EditorScreen
import com.gabi.gabnote.ui.GabNoteTheme
import com.gabi.gabnote.ui.LibraryScreen
import com.gabi.gabnote.ui.NotesViewModel

class MainActivity : ComponentActivity() {

    private val vm: NotesViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            GabNoteTheme { GabNoteApp(vm) }
        }
    }

    /** Al salir de la app (o apagar la pantalla) se hace el backup automático si hubo cambios. */
    override fun onStop() {
        super.onStop()
        vm.onAppBackground()
    }
}

@Composable
fun GabNoteApp(vm: NotesViewModel) {
    val snackbar = remember { SnackbarHostState() }
    val msg = vm.message
    LaunchedEffect(msg) {
        if (msg != null) {
            snackbar.showSnackbar(msg)
            vm.message = null
        }
    }

    if (vm.openNotebookId == null) {
        LibraryScreen(vm, snackbar)
    } else {
        EditorScreen(vm, snackbar)
    }
}

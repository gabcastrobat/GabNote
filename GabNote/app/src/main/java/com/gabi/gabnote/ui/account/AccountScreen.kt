package com.gabi.gabnote.ui.account

import android.app.Application
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.gabi.gabnote.GabNoteApp
import com.gabi.gabnote.sync.NeonAuth
import com.gabi.gabnote.sync.SyncConfig
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

private val Background = Color(0xFFF4F5F8)
private val Ink = Color(0xFF1F2330)
private val Muted = Color(0xFF6B7180)
private val Accent = Color(0xFF3F51B5)

class AccountViewModel(app: Application) : AndroidViewModel(app) {
    private val sync = (app as GabNoteApp).sync

    val session = sync.session
    val paused = sync.engine.paused
    val bootstrapTotal = sync.engine.bootstrapTotal
    val pending: StateFlow<Int> = sync.engine.outboxCount.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)

    var busy by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)

    fun submit(email: String, password: String, createAccount: Boolean, onDone: () -> Unit) {
        if (busy) return
        if (email.isBlank() || password.isBlank()) {
            error = "Escribe tu correo y tu contraseña."
            return
        }
        busy = true
        error = null
        viewModelScope.launch {
            val result = if (createAccount) sync.auth.signUp(email, password) else sync.auth.signIn(email, password)
            when (result) {
                is NeonAuth.SignInResult.Ok -> {
                    sync.onSignedIn()
                    onDone()
                }
                is NeonAuth.SignInResult.Failed -> error = result.message
            }
            busy = false
        }
    }

    fun skip() = sync.markSignInPrompted()

    fun signOut() = sync.signOut()

    fun setPaused(value: Boolean) = sync.setPaused(value)
}

/**
 * Cuenta de Neon. Sin sesión: correo y contraseña (entrar o crear la cuenta), o seguir en modo
 * local. Con sesión: el correo, lo pendiente por subir y cerrar sesión.
 */
@Composable
fun AccountScreen(onDone: () -> Unit, vm: AccountViewModel = viewModel()) {
    val session by vm.session.collectAsState()
    Box(
        Modifier
            .fillMaxSize()
            .background(Background),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier
                .widthIn(max = 420.dp)
                .fillMaxWidth()
                .padding(32.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text("☁️ Sincronizar", fontSize = 28.sp, fontWeight = FontWeight.Bold, color = Ink)
            val current = session
            if (current == null) SignInForm(vm, onDone) else SignedIn(vm, current.email, onDone)
        }
    }
}

@Composable
private fun SignInForm(vm: AccountViewModel, onDone: () -> Unit) {
    var email by rememberSaveable { mutableStateOf("") }
    var password by rememberSaveable { mutableStateOf("") }
    var create by rememberSaveable { mutableStateOf(false) }
    Text(
        "Inicia sesión para tener tus cuadernos en la tablet y en el celular. " +
            "Sin cuenta, GabNote funciona igual que siempre, solo en este dispositivo.",
        color = Muted, fontSize = 15.sp,
    )
    OutlinedTextField(
        value = email, onValueChange = { email = it }, label = { Text("Correo") }, singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Next),
        modifier = Modifier.fillMaxWidth(),
    )
    OutlinedTextField(
        value = password, onValueChange = { password = it }, label = { Text("Contraseña") }, singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
        modifier = Modifier.fillMaxWidth(),
    )
    vm.error?.let { Text(it, color = Color(0xFFC62828), fontSize = 14.sp) }
    Button(
        onClick = { vm.submit(email, password, create, onDone) },
        enabled = !vm.busy,
        colors = ButtonDefaults.buttonColors(containerColor = Accent),
        modifier = Modifier.fillMaxWidth(),
    ) {
        if (vm.busy) CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.height(18.dp).width(18.dp))
        else Text(if (create) "Crear cuenta" else "Entrar")
    }
    TextButton(onClick = { create = !create; vm.error = null }, modifier = Modifier.fillMaxWidth()) {
        Text(if (create) "Ya tengo cuenta: entrar" else "No tengo cuenta: crearla", color = Accent)
    }
    TextButton(onClick = { vm.skip(); onDone() }, modifier = Modifier.fillMaxWidth()) {
        Text("Ahora no (usar solo en este dispositivo)", color = Muted)
    }
}

@Composable
private fun SignedIn(vm: AccountViewModel, email: String, onDone: () -> Unit) {
    val pending by vm.pending.collectAsState()
    Text("Sesión iniciada como", color = Muted, fontSize = 15.sp)
    Text(email, color = Ink, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
    Text(
        if (pending == 0) "Todo está subido." else "Pendiente por subir: $pending",
        color = Muted, fontSize = 15.sp,
    )
    Button(onClick = onDone, colors = ButtonDefaults.buttonColors(containerColor = Accent), modifier = Modifier.fillMaxWidth()) {
        Text("Volver a los cuadernos")
    }
    TextButton(onClick = { vm.signOut() }, modifier = Modifier.fillMaxWidth()) {
        Text("Cerrar sesión (los cuadernos se quedan en este dispositivo)", color = Color(0xFFC62828))
    }
}

/** Botón chico de la biblioteca: abre la cuenta. Solo si hay nube configurada. */
@Composable
fun AccountButton(onClick: () -> Unit, vm: AccountViewModel = viewModel()) {
    if (!SyncConfig.enabled) return
    val session by vm.session.collectAsState()
    TextButton(onClick = onClick) {
        Text(if (session == null) "☁️ Iniciar sesión" else "☁️ Cuenta", color = Accent, fontSize = 15.sp)
    }
}

/** Carga inicial: barra de progreso con pausar y reanudar. Solo se ve mientras sube. */
@Composable
fun InitialUploadCard(vm: AccountViewModel = viewModel()) {
    val total by vm.bootstrapTotal.collectAsState()
    if (total <= 0) return
    val pending by vm.pending.collectAsState()
    val paused by vm.paused.collectAsState()
    val done = (total - pending).coerceIn(0, total)
    Column(
        Modifier
            .padding(horizontal = 32.dp, vertical = 4.dp)
            .widthIn(max = 560.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(Color.White)
            .padding(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    if (paused) "Subida en pausa" else "Subiendo tus cuadernos a la nube…",
                    color = Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                )
                Text("$done de $total", color = Muted, fontSize = 13.sp)
            }
            Spacer(Modifier.width(12.dp))
            TextButton(onClick = { vm.setPaused(!paused) }) {
                Text(if (paused) "Reanudar" else "Pausar", color = Accent)
            }
        }
        LinearProgressIndicator(
            progress = { if (total == 0) 0f else done.toFloat() / total },
            color = Accent,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 8.dp),
        )
    }
}

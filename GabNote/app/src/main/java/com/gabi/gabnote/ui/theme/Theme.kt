package com.gabi.gabnote.ui.theme

import android.content.Context
import android.content.res.Configuration
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext

/**
 * Etapa 34: colores de la interfaz (biblioteca, barras, paneles y diálogos), en claro y oscuro.
 * La hoja no entra aquí: su fondo y la tinta los decide la "Hoja oscura" (etapa 38), aparte.
 */
@Immutable
data class UiColors(
    val isDark: Boolean,
    /** Fondo de pantallas completas: biblioteca, ajustes, cuenta. */
    val background: Color,
    /** Barras, tarjetas, menús y paneles. */
    val surface: Color,
    val ink: Color,
    val muted: Color,
    /** Gris más suave: iconos de la barra, asas. */
    val faint: Color,
    val accent: Color,
    /** Fila o botón sin elegir dentro de un panel. */
    val tile: Color,
    /** Fila u opción elegida. */
    val selected: Color,
    /** Herramienta activa en la barra. */
    val active: Color,
    /** Degradado suave arriba del panel de grosor. */
    val tint: Color,
    /** Bordes de opciones y tarjetas. */
    val line: Color,
    /** Separadores y bordes finos. */
    val divider: Color,
    /** Fondo de zonas vacías: material al lado, miniaturas que cargan. */
    val pane: Color,
    /** Borde fino de los círculos de color: se ve sobre el fondo, sea claro u oscuro. */
    val swatchEdge: Color,
    val danger: Color,
    val success: Color,
)

val LightUi = UiColors(
    isDark = false,
    background = Color(0xFFF4F5F8),
    surface = Color.White,
    ink = Color(0xFF1F2330),
    muted = Color(0xFF6B7180),
    faint = Color(0xFF8A8F9C),
    accent = Color(0xFF3F51B5),
    tile = Color(0xFFF1F3F7),
    selected = Color(0xFFE6E9F7),
    active = Color(0xFFDDE3FA),
    tint = Color(0xFFEEF1FC),
    line = Color(0xFFC5CAD6),
    divider = Color(0xFFD9DCE4),
    pane = Color(0xFFE9EBF0),
    swatchEdge = Color(0x22000000),
    danger = Color(0xFFC62828),
    success = Color(0xFF2E7D32),
)

val DarkUi = UiColors(
    isDark = true,
    background = Color(0xFF121317),
    surface = Color(0xFF1E2027),
    ink = Color(0xFFE6E8EE),
    muted = Color(0xFF9EA4B2),
    faint = Color(0xFF858B99),
    accent = Color(0xFFA4AEF0),
    tile = Color(0xFF292C35),
    selected = Color(0xFF30365A),
    active = Color(0xFF363E66),
    tint = Color(0xFF262A3B),
    line = Color(0xFF4A4F5C),
    divider = Color(0xFF3A3E49),
    pane = Color(0xFF17181D),
    swatchEdge = Color(0x55FFFFFF),
    danger = Color(0xFFF28B82),
    success = Color(0xFF81C995),
)

private val LightScheme = lightColorScheme(
    primary = LightUi.accent,
    inversePrimary = Color(0xFFB8C4FF),
    background = Color.White,
    surface = Color.White,
)

private val DarkScheme = darkColorScheme(
    primary = DarkUi.accent,
    inversePrimary = LightUi.accent,
    onPrimary = Color(0xFF151A3D),
    background = DarkUi.background,
    onBackground = DarkUi.ink,
    surface = DarkUi.surface,
    onSurface = DarkUi.ink,
    onSurfaceVariant = DarkUi.muted,
    surfaceContainerLowest = DarkUi.background,
    surfaceContainerLow = DarkUi.surface,
    surfaceContainer = DarkUi.surface,
    surfaceContainerHigh = Color(0xFF252831),
    surfaceContainerHighest = DarkUi.tile,
    outline = DarkUi.line,
    outlineVariant = DarkUi.divider,
    error = DarkUi.danger,
)

private val LocalUi = staticCompositionLocalOf { LightUi }

/** Colores de la interfaz para el tema en uso. */
val Ui: UiColors
    @Composable @ReadOnlyComposable get() = LocalUi.current

/** Ajuste de la etapa 34: claro, oscuro o seguir al sistema. Solo en este dispositivo. */
enum class ThemeMode(val label: String) { LIGHT("Claro"), DARK("Oscuro"), SYSTEM("Igual que el sistema") }

object ThemeSettings {
    private const val PREFS = "gabnote"
    private const val KEY = "ui_theme"

    private val state = mutableStateOf<ThemeMode?>(null)

    fun mode(context: Context): ThemeMode {
        state.value?.let { return it }
        val saved = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null)
        val mode = ThemeMode.entries.firstOrNull { it.name == saved } ?: ThemeMode.SYSTEM
        state.value = mode
        return mode
    }

    fun set(context: Context, mode: ThemeMode) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, mode.name).apply()
        state.value = mode
    }

    /** Fuera de Compose (fondo de la ventana al arrancar): ¿la interfaz va oscura? */
    fun isDark(context: Context): Boolean = when (mode(context)) {
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
        ThemeMode.SYSTEM -> (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
    }

    /** Fondo de la ventana para el tema: así no hay destello blanco al abrir en oscuro. */
    fun windowBackground(context: Context): Int = (if (isDark(context)) DarkUi.background else LightUi.surface).toArgb()
}

@Composable
fun GabNoteTheme(content: @Composable () -> Unit) {
    val system = isSystemInDarkTheme()
    val dark = when (ThemeSettings.mode(LocalContext.current)) {
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
        ThemeMode.SYSTEM -> system
    }
    CompositionLocalProvider(LocalUi provides if (dark) DarkUi else LightUi) {
        MaterialTheme(colorScheme = if (dark) DarkScheme else LightScheme, content = content)
    }
}

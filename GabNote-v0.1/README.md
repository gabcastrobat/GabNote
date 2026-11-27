# GabNote ✒️

App de notas a mano para tablet Android. Hecha a la medida, sin pagos ni suscripciones.

## Qué hace (v0.1)

- **Cuadernos por materia**, con color de portada y varias páginas
- **Lienzo para stylus**: pluma con presión, resaltador, borrador de trazos completos, 6 colores y 3 grosores
- **Atajos del lápiz**: la goma de atrás del lápiz o el botón del S Pen borran sin cambiar de herramienta
- **Modo "Solo lápiz"**: apoyas la mano y no raya
- **Plantillas**: en blanco, rayada, cuadrícula, puntos
- **Deshacer/Rehacer** (hasta 100 pasos por página)
- **Autoguardado** después de cada trazo, con escritura atómica (si la app se cierra a mitad, no se corrompe nada)
- **Backup**: exportar/importar .zip; el backup automático guarda una copia diaria en la carpeta que elijas y conserva las últimas 7
- **Exportar cuaderno a PDF** (A4, vectorial)

## Cómo instalarla en tu tablet

1. Instala **Android Studio** en tu PC (en Linux Mint sirve el .tar.gz oficial o Flatpak).
2. `File > Open` → elige la carpeta `GabNote`. Espera a que termine el *Gradle sync* (la primera vez descarga cosas y tarda).
   - Si Android Studio te ofrece actualizar AGP/Gradle, puedes aceptar.
3. En la tablet: `Ajustes > Acerca de > toca 7 veces "Número de compilación"` → se activan las *Opciones de desarrollador* → activa **Depuración USB**.
4. Conecta la tablet por USB, acepta el aviso en la tablet y dale **Run ▶** en Android Studio.

**Sin cable:** `Build > Build App Bundle(s)/APK(s) > Build APK(s)`. El APK queda en
`app/build/outputs/apk/debug/app-debug.apk`. Pásalo a la tablet e instálalo (te pedirá permitir "fuentes desconocidas").

## Estructura

```
app/src/main/java/com/gabi/gabnote/
├── MainActivity.kt          ← arranque + navegación (biblioteca ↔ editor)
├── model/Models.kt          ← Notebook, Page, Stroke, Tool, Template
├── data/
│   ├── Json.kt              ← convertir a/desde JSON
│   └── NoteRepository.kt    ← archivos, escritura atómica, backup .zip
├── render/
│   ├── PageRenderer.kt      ← dibuja plantillas y trazos (pantalla y PDF)
│   └── PdfExporter.kt
└── ui/
    ├── NotesViewModel.kt    ← todo el estado y la lógica
    ├── PageCanvas.kt        ← el lienzo: toques, presión, caché en bitmap
    ├── LibraryScreen.kt     ← pantalla de cuadernos
    ├── EditorScreen.kt      ← pantalla de escritura + barra de herramientas
    ├── Components.kt, Palette.kt, Theme.kt
```

## Dónde se guardan tus notas

`/data/data/com.gabi.gabnote/files/data/` (privado de la app). Si desinstalas la app se borra,
por eso **activa el backup automático** apenas la abras.

## Ideas para las siguientes versiones

- Zoom y desplazamiento con dos dedos
- Lazo para seleccionar y mover trazos
- Importar PDF y escribir encima
- Borrador parcial (que corte el trazo en vez de borrarlo completo)
- Migrar el lienzo a la librería oficial `androidx.ink` para aún menos latencia
- Grabar audio de la clase y vincularlo a la página

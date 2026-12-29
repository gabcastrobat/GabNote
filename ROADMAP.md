# GabNote — hoja de ruta

Cada etapa se marca como hecha (`[x]`) cuando Gabi la confirma en la tablet.

Las etapas con "a" y "b" son una función partida en dos: son dos entregas separadas.

## Hechas o en curso (rama `sync`)

Las etapas 1–14 se hicieron antes de este archivo.

- [x] **15 Base para sincronizar** — Outbox, lápidas y uid en la base local, sin nube todavía.
- [x] **16 Backend y subida** — Proyecto en Neon, inicio de sesión desde la app y subida de cambios.
- [x] **17 Archivos** — Subida de fotos, stickers y PDF, descarga perezosa y limpieza segura.
- [x] **18 Bajada y conflictos** — Bajar cambios de otros dispositivos y resolver conflictos.
- [x] **19 Versión para celular** — Modo dedo, barra compacta y biblioteca de una columna para pantallas pequeñas (arreglos del celular el 2026-12-10).
- [x] **20a Panel de hojas** — Panel lateral con miniaturas de todas las hojas del cuaderno para verlas y saltar entre ellas.
- [x] **20b Acciones de hojas** — Agregar, duplicar, borrar y reordenar hojas desde el panel.

## Pendientes

- [x] **21 Backup** — Exportar e importar una copia completa de los cuadernos a un archivo local.
- [x] **22 Cuadro de texto** — Escribir texto con teclado en un cuadro que se mueve y cambia de tamaño en la hoja.
- [x] **23 Copiar y pegar entre hojas** — Copiar elementos seleccionados y pegarlos en otra hoja u otro cuaderno.
- [x] **24 Carpetas en la biblioteca** — Agrupar cuadernos en carpetas dentro de la biblioteca.
- [x] **25a Búsqueda por título** — Buscar cuadernos y hojas por su nombre.
- [x] **25b Búsqueda en letra a mano** — Buscar palabras dentro de lo escrito a mano usando el reconocimiento sin internet.
- [x] **26 Plantillas propias** — Crear y guardar plantillas de hoja personalizadas a partir de una imagen o PDF.
- [x] **27 Hoja que se alarga** — Hoja sin final fijo que crece hacia abajo mientras se escribe.
- [x] **28 Hipervínculos** — Enlaces dentro de la hoja hacia otra hoja, otro cuaderno o una página web.
- [x] **29a Capas** — Varias capas por hoja que se pueden mostrar, ocultar y bloquear.
- [x] **29b Mover entre capas** — Pasar elementos seleccionados de una capa a otra.
- [x] **30a Grabar audio** — Grabar audio desde el cuaderno y reproducirlo después.
- [x] **30b Trazos sincronizados con audio** — Al tocar un trazo, reproducir el audio desde el momento en que se escribió.
- [x] **31 Exportar PNG y compartir** — Exportar una hoja como imagen PNG y compartirla con otras apps.
- [x] **32 Material al lado** — Ver un PDF u otra hoja en pantalla dividida mientras se escribe.
- [x] **33 Resumen de audio con IA** — Generar un resumen escrito de una grabación de audio.
- [x] **34 Modo oscuro** — Tema oscuro para la interfaz y opción de hoja oscura (la hoja oscura llegó en la 38).
- [x] **35 Modo presentación** — Mostrar las hojas a pantalla completa, sin barras, para presentar.
- [x] **36 Arreglos de la revisión** — Grosor estable al girar, zoom que no se reinicia, trazos que no se pierden al cambiar de hoja, palma que no pasa de hoja, sin hojas en blanco por accidente y dibujo más liviano.
- [x] **37 Dónde me quedé** — Al volver a un cuaderno (o a un material al lado) se abre en la misma hoja, con el mismo zoom y desplazamiento.
- [x] **38 Auditoría** — Congelamientos y gestos (zoom y desplazamiento), portadas propias, hoja oscura y 5 colores rápidos junto a las plumas.

## Pendientes (auditoría de diciembre de 2026)

En el orden recomendado: primero lo que pierde trabajo o se siente lento, después funciones.

- [x] **39 Cambiar de hoja a mitad de un gesto** — Borrar con el lápiz mientras se cambia de hoja ya no deja la hoja vieja trabada (lo borrado se guarda y lo nuevo no desaparece).
- [x] **40 Pasar de hoja al instante** — Precargar la hoja anterior y la siguiente para no ver la hoja en blanco mientras carga.
- [x] **41 Aviso si no se pudo guardar** — Si guardar un cambio falla (disco lleno, error de la base), avisar en el editor en vez de perderlo en silencio.
- [x] **42 Borrador rápido en hojas llenas** — Índice por zonas para el borrador, el lazo y el toque sobre trazos con audio. Medir antes.
- [x] **43a PDF buscable** — Capa de texto invisible con lo reconocido de la letra a mano, para buscar con Ctrl+F en el PDF exportado.
- [x] **43b PDF con tinta vectorial** — Los trazos salen como líneas y no como imagen: archivos más livianos y nítidos con zoom.
- [x] **44 Sincronización más limpia** — Purgar lápidas viejas ya subidas.
- [ ] **44b Conservar el uid** — Al mover, deshacer o rehacer, el elemento conserva su uid (toca el backend: migración del servidor).
- [x] **45 Palma por tamaño del toque** — Ignorar contactos enormes (la palma) aunque el lápiz no esté cerca.
- [x] **46 Más zoom** — Subir el zoom máximo de 4x a 6–8x.
- [x] **47 Curva de presión** — Ajuste suave, normal o firme para la presión del lápiz.
- [x] **48 Backup más liviano** — Opción de backup sin audios, o copiar los archivos grandes una sola vez.
- [x] **49 Arranque más rápido** — Baseline Profile y R8 en el release.
- [ ] **50 Texto para SyntaxStudy** — Subir a la nube el texto ya leído de cada hoja para estudiar los cuadernos en SyntaxStudy (flashcards, Feynman, quiz).

## Detalle de cada etapa

Viene del plan de Gabi (etapas 17–33), con la numeración de este archivo. Equivalencias con el
plan original: 17 → 21, 18 → 22, 19 → 23, 20 → 24, 21a/b → 25a/b, 22 → 26, 23 → 27, 24 → 28,
25a/b → 29a/b, 26a/b → 30a/b, 27 → 31, 28 → 32, 31 → 33, 32 → 34, 33 → 35. La 29 del plan
(celular) quedó dentro de la 19, y la 30a/30b (sincronización) ya se hizo en las etapas 15–18.

### 21 — Backup y restaurar (la v0.1 lo tenía; la versión con Room no)
- Exportar: un .zip con la base de datos (haz checkpoint del WAL antes), y las carpetas de
  fotos, PDF, etiquetas y miniaturas. Lo guardo donde elija con el selector de archivos.
- Restaurar: desde un .zip, con aviso de que reemplaza todo. Revisa que la versión del
  esquema sea compatible; si es vieja, corre las migraciones.
- Automático: una vez al día con WorkManager en una carpeta que elijo. Guarda los últimos 7.
- Pantalla de ajustes con: último backup, botón "Hacer backup ahora", restaurar, carpeta.
- Prueba: hago backup, borro un cuaderno, restauro y vuelve completo con sus fotos.

### 22 — Cuadro de texto con teclado
- Herramienta "Texto" en la barra. Toco con el lápiz y aparece una caja con el teclado.
- La caja tiene ancho ajustable y crece de alto sola al escribir o al subir la letra.
- Opciones: tamaño, color (el selector que ya existe), negrita, fuente (sistema, Caveat,
  Patrick Hand).
- Doble toque con el lápiz sobre una caja la vuelve a editar. El lazo la mueve y escala.
- Guárdala como ElementType.TEXT. Si hace falta cambiar text_data, haz la migración sin
  romper los textos de "letra bonita" que ya existen.
- En el PDF exportado debe salir como texto real, no como imagen.

### 23 — Copiar y pegar entre hojas
- "Copiar" del lazo guarda la selección en un portapapeles interno (no la duplica en la hoja).
- Botón "Pegar" en la barra cuando hay algo copiado. Pega en la hoja actual, en otra hoja o
  en otro cuaderno, centrado en la vista. Lo pegado queda seleccionado para moverlo.
- Si el portapapeles del sistema tiene texto, "Pegar" crea un cuadro de texto (Etapa 22).
  Si tiene una imagen, la inserta como foto.
- Pegar es una sola acción de deshacer.
- El duplicado actual del lazo (copiar en la misma hoja) sigue funcionando igual.

### 24 — Carpetas en la biblioteca
- Carpetas de un solo nivel (por materia), con nombre y color. Tabla folder y
  notebook.folderId con migración.
- Mover un cuaderno a una carpeta desde su menú. Los cuadernos sin carpeta quedan en la raíz.
- Favoritos (estrella) arriba de todo.
- Ordenar por: última edición, nombre, creación. Recuerda la elección.
- Borrar una carpeta pregunta si mover sus cuadernos a la raíz o borrarlos.

### 25a — Búsqueda por título
- Barra de búsqueda en la biblioteca: busca en nombres de cuadernos, carpetas y etiquetas,
  sin importar tildes ni mayúsculas.
- Resultado de etiqueta: abre el cuaderno en esa zona (usa goToTag).
- Filtra mientras escribo, sin botón de buscar.
- No hagas aquí la búsqueda en letra a mano (es la 25b).

### 25b — Búsqueda en letra a mano
- Indexa cada hoja con ML Kit Digital Ink (es) en segundo plano y guarda el texto en una
  tabla FTS4 de Room (pageId, texto, updatedAt).
- Reindexa solo hojas cuyo updatedAt cambió, y solo con la app inactiva o cargando, para
  no trabar la escritura en el Helio G88.
- La búsqueda de la 25a ahora también muestra hojas: miniatura, cuaderno y fragmento.
- Al abrir un resultado, marca un momento la zona donde está la palabra.
- Si el modelo de español no está descargado, ofrécelo (ya existe downloadModel).
- Dime cuánto tarda en indexar un cuaderno de 50 hojas.

### 26 — Plantillas propias
- En el selector de formato, además de los 6 que existen, un botón "Importar plantilla":
  elijo una imagen o un PDF (cada página es una plantilla). Se copia a filesDir/templates.
- Tabla template (id, nombre, archivo, ancho y alto). page.templateId guarda "img:<id>" y
  PageTemplate.fromId sigue devolviendo BLANK si no la encuentra.
- La plantilla se ajusta al tamaño de la hoja sin deformarse y sale en el PDF exportado.
- Renombrar y borrar plantillas. Si una hoja usa una plantilla borrada, queda blanca.
- Al crear un cuaderno puedo elegir una plantilla propia para todas sus hojas.

### 27 — Hoja que se alarga
- Opción por cuaderno: "Hojas normales" o "Hoja continua".
- En hoja continua, cuando escribo a menos de 1/4 del borde de abajo, la hoja crece media
  altura más (actualiza page.heightPt). El dedo desplaza en vertical.
- En este modo deslizar no cambia de hoja; para hoja nueva hay un botón.
- El fondo (rayado, cuadrícula, etc.) se repite hasta el nuevo alto.
- Al exportar, la hoja larga se parte en páginas del tamaño normal.
- Cuida el rendimiento: dibuja solo lo que está en pantalla.

### 28 — Hipervínculos
- En el menú del lazo, "Enlazar": a otra hoja de este cuaderno, a otro cuaderno o a una URL.
- Tabla link (pageId, caja, tipo, destino). La zona se ve con un subrayado suave y un ícono.
- Tocar el enlace con el dedo lo abre. Mantener presionado: editar o quitar.
- Si al exportar a PDF no se pueden incluir enlaces con PdfDocument, dímelo y propón
  alternativa antes de cambiar de librería.

### 29a — Capas
- Tabla layer (pageId, nombre, orden, visible, bloqueada). element.layerId con migración:
  todo lo que existe pasa a la capa "Principal".
- Panel de capas: agregar, renombrar, ocultar, bloquear, reordenar y borrar (con aviso).
- Se dibuja en la capa activa. Lo de una capa bloqueada no se borra ni se selecciona.
- El fondo de PDF y la plantilla quedan debajo de todas las capas.
- El resaltador sigue debajo de la tinta, pero dentro de su capa.
- Mover cosas de una capa a otra es la 29b.

### 29b — Mover entre capas
- En el menú del lazo, "Mover a capa" con la lista de capas. Es una sola acción de deshacer.
- Al exportar PDF, pregunta si incluir las capas ocultas (como hoy se hace con las cintas).

### 30a — Grabar audio
- Botón de grabar en el editor. Pide el permiso de micrófono la primera vez.
- Graba en AAC con un servicio en primer plano, para que no se corte al apagar la pantalla
  ni al cambiar de hoja. Máximo 120 min por grabación.
- Tabla recording (notebookId, archivo, duración, fecha). Las grabaciones entran al backup.
- Lista de grabaciones del cuaderno con reproducir, pausar, adelantar 10 s, velocidad y borrar.

### 30b — Trazos sincronizados con el audio
- Mientras se graba, guarda en cada trazo el segundo de la grabación en que se hizo.
- Al reproducir, los trazos se van resaltando cuando "suenan".
- Con el reproductor abierto, tocar un trazo con el dedo salta a ese momento del audio.

### 31 — Exportar PNG y compartir
- Exportar la hoja actual como PNG, a 2x de resolución.
- Exportar a PDF un rango de hojas (desde–hasta), no solo el cuaderno entero.
- Botón "Compartir" que manda el archivo con la hoja de compartir de Android (el
  FileProvider ya existe).
- El diálogo de exportar deja elegir: formato, rango, con o sin cintas.

### 32 — Material al lado
- En el editor, botón "Abrir al lado": un panel a la derecha con un PDF o con otro cuaderno,
  solo para leer. El divisor se arrastra para cambiar el ancho.
- En el panel el dedo pasa páginas y hace zoom. El lápiz sigue escribiendo en mi hoja.
- Revisa que GabNote funcione bien en pantalla dividida de Android y con un video de
  YouTube en picture-in-picture encima.

### 33 — Resumen de audio con IA (opcional)
- Antes de programar, propón cómo transcribir y resumir las grabaciones de la Etapa 30a: qué
  se puede hacer en la tablet sin internet y qué necesita una API, con el costo por hora de
  audio de cada opción. No quiero pagar suscripción. Espera a que elija.
- Después: botón "Resumir" en cada grabación, el resumen se guarda junto a ella y lo puedo
  pegar en la hoja como cuadro de texto (Etapa 22).
- La clave de la API va en ajustes, nunca en el código ni en el repo.
- Elegida la opción A (Gemini Flash-Lite, pago por uso). Hecho: "✨ Resumir con IA" debajo de cada
  grabación del panel 🎙️. ai/GeminiSummarizer.kt sube el .m4a con la Files API (resumable), espera
  a que quede ACTIVE, pide el resumen con generateContent (modelo `gemini-3.5-flash-lite`) y borra el
  archivo de Google. Resumen en texto simple: título, "Puntos clave:" y "Pendientes:" con viñetas "• ".
- El resumen se guarda en filesDir/summaries/<uid de la grabación>.txt: solo en este dispositivo (no se
  sincroniza), entra en el backup y se borra con la grabación. "📝 Resumen" lo abre con Pegar en la
  hoja (cuadro de texto de la Etapa 22), Copiar y Rehacer.
- Ajustes → Resumen con IA: pegar, guardar o borrar la clave (prefs "gabnote_secret", excluida de la
  copia de Android en res/xml/data_extraction_rules.xml y del backup de GabNote).
- Si la grabación solo está en la nube, primero se baja (WiFi) y hay que volver a tocar Resumir. Salir
  del cuaderno a mitad de un resumen lo cancela.

### 34 — Modo oscuro
- Ajuste: claro, oscuro o seguir al sistema. Aplica a biblioteca, barras y paneles.
- Opción aparte "Hoja oscura": fondo de hoja oscuro y la tinta negra se ve blanca.
  Es solo de pantalla: lo guardado y el PDF exportado no cambian.
- Hecho (la hoja oscura ya venía de la 38): Ajustes → Apariencia con Claro, Oscuro e "Igual que el
  sistema" (de fábrica). Se guarda en este dispositivo (prefs "gabnote", clave ui_theme); no se
  sincroniza. Los colores de la interfaz salen de ui/theme/Theme.kt (UiColors: LightUi y DarkUi, con
  `Ui.ink`, `Ui.surface`…); ningún panel tiene colores fijos propios.
- Queda claro a propósito: la hoja, las miniaturas de hojas y de plantillas, la muestra de trazo del
  panel de grosor y la etiqueta de la portada (todo eso es papel).
- Con la interfaz oscura y la hoja blanca, el escritorio alrededor de la hoja es gris oscuro.
- uiMode va en configChanges: al cambiar el sistema a oscuro, el tema cambia sin recrear la actividad.
  El primer cuadro sale oscuro con el sistema en oscuro (values-night) o con "Oscuro" elegido.

### 35 — Modo presentación
- Botón que oculta barras y paneles y deja solo la hoja, el láser y pasar hoja.
- Si detecta que estoy proyectando la pantalla (DisplayManager), ofrece activarlo.
- Salgo con un toque en una esquina o con el botón atrás.
- Hecho: botón 📽️ en la barra (en el celular, dentro de 🧰). Al entrar se cierran los paneles, se
  esconden las barras, las píldoras de abajo, la regla, la lupa y el material al lado (sigue abierto al
  salir); la hoja vuelve al zoom de ajuste, la herramienta pasa a láser y la pantalla no se apaga.
  Pasar de hoja: deslizar con un dedo, como siempre. Al salir vuelve la herramienta de antes.
- Salida: esquina de arriba a la derecha (muestra "✕ Salir" 3 s y luego queda invisible pero activa)
  o Atrás. No se guarda: al reabrir el cuaderno se está editando.
- Pantalla externa: si aparece una pantalla que no es la de la tablet (DisplayManager, sin las
  privadas), pregunta una vez por pantalla si activar el modo presentación.

### 36 — Arreglos de la revisión (pedido de Gabi tras la etapa 32)
- Grosor: los mm se pasan a la hoja con una escala fija del equipo (el lado largo de la
  pantalla), no con el ancho de la vista. Antes el mismo grosor guardaba trazos 1.6 veces más
  gruesos en vertical o con el material al lado abierto.
- Girar la tablet o mover el divisor del material al lado conserva el zoom y lo que se veía.
- Lo que se escribe mientras carga una hoja ya no se pierde: entra en esa hoja al llegar.
- Palma: un "dedo" que toca hasta 400 ms después de que el lápiz se levantó o se alejó no hace
  nada (PALM_GUARD_MS).
- Las hojas creadas al deslizar más allá de la última se quitan al salir si siguen en blanco
  (sin elementos, enlaces ni etiquetas).
- Abrir dos cuadernos seguidos ya no mezcla sus hojas.
- Dibujo: la hoja se graba en un RenderNode; el círculo del borrador y la lupa ya no la vuelven a
  dibujar entera, y un trazo nuevo que queda encima de todo se agrega sin redibujarla.
- Queda igual (es diseño, no bug): mover elementos los borra y los vuelve a crear en la
  sincronización, porque los elementos son inmutables desde la etapa 15. Cambiarlo es una
  etapa aparte (toca el backend).

### 37 — Dónde me quedé
- Al salir del cuaderno, al abrir otro o al pasar la app a segundo plano se guarda la hoja, el
  zoom (relativo al de ajuste) y el punto de arriba a la izquierda. Solo en este dispositivo
  (SharedPreferences "reading_positions"): no se sincroniza ni cambia la última edición.
- Al abrir, mandan la etiqueta, el enlace o el resultado de búsqueda; si no hay, donde me quedé.
- Si la hoja se borró, abre la que quedó en su lugar, arriba.
- El material al lado recuerda la página de cada PDF o cuaderno.
- Arreglo tras la primera prueba: la posición se guarda también al cambiar de hoja, al terminar
  de mover o hacer zoom (medio segundo después) y en onPause de la actividad, así no se pierde
  si la app se cierra desde recientes. Y abrir de nuevo un PDF que ya tiene cuaderno abre ese
  cuaderno (antes creaba otro, que empezaba en la página 1).
- Para revisar: `adb logcat -s GabNote` muestra "Dónde me quedé: …" al guardar y al abrir.

### 38 — Auditoría (pedido de Gabi tras la etapa 37)
- Congelamientos:
  - Hover pegado: si Android no mandaba HOVER_EXIT (el lápiz se iba por encima de la barra o salía
    de alcance de golpe), el lienzo creía que el lápiz seguía cerca y los dedos no hacían nada
    (ni desplazar, ni zoom, ni pasar de hoja) hasta volver a acercar el lápiz. Ahora el hover vence
    al segundo sin eventos (InputRouter.HOVER_STALE_MS).
  - Índice de letra a mano: con la tablet cargando (por ejemplo, por USB) leía hojas con ML Kit
    mientras se escribía. Ahora, con la app a la vista, espera 20 s sin tocar el lienzo
    (HandwritingIndex.IDLE_BEFORE_INDEX_MS) y, si se interrumpe, WorkManager reintenta después.
  - Mover una selección ya no vuelve a grabar la hoja entera en cada movimiento: se graba una vez
    sin lo seleccionado y la selección se dibuja encima.
  - Fotos y stickers: un solo hilo de carga para toda la app (antes uno por lienzo, que no se
    cerraba) y una imagen dañada ya no se reintenta en cada cuadro.
  - "Dónde me quedé" ya no lanza una corrutina por cada evento del dedo.
- Gestos:
  - En el zoom de ajuste, un dedo en vertical desplaza la hoja (antes solo pasaba de hoja y en
    horizontal no se podía bajar). En horizontal sigue pasando de hoja.
  - Al soltar un dedo del pellizco, el otro sigue desplazando (antes quedaba muerto). Un tercer
    dedo ya no corta el pellizco.
  - Inercia al soltar un desplazamiento rápido; cualquier toque la frena.
- Portadas propias: en el menú del cuaderno, "Cambiar portada…" (galería) y "Volver a la portada
  de color". Se guardan en filesDir/covers/<uid>.webp (3:4, recortada al centro). Entran al
  backup pero no se suben a la nube: son de este dispositivo.
- Hoja oscura (🌙 en la barra): papel carbón y todas las plantillas (rayada, cuadriculada,
  punteada, Cornell, pentagrama y las propias) con líneas suaves. La tinta que casi no se ve sobre
  el carbón (negro, gris, azul marino) se ve clara. Solo pantalla: lo guardado, el PDF y el PNG
  exportados no cambian. Las páginas de un PDF siguen blancas.
- Colores rápidos: 5 colores justo después de 🎨 (negro, azul, rojo, verde, naranja). Un toque los
  elige (y, desde el borrador o el lazo, vuelve a la pluma); mantener presionado guarda ahí el
  color actual.

## Auditoría de diciembre de 2026 (etapas 39–49)

Salen de una revisión completa del código. Las rutas son desde `GabNote/app/src/main/java/com/gabi/gabnote/`.
Aparte, sin etapa propia: NoteCanvasView (2100 líneas) y EditorViewModel (1764) conviene partirlos
en piezas (tinta, selección, vista) la próxima vez que se toquen esas zonas.

### 39 — Cambiar de hoja a mitad de un gesto
- El problema: borrar con el lápiz y, con la otra mano, tocar una miniatura del panel de hojas (o
  cualquier botón que cambie de hoja) dejaba la hoja vieja "a mitad de un borrado" para siempre.
  Lo borrado no se guardaba; al volver a esa hoja, lo que se escribía se guardaba pero desaparecía
  de la pantalla hasta reabrir el cuaderno. Lo mismo con cualquier cambio que llegara durante un
  borrado (por ejemplo, insertar una foto desde la barra).
- Hecho: al cambiar de hoja con el lápiz apoyado, el gesto se cierra en la hoja donde empezó
  (canvas/NoteCanvasView.kt, closeGestureForPageChange):
  - Lo borrado se guarda en ella, como si se hubiera levantado el lápiz.
  - La autoforma en espera deja el trazo a mano tal como se dibujó.
  - Lazo, mover una selección, formas, cintas, etiquetas, recortes y cuadros de texto nuevos se
    anulan: no saltan a la otra hoja. El resto del gesto, hasta levantar el lápiz, no hace nada.
  - El trazo de tinta en curso sigue como en la etapa 36.
- canvas/PageDocument.kt: solo el fin del borrado cuenta como "ya aplicado"; cualquier otro cambio
  se ve siempre. Prueba de JVM: PageDocumentGestureTest.

### 40 — Pasar de hoja al instante
- Hoy showPage deja la hoja en null mientras la lee de la base (ui/editor/EditorViewModel.kt) y se
  ve un instante en blanco.
- Al mostrar una hoja, cargar en segundo plano la anterior y la siguiente en el caché `loaded`
  (que ya guarda 6). Sin trabar la escritura: con prioridad baja y cancelable.
- Hecho (ui/editor/EditorViewModel.kt):
  - Al mostrar una hoja, 0,3 s después (PRELOAD_DELAY_MS) se leen la siguiente y luego la
    anterior, de a una. La lectura pasa por la misma cola que el guardado y los trazos se arman en
    otro hilo.
  - Una sola lectura por hoja (loadDocument): si se pasa a una hoja que se está precargando, se
    espera esa misma lectura en vez de empezar otra. Pasar rápido varias hojas no corta lo que ya
    se estaba leyendo: queda en memoria.
  - En memoria quedan 8 hojas (MAX_LOADED_PAGES: 6 visitadas + 2 vecinas), para que precargar no
    eche una hoja con su deshacer.
  - Al abrir otro cuaderno o salir, se cortan las lecturas en curso (cancelLoads).

### 41 — Aviso si no se pudo guardar
- La cola de escritura de NoteRepository atrapa los errores y solo los escribe en el log.
- Mandar el error al editor: "⚠️ No se pudo guardar el último cambio" (una vez, no por cada trazo).
- Hecho:
  - data/repository/NoteRepository.kt: lo que falla en la cola de escritura sale por `saveFailures`
    (además del log). Lecturas y operaciones que se esperan ya le llegaban a quien las pidió.
  - data/repository/SaveFailures.kt: el texto ("⚠️ No se pudo guardar el último cambio", o "…: la
    tablet está sin espacio" si es por espacio) y como mucho un aviso cada 30 s
    (NOTICE_INTERVAL_MS). Textos cortos: los avisos de texto de Android se cortan en dos líneas.
  - El editor lo muestra como aviso largo (Toast LENGTH_LONG). Lo que falle con el editor cerrado
    (por ejemplo, renombrar desde la biblioteca) solo queda en el log.
  - No se reintenta guardar: eso sería otra etapa. Prueba de JVM: SaveFailuresTest.

### 42 — Borrador rápido en hojas llenas
- Por cada muestra del lápiz, el borrador filtra toda la hoja (editableInks), revisa todos los
  trazos y vuelve a grabar la hoja entera.
- Primero medir con una hoja de unos 1500 trazos. Después: índice por zonas (cuadrícula) para el
  borrador, el lazo, audioStrokeAt y canAppend. De paso, nextZ() en O(1) (la lista ya está
  ordenada por z).
- Hecho:
  - canvas/PageIndex.kt: la hoja partida en cuadros de 256 unidades; cada elemento anotado en los
    que toca su caja. PageDocument lo mantiene al día en cada cambio (también deshacer, rehacer y
    cambios de otro dispositivo).
  - El borrador (los dos), el lazo, el toque sobre trazos con audio y el dibujo rápido del trazo
    nuevo (canAppend) miran solo los elementos de su zona. El borrador pide la zona con margen de
    radio + el pincel más grueso de la hoja, así que corta exactamente lo mismo que antes.
  - nextZ() toma la z del último de la lista. La lista de trazos (inks) se arma solo cuando se pide.
  - Resguardo: una caja absurda (coordenadas rotas) no se pierde ni traba el índice.
  - Medir: EraserIndexBenchmarkTest (prueba en la tablet, no toca los cuadernos) compara en una
    hoja de 1500 trazos el borrador recorriendo toda la hoja contra por zonas, revisa que corten
    lo mismo y mide cuánto tarda volver a grabar la hoja entera. Pruebas de JVM: PageIndexTest.
  - No cambia: mientras se borra, la hoja se vuelve a grabar entera en cada cuadro. Si la medición
    dice que eso pesa más que un cuadro (11 ms a 90 Hz), queda para otra etapa.

### 43a — PDF buscable
- page_text.segments ya tiene cada línea reconocida con su caja. Escribirlas como texto invisible
  sobre cada página exportada (las hojas sin indexar salen como hoy).
- Hecho (canvas/PdfTextLayer.kt, canvas/PdfExporter.kt):
  - Cada línea reconocida va en su página del PDF, en el lugar y del tamaño de lo escrito, DEBAJO
    de la imagen de la hoja: no se ve ni se imprime, pero Ctrl+F la encuentra y se puede copiar.
    (Transparente encima no sirve: Android no dibuja lo que tiene transparencia total.)
  - Solo si la hoja está leída y no cambió después (freshSegments, por la cola del repositorio:
    espera lo pendiente de guardar). Si no, la hoja sale como antes.
  - No se repiten los cuadros de texto de GabNote (ya van como texto). Sin las capas ocultas, las
    líneas que tocan tinta de una capa oculta no van: lo escondido no se cuela como texto.
  - En la hoja continua, cada tramo lleva sus líneas. El PNG no cambia.
  - Pruebas: PdfTextLayerTest (JVM) y PdfTextLayerTest (en la tablet: hay texto y no se ve).

### 43b — PDF con tinta vectorial
- Hoy cada hoja es una imagen de 200 DPI (canvas/PdfExporter.kt). Dibujar los trazos como líneas
  en la página del PDF; si androidx.ink no lo permite sobre el lienzo de PdfDocument, avisar y
  proponer alternativa antes de cambiar de enfoque.
- Se puede: androidx.ink (1.1.0-alpha12) usa mallas solo en lienzos de pantalla; en cualquier
  otro dibuja cada trazo con Canvas.drawPath, que en el lienzo del PDF queda como trazado
  vectorial. La imagen de 200 DPI ya se dibujaba por ese mismo camino: la tinta se ve igual.
- Hecho (canvas/PdfExporter.kt, canvas/PageRaster.kt):
  - La imagen de 200 DPI queda solo para el fondo (página del PDF original y plantilla). Sigue
    opaca: tapa el texto buscable de la 43a.
  - Encima, capa por capa y en el mismo orden que antes: fotos, resaltador (con "multiplicar"
    sobre un PDF) y tinta, directo en la página. Después textos y cintas, como antes.
  - Cada foto se lee al tamaño en que se ve a 200 DPI (como cuando iba dentro de la imagen).
  - En la hoja continua cada tramo lleva solo lo que lo toca, recortado a su página.
  - El PNG y las miniaturas no cambian.
  - Prueba en la tablet: PdfVectorInkTest (zoom ×16 sobre el borde de una línea: nítido).

### 44 — Sincronización más limpia
- NoteRepository.persist crea cada elemento con un uid nuevo: mover, deshacer o rehacer deja una
  lápida por elemento, y la tabla tombstone nunca se limpia.
- Paso 1 (solo la app): purgar lápidas ya subidas con más de unos 60 días. Medir antes cuántas hay.
- Paso 2 (toca el backend): conservar el uid cuando el id ya existía. Pasó a la etapa 44b.
- Paso 1 hecho (sync/TombstonePurge.kt, SyncDao):
  - Después de una sincronización exitosa, como mucho una vez al día, se quitan las lápidas de más
    de 60 días cuyo borrado ya subió (no queda en el outbox) y que nada de lo bajado pendiente
    (sync_inbox) menciona. Sin sesión no se quita nada.
  - Es seguro: la nube guarda sus lápidas para siempre y rechaza lo que llegue para un uid borrado,
    y la restauración (RestoreReconciler) solo las necesita para borrados que no subieron.
  - Medir: antes de quitar, el log (GabNoteSync) dice cuántas hay y cuántas se pueden quitar.
  - Pruebas: TombstonePurgeTest (JVM) y TombstonePurgeDaoTest (en la tablet, base en memoria).
- La etapa se cerró con el paso 1 (confirmado en la tablet); el paso 2 quedó como etapa 44b.

### 44b — Conservar el uid (toca el backend)
- Hoy NoteRepository.persist le da un uid nuevo a cada elemento que entra, aunque su id ya existía
  (mover, deshacer, rehacer, pasar de capa): cada vez queda una lápida y una fila nueva en la nube.
- En la nube los elementos son "on conflict (uid) do nothing" (no se actualizan) y sus lápidas son
  para siempre. Hace falta una migración del servidor: que un elemento se pueda actualizar y que
  deshacer un borrado pueda revivir su uid.
- Antes de tocar nada: proponer la migración y cómo probarla con dos dispositivos, y esperar el sí.

### 45 — Palma por tamaño del toque
- Hoy la palma se reconoce por el hover del lápiz y los 400 ms de PALM_GUARD_MS. Sumar el tamaño
  del contacto (getTouchMajor): un toque enorme no navega.
- Hecho (canvas/InputRouter.kt):
  - Un contacto que no es del lápiz y mide más de PALM_TOUCH_MAJOR_MM (20 mm, eje mayor, pasado a
    mm con DisplayMetrics.xdpi) es la palma: no empieza a navegar, aunque el lápiz esté lejos.
  - La palma suele llegar chica y crecer: si a mitad de un gesto de dedos un contacto pasa el
    umbral, el gesto se cancela (no pasa de hoja; el desplazamiento o el zoom quedan donde iban).
  - El lápiz sigue ganando: escribe aunque la palma esté apoyada.
  - Si la pantalla no informa el tamaño (0), la regla no hace nada.
  - Medir: cada toque de dedos anota su tamaño máximo en el log (adb logcat -s GabNotePalm).
  - Pruebas: PalmSizeTest (JVM) e InputRouterTest (en la tablet).

### 46 — Más zoom
- MAX_ZOOM = 4 en NoteCanvasView. Subir a 6–8x; revisar la zona nítida del PDF con más zoom.
- Hecho: MAX_ZOOM = 8 (NoteCanvasView).
  - Zona nítida del PDF revisada: PdfBackground dibuja solo lo que se ve, así que su bitmap mide
    como mucho la pantalla (1920×1200, unos 9 MB) con cualquier zoom. No hizo falta cambiarla.
  - Mientras dura el pellizco se ve la página base estirada (borrosa a 8x); al soltar llega la
    zona nítida, como antes.
  - Las fotos y stickers se leen con 1600 px como mucho (MediaFiles.load): a 8x una foto grande
    puede verse pixelada. No se tocó en esta etapa.
  - Prueba: PdfDetailZoomTest (en la tablet): a 8x la zona no pasa de la pantalla y una línea fina
    del PDF tiene bordes limpios.

### 47 — Curva de presión
- Ajuste suave, normal o firme. Hace falta pasar los puntos ya convertidos a androidx.ink, como
  hace la tinta con la regla.
- Hecho (tools/PressureCurve.kt, NoteCanvasView, panel de grosor):
  - Curva = presión^exponente: suave 0.6, normal 1, firme 1.7. Los extremos no cambian.
  - Normal: androidx.ink sigue leyendo la presión del MotionEvent, igual que antes.
  - Suave o firme: el trazo le pasa a androidx.ink los puntos ya convertidos, en coordenadas de
    la hoja (como la regla), también la predicción. La regla y la autoforma usan la misma curva.
  - Es un ajuste del dispositivo para todas las plumas (prefs "pressure_curve"). Se toma al apoyar
    el lápiz: lo ya escrito no cambia. En modo dedo no se aplica.
  - Se elige en el panel de grosor ("Presión del lápiz"); la muestra del trazo se dibuja con ella.
  - Pruebas: PressureCurveTest (JVM) y PressureCurveInkTest (en la tablet).

### 48 — Backup más liviano
- Hoy son 7 copias completas, con grabaciones de hasta 120 min cada una. Opción "sin audios" o
  copiar los archivos grandes una sola vez.
- Hecho, con "archivos grandes una sola vez" (backup/SharedFiles.kt, Backup, AutoBackup, Ajustes):
  - Los backups automáticos dejan audios, PDF, fotos, plantillas y miniaturas de etiquetas en la
    subcarpeta GabNote-archivos, junto a los .zip. Cada .zip trae la base y lo chico, y anota en
    su manifest qué usa (formato 2, con el tamaño de cada archivo).
  - Es seguro compartirlos: sus nombres son un UUID o el SHA-256 del contenido. Igual se compara
    el tamaño, por si una copia se cortó (se vuelve a copiar).
  - Los archivos grandes se copian antes del .zip: ningún backup anota algo que no llegó.
  - Al borrar los backups viejos se quitan los archivos que ya no usa ninguno de los que quedan.
    Si alguno no se puede leer, no se quita nada.
  - El backup a mano y la copia de antes de restaurar siguen completos (formato 1).
  - Restaurar un backup de formato 2 busca los archivos en la carpeta del backup automático. Si
    no están, pide elegir la carpeta. Los backups viejos se restauran igual que antes.
  - Una versión vieja de la app no restaura uno de formato 2: avisa que es de una versión nueva.
  - Pruebas: SharedFilesTest (JVM).

### 49 — Arranque más rápido
- Baseline Profile para el arranque y la primera apertura del editor. R8 en el release con reglas
  para kotlinx.serialization, Ktor y ML Kit; probarlo con calma.
- Hecho (app/build.gradle.kts, proguard-rules.pro, src/main/baseline-prof.txt):
  - Se instala el release (no el debug): sin depuración, Compose y ART van mucho más rápido. Se
    firma con la llave de debug, así que se instala encima del debug sin perder datos.
  - R8 sin ofuscar: achica y optimiza, y los errores del log traen los nombres reales. Las
    librerías (Room, kotlinx.serialization, Ktor, ML Kit, WorkManager, androidx.ink) traen sus
    reglas; R8 compiló sin avisos. APK: 82 MB (debug) → 43 MB.
  - Perfil escrito a mano: comodines que precompilan todo GabNote y androidx.ink (~4 700 métodos
    después de R8), sumados a los perfiles de Compose y demás librerías.
  - No se generó un perfil en la tablet: el generador de Gradle desinstala la app al terminar.
  - Los tests instrumentados siguen siendo del debug: para correrlos, instalar el debug encima
    (misma llave, no se pierde nada) y después volver al release.

### 50 — Texto para SyntaxStudy (pedido de Gabi: conectar los cuadernos con SyntaxStudy)
- Qué hace: el texto que el índice de la 25b ya leyó de cada hoja (letra a mano + cuadros de
  texto) se sube a la nube, para que SyntaxStudy lo lea con la misma cuenta y arme sesiones de
  estudio. La tablet no lee nada extra: usa lo que la 25b ya guarda en page_text.
- Nube (backend/sql/013_page_text.sql): tabla page_text con RLS (una fila por hoja), RPC
  page_text_state y page_text_push para la tablet, y study_notebooks y study_notebook_text para
  SyntaxStudy. No toca sync_push ni sync_pull: la sincronización entre dispositivos no cambia.
- App: PageTextUpload corre después de cada sincronización exitosa, solo si el índice leyó algo
  nuevo o cada 30 min. Pregunta a la nube qué tiene ({hoja → updatedAt}) y sube lo distinto, en
  lotes. No cambia el esquema de Room. Si falla (sin red o sin la migración 013) se reintenta
  luego y el indicador de sincronización no muestra error.
- Solo con sesión: en modo local no sale nada de la tablet.
- Antes de instalar: aplicar la migración (`npm run migrate`) y `neon data-api refresh-schema`.
- Hecho (ya estaba en main desde que se escribió como "etapa 39"; al arrancarla se revisó contra
  las etapas 39–49):
  - Las 13 migraciones aplican en orden en un Postgres 16 limpio, y test/013_page_text.test.sql da
    lo esperado: hoja que no existe se ignora, repetir no escribe, lo viejo pierde, otro usuario
    no ve ni escribe nada, el texto de una hoja borrada se limpia, anónimo sin permiso.
  - Con R8 (etapa 49): los serializadores de PageTextDto y de la respuesta se conservan igual que
    los del resto de la sincronización.
  - Las demás etapas no tocan page_text en la nube. La purga de lápidas (44) es local, y la nube
    borra la hoja de verdad, así que el texto de una hoja borrada se limpia igual.
  - Pruebas: PageTextUploadTest (JVM) y backend/test/013_page_text.test.sql.

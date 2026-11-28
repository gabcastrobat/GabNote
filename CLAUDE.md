# GabNote — contexto del proyecto

App Android personal de cuadernos para notas a mano, inspirada en StarNote
(com.onyx.galaxy.global.note). Uso personal, no se publica.

## Reglas
- Todo el código y los recursos se escriben desde cero. No descompiles StarNote
  ni copies su código, íconos, nombre o diseño gráfico.
- Repo de referencia: github.com/morluto/rea. Sigue su flujo: "entender la
  función → mostrar evidencia → construir mi versión", a partir de cómo se
  comporta StarNote al usarla.
- Trabaja solo en la etapa que te pida. No adelantes funciones de otras etapas.
- Si algo no se puede hacer con este stack, dímelo y propón una alternativa
  antes de cambiar de enfoque.

## Dispositivo: Lenovo Tab M11
- 11", 1920×1200, 90 Hz, horizontal y vertical.
- Lenovo Tab Pen: 4096 niveles de presión, inclinación, rechazo de palma.
- Helio G88 con 4–8 GB de RAM: prioriza el rendimiento y evita
  recomposiciones innecesarias.
- minSdk 33 (Android 13).
- Desarrollo en Windows 11. Claude compila con Gradle (JDK de Android Studio)
  e instala por adb con la tablet conectada por USB.

## Stack
- Kotlin + Jetpack Compose + Room.
- androidx.ink (última versión estable; la 1.1 alpha solo si se necesitan
  pinceles personalizados, y avísame).
- ML Kit Digital Ink Recognition (es), sin internet.

## Regla de entrada
- El lápiz (TOOL_TYPE_STYLUS) dibuja. El dedo navega: desplazar, zoom con dos
  dedos y pasar de hoja.
- Con zoom mayor al de ajuste, un dedo desplaza la hoja. El cambio de hoja con
  un dedo solo funciona en zoom de ajuste.

## Herramientas
- Grosor de las plumas: de 0.1 a 2.0 mm, convertido a píxeles con
  DisplayMetrics.xdpi.
- Láser: el trazo desaparece 1.0 s después de levantar el lápiz. Valor en la
  constante LASER_FADE_MS.

## Modelo de datos
Cuaderno → Hoja → Elemento (trazo, imagen, forma, sticker, cinta, texto).

## Etapas
Las etapas están en ROADMAP.md. Marca cada una como hecha cuando la confirme.

## Cierre de cada etapa
1. El proyecto compila sin errores.
2. Dame el comando de adb para instalarlo.
3. Dame una lista corta de qué probar en la tablet.
4. Revisa que las funciones de las etapas anteriores sigan funcionando y dime
   si tocaste algo de ellas.
5. Detente y espera mi confirmación.

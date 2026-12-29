# Etapa 49: el release se achica y se optimiza con R8.
#
# Sin ofuscar: es una app personal, así los errores del log traen los nombres reales y nada que
# se busque por nombre (Room, kotlinx.serialization, WorkManager, el JNI de androidx.ink) se rompe
# por un cambio de nombre. Las librerías traen sus propias reglas para lo demás.
-dontobfuscate

# Números de línea en los errores.
-keepattributes SourceFile,LineNumberTable

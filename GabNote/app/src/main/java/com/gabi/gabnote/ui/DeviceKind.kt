package com.gabi.gabnote.ui

import android.content.Context
import android.hardware.input.InputManager
import android.view.InputDevice

/** Qué dispositivo es (Etapa 19). */
object DeviceKind {

    /** Pantalla chica (celular): smallestScreenWidthDp < 600. */
    fun isCompact(context: Context): Boolean = context.resources.configuration.smallestScreenWidthDp < 600

    /** Hay un lápiz (digitalizador) conectado, como el Lenovo Tab Pen de la tablet. */
    fun hasStylus(context: Context): Boolean {
        val im = context.getSystemService(InputManager::class.java) ?: return false
        return im.inputDeviceIds.any { id ->
            im.getInputDevice(id)?.supportsSource(InputDevice.SOURCE_STYLUS) == true
        }
    }

    /** Modo dedo por omisión: en el celular, o si no hay lápiz. En la tablet con lápiz, apagado. */
    fun fingerModeByDefault(context: Context): Boolean = isCompact(context) || !hasStylus(context)
}

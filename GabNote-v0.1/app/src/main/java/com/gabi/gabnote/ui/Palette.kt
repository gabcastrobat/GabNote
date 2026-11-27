package com.gabi.gabnote.ui

/** Colores y grosores disponibles. Cambia o agrega los que quieras aquí. */

val PEN_COLORS = listOf(
    0xFF1B1B1F, // negro
    0xFF1E5EFF, // azul
    0xFFE53935, // rojo
    0xFF2E7D32, // verde
    0xFF7B1FA2, // morado
    0xFFEF6C00, // naranja
).map { it.toInt() }

/** Resaltadores: el alfa (0x66) les da la transparencia. */
val HL_COLORS = listOf(
    0x66FFEB3B, // amarillo
    0x6676FF03, // verde
    0x66FF4081, // rosado
    0x6640C4FF, // azul
    0x66FFAB40, // naranja
).map { it.toInt() }

val COVER_COLORS = listOf(
    0xFF3949AB,
    0xFF00897B,
    0xFFD81B60,
    0xFFF4511E,
    0xFF6D4C41,
    0xFF455A64,
    0xFF8E24AA,
).map { it.toInt() }

/** Grosores en unidades de página (la página mide 1000 de ancho). */
val PEN_WIDTHS = listOf(2.5f, 5f, 9f)
val HL_WIDTHS = listOf(16f, 26f, 38f)

const val ERASER_RADIUS = 14f

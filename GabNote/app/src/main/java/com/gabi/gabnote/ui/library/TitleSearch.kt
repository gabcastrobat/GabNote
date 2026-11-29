package com.gabi.gabnote.ui.library

import java.text.Normalizer
import java.util.Locale

/**
 * Búsqueda por título (Etapa 25a): sin importar tildes ni mayúsculas, y con varias palabras en
 * cualquier orden ("fisica ondas" encuentra "Ondas — Física").
 */
object TitleSearch {

    private val marks = Regex("\\p{Mn}+")
    private val spaces = Regex("\\s+")
    private val spanish = Locale.forLanguageTag("es")

    /** "Física Ñandú" → "fisica nandu". */
    fun normalize(text: String): String =
        Normalizer.normalize(text, Normalizer.Form.NFD).replace(marks, "").lowercase(spanish).trim()

    /** Las palabras de lo que se busca, ya normalizadas (vacío = no hay búsqueda). */
    fun words(query: String): List<String> = normalize(query).split(spaces).filter { it.isNotEmpty() }

    /** ¿[text] tiene todas las [words]? */
    fun matches(text: String, words: List<String>): Boolean {
        if (words.isEmpty()) return false
        val t = normalize(text)
        return words.all { t.contains(it) }
    }
}

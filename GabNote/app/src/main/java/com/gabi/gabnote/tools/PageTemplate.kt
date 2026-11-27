package com.gabi.gabnote.tools

/** Formato (fondo) de una hoja. [id] es lo que se guarda en page.templateId: no cambiarlo. */
enum class PageTemplate(val id: String, val label: String) {
    BLANK("blank", "Blanca"),
    LINED("lined", "Rayada"),
    GRID("grid", "Cuadriculada"),
    DOTTED("dotted", "Punteada"),
    CORNELL("cornell", "Cornell"),
    STAFF("staff", "Pentagrama");

    companion object {
        /** Las hojas sin formato guardado (p. ej. la de prueba de la Etapa 2) son blancas. */
        fun fromId(id: String?): PageTemplate = entries.firstOrNull { it.id == id } ?: BLANK
    }
}

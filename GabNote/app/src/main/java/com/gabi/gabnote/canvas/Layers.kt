package com.gabi.gabnote.canvas

import com.gabi.gabnote.data.entity.LayerEntity

/**
 * Una capa tal como se muestra y se dibuja (Etapa 29a). [key] es lo que guardan los elementos:
 * el id de la capa, o null para la Principal. [rowId] es la fila en la base (null si la
 * Principal todavía no tiene fila).
 */
data class LayerInfo(
    val key: Long?,
    val rowId: Long?,
    val name: String,
    val order: Int,
    val visible: Boolean,
    val locked: Boolean,
) {
    val isPrincipal: Boolean get() = key == null
    val editable: Boolean get() = visible && !locked

    companion object {
        /** La Principal cuando todavía no tiene fila: visible, sin bloquear, abajo de todo. */
        val DEFAULT_PRINCIPAL = LayerInfo(null, null, LayerEntity.PRINCIPAL_NAME, 0, visible = true, locked = false)

        /**
         * Las capas de una hoja, de abajo arriba. La fila de la Principal se reconoce por su uid; si
         * no hay, se agrega la de siempre.
         */
        fun of(rows: List<LayerEntity>, pageUid: String): List<LayerInfo> {
            val principalUid = LayerEntity.principalUid(pageUid)
            val list = rows.map { r ->
                val principal = r.uid == principalUid
                LayerInfo(if (principal) null else r.id, r.id, r.name, r.sortOrder, r.visible, r.locked)
            }.toMutableList()
            if (list.none { it.isPrincipal }) list += DEFAULT_PRINCIPAL
            return list.sortedWith(compareBy({ it.order }, { it.key ?: Long.MIN_VALUE }))
        }

        /**
         * Los elementos agrupados por capa visible, de abajo arriba. Lo que apunta a una capa que no
         * está (borrada en otro lado) va con la Principal.
         */
        fun <T : PageItem> visibleGroups(items: List<T>, layers: List<LayerInfo>, keyOf: (T) -> Long?): List<List<T>> {
            if (layers.isEmpty() || (layers.size == 1 && layers[0].isPrincipal && layers[0].visible)) return listOf(items)
            val known = layers.mapTo(HashSet()) { it.key }
            val byKey = items.groupBy { keyOf(it).takeIf { k -> k in known } }
            return layers.filter { it.visible }.mapNotNull { byKey[it.key] }
        }
    }
}

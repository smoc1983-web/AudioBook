package com.audiobookdownloader

/** Only an exact, non-empty selection from the inspected packet can be applied. */
internal fun <T> selectedPositions(rows: List<T>, ids: Set<String>, key: (T) -> String): List<T> {
    val selected = rows.filter { key(it) in ids }
    require(ids.isNotEmpty() && selected.size == ids.size && selected.map(key).toSet() == ids) {
        "Выберите издания из текущего файла."
    }
    return selected
}

package com.mtrupiano.musicka.data

import java.text.Normalizer
import java.util.Locale

/**
 * In-memory filtering for library lists that are already loaded from the local database, so filtering
 * never touches the network. Matching ignores case and accents, and every word of the query must appear
 * somewhere in the item's fields ("beck odelay" matches a Beck track on Odelay).
 */
object LibraryFilter {
    private val marks = Regex("\\p{M}+")
    private val spaces = Regex("\\s+")

    /** Lowercased, accent-free form used on both sides of a match. */
    fun normalize(text: String): String =
        marks.replace(Normalizer.normalize(text, Normalizer.Form.NFD), "").lowercase(Locale.ROOT)

    fun terms(query: String): List<String> = normalize(query).split(spaces).filter { it.isNotEmpty() }

    /** A list paired with each item's precomputed search text, built once per database emission. */
    class Index<T>(val items: List<T>, private val keys: List<String>) {
        fun filter(query: String): List<T> {
            val terms = terms(query)
            if (terms.isEmpty()) return items
            return items.filterIndexed { i, _ -> val key = keys[i]; terms.all { key.contains(it) } }
        }
    }

    fun <T> index(items: List<T>, fields: (T) -> List<String?>): Index<T> =
        Index(items, items.map { item -> normalize(fields(item).filterNotNull().joinToString("\u0000")) })
}

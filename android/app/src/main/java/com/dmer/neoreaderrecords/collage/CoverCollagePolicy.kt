package com.dmer.neoreaderrecords.collage

import android.graphics.Bitmap
import java.text.Normalizer
import java.util.Locale

internal const val COVER_COLLAGE_MODE = "COLLAGE"

/** A source record with evidence in the selected period. Loading remains lazy and sequential. */
internal data class CollageBook(
    val source: String,
    val id: String,
    val title: String,
    val author: String?,
    val lastReadAt: Long,
    val loadCover: () -> Bitmap?
)

internal object CoverCollagePolicy {
    private fun normalized(value: String) = Normalizer.normalize(value, Normalizer.Form.NFKC)
        .lowercase(Locale.ROOT).filter { it.isLetterOrDigit() }

    /** Keep different volumes and same-source editions; merge only unambiguous cross-source matches. */
    fun deduplicate(input: List<CollageBook>): List<CollageBook> {
        data class Group(val book: CollageBook, val sources: MutableSet<String>, val loaders: MutableList<() -> Bitmap?>)
        val identities = mutableMapOf<String, Group>()
        val groups = mutableListOf<Group>()
        input.sortedWith(compareBy<CollageBook> { it.source }.thenBy { it.id }).forEach { book ->
            val identity = "${book.source}:${book.id}"
            identities[identity]?.let { it.loaders += book.loadCover; return@forEach }
            val key = normalized(book.title) to normalized(book.author.orEmpty())
            val matching = groups.filter { group ->
                book.source !in group.sources && key.second.isNotEmpty() &&
                    normalized(group.book.title) == key.first && normalized(group.book.author.orEmpty()) == key.second
            }
            // Ambiguous matches (e.g. several editions with identical labels) stay separate.
            val group = matching.singleOrNull()
            if (group == null) {
                val added = Group(book, mutableSetOf(book.source), mutableListOf(book.loadCover))
                groups += added; identities[identity] = added
            } else {
                group.sources += book.source; group.loaders += book.loadCover; identities[identity] = group
            }
        }
        return groups.map { group -> group.book.copy(loadCover = {
            group.loaders.firstNotNullOfOrNull { load -> runCatching { load() }.getOrNull() }
        }) }
    }

    fun confirmedDaily(confidence: String) = confidence in setOf("EXACT", "EXACT_PATH", "EXACT_API", "SNAPSHOT_DELTA", "SHELF_EVENT", "SHELF_HISTORY")
}

internal data class CollageRequest(val source: String, val start: Long, val end: Long, val width: Int, val height: Int)

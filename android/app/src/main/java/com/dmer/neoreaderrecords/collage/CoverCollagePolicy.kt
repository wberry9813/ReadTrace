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
    const val COUNT_PREF = "cover_collage_count"
    const val DEFAULT_COUNT = 20
    const val MIN_COUNT = 1
    const val MAX_COUNT = 60
    fun count(value: Int) = value.coerceIn(MIN_COUNT, MAX_COUNT)

    data class Prepared<T>(val covers: List<T>, val attempted: Int)

    /** Stop before loading/OCR for extra covers; unavailable images do not consume the quota. */
    fun <T : Any> prepareNewest(books: List<CollageBook>, limit: Int, prepare: (CollageBook, Int) -> T?): Prepared<T> {
        val covers = mutableListOf<T>()
        var attempted = 0
        val ordered = books.sortedWith(compareByDescending<CollageBook> { it.lastReadAt }.thenBy { it.source }.thenBy { it.id })
        for (book in ordered) {
            if (covers.size >= count(limit)) break
            attempted++
            prepare(book, covers.size)?.let { covers += it }
        }
        return Prepared(covers, attempted)
    }
    private fun normalized(value: String) = Normalizer.normalize(value, Normalizer.Form.NFKC)
        .lowercase(Locale.ROOT).filter { it.isLetterOrDigit() }

    /** Keep different volumes and same-source editions; merge only unambiguous cross-source matches. */
    fun deduplicate(input: List<CollageBook>): List<CollageBook> {
        data class Group(val book: CollageBook, val sources: MutableSet<String>, val loaders: MutableList<() -> Bitmap?>, var lastReadAt: Long = book.lastReadAt)
        val identities = mutableMapOf<String, Group>()
        val groups = mutableListOf<Group>()
        input.sortedWith(compareBy<CollageBook> { it.source }.thenBy { it.id }).forEach { book ->
            val identity = "${book.source}:${book.id}"
            identities[identity]?.let { it.loaders += book.loadCover; it.lastReadAt = maxOf(it.lastReadAt, book.lastReadAt); return@forEach }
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
                group.sources += book.source; group.loaders += book.loadCover; group.lastReadAt = maxOf(group.lastReadAt, book.lastReadAt); identities[identity] = group
            }
        }
        return groups.map { group -> group.book.copy(lastReadAt = group.lastReadAt, loadCover = {
            group.loaders.firstNotNullOfOrNull { load -> runCatching { load() }.getOrNull() }
        }) }
    }

    fun confirmedDaily(confidence: String) = confidence in setOf("EXACT", "EXACT_PATH", "EXACT_API", "SNAPSHOT_DELTA", "SHELF_EVENT", "SHELF_HISTORY")
}

internal data class CollageRequest(val source: String, val start: Long, val end: Long, val width: Int, val height: Int,
    val maxBooks: Int = CoverCollagePolicy.DEFAULT_COUNT, val areaLimits: CollageAreaLimits = CollageAreaLimits.DEFAULT) {
    /** Preserve the old signature for unchanged defaults; custom bounds must invalidate rendered output. */
    val renderKey get() = "collage-render-v1|$width|$height|${CoverCollagePolicy.count(maxBooks)}|" +
        if (areaLimits.isDefault) "" else "area=${areaLimits.minPercent}:${areaLimits.maxPercent}|"
}

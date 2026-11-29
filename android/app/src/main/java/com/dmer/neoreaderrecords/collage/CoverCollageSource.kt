package com.dmer.neoreaderrecords.collage

import android.content.Context
import com.dmer.neoreaderrecords.AutoRefreshLog
import com.dmer.neoreaderrecords.AutoWallpaperGenerator
import com.dmer.neoreaderrecords.ReadingDataStore
import com.dmer.neoreaderrecords.WeReadClient
import com.dmer.neoreaderrecords.koreader.KOReaderMixedSource
import com.dmer.neoreaderrecords.koreader.KOReaderWallpaperSource
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Read-only book selection. No new APIs, monthly ranking guesses, daily caps or history backfill. */
internal object CoverCollageSource {
    data class Selection(val books: List<CollageBook>, val notes: List<String>, val readyForAuto: Boolean = true)

    fun read(context: Context, request: CollageRequest): Selection {
        val books = mutableListOf<CollageBook>()
        val notes = mutableListOf<String>()
        var readyForAuto = true
        fun neo() {
            books += AutoWallpaperGenerator.collageNeoBooks(context, request.start, request.end)
            daily(context, "NEO", request).filter { it.bookKey.startsWith("/") }.forEach { record ->
                books += CollageBook("NEO", record.bookKey, record.title, record.author, record.lastSeenAt) {
                    record.coverCachePath?.takeIf { File(it).isFile }?.let(CoverCollageBitmaps::decodeFile)
                        ?: AutoWallpaperGenerator.collageLocalCover(context, record.bookKey)
                }
            }
            notes += "Neo 按可确认的阅读或最近打开记录取书"
        }
        fun weread() {
            val records = daily(context, "WEREAD", request)
            val key = WeReadClient.loadApiKey(context)
            val shelf = if (key.isBlank()) null else WeReadClient.fetchShelfSnapshot(context, key)
            val shelfById = shelf?.takeIf { it.ok }?.books.orEmpty().associateBy { it.bookKey }
            records.forEach { record ->
                books += CollageBook("WEREAD", record.bookKey, record.title, record.author, record.lastSeenAt) {
                    record.coverCachePath?.takeIf { File(it).isFile }?.let(CoverCollageBitmaps::decodeFile)
                        ?: shelfById[record.bookKey]?.let { book -> WeReadClient.cacheShelfBookCover(context, book)?.let(CoverCollageBitmaps::decodeFile) }
                }
            }
            shelfById.values.filter { it.readUpdateTimeMs in request.start..request.end }.forEach { book ->
                // Source-ID dedup below retains the already cached daily loader when available.
                books += CollageBook("WEREAD", book.bookKey, book.title, book.author, book.readUpdateTimeMs) {
                    WeReadClient.cacheShelfBookCover(context, book)?.let(CoverCollageBitmaps::decodeFile)
                }
            }
            if (shelf?.ok != true) {
                readyForAuto = key.isBlank() && request.source == "MIXED"
                if (records.isEmpty() && request.source == "WEREAD") error(if (key.isBlank()) "请先填写微信读书 API Key；当前没有可用缓存" else "微信书架读取失败，当前没有可用缓存")
                notes += if (key.isBlank()) "微信未配置，仅使用已有记录" else "微信联网失败，仅使用已有记录"
            } else notes += "微信按书架最近阅读时间和已有日记录取书，不以月排行猜测周期"
        }
        fun koreader(optional: Boolean) {
            val snapshot = if (optional) KOReaderMixedSource.read(context, request.start, request.end) else {
                val report = KOReaderWallpaperSource.read(context, request.start, request.end)
                KOReaderMixedSource.Snapshot(report, KOReaderWallpaperSource.metadata(context, report))
            } ?: return
            snapshot.report.books.forEach { book ->
                val metadata = snapshot.metadata.matched[book.id]
                books += CollageBook("KOREADER", snapshot.key(book.id), book.title, book.authors, book.lastReadSeconds * 1000L) { metadata?.cover() }
            }
        }
        when (request.source) {
            "WEREAD" -> weread()
            "KOREADER" -> koreader(false)
            "MIXED" -> {
                runCatching { neo() }.onFailure { AutoRefreshLog.e(context, "Collage Neo source unavailable", it); notes += "Neo 记录不可用" }
                weread()
                koreader(true)
            }
            else -> neo()
        }
        return Selection(CoverCollagePolicy.deduplicate(books), notes.distinct(), readyForAuto)
    }

    private fun daily(context: Context, source: String, request: CollageRequest): List<ReadingDataStore.DailyBookRecord> {
        if (!context.getDatabasePath("readtrace_reading.db").isFile) return emptyList()
        val format = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        return ReadingDataStore.queryDailyBooks(context, source, format.format(Date(request.start)), format.format(Date(request.end)))
            .filter { CoverCollagePolicy.confirmedDaily(it.confidence) }
    }
}

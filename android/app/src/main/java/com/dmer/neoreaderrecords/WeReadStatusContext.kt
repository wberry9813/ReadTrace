package com.dmer.neoreaderrecords

import android.content.Context
import org.json.JSONObject
import java.io.Closeable
import java.security.MessageDigest

/** 轻量状态缓存独立于阅读数据落库开关；以Key哈希隔离，避免切换账号串状态。 */
internal class WeReadStatusContext(
    context: Context,
    apiKey: String,
    private val fetchShelf: () -> WeReadClient.ShelfSnapshotResult = { WeReadClient.fetchShelfSnapshot(context, apiKey) },
    private val fetchProgress: (String) -> WeReadClient.BookProgressResult = { WeReadClient.fetchBookProgress(context, apiKey, it) }
) : Closeable {
    private val prefs = context.getSharedPreferences("weread_book_status", Context.MODE_PRIVATE)
    private val accountKey = MessageDigest.getInstance("SHA-256")
        .digest(apiKey.trim().toByteArray()).joinToString("") { "%02x".format(it) }
    private val known = linkedMapOf<String, WeReadBookStatus>()
    private val progressResults = linkedMapOf<String, WeReadClient.BookProgressResult>()
    private val initial: Map<String, WeReadBookStatus>

    init {
        runCatching {
            val json = JSONObject(prefs.getString(accountKey, "{}").orEmpty())
            json.keys().forEach { id ->
                val entry = json.getJSONObject(id)
                val status = entry.optInt("status", -1)
                if (status in 0..2) {
                    known[id] = WeReadBookStatus(
                        status,
                        entry.optInt("progress", -1).takeIf { it in 0..100 },
                        WeReadBookStatusPolicy.finishReading(entry)
                    )
                }
            }
        }
        initial = known.toMap()
    }

    val shelfSnapshot: WeReadClient.ShelfSnapshotResult by lazy { fetchShelf() }
    private val session = WeReadBookStatusSession(
        loadShelf = {
            shelfSnapshot.takeIf { it.ok }?.books?.associate { it.bookKey to it.finishReading }
        },
        known = known
    )

    fun resolve(bookKey: String, progressPercent: Int? = null, hasReadingEvidence: Boolean = false): WeReadBookStatus =
        session.resolve(bookKey, progressPercent, hasReadingEvidence)

    fun progress(bookKey: String): WeReadClient.BookProgressResult? {
        if (bookKey.isBlank() || bookKey.startsWith("album:")) return null
        return progressResults.getOrPut(bookKey) { fetchProgress(bookKey) }
    }

    override fun close() {
        if (known == initial) return
        synchronized(cacheLock) {
            // 多个预览重叠时仅合并本次改变的条目，避免覆盖其他书的新缓存。
            val json = runCatching { JSONObject(prefs.getString(accountKey, "{}").orEmpty()) }.getOrElse { JSONObject() }
            known.filter { (id, state) -> initial[id] != state }.forEach { (id, state) ->
                json.put(id, JSONObject().apply {
                    put("status", state.status)
                    state.progressPercent?.let { put("progress", it) }
                    state.finishReading?.let { put("finishReading", if (it) 1 else 0) }
                })
            }
            // 仅缓存状态，不写阅读日期/时长，不触发阅读数据维护或刷新任务。
            prefs.edit().putString(accountKey, json.toString()).apply()
        }
    }

    private companion object {
        val cacheLock = Any()
    }
}

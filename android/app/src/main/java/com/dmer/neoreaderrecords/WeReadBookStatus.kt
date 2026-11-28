package com.dmer.neoreaderrecords

import org.json.JSONObject

internal data class WeReadBookStatus(
    val status: Int,
    val progressPercent: Int? = null,
    val finishReading: Boolean? = null
)

/** 用户标记与阅读位置分开处理；未知不能冒充在读或未读。 */
internal object WeReadBookStatusPolicy {
    const val UNKNOWN = -1
    const val UNREAD = 0
    const val READING = 1
    const val FINISHED = 2

    fun finishReading(book: JSONObject): Boolean? = when (book.opt("finishReading")?.toString()) {
        "1" -> true
        "0" -> false
        else -> null
    }

    fun resolve(
        finishReading: Boolean?,
        progressPercent: Int?,
        previous: WeReadBookStatus? = null,
        hasReadingEvidence: Boolean = false
    ): WeReadBookStatus {
        val progress = progressPercent?.takeIf { it in 0..100 }
        val displayedProgress = progress ?: previous?.progressPercent
        val finish = finishReading ?: previous?.finishReading
        val status = when {
            finish == true -> FINISHED
            // 包括手动取消读完：即使阅读位置仍为100%，也不覆盖最新的用户标记。
            finish == false -> when {
                displayedProgress == 0 && !hasReadingEvidence -> UNREAD
                displayedProgress != null || hasReadingEvidence -> READING
                else -> previous?.status?.takeIf { it == UNREAD || it == READING } ?: UNKNOWN
            }
            progress == 100 -> FINISHED
            progress != null && progress > 0 -> READING
            progress == 0 -> if (hasReadingEvidence) READING else UNREAD
            else -> previous?.status ?: UNKNOWN
        }
        return WeReadBookStatus(status, displayedProgress, finish)
    }

    fun matches(status: Int, includeUnread: Boolean, filter: String): Boolean {
        if (!includeUnread && status == UNREAD) return false
        return when (filter) {
            "READING_ONLY" -> status == READING
            "FINISHED_ONLY" -> status == FINISHED
            else -> true // 未知只在不限状态时显示，不混入“仅在读”。
        }
    }

    fun label(status: Int, compact: Boolean = false): String = when (status) {
        UNREAD -> "未读"
        READING -> if (compact) "在读" else "阅读中"
        FINISHED -> if (compact) "读完" else "已读完"
        else -> "状态未知"
    }
}

/** 一次构建共用一份书架结果；没有任何数据库/计时器依赖。 */
internal class WeReadBookStatusSession(
    private val loadShelf: () -> Map<String, Boolean?>?,
    private val known: MutableMap<String, WeReadBookStatus> = linkedMapOf()
) {
    private val shelf by lazy { loadShelf() }

    fun resolve(bookKey: String, progressPercent: Int? = null, hasReadingEvidence: Boolean = false): WeReadBookStatus {
        val resolved = WeReadBookStatusPolicy.resolve(
            shelf?.get(bookKey), progressPercent, known[bookKey], hasReadingEvidence
        )
        if (bookKey.isNotBlank() && resolved.status != WeReadBookStatusPolicy.UNKNOWN) known[bookKey] = resolved
        return resolved
    }
}

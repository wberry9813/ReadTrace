package com.dmer.neoreaderrecords.koreader

import android.database.sqlite.SQLiteDatabase
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

internal data class KOReaderDateRange(val startSeconds: Long, val endExclusiveSeconds: Long) {
    companion object {
        fun parse(start: String, end: String, zone: TimeZone): KOReaderDateRange? {
            if (start.isBlank() && end.isBlank()) return null
            try {
                require(Regex("\\d{4}-\\d{2}-\\d{2}").matches(start))
                require(Regex("\\d{4}-\\d{2}-\\d{2}").matches(end))
                val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { timeZone = zone; isLenient = false }
                val from = requireNotNull(fmt.parse(start)).time
                val to = requireNotNull(fmt.parse(end)).time
                require(from <= to)
                val exclusive = Calendar.getInstance(zone).apply { timeInMillis = to; add(Calendar.DAY_OF_MONTH, 1) }
                return KOReaderDateRange(from / 1000L, exclusive.timeInMillis / 1000L)
            } catch (_: Exception) {
                throw KOReaderReadException("INVALID_RANGE", "起止日期请同时填写为YYYY-MM-DD，且开始日期不晚于结束日期。")
            }
        }
    }
}

internal data class KOReaderBookStats(
    val id: Long?, val title: String, val authors: String,
    val records: Long, val seconds: Long, val lastReadSeconds: Long, val partialMd5: String? = null
)

internal data class KOReaderDailyBookStats(val date: String, val bookId: Long?, val records: Long, val seconds: Long, val lastReadSeconds: Long = 0L)

internal data class KOReaderDiagnosticReport(
    val sourcePath: String, val bytes: Long, val sha256: String, val schemaVersion: Long,
    val bookCount: Long, val rawRows: Long, val validRows: Long, val invalidRows: Long,
    val totalSeconds: Long, val shortRows: Long, val shortSeconds: Long,
    val firstSeconds: Long?, val lastSeconds: Long?,
    val range: KOReaderDateRange?, val rangeRows: Long, val rangeSeconds: Long, val orphanRows: Long,
    val books: List<KOReaderBookStats>, val dailyBooks: List<KOReaderDailyBookStats>, val zone: TimeZone,
    val hourlyEvents: List<Pair<Long, Long>> = emptyList()
) {
    fun toDisplayText(): String {
        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).apply { timeZone = zone }
        fun timestamp(t: Long?) = t?.let { fmt.format(Date(it * 1000L)) } ?: "无记录"
        return buildString {
            appendLine("读取成功（原库只读，私有副本校验通过）")
            appendLine("路径：$sourcePath")
            appendLine("大小：$bytes bytes；schema：$schemaVersion")
            if (schemaVersion != 20221111L) appendLine("提示：非已验证版本，仅按已识别表字段读取。")
            appendLine("书籍：$bookCount；原始记录：$rawRows")
            appendLine("有效记录：$validRows；异常记录：$invalidRows")
            appendLine("全部时长：$totalSeconds 秒（${duration(totalSeconds)}）")
            appendLine("不足60秒记录：$shortRows 条，共 $shortSeconds 秒（已保留）")
            appendLine("最早：${timestamp(firstSeconds)}")
            appendLine("最新：${timestamp(lastSeconds)}")
            appendLine("时区：${zone.id}")
            appendLine(if (range == null) "查询范围：全部历史" else "查询范围：${timestamp(range.startSeconds)} 至 ${timestamp(range.endExclusiveSeconds)}（不含结束点）")
            appendLine("范围内：$rangeRows 条，$rangeSeconds 秒（${duration(rangeSeconds)}）")
            appendLine("范围内缺少书籍元数据：$orphanRows 条；仍计入时长")
            appendLine("日级书籍分组：${dailyBooks.size}；书目：${books.size}")
            appendLine("SHA-256：$sha256")
            appendLine("\n范围书单（最多展示20本）：")
            books.take(20).forEachIndexed { index, book ->
                appendLine("${index + 1}. ${book.title} / ${book.authors}")
                appendLine("   ${book.seconds}秒 · ${book.records}条 · ID=${book.id ?: "未知"}")
            }
            appendLine("\n口径：使用page_stat_data原始时长，按记录开始时间归属日期。不套用Neo的一分钟阈值，不累加book累计值或分页缩放视图。")
            append("以上为原始统计口径；封面、进度与当前状态见下方独立元数据诊断。Lua仅按字面量解析，不执行脚本；自动刷新通过独立流程执行，此诊断入口不生成壁纸。")
        }
    }

    private fun duration(seconds: Long): String = "${seconds / 3600}小时${seconds % 3600 / 60}分${seconds % 60}秒"
}

/** 读取独立统计源；不依赖App阅读数据库开关，不写阅读记录。所有时长单位为秒。 */
internal class KOReaderStatisticsReader(private val snapshots: KOReaderSnapshotReader) {
    fun read(source: File, range: KOReaderDateRange? = null, zone: TimeZone = TimeZone.getDefault()): KOReaderDiagnosticReport =
        snapshots.read(source) { snapshot ->
            SQLiteDatabase.openDatabase(snapshot.file.path, null,
                SQLiteDatabase.OPEN_READONLY or SQLiteDatabase.NO_LOCALIZED_COLLATORS).use { db ->
                db.rawQuery("PRAGMA quick_check(1)", null).use { c ->
                    if (!c.moveToFirst() || c.getString(0) != "ok") throw KOReaderReadException("INVALID_SQLITE", "数据库完整性检查失败。")
                }
                requireColumns(db, "book", setOf("id", "title", "authors"))
                requireColumns(db, "page_stat_data", setOf("id_book", "start_time", "duration"))
                val version = scalar(db, "PRAGMA user_version")
                val bookCount = scalar(db, "SELECT COUNT(*) FROM book")
                if (bookCount > 20_000) throw KOReaderReadException("LIMIT", "书目超过当前诊断上限。")
                val metadata = linkedMapOf<Long, Triple<String, String, String?>>()
                val hasMd5 = db.rawQuery("PRAGMA table_info(book)", null).use { c ->
                    var found = false; while (c.moveToNext()) if (c.getString(1) == "md5") found = true; found
                }
                db.rawQuery("SELECT id, title, authors, ${if (hasMd5) "md5" else "NULL"} FROM book", null).use { c ->
                    while (c.moveToNext()) {
                        metadata[c.getLong(0)] = Triple(c.getString(1)?.take(1000).orEmpty().ifBlank { "未知书籍 #${c.getLong(0)}" },
                            c.getString(2)?.take(1000).orEmpty().ifBlank { "未知作者" }, c.getString(3)?.lowercase(Locale.ROOT))
                    }
                }
                val rawRows = scalar(db, "SELECT COUNT(*) FROM page_stat_data")
                val validRows = scalar(db, "SELECT COUNT(*) FROM page_stat_data WHERE $VALID")
                val total = scalar(db, "SELECT COALESCE(SUM(duration),0) FROM page_stat_data WHERE $VALID")
                val shortRows = scalar(db, "SELECT COUNT(*) FROM page_stat_data WHERE $VALID AND duration < 60")
                val shortSeconds = scalar(db, "SELECT COALESCE(SUM(duration),0) FROM page_stat_data WHERE $VALID AND duration < 60")
                val first = scalar(db, "SELECT COALESCE(MIN(start_time),0) FROM page_stat_data WHERE $VALID").takeIf { it > 0 }
                val last = scalar(db, "SELECT COALESCE(MAX(start_time),0) FROM page_stat_data WHERE $VALID").takeIf { it > 0 }
                val bookTotals = linkedMapOf<Long?, Accumulator>()
                val dayTotals = linkedMapOf<Pair<String, Long?>, Accumulator>()
                val hourlyTotals = linkedMapOf<Long, Long>()
                val hour = Calendar.getInstance(zone)
                val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { timeZone = zone }
                var rows = 0L
                var seconds = 0L
                var orphanRows = 0L
                val condition = if (range == null) "" else " AND start_time >= ? AND start_time < ?"
                val args = range?.let { arrayOf(it.startSeconds.toString(), it.endExclusiveSeconds.toString()) }
                db.rawQuery("SELECT id_book, start_time, duration FROM page_stat_data WHERE $VALID$condition ORDER BY start_time", args).use { c ->
                    while (c.moveToNext()) {
                        KOReaderSnapshotReader.checkInterrupted()
                        val id = if (c.isNull(0)) null else c.getString(0).toLongOrNull()
                        val timestamp = c.getLong(1)
                        val duration = c.getLong(2)
                        rows++
                        seconds = Math.addExact(seconds, duration)
                        if (id !in metadata) orphanRows++
                        bookTotals.getOrPut(id) { Accumulator() }.add(duration, timestamp)
                        dayTotals.getOrPut(fmt.format(Date(timestamp * 1000L)) to id) { Accumulator() }.add(duration, timestamp)
                        hour.timeInMillis = timestamp * 1000L
                        hour.set(Calendar.MINUTE, 0); hour.set(Calendar.SECOND, 0); hour.set(Calendar.MILLISECOND, 0)
                        val hourStart = hour.timeInMillis / 1000L
                        hourlyTotals[hourStart] = Math.addExact(hourlyTotals[hourStart] ?: 0L, duration)
                        if (hourlyTotals.size > 240_000) throw KOReaderReadException("LIMIT", "小时分组过多，请缩小查询日期范围。")
                        if (dayTotals.size > 50_000) throw KOReaderReadException("LIMIT", "日级分组过多，请缩小查询日期范围。")
                    }
                }
                KOReaderDiagnosticReport(source.canonicalPath, snapshot.bytes, snapshot.sha256, version,
                    bookCount, rawRows, validRows, rawRows - validRows, total, shortRows, shortSeconds, first, last,
                    range, rows, seconds, orphanRows,
                    bookTotals.map { (id, acc) ->
                        val meta = metadata[id]
                        KOReaderBookStats(id, meta?.first ?: "未知书籍 #${id ?: "无ID"}", meta?.second ?: "未知作者", acc.rows, acc.seconds, acc.last, meta?.third)
                    }.sortedWith(compareByDescending<KOReaderBookStats> { it.seconds }.thenBy { it.id ?: Long.MAX_VALUE }),
                    dayTotals.map { (key, acc) -> KOReaderDailyBookStats(key.first, key.second, acc.rows, acc.seconds, acc.last) }, zone,
                    hourlyTotals.map { it.key to it.value })
            }
        }

    private fun requireColumns(db: SQLiteDatabase, table: String, expected: Set<String>) {
        val exists = db.rawQuery("SELECT type FROM sqlite_master WHERE name = ?", arrayOf(table)).use { c ->
            c.moveToFirst() && c.getString(0) == "table"
        }
        val actual = linkedSetOf<String>()
        if (exists) db.rawQuery("PRAGMA table_info($table)", null).use { c -> while (c.moveToNext()) actual.add(c.getString(1)) }
        if (!exists || !actual.containsAll(expected)) throw KOReaderReadException("SCHEMA", "不是受支持的KOReader统计结构：${table}缺少${expected - actual}。")
    }

    private fun scalar(db: SQLiteDatabase, sql: String): Long = db.rawQuery(sql, null).use { c -> check(c.moveToFirst()); c.getLong(0) }

    private class Accumulator(var rows: Long = 0, var seconds: Long = 0, var last: Long = 0) {
        fun add(duration: Long, time: Long) { rows++; seconds = Math.addExact(seconds, duration); last = maxOf(last, time) }
    }

    companion object {
        const val DEFAULT_PATH = "/storage/emulated/0/koreader/settings/statistics.sqlite3"
        private const val VALID = "typeof(start_time) = 'integer' AND start_time > 0 AND start_time <= 253402300799 AND typeof(duration) = 'integer' AND duration > 0"
    }
}

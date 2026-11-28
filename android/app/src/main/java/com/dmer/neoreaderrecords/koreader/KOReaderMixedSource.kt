package com.dmer.neoreaderrecords.koreader

import android.content.Context
import com.dmer.neoreaderrecords.AutoRefreshLog
import java.io.File

/** 混合来源的只读适配；没有安装/统计库时可选，已有库读取失败则交回原混合任务处理。 */
internal object KOReaderMixedSource {
    data class Snapshot(val report: KOReaderDiagnosticReport, val metadata: KOReaderMetadataReport) {
        fun key(id: Long?) = KOReaderWallpaperSource.bookKey(report, id)
        fun books(filter: String) = report.books.filter { metadata.matches(it.id, filter) }
        fun description() = "KOReader=${report.books.size}本/${report.rangeSeconds}秒/${report.rangeRows}条"
    }

    fun read(context: Context, start: Long, end: Long): Snapshot? {
        val path = KOReaderWallpaperSource.path(context).trim()
        if (path.isBlank() || !File(path).exists()) {
            AutoRefreshLog.i(context, "Mixed KOReader statistics absent; keep Neo/WeRead sources")
            return null
        }
        try {
            val report = KOReaderWallpaperSource.read(context, start, end)
            val metadata = if (report.books.isEmpty()) KOReaderMetadataReport.EMPTY else KOReaderWallpaperSource.metadata(context, report)
            AutoRefreshLog.i(context, "Mixed KOReader read range=$start~$end books=${report.books.size} seconds=${report.rangeSeconds} rows=${report.rangeRows} matched=${metadata.matched.size}")
            return Snapshot(report, metadata)
        } catch (error: Exception) {
            AutoRefreshLog.e(context, "Mixed KOReader read failed; do not publish partial mixed image", error)
            throw error
        }
    }
}

package com.dmer.neoreaderrecords.koreader

import android.content.Context
import java.io.File
import java.util.TimeZone

/** KOReader 独立、只读、手动来源。不会读取 Neo/微信缓存，也不写 App 阅读数据库。 */
internal object KOReaderWallpaperSource {
    const val MODE = "KOREADER"
    const val PREFS = "koreader_diagnostics"
    const val PATH = "path"

    fun path(context: Context): String = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        .getString(PATH, KOReaderStatisticsReader.DEFAULT_PATH) ?: KOReaderStatisticsReader.DEFAULT_PATH

    fun read(context: Context, startMs: Long, endMs: Long): KOReaderDiagnosticReport {
        require(startMs <= endMs) { "KOReader 统计日期范围无效" }
        return KOReaderStatisticsReader(KOReaderSnapshotReader(context.cacheDir)).read(
            File(path(context)), KOReaderDateRange(startMs / 1000L, endMs / 1000L + 1L), TimeZone.getDefault()
        )
    }

    fun bookKey(report: KOReaderDiagnosticReport, id: Long?): String =
        "koreader:${report.sourcePath}:book:${id ?: "unknown"}"

    fun metadata(context: Context, report: KOReaderDiagnosticReport): KOReaderMetadataReport =
        KOReaderBookMetadataReader(context.cacheDir).read(report)

    fun supportsAutomaticRefresh(sourceMode: String?): Boolean = sourceMode != MODE
}

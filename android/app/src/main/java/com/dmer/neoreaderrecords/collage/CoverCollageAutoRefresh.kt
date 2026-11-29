package com.dmer.neoreaderrecords.collage

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import com.dmer.neoreaderrecords.*
import com.dmer.neoreaderrecords.koreader.KOReaderReadException
import com.dmer.neoreaderrecords.koreader.KOReaderWallpaperSource
import com.dmer.neoreaderrecords.koreader.KOReaderDailyScheduler
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CancellationException
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock

/** Uses existing alarms/receivers/workers; keeps collage state separate from the other wallpaper types. */
internal object CoverCollageAutoRefresh {
    const val LAST_SUCCESS = "collage_auto_last_success_ms"
    const val LAST_REASON = "collage_auto_last_reason"
    const val LAST_STATUS = "collage_auto_last_status"
    const val LAST_ERROR = "collage_auto_last_error"
    const val LAST_SIGNATURE = "collage_auto_last_signature"
    const val LAST_PATH = "collage_auto_last_path"
    const val LAST_URI = "collage_auto_last_uri"
    const val LAST_HASH = "collage_auto_last_hash"
    const val LAST_CHECK = "collage_auto_last_check_ms"
    const val LAST_CHECK_KEY = "collage_auto_last_check_key"
    const val LAST_SUMMARY = "collage_auto_last_summary"
    private val lock = ReentrantLock()

    fun remote(source: String) = source == "WEREAD" || source == "MIXED"
    fun accepts(mode: String, source: String, reason: String): Boolean = when (mode) {
        AutoRefreshConfig.MODE_DAILY -> reason == "daily_alarm"
        AutoRefreshConfig.MODE_SCREEN_OFF -> if (remote(source)) reason in setOf("screen_on_prewarm", "user_present_prewarm")
            else reason in setOf("screen_off", "screen_on_prewarm", "user_present_prewarm") ||
                (reason == "book_content_changed" && source != "KOREADER")
        else -> false
    }

    fun run(context: Context, reason: String, runner: String, stopped: () -> Boolean = { false }): AutoRefreshRunner.Outcome {
        var acquired = false
        return try {
            acquired = lock.tryLock(10, TimeUnit.SECONDS)
            if (!acquired) return AutoRefreshRunner.Outcome.RETRY
            CoverCollageAutoRefreshEngine(context, isStopped = stopped).run(reason.substringBefore('#'), runner)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt(); AutoRefreshRunner.Outcome.SUCCESS
        } finally { if (acquired) lock.unlock() }
    }

    fun hint(context: Context): String {
        if (!AutoRefreshConfig.isEnabled(context)) return "封面拼贴自动刷新已关闭，可手动生成。"
        val p = context.getSharedPreferences(AutoRefreshConfig.PREFS_NAME, Context.MODE_PRIVATE)
        val trigger = if (AutoRefreshConfig.mode(context) == AutoRefreshConfig.MODE_DAILY) "每日${AutoRefreshConfig.dailyTime(context)}自动生成，需系统允许后台与定时。"
            else if (remote(p.getString("source_mode", "DURATION").orEmpty())) "包含联网来源：熄屏不联网，亮屏／解锁后刷新，通常下次锁屏看到新图。"
            else "熄屏刷新，亮屏／解锁补读新记录；遵守所设熄屏间隔。"
        return "封面拼贴：$trigger 按当前周期、尺寸和封面数量生成；首次识别较慢，相同图片不重复保存，失败保留旧图。"
    }

    fun runtimeText(context: Context): String {
        val p = context.getSharedPreferences(AutoRefreshConfig.PREFS_NAME, Context.MODE_PRIVATE)
        val last = p.getLong(LAST_SUCCESS, 0L)
        val time = if (last > 0) SimpleDateFormat("MM-dd HH:mm:ss", Locale.US).format(Date(last)) else "暂无"
        val state = when (p.getString(LAST_STATUS, "")) {
            "saved" -> "已保存"; "saved_with_warning" -> "已保存，请核对系统壁纸"
            "unchanged" -> "图片未变，保留现有壁纸"; "interval" -> "熄屏间隔内，等待下次触发"
            "failed" -> "生成或保存失败，保留旧图"; else -> "等待触发"
        }
        val scheduled = if (p.getString("source_mode", "") == "KOREADER") KOReaderDailyScheduler.statusText(context) else DailyRefreshScheduler.statusText(context)
        return "封面拼贴自动状态：$state\n最近成功：$time（${p.getString(LAST_REASON, "暂无")}）" +
            p.getString(LAST_SUMMARY, "").orEmpty().let { if (it.isBlank()) "" else "\n$it" } +
            p.getString(LAST_ERROR, "").orEmpty().let { if (it.isBlank()) "" else "\n说明：$it" } +
            if (scheduled.isBlank()) "" else "\n$scheduled"
    }
}

internal class CoverCollageAutoRefreshEngine(
    private val context: Context,
    private val isStopped: () -> Boolean = { false },
    private val request: () -> CollageRequest = { AutoWallpaperGenerator.collageRequest(context) },
    private val build: (CollageRequest, (String) -> Boolean, () -> Boolean) -> AutoWallpaperGenerator.PreviewResult? = { r, decide, current -> CoverCollageGenerator.buildAuto(context, r, decide, current) },
    private val save: (Bitmap, String) -> WallpaperFileStore.SaveResult = { bitmap, reason -> WallpaperFileStore.save(context, bitmap, reason) },
    private val delay: (Long) -> Unit = { Thread.sleep(it) },
    private val now: () -> Long = { System.currentTimeMillis() }
) {
    private val p = context.getSharedPreferences(AutoRefreshConfig.PREFS_NAME, Context.MODE_PRIVATE)
    private fun enabled() = AutoRefreshConfig.isEnabled(context) && p.getString("wallpaper_mode", "") == COVER_COLLAGE_MODE
    private fun hash(path: String, uri: String, current: () -> Boolean): String? = runCatching {
        val input = if (DeviceCompatibilityPolicy.wallpaperMustMatchPublicPath(path)) File(path).takeIf { it.isFile }?.inputStream()
            else if (uri.isNotBlank()) context.contentResolver.openInputStream(Uri.parse(uri)) else File(path).takeIf { it.isFile }?.inputStream()
        input?.use { stream ->
            val digest = MessageDigest.getInstance("SHA-256"); val buffer = ByteArray(65536); var total = 0L
            while (true) {
                if (!current()) return null
                val n = stream.read(buffer); if (n < 0) break
                total += n; if (total > 64L * 1024 * 1024) return null
                digest.update(buffer, 0, n)
            }
            if (total == 0L) null else digest.digest().joinToString("") { "%02x".format(it) }
        }
    }.getOrNull()

    fun run(reason: String, runner: String): AutoRefreshRunner.Outcome {
        if (!enabled() || isStopped()) return AutoRefreshRunner.Outcome.SUCCESS
        val source = p.getString("source_mode", "DURATION").orEmpty()
        val mode = AutoRefreshConfig.mode(context)
        if (!CoverCollageAutoRefresh.accepts(mode, source, reason)) return AutoRefreshRunner.Outcome.SUCCESS
        val remote = CoverCollageAutoRefresh.remote(source)
        val apiKey = if (remote) WeReadClient.loadApiKey(context) else ""
        if (source == "WEREAD" && apiKey.isBlank()) {
            p.edit().putString(CoverCollageAutoRefresh.LAST_STATUS, "failed").putString(CoverCollageAutoRefresh.LAST_ERROR, "微信读书未配置API Key，自动拼贴保留原图").apply()
            return AutoRefreshRunner.Outcome.SUCCESS
        }
        val captured = runCatching { request() }.getOrElse {
            p.edit().putString(CoverCollageAutoRefresh.LAST_STATUS, "failed").putString(CoverCollageAutoRefresh.LAST_ERROR, it.message.orEmpty()).apply()
            return AutoRefreshRunner.Outcome.SUCCESS
        }
        val interval = AutoRefreshConfig.minIntervalMinutes(context)
        val daily = AutoRefreshConfig.dailyTime(context)
        val tree = p.getString(WallpaperFileStore.PREF_KEY_CUSTOM_TREE_URI, "")
        val koPath = if (source == "KOREADER" || source == "MIXED") KOReaderWallpaperSource.path(context) else ""
        fun current() = !isStopped() && !Thread.currentThread().isInterrupted && enabled() &&
            AutoRefreshConfig.mode(context) == mode && AutoRefreshConfig.minIntervalMinutes(context) == interval && AutoRefreshConfig.dailyTime(context) == daily &&
            p.getString(WallpaperFileStore.PREF_KEY_CUSTOM_TREE_URI, "") == tree &&
            (!remote || WeReadClient.loadApiKey(context) == apiKey) &&
            (koPath.isEmpty() || KOReaderWallpaperSource.path(context) == koPath) && runCatching { request() == captured }.getOrDefault(false)
        fun status(value: String, error: String = "") { if (current()) p.edit().putString(CoverCollageAutoRefresh.LAST_STATUS, value).putString(CoverCollageAutoRefresh.LAST_ERROR, error.take(400)).apply() }
        fun pause(ms: Long): Boolean { if (!current()) return false; if (ms > 0) delay(ms); return current() }
        val key = MessageDigest.getInstance("SHA-256").digest("$captured|$mode|$interval|$daily|$tree|$koPath|$apiKey".toByteArray()).joinToString("") { "%02x".format(it) }
        val previousHash = p.getString(CoverCollageAutoRefresh.LAST_HASH, "").orEmpty()
        val ownOutput = previousHash.isNotBlank() && previousHash == hash(p.getString(CoverCollageAutoRefresh.LAST_PATH, "").orEmpty(), p.getString(CoverCollageAutoRefresh.LAST_URI, "").orEmpty(), ::current)
        val elapsed = now() - p.getLong(CoverCollageAutoRefresh.LAST_SUCCESS, 0L)
        if (mode == AutoRefreshConfig.MODE_SCREEN_OFF && reason in setOf("screen_off", "book_content_changed") && ownOutput && elapsed >= 0 && elapsed < interval * 60000L) {
            status("interval"); return AutoRefreshRunner.Outcome.SUCCESS
        }
        val checkedAgo = now() - p.getLong(CoverCollageAutoRefresh.LAST_CHECK, 0L)
        if (remote && ownOutput && p.getString(CoverCollageAutoRefresh.LAST_STATUS, "") in setOf("saved", "saved_with_warning", "unchanged") && reason != "daily_alarm" && checkedAgo >= 0 && checkedAgo < 5000 && p.getString(CoverCollageAutoRefresh.LAST_CHECK_KEY, "") == key) return AutoRefreshRunner.Outcome.SUCCESS
        AutoRefreshLog.i(context, "$runner collage auto accepted source=$source reason=$reason count=${captured.maxBooks}")
        try {
            val settle = if (remote) 3500L else if (source == "KOREADER") if (reason == "screen_off") 1500L else if (reason == "daily_alarm") 0L else 750L else 0L
            if (!pause(settle)) return AutoRefreshRunner.Outcome.SUCCESS
            val attempts = if (remote) 5 else 3
            for (attempt in 1..attempts) {
                if (!current()) return AutoRefreshRunner.Outcome.SUCCESS
                var preview: AutoWallpaperGenerator.PreviewResult? = null
                try {
                    preview = build(captured, { signature ->
                        if (!current()) false
                        else if (ownOutput && signature == p.getString(CoverCollageAutoRefresh.LAST_SIGNATURE, "")) {
                            status("unchanged"); false
                        } else true
                    }, ::current)
                    if (!current()) return AutoRefreshRunner.Outcome.SUCCESS
                    // Record completed checks only: replacing a waiting Worker must not suppress its successor.
                    p.edit().putLong(CoverCollageAutoRefresh.LAST_CHECK, now()).putString(CoverCollageAutoRefresh.LAST_CHECK_KEY, key).apply()
                    if (preview == null) return AutoRefreshRunner.Outcome.SUCCESS
                    val saved = save(preview.bitmap, "collage_auto_$reason")
                    if (!saved.ok) { status("failed", saved.detail); return AutoRefreshRunner.Outcome.RETRY }
                    val outputHash = hash(saved.path, saved.contentUri.orEmpty(), ::current).orEmpty()
                    if (current()) p.edit().putLong(CoverCollageAutoRefresh.LAST_SUCCESS, now()).putString(CoverCollageAutoRefresh.LAST_REASON, reason)
                        .putString(CoverCollageAutoRefresh.LAST_SIGNATURE, preview.dataSignature.orEmpty()).putString(CoverCollageAutoRefresh.LAST_PATH, saved.path)
                        .putString(CoverCollageAutoRefresh.LAST_URI, saved.contentUri.orEmpty()).putString(CoverCollageAutoRefresh.LAST_HASH, outputHash)
                        .putString(CoverCollageAutoRefresh.LAST_SUMMARY, preview.summary).putString(CoverCollageAutoRefresh.LAST_STATUS, if (saved.fallback) "saved_with_warning" else "saved")
                        .putString(CoverCollageAutoRefresh.LAST_ERROR, if (saved.fallback) saved.detail.take(400) else "").apply()
                    AutoRefreshLog.i(context, "$runner collage auto saved source=$source reason=$reason count=${captured.maxBooks} fallback=${saved.fallback} path=${saved.path} uri=${saved.contentUri.orEmpty()}")
                    return AutoRefreshRunner.Outcome.SUCCESS
                } catch (error: Exception) {
                    if (!current() || error is CancellationException || error is InterruptedException) {
                        if (error is InterruptedException) Thread.currentThread().interrupt()
                        return AutoRefreshRunner.Outcome.SUCCESS
                    }
                    status("failed", error.message ?: error.javaClass.simpleName)
                    val busy = (error as? KOReaderReadException)?.code in setOf("ACTIVE_JOURNAL", "SOURCE_CHANGED", "SQLiteDatabaseLockedException", "SQLiteBusyException")
                    val retry = busy || error is CoverCollageBusyException || error is IOException
                    AutoRefreshLog.e(context, "$runner collage auto failed source=$source attempt=$attempt; old image retained", error)
                    if (!retry) return AutoRefreshRunner.Outcome.SUCCESS
                    if (attempt == attempts) return AutoRefreshRunner.Outcome.RETRY
                    if (!pause(if (remote) 3000L else 700L * attempt)) return AutoRefreshRunner.Outcome.SUCCESS
                } finally { preview?.bitmap?.recycle() }
            }
        } catch (_: InterruptedException) { Thread.currentThread().interrupt() }
        return AutoRefreshRunner.Outcome.SUCCESS
    }
}

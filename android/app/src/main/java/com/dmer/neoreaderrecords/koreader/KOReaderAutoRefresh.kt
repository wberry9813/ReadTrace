package com.dmer.neoreaderrecords.koreader

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import java.io.File
import java.security.MessageDigest
import com.dmer.neoreaderrecords.AutoRefreshConfig
import com.dmer.neoreaderrecords.AutoRefreshLog
import com.dmer.neoreaderrecords.AutoRefreshRunner
import com.dmer.neoreaderrecords.AutoWallpaperGenerator
import com.dmer.neoreaderrecords.WallpaperFileStore
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 独立KOReader策略；不进入Neo维护、联网预热或它们的防抖时钟。 */
internal object KOReaderAutoRefresh {
    const val LAST_SUCCESS = "koreader_auto_last_success_ms"
    const val LAST_REASON = "koreader_auto_last_reason"
    const val LAST_SIGNATURE = "koreader_auto_last_signature"
    const val LAST_STATUS = "koreader_auto_last_status"
    const val LAST_ERROR = "koreader_auto_last_error"
    const val LAST_OUTPUT_PATH = "koreader_auto_last_output_path"
    const val LAST_OUTPUT_URI = "koreader_auto_last_output_uri"
    const val LAST_OUTPUT_HASH = "koreader_auto_last_output_hash"
    private val lock = ReentrantLock()

    fun run(context: Context, reason: String, runner: String, isStopped: () -> Boolean): AutoRefreshRunner.Outcome {
        var acquired = false
        return try {
            acquired = lock.tryLock(10, TimeUnit.SECONDS)
            if (!acquired) return AutoRefreshRunner.Outcome.RETRY
            KOReaderAutoRefreshEngine(context, isStopped = isStopped).run(reason, runner)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            AutoRefreshRunner.Outcome.SUCCESS
        } finally {
            if (acquired) lock.unlock()
        }
    }

    fun accepts(mode: String, reason: String): Boolean = when (mode) {
        AutoRefreshConfig.MODE_DAILY -> reason == "daily_alarm"
        AutoRefreshConfig.MODE_SCREEN_OFF -> reason in setOf("screen_off", "screen_on_prewarm", "user_present_prewarm")
        else -> false
    }

    fun runtimeText(context: Context): String {
        val p = context.getSharedPreferences(AutoRefreshConfig.PREFS_NAME, Context.MODE_PRIVATE)
        val enabled = AutoRefreshConfig.isEnabled(context)
        val mode = AutoRefreshConfig.mode(context)
        val last = p.getLong(LAST_SUCCESS, 0L)
        val time = if (last > 0L) SimpleDateFormat("MM-dd HH:mm:ss", Locale.US).format(Date(last)) else "暂无"
        val state = when (p.getString(LAST_STATUS, "")) {
            "saved" -> "已保存"; "saved_with_warning" -> "已保存，请核对系统壁纸"
            "unchanged" -> "数据未变，保留现有壁纸"; "interval" -> "熄屏间隔内，解锁可补读新内容"
            "source_busy" -> "源文件正在写入，保留旧图并等待重试"; "failed" -> "读取或保存失败，未更新成功时间"
            else -> "等待触发"
        }
        val trigger = if (mode == AutoRefreshConfig.MODE_SCREEN_OFF) "熄屏读取，亮屏/解锁补读" else "每日${AutoRefreshConfig.dailyTime(context)}"
        val error = p.getString(LAST_ERROR, "").orEmpty()
        return "KOReader自动状态：${if (enabled) trigger else "已关闭"}\n最近成功：$time（${p.getString(LAST_REASON, "暂无")}）\n最近检查：$state" +
            (if (error.isBlank()) "" else "\n说明：$error") +
            KOReaderDailyScheduler.statusText(context).let { if (it.isBlank()) "" else "\n$it" }
    }
}

/** 依赖注入仅用于验证取消、失败保留、重试和发布前校验；默认执行实际读取/绘制/保存。 */
internal class KOReaderAutoRefreshEngine(
    private val context: Context,
    private val isStopped: () -> Boolean = { false },
    private val build: ((String) -> Boolean) -> AutoWallpaperGenerator.PreviewResult? = { decide ->
        AutoWallpaperGenerator.buildKOReaderAutoPreviewFromPrefs(context, decide)
    },
    private val save: (Bitmap, String) -> WallpaperFileStore.SaveResult = { bitmap, reason -> WallpaperFileStore.save(context, bitmap, reason) },
    private val delay: (Long) -> Unit = { Thread.sleep(it) },
    private val now: () -> Long = { System.currentTimeMillis() }
) {
    private val prefs = context.getSharedPreferences(AutoRefreshConfig.PREFS_NAME, Context.MODE_PRIVATE)
    private fun enabled() = prefs.getString("source_mode", "") == KOReaderWallpaperSource.MODE && AutoRefreshConfig.isEnabled(context)
    private fun outputHash(path: String, uri: String): String? = runCatching {
        val input = if (uri.isNotBlank()) context.contentResolver.openInputStream(Uri.parse(uri))
            else File(path).takeIf { it.isFile }?.inputStream()
        input?.use { stream ->
            val hash = MessageDigest.getInstance("SHA-256")
            val buffer = ByteArray(64 * 1024); var bytes = 0L
            while (true) {
                if (isStopped()) return null
                val count = stream.read(buffer); if (count < 0) break
                bytes += count; if (bytes > 64L * 1024L * 1024L) return null
                hash.update(buffer, 0, count)
            }
            if (bytes == 0L) null else hash.digest().joinToString("") { "%02x".format(it) }
        }
    }.getOrNull()
    private fun requestKey(): String = AutoWallpaperGenerator.koReaderSettingsKey(context) + "|" +
        KOReaderWallpaperSource.path(context) + "|" + AutoRefreshConfig.mode(context) + "|" +
        AutoRefreshConfig.minIntervalMinutes(context) + "|" + prefs.getString(WallpaperFileStore.PREF_KEY_CUSTOM_TREE_URI, "")

    fun run(reason: String, runner: String): AutoRefreshRunner.Outcome {
        if (!enabled() || isStopped()) return AutoRefreshRunner.Outcome.SUCCESS
        if (!KOReaderAutoRefresh.accepts(AutoRefreshConfig.mode(context), reason)) {
            AutoRefreshLog.i(context, "$runner KOReader ignored trigger reason=$reason")
            return AutoRefreshRunner.Outcome.SUCCESS
        }
        val request = requestKey()
        fun current() = !isStopped() && !Thread.currentThread().isInterrupted && enabled() && requestKey() == request
        fun status(value: String, error: String = "") {
            if (current()) prefs.edit().putString(KOReaderAutoRefresh.LAST_STATUS, value)
                .putString(KOReaderAutoRefresh.LAST_ERROR, error.take(400)).apply()
        }
        fun pause(ms: Long): Boolean { if (!current()) return false; delay(ms); return current() }
        AutoRefreshLog.i(context, "$runner KOReader accepted reason=$reason mode=${AutoRefreshConfig.mode(context)}")
        try {
            val settle = when (reason) { "screen_off" -> 1500L; "daily_alarm" -> 0L; else -> 750L }
            if (!pause(settle)) return AutoRefreshRunner.Outcome.SUCCESS
            for (attempt in 1..3) {
                if (!current()) return AutoRefreshRunner.Outcome.SUCCESS
                var preview: AutoWallpaperGenerator.PreviewResult? = null
                try {
                    preview = build { signature ->
                        if (!current()) return@build false
                        val previous = prefs.getString(KOReaderAutoRefresh.LAST_SIGNATURE, "")
                        val previousMs = prefs.getLong(KOReaderAutoRefresh.LAST_SUCCESS, 0L)
                        val delta = now() - previousMs
                        val savedHash = prefs.getString(KOReaderAutoRefresh.LAST_OUTPUT_HASH, "").orEmpty()
                        val ownOutput = savedHash.isNotBlank() && savedHash == outputHash(
                            prefs.getString(KOReaderAutoRefresh.LAST_OUTPUT_PATH, "").orEmpty(),
                            prefs.getString(KOReaderAutoRefresh.LAST_OUTPUT_URI, "").orEmpty())
                        when {
                            signature == previous && ownOutput -> {
                                status("unchanged")
                                AutoRefreshLog.i(context, "$runner KOReader unchanged reason=$reason; skip render/save")
                                false
                            }
                            reason == "screen_off" && ownOutput && previousMs > 0L && delta >= 0 && delta < AutoRefreshConfig.minIntervalMinutes(context) * 60_000L -> {
                                status("interval")
                                AutoRefreshLog.i(context, "$runner KOReader screen-off interval delta=${delta}ms; wake can refresh changed data")
                                false
                            }
                            else -> true
                        }
                    }
                    if (preview == null) return AutoRefreshRunner.Outcome.SUCCESS
                    if (!current()) {
                        AutoRefreshLog.i(context, "$runner KOReader discarded stale/cancelled result reason=$reason")
                        return AutoRefreshRunner.Outcome.SUCCESS
                    }
                    val signature = requireNotNull(preview.dataSignature)
                    val result = save(preview.bitmap, "koreader_auto_$reason")
                    if (!result.ok) {
                        status("failed", result.detail)
                        AutoRefreshLog.i(context, "$runner KOReader save failed; keep last-success clock reason=$reason")
                        return if (current()) AutoRefreshRunner.Outcome.RETRY else AutoRefreshRunner.Outcome.SUCCESS
                    }
                    val outputDigest = outputHash(result.path, result.contentUri.orEmpty())
                    if (current()) prefs.edit()
                        .putLong(KOReaderAutoRefresh.LAST_SUCCESS, now())
                        .putString(KOReaderAutoRefresh.LAST_REASON, reason)
                        .putString(KOReaderAutoRefresh.LAST_SIGNATURE, signature)
                        .putString(KOReaderAutoRefresh.LAST_OUTPUT_PATH, result.path)
                        .putString(KOReaderAutoRefresh.LAST_OUTPUT_URI, result.contentUri.orEmpty())
                        .putString(KOReaderAutoRefresh.LAST_OUTPUT_HASH, outputDigest.orEmpty())
                        .putString(KOReaderAutoRefresh.LAST_STATUS, if (result.fallback) "saved_with_warning" else "saved")
                        .putString(KOReaderAutoRefresh.LAST_ERROR, if (result.fallback) result.detail.take(400) else "").apply()
                    AutoRefreshLog.i(context, "$runner KOReader saved reason=$reason attempt=$attempt fallback=${result.fallback} path=${result.path} ${preview.summary}")
                    return AutoRefreshRunner.Outcome.SUCCESS
                } catch (error: Exception) {
                    if (!current()) return AutoRefreshRunner.Outcome.SUCCESS
                    val code = (error as? KOReaderReadException)?.code ?: error.javaClass.simpleName
                    val transient = code in setOf("ACTIVE_JOURNAL", "SOURCE_CHANGED", "SQLiteDatabaseLockedException", "SQLiteBusyException")
                    status(if (transient) "source_busy" else "failed", "$code: ${error.message.orEmpty()}")
                    AutoRefreshLog.i(context, "$runner KOReader failed reason=$reason attempt=$attempt code=$code; existing wallpaper retained")
                    if (!transient) return AutoRefreshRunner.Outcome.SUCCESS
                    if (attempt == 3) return AutoRefreshRunner.Outcome.RETRY
                    if (!pause(700L * attempt)) return AutoRefreshRunner.Outcome.SUCCESS
                } finally {
                    preview?.bitmap?.recycle()
                }
            }
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
        return AutoRefreshRunner.Outcome.SUCCESS
    }
}

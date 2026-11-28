package com.dmer.neoreaderrecords.koreader

import android.app.ActivityManager
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import com.dmer.neoreaderrecords.AutoRefreshConfig
import com.dmer.neoreaderrecords.AutoRefreshLog
import com.dmer.neoreaderrecords.AutoRefreshRunner
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** KOReader独立单次定时；只使用系统已允许的能力，不申请权限或退回宽窗口重复定时。 */
internal object KOReaderDailyScheduler {
    const val ACTION = "com.dmer.neoreaderrecords.KOREADER_DAILY_REFRESH"
    const val NEXT = "koreader_daily_next_ms"
    private const val STATE = "koreader_daily_state"
    private const val DETAIL = "koreader_daily_detail"
    private const val REQUEST = 33072
    private fun prefs(context: Context) = context.getSharedPreferences(AutoRefreshConfig.PREFS_NAME, Context.MODE_PRIVATE)
    fun active(context: Context): Boolean = prefs(context).getString("source_mode", "") == KOReaderWallpaperSource.MODE &&
        AutoRefreshConfig.isEnabled(context) && AutoRefreshConfig.mode(context) == AutoRefreshConfig.MODE_DAILY

    private fun unavailable(context: Context): String? = runCatching {
        when {
            Build.VERSION.SDK_INT >= 28 && (context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).isBackgroundRestricted ->
                "后台运行受限，请检查后台与定时权限。"
            Build.VERSION.SDK_INT >= 31 && !(context.getSystemService(Context.ALARM_SERVICE) as AlarmManager).canScheduleExactAlarms() ->
                "系统未允许精确定时，请将应用电池用量设为无限制；仍不可用时请使用熄屏模式。"
            else -> null
        }
    }.getOrElse { "无法检查系统定时能力，请使用熄屏模式。" }

    @Synchronized fun cancel(context: Context) {
        val manager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager
        val pi = PendingIntent.getBroadcast(context, REQUEST, Intent(context, KOReaderDailyAlarmReceiver::class.java).setAction(ACTION),
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE)
        if (pi != null) { manager?.cancel(pi); pi.cancel() }
        prefs(context).edit().putLong(NEXT, 0L).putString(STATE, "disabled").remove(DETAIL).apply()
    }

    @Synchronized fun reschedule(context: Context, now: Long = System.currentTimeMillis()) {
        cancel(context)
        if (!active(context)) return
        val p = prefs(context)
        val blocked = unavailable(context)
        if (blocked != null) {
            p.edit().putString(STATE, "blocked").putString(DETAIL, blocked).apply()
            AutoRefreshLog.i(context, "KOReader daily not scheduled: $blocked")
            return
        }
        val at = nextTrigger(AutoRefreshConfig.dailyTime(context), now)
        val pi = PendingIntent.getBroadcast(context, REQUEST,
            Intent(context, KOReaderDailyAlarmReceiver::class.java).setAction(ACTION).putExtra(NEXT, at),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        try {
            (context.getSystemService(Context.ALARM_SERVICE) as AlarmManager)
                .setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
            p.edit().putLong(NEXT, at).putString(STATE, "requested").remove(DETAIL).apply()
            AutoRefreshLog.i(context, "KOReader daily exact requested at=$at time=${AutoRefreshConfig.dailyTime(context)}")
        } catch (error: Exception) {
            pi.cancel()
            p.edit().putString(STATE, "blocked").putString(DETAIL, "系统拒绝定时：${error.javaClass.simpleName}，请检查权限后重新保存每日时间。").apply()
            AutoRefreshLog.i(context, "KOReader daily schedule failed: ${error.javaClass.simpleName}")
        }
    }

    fun nextTrigger(hhmm: String, now: Long, zone: TimeZone = TimeZone.getDefault()): Long {
        val parts = hhmm.split(":")
        return Calendar.getInstance(zone).apply {
            timeInMillis = now
            set(Calendar.HOUR_OF_DAY, parts.getOrNull(0)?.toIntOrNull()?.coerceIn(0, 23) ?: 22)
            set(Calendar.MINUTE, parts.getOrNull(1)?.toIntOrNull()?.coerceIn(0, 59) ?: 30)
            set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
            if (timeInMillis <= now) add(Calendar.DAY_OF_MONTH, 1)
        }.timeInMillis
    }

    fun statusText(context: Context): String {
        if (!active(context)) return ""
        unavailable(context)?.let { return "KOReader每日未安排：$it 解除限制后请重新保存每日时间。" }
        val p = prefs(context)
        val at = p.getLong(NEXT, 0L)
        if (p.getString(STATE, "") != "requested" || at <= 0L)
            return "KOReader每日未安排：${p.getString(DETAIL, "请重新保存每日时间。")}"
        val time = SimpleDateFormat("MM-dd HH:mm", Locale.US).format(Date(at))
        return "KOReader下次定时：$time（已请求系统安排；仍受系统休眠与后台策略影响）"
    }

    /** 旧闹钟、改时间或切来源后的在途广播不再触发其它来源。 */
    @Synchronized fun receive(context: Context, intent: Intent?, now: Long = System.currentTimeMillis(), enqueue: () -> Unit) {
        val at = intent?.getLongExtra(NEXT, 0L) ?: 0L
        if (intent?.action != ACTION || !active(context) || at <= 0L || at != prefs(context).getLong(NEXT, 0L) || now < at) return
        AutoRefreshLog.i(context, "KOReader daily received scheduled=$at actual=$now delayMs=${now - at}")
        reschedule(context, now)
        enqueue()
    }
}

class KOReaderDailyAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        KOReaderDailyScheduler.receive(context, intent) {
            val builder = OneTimeWorkRequestBuilder<KOReaderDailyWorker>()
            if (Build.VERSION.SDK_INT >= 31) builder.setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            runCatching {
                WorkManager.getInstance(context).enqueueUniqueWork("koreader_daily_refresh", ExistingWorkPolicy.REPLACE, builder.build())
            }.onFailure { AutoRefreshLog.e(context, "KOReader daily enqueue failed", it) }
        }
    }
}

class KOReaderDailyWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result = when (KOReaderAutoRefresh.run(applicationContext, "daily_alarm", "KOReaderDailyWorker", { isStopped })) {
        AutoRefreshRunner.Outcome.SUCCESS -> Result.success()
        AutoRefreshRunner.Outcome.RETRY -> Result.retry()
    }
}

class KOReaderDailyClockReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action in setOf(Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED, Intent.ACTION_MY_PACKAGE_REPLACED))
            if (context.getSharedPreferences(AutoRefreshConfig.PREFS_NAME, Context.MODE_PRIVATE).getString("source_mode", "") == KOReaderWallpaperSource.MODE)
                com.dmer.neoreaderrecords.AutoRefreshScheduler.reschedule(context)
            else KOReaderDailyScheduler.cancel(context)
    }
}

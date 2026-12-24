package com.dmer.neoreaderrecords

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Neo/微信/混合每日调度；触发后仍调用原Worker，不修改熄屏入口或数据流程。 */
internal object DailyRefreshScheduler {
    const val ACTION = "com.dmer.neoreaderrecords.AUTO_DAILY_REFRESH"
    const val NEXT = "daily_refresh_next_ms"
    const val SOURCE = "daily_refresh_source"
    private const val TIME = "daily_refresh_time"
    private const val STATE = "daily_refresh_state"
    private const val DETAIL = "daily_refresh_detail"
    private const val REQUEST = 33071
    private val sources = setOf("DURATION", "PATH_SESSION", "METADATA_ACCESS", "WEREAD", "MIXED")
    private fun prefs(context: Context) = context.getSharedPreferences(AutoRefreshConfig.PREFS_NAME, Context.MODE_PRIVATE)
    private fun source(context: Context) = prefs(context).getString("source_mode", "DURATION").orEmpty()
    fun supports(context: Context) = source(context) in sources
    private fun active(context: Context) = supports(context) && AutoRefreshConfig.isEnabled(context) &&
        AutoRefreshConfig.mode(context) == AutoRefreshConfig.MODE_DAILY

    /** 使用原请求码和接收器身份，同时清理旧版本的重复闹钟。 */
    @Synchronized fun cancel(context: Context) {
        val manager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager
        val pi = PendingIntent.getBroadcast(context, REQUEST,
            Intent(context, AutoRefreshAlarmReceiver::class.java).setAction(ACTION),
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE)
        if (pi != null) { manager?.cancel(pi); pi.cancel() }
        prefs(context).edit().putLong(NEXT, 0L).putString(STATE, "disabled")
            .remove(SOURCE).remove(TIME).remove(DETAIL).apply()
    }

    @Synchronized fun reschedule(context: Context, now: Long = System.currentTimeMillis()) {
        cancel(context)
        if (!active(context)) return
        val p = prefs(context)
        Poke6Refresh.trace(context, "daily attempt time=${AutoRefreshConfig.dailyTime(context)}")
        val blocked = DailyAlarmPolicy.unavailable(context)
        if (blocked != null) {
            p.edit().putString(STATE, "blocked").putString(DETAIL, blocked).apply()
            AutoRefreshLog.i(context, "Daily schedule blocked source=${source(context)}: $blocked")
            return
        }
        val source = source(context)
        val time = AutoRefreshConfig.dailyTime(context)
        val at = DailyAlarmPolicy.nextTrigger(time, now)
        val pi = PendingIntent.getBroadcast(context, REQUEST,
            Intent(context, AutoRefreshAlarmReceiver::class.java).setAction(ACTION)
                .putExtra(NEXT, at).putExtra(SOURCE, source).putExtra(TIME, time),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        try {
            (context.getSystemService(Context.ALARM_SERVICE) as AlarmManager)
                .setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
            p.edit().putLong(NEXT, at).putString(SOURCE, source).putString(TIME, time)
                .putString(STATE, "requested").remove(DETAIL).apply()
            AutoRefreshLog.i(context, "Daily exact requested source=$source at=$at time=$time")
        } catch (error: Exception) {
            pi.cancel()
            p.edit().putString(STATE, "blocked").putString(DETAIL,
                "系统拒绝定时：${error.javaClass.simpleName}，请检查权限后重新保存每日时间。").apply()
            AutoRefreshLog.i(context, "Daily schedule failed source=$source: ${error.javaClass.simpleName}")
        }
    }

    fun statusText(context: Context): String {
        if (!active(context)) return ""
        DailyAlarmPolicy.unavailable(context)?.let { return "每日未安排：$it 解除限制后请重新保存每日时间。" }
        val p = prefs(context)
        val at = p.getLong(NEXT, 0L)
        if (p.getString(STATE, "") != "requested" || at <= 0L || p.getString(SOURCE, "") != source(context) ||
            p.getString(TIME, "") != AutoRefreshConfig.dailyTime(context))
            return "每日未安排：${p.getString(DETAIL, "请重新保存每日时间。")}"
        val time = SimpleDateFormat("MM-dd HH:mm", Locale.US).format(Date(at))
        return "下次定时：$time（已请求系统安排，实际完成时间还取决于读取和联网）"
    }

    @Synchronized fun receive(context: Context, intent: Intent?, now: Long = System.currentTimeMillis(), enqueue: () -> Unit) {
        val p = prefs(context)
        val at = intent?.getLongExtra(NEXT, 0L) ?: 0L
        val expectedSource = intent?.getStringExtra(SOURCE)
        val expectedTime = intent?.getStringExtra(TIME)
        if (intent?.action != ACTION || !active(context) || at <= 0L || now < at || at != p.getLong(NEXT, 0L) ||
            expectedSource != source(context) || expectedSource != p.getString(SOURCE, "") ||
            expectedTime != AutoRefreshConfig.dailyTime(context) || expectedTime != p.getString(TIME, "")) return
        AutoRefreshLog.i(context, "Daily received source=$expectedSource scheduled=$at actual=$now delayMs=${now - at}")
        reschedule(context, now)
        enqueue()
    }
}

class DailyRefreshClockReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action in setOf(Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED, Intent.ACTION_MY_PACKAGE_REPLACED)) {
            if (DailyRefreshScheduler.supports(context)) AutoRefreshScheduler.reschedule(context)
            else DailyRefreshScheduler.cancel(context)
        }
    }
}

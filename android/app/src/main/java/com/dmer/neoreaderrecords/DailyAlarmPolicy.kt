package com.dmer.neoreaderrecords

import android.app.ActivityManager
import android.app.AlarmManager
import android.content.Context
import android.os.Build
import java.util.Calendar
import java.util.TimeZone

/** 每日调度共用能力与日期规则；不负责触发或读取任何来源。 */
internal object DailyAlarmPolicy {
    fun unavailable(context: Context): String? = runCatching {
        when {
            Build.VERSION.SDK_INT >= 28 && (context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).isBackgroundRestricted &&
                !(Poke6Refresh.active() && Poke6Refresh.exempt(context)) ->
                "后台运行受限，请检查后台与定时权限。"
            Build.VERSION.SDK_INT >= 31 && !(context.getSystemService(Context.ALARM_SERVICE) as AlarmManager).canScheduleExactAlarms() ->
                "系统未允许精确定时，请将应用电池用量设为无限制；仍不可用时请使用熄屏模式。"
            else -> null
        }
    }.getOrElse { "无法检查系统定时能力，请使用熄屏模式。" }

    fun nextTrigger(hhmm: String, now: Long, zone: TimeZone = TimeZone.getDefault()): Long {
        val parts = hhmm.trim().split(":")
        return Calendar.getInstance(zone).apply {
            timeInMillis = now
            set(Calendar.HOUR_OF_DAY, parts.getOrNull(0)?.toIntOrNull()?.coerceIn(0, 23) ?: 22)
            set(Calendar.MINUTE, parts.getOrNull(1)?.toIntOrNull()?.coerceIn(0, 59) ?: 30)
            set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
            if (timeInMillis <= now) add(Calendar.DAY_OF_MONTH, 1)
        }.timeInMillis
    }
}

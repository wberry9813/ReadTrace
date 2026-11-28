package com.dmer.neoreaderrecords

import android.content.Context
import android.content.Intent
import android.os.Build

object AutoRefreshRuntime {
    fun sync(context: Context) {
        val enabled = AutoRefreshConfig.isEnabled(context)
        val screenOffMode = AutoRefreshConfig.mode(context) == AutoRefreshConfig.MODE_SCREEN_OFF
        if (enabled && screenOffMode) {
            AutoRefreshLog.i(context, "runtime sync: start screen-off monitor service")
            runCatching {
                val intent = Intent(context, ScreenOffMonitorService::class.java)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            }.onFailure { AutoRefreshLog.e(context, "start screen-off monitor service failed", it) }
        } else {
            AutoRefreshLog.i(context, "runtime sync: stop screen-off monitor service")
            runCatching {
                context.stopService(Intent(context, ScreenOffMonitorService::class.java))
            }.onFailure { AutoRefreshLog.e(context, "stopService failed", it) }
        }
    }
}

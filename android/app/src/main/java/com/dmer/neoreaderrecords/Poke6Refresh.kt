package com.dmer.neoreaderrecords

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.PowerManager
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

internal object Poke6Refresh {
    fun matches(model: String, boox: Boolean, sdk: Int) =
        boox && sdk == 30 && model.trim().equals("Poke6", ignoreCase = true)

    fun active() = matches(Build.MODEL.orEmpty(), DevicePlatform.isBooxDevice(), Build.VERSION.SDK_INT)

    fun exempt(context: Context) =
        (context.getSystemService(Context.POWER_SERVICE) as PowerManager).isIgnoringBatteryOptimizations(context.packageName)

    fun trace(context: Context, event: String) {
        if (Build.VERSION.SDK_INT < 28 || !active()) return
        val restricted = runCatching { (context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).isBackgroundRestricted }.getOrNull()
        AutoRefreshLog.i(context, "Poke6 $event restricted=$restricted batteryExempt=${runCatching { exempt(context) }.getOrNull()}")
    }

    private val executor = Executors.newSingleThreadExecutor()
    private val pending = ConcurrentHashMap.newKeySet<String>()

    // Only the running foreground monitor owns these events. Never race a second Worker.
    fun dispatch(service: ScreenOffMonitorService, reason: String) {
        if (!active()) return AutoRefreshWorker.enqueue(service, reason)
        val ctx = service.applicationContext
        val key = if (reason.endsWith("_prewarm")) "wake" else reason
        if (!pending.add(key)) {
            AutoRefreshLog.i(ctx, "Poke6 coalesced reason=$reason")
            return
        }
        trace(ctx, "monitor queued reason=$reason")
        executor.execute {
            try {
                if (!AutoRefreshConfig.isEnabled(ctx) || AutoRefreshConfig.mode(ctx) != AutoRefreshConfig.MODE_SCREEN_OFF) {
                    AutoRefreshLog.i(ctx, "Poke6 stale event reason=$reason")
                    return@execute
                }
                val power = ctx.getSystemService(Context.POWER_SERVICE) as PowerManager
                val lock = runCatching {
                    power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ReadTrace:Poke6").apply { acquire(60_000L) }
                }.onFailure { AutoRefreshLog.e(ctx, "Poke6 wake lock failed", it) }.getOrNull()
                try {
                    val result = AutoRefreshRunner.run(ctx, reason, "Poke6Monitor")
                    AutoRefreshLog.i(ctx, "Poke6 monitor finished reason=$reason outcome=$result")
                    if (result == AutoRefreshRunner.Outcome.RETRY) AutoRefreshWorker.enqueue(ctx, reason)
                } finally {
                    runCatching { if (lock?.isHeld == true) lock.release() }
                }
            } catch (e: Exception) {
                AutoRefreshLog.e(ctx, "Poke6 monitor failed reason=$reason", e)
            } finally {
                pending.remove(key)
            }
        }
    }
}

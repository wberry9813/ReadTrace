package com.dmer.neoreaderrecords

import android.app.ActivityManager
import android.app.AlarmManager
import android.content.Context
import android.os.PowerManager
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowBuild

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [30])
class Poke6AlarmTest {
    @Test fun restrictedAlarmRequiresExemptionAndExactDevice() {
        val ctx: Context = RuntimeEnvironment.getApplication()
        ShadowBuild.setManufacturer("ONYX")
        ShadowBuild.setModel("Poke6")
        val alarms = shadowOf(ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager)
        val power = shadowOf(ctx.getSystemService(Context.POWER_SERVICE) as PowerManager)
        shadowOf(ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).setBackgroundRestricted(true)
        power.setIgnoringBatteryOptimizations(ctx.packageName, false)
        DailyRefreshScheduler.reschedule(ctx)
        assertTrue(alarms.scheduledAlarms.isEmpty())
        power.setIgnoringBatteryOptimizations(ctx.packageName, true)
        DailyRefreshScheduler.reschedule(ctx)
        val alarm = alarms.scheduledAlarms.single()
        assertTrue(alarm.allowWhileIdle)
        var calls = 0
        val intent = android.content.Intent(shadowOf(alarm.operation).savedIntent)
        val at = intent.getLongExtra(DailyRefreshScheduler.NEXT, 0)
        repeat(2) { DailyRefreshScheduler.receive(ctx, intent, at) { calls++ } }
        assertEquals(1, calls)
        ShadowBuild.setModel("Poke6S")
        DailyRefreshScheduler.reschedule(ctx)
        assertTrue(alarms.scheduledAlarms.isEmpty())
    }

    @Test fun monitorUsesRunnerAndRespectsExistingInterval() {
        val ctx: Context = RuntimeEnvironment.getApplication()
        ShadowBuild.setManufacturer("ONYX")
        ShadowBuild.setModel("Poke6")
        val prefs = ctx.getSharedPreferences(AutoRefreshConfig.PREFS_NAME, Context.MODE_PRIVATE)
        val last = System.currentTimeMillis()
        prefs.edit().putString(AutoRefreshConfig.KEY_AUTO_MODE, AutoRefreshConfig.MODE_SCREEN_OFF)
            .putLong(AutoRefreshConfig.KEY_LAST_TRIGGER_MS, last).commit()
        val service = org.robolectric.Robolectric.buildService(ScreenOffMonitorService::class.java).create()
        try {
            Poke6Refresh.dispatch(service.get(), "screen_off")
            val files = SafeLogStore.candidates(ctx, SafeLogStore.AUTO_REFRESH_LOG_NAME)
            for (i in 1..100) {
                if (files.any { it.exists() && it.readText().contains("Poke6 monitor finished") }) break
                Thread.sleep(20)
            }
            assertTrue(files.any { it.exists() && it.readText().contains("Poke6Monitor skip by debounce") })
            assertEquals(last, prefs.getLong(AutoRefreshConfig.KEY_LAST_TRIGGER_MS, 0))
        } finally {
            service.destroy()
        }
    }
}

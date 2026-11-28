package com.dmer.neoreaderrecords

import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.os.Build
import androidx.annotation.RequiresApi
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [24, 26, 28])
class AutoRefreshRuntimeCompatibilityTest {
    private lateinit var context: RecordingContext
    private fun prefs() = context.getSharedPreferences(AutoRefreshConfig.PREFS_NAME, Context.MODE_PRIVATE)

    @Before fun setup() {
        context = RecordingContext(RuntimeEnvironment.getApplication())
        prefs().edit().clear().putBoolean(AutoRefreshConfig.KEY_AUTO_ENABLED, true)
            .putString(AutoRefreshConfig.KEY_AUTO_MODE, AutoRefreshConfig.MODE_SCREEN_OFF)
            .putLong(AutoRefreshConfig.KEY_LAST_TRIGGER_MS, 123L)
            .putLong(AutoRefreshConfig.KEY_WEREAD_LAST_PREWARM_MS, 456L)
            .putLong("koreader_auto_last_success_ms", 789L).commit()
    }

    @Test fun screenOffStartsExistingMonitorOnBothSidesOfAndroid8BoundaryWithoutChangingClocks() {
        AutoRefreshRuntime.sync(context)
        assertEquals(listOf(ScreenOffMonitorService::class.java.name), context.started.map { it.component?.className })
        assertEquals(if (Build.VERSION.SDK_INT >= 26) 1 else 0, context.foregroundStarts)
        assertEquals(if (Build.VERSION.SDK_INT < 26) 1 else 0, context.legacyStarts)
        clocksUnchanged()
    }

    @Test fun dailyAndDisabledScreenOffStillStopTheSameMonitorWithoutStartingOrChangingClocks() {
        prefs().edit().putString(AutoRefreshConfig.KEY_AUTO_MODE, AutoRefreshConfig.MODE_DAILY).commit()
        AutoRefreshRuntime.sync(context)
        prefs().edit().putString(AutoRefreshConfig.KEY_AUTO_MODE, AutoRefreshConfig.MODE_SCREEN_OFF)
            .putBoolean(AutoRefreshConfig.KEY_AUTO_ENABLED, false).commit()
        AutoRefreshRuntime.sync(context)
        assertEquals(2, context.stopped.size)
        assertTrue(context.stopped.all { it.component?.className == ScreenOffMonitorService::class.java.name })
        assertTrue(context.started.isEmpty())
        clocksUnchanged()
    }

    private fun clocksUnchanged() {
        assertEquals(123L, prefs().getLong(AutoRefreshConfig.KEY_LAST_TRIGGER_MS, 0L))
        assertEquals(456L, prefs().getLong(AutoRefreshConfig.KEY_WEREAD_LAST_PREWARM_MS, 0L))
        assertEquals(789L, prefs().getLong("koreader_auto_last_success_ms", 0L))
    }

    private class RecordingContext(base: Context) : ContextWrapper(base) {
        val started = mutableListOf<Intent>()
        val stopped = mutableListOf<Intent>()
        var legacyStarts = 0
        var foregroundStarts = 0
        override fun startService(service: Intent): ComponentName? {
            legacyStarts++; started += service; return service.component
        }
        @RequiresApi(26)
        override fun startForegroundService(service: Intent): ComponentName? {
            foregroundStarts++; started += service; return service.component
        }
        override fun stopService(service: Intent): Boolean { stopped += service; return true }
    }
}

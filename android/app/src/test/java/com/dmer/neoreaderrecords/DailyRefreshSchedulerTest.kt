package com.dmer.neoreaderrecords

import android.app.ActivityManager
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.dmer.neoreaderrecords.koreader.KOReaderDailyAlarmReceiver
import com.dmer.neoreaderrecords.koreader.KOReaderDailyScheduler
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlarmManager

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [35])
class DailyRefreshSchedulerTest {
    private lateinit var context: Context
    private lateinit var manager: AlarmManager
    private val now = 1795845600000L
    private fun prefs() = context.getSharedPreferences(AutoRefreshConfig.PREFS_NAME, Context.MODE_PRIVATE)
    private fun alarms() = shadowOf(manager).scheduledAlarms
    private fun intent() = Intent(shadowOf(alarms().single().operation).savedIntent)
    private fun source(value: String) { prefs().edit().putString("source_mode", value).commit() }
    private fun clocksUnchanged() {
        assertEquals(123L, prefs().getLong(AutoRefreshConfig.KEY_LAST_TRIGGER_MS, 0L))
        assertEquals(456L, prefs().getLong(AutoRefreshConfig.KEY_WEREAD_LAST_PREWARM_MS, 0L))
        assertEquals(789L, prefs().getLong("koreader_auto_last_success_ms", 0L))
    }
    @Before fun setup() {
        context = RuntimeEnvironment.getApplication()
        manager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        ShadowAlarmManager.setAutoSchedule(false)
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        shadowOf(context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).setBackgroundRestricted(false)
        prefs().edit().clear().putString("source_mode", "DURATION")
            .putBoolean(AutoRefreshConfig.KEY_AUTO_ENABLED, true)
            .putString(AutoRefreshConfig.KEY_AUTO_MODE, AutoRefreshConfig.MODE_DAILY)
            .putString(AutoRefreshConfig.KEY_DAILY_TIME, "22:30")
            .putLong(AutoRefreshConfig.KEY_LAST_TRIGGER_MS, 123L)
            .putLong(AutoRefreshConfig.KEY_WEREAD_LAST_PREWARM_MS, 456L)
            .putLong("koreader_auto_last_success_ms", 789L).commit()
    }

    @Test fun allExistingSourcesUseOneExactIdleAllowedAlarmAndOriginalReceiver() {
        for (value in listOf("DURATION", "WEREAD", "MIXED", "PATH_SESSION", "METADATA_ACCESS")) {
            source(value); DailyRefreshScheduler.reschedule(context, now)
            val alarm = alarms().single()
            assertEquals(AlarmManager.RTC_WAKEUP, alarm.type)
            assertEquals(0L, alarm.windowLengthMs); assertEquals(0L, alarm.interval)
            assertTrue(alarm.allowWhileIdle)
            assertEquals(AutoRefreshAlarmReceiver::class.java.name, intent().component?.className)
            assertEquals(value, intent().getStringExtra(DailyRefreshScheduler.SOURCE))
            assertTrue(DailyRefreshScheduler.statusText(context).startsWith("下次定时"))
            clocksUnchanged()
        }
    }

    @Test fun collageReusesTheExistingDailyAlarmForEverySourceWithoutChangingItsCount() {
        prefs().edit().putString("wallpaper_mode","COLLAGE").putInt("cover_collage_count",12).commit()
        for(value in listOf("DURATION","PATH_SESSION","METADATA_ACCESS","WEREAD","MIXED","KOREADER")) {
            source(value); AutoRefreshScheduler.reschedule(context)
            assertEquals(1,alarms().size)
            assertEquals(if(value=="KOREADER") KOReaderDailyAlarmReceiver::class.java.name else AutoRefreshAlarmReceiver::class.java.name, intent().component?.className)
            assertEquals(12,prefs().getInt("cover_collage_count",0));clocksUnchanged()
        }
    }

    @Test fun missingExactCapabilityCancelsPlanAndNeverFallsBackToInexactRepeating() {
        DailyRefreshScheduler.reschedule(context, now)
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        DailyRefreshScheduler.reschedule(context, now)
        assertTrue(alarms().isEmpty())
        assertEquals(0L, prefs().getLong(DailyRefreshScheduler.NEXT, -1L))
        assertTrue(DailyRefreshScheduler.statusText(context).contains("系统未允许"))
        clocksUnchanged()
    }

    @Test fun backgroundRestrictionBlocksNeoWeReadAndMixedWithoutUpdatingSuccessfulClocks() {
        shadowOf(context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).setBackgroundRestricted(true)
        for (value in listOf("DURATION", "WEREAD", "MIXED")) {
            source(value); DailyRefreshScheduler.reschedule(context, now)
            assertTrue(alarms().isEmpty())
            assertTrue(DailyRefreshScheduler.statusText(context).contains("后台运行受限"))
        }
        clocksUnchanged()
    }

    @Test fun validDeliveryReplansNextDayBeforeCallingOriginalWorkEntryAndIgnoresReplay() {
        source("WEREAD"); DailyRefreshScheduler.reschedule(context, now)
        val event = intent(); val at = prefs().getLong(DailyRefreshScheduler.NEXT, 0L)
        var enqueued = 0
        DailyRefreshScheduler.receive(context, event, at + 100) {
            assertTrue(prefs().getLong(DailyRefreshScheduler.NEXT, 0L) > at)
            assertEquals("WEREAD", prefs().getString(DailyRefreshScheduler.SOURCE, ""))
            enqueued++
        }
        DailyRefreshScheduler.receive(context, event, at + 200) { enqueued++ }
        assertEquals(1, enqueued); assertEquals(1, alarms().size)
        clocksUnchanged()
    }

    @Test fun sameMinuteSourceChangeRejectsPreviousSourceEvenWhenTriggerTimestampIsIdentical() {
        DailyRefreshScheduler.reschedule(context, now)
        val neo = intent(); val at = prefs().getLong(DailyRefreshScheduler.NEXT, 0L)
        source("WEREAD"); DailyRefreshScheduler.reschedule(context, now)
        assertEquals(at, prefs().getLong(DailyRefreshScheduler.NEXT, 0L))
        var count = 0
        DailyRefreshScheduler.receive(context, neo, at) { count++ }
        assertEquals(0, count)
        DailyRefreshScheduler.receive(context, intent(), at) { count++ }
        assertEquals(1, count)
    }

    @Test fun changedTimeLegacyWrongAndEarlyBroadcastsNeverEnqueue() {
        DailyRefreshScheduler.reschedule(context, now)
        val event = intent(); val at = prefs().getLong(DailyRefreshScheduler.NEXT, 0L)
        var count = 0
        DailyRefreshScheduler.receive(context, Intent(DailyRefreshScheduler.ACTION), at) { count++ }
        DailyRefreshScheduler.receive(context, Intent(event).setAction("wrong"), at) { count++ }
        DailyRefreshScheduler.receive(context, event, at - 1) { count++ }
        prefs().edit().putString(AutoRefreshConfig.KEY_DAILY_TIME, "21:30").commit()
        DailyRefreshScheduler.reschedule(context, now)
        DailyRefreshScheduler.receive(context, event, at) { count++ }
        assertEquals(0, count); clocksUnchanged()
    }

    @Test fun turningOffAutoOrSwitchingToScreenOffCancelsPlanAndRejectsInFlightBroadcast() {
        DailyRefreshScheduler.reschedule(context, now)
        val event = intent(); val at = prefs().getLong(DailyRefreshScheduler.NEXT, 0L)
        prefs().edit().putBoolean(AutoRefreshConfig.KEY_AUTO_ENABLED, false).commit()
        AutoRefreshScheduler.reschedule(context)
        assertTrue(alarms().isEmpty())
        var count = 0
        DailyRefreshScheduler.receive(context, event, at) { count++ }
        prefs().edit().putBoolean(AutoRefreshConfig.KEY_AUTO_ENABLED, true)
            .putString(AutoRefreshConfig.KEY_AUTO_MODE, AutoRefreshConfig.MODE_SCREEN_OFF).commit()
        AutoRefreshScheduler.reschedule(context)
        DailyRefreshScheduler.receive(context, event, at) { count++ }
        assertEquals(0, count); assertTrue(alarms().isEmpty())
        assertEquals(AutoRefreshConfig.MODE_SCREEN_OFF, AutoRefreshConfig.mode(context))
        clocksUnchanged()
    }

    @Test fun switchingBetweenKoReaderAndOtherSourcesAlwaysLeavesOnlyCurrentAlarm() {
        AutoRefreshScheduler.reschedule(context)
        val old = intent(); val at = prefs().getLong(DailyRefreshScheduler.NEXT, 0L)
        source("KOREADER"); AutoRefreshScheduler.reschedule(context)
        assertEquals(KOReaderDailyAlarmReceiver::class.java.name, intent().component?.className)
        assertEquals(0L, prefs().getLong(DailyRefreshScheduler.NEXT, -1L))
        var count = 0
        DailyRefreshScheduler.receive(context, old, at) { count++ }
        assertEquals(0, count)
        source("MIXED"); AutoRefreshScheduler.reschedule(context)
        assertEquals(AutoRefreshAlarmReceiver::class.java.name, intent().component?.className)
        assertEquals(0L, prefs().getLong(KOReaderDailyScheduler.NEXT, -1L))
        clocksUnchanged()
    }

    @Test fun migratingLegacyRepeatingPendingIntentLeavesOnlyOneExactSingleAlarm() {
        val old = PendingIntent.getBroadcast(context, 33071,
            Intent(context, AutoRefreshAlarmReceiver::class.java).setAction(DailyRefreshScheduler.ACTION),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        manager.setInexactRepeating(AlarmManager.RTC_WAKEUP, now, AlarmManager.INTERVAL_DAY, old)
        assertEquals(AlarmManager.INTERVAL_DAY, alarms().single().interval)
        AutoRefreshScheduler.reschedule(context)
        assertEquals(0L, alarms().single().interval)
        assertEquals(0L, alarms().single().windowLengthMs)
        clocksUnchanged()
    }

    @Test fun clockAndUpgradeEventsReplanOnlyTheirOwnSourceAndIgnoreUnrelatedBroadcasts() {
        AutoRefreshScheduler.reschedule(context)
        val receiver = DailyRefreshClockReceiver()
        val first = alarms().single()
        receiver.onReceive(context, Intent("unrelated"))
        assertSame(first, alarms().single())
        receiver.onReceive(context, Intent(Intent.ACTION_MY_PACKAGE_REPLACED))
        assertEquals(1, alarms().size)
        assertEquals(AutoRefreshAlarmReceiver::class.java.name, intent().component?.className)
        source("KOREADER"); AutoRefreshScheduler.reschedule(context)
        val ko = alarms().single()
        receiver.onReceive(context, Intent(Intent.ACTION_TIMEZONE_CHANGED))
        assertSame(ko, alarms().single())
        clocksUnchanged()
    }
}

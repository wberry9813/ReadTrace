package com.dmer.neoreaderrecords.koreader

import android.app.ActivityManager
import android.app.AlarmManager
import android.content.Context
import android.content.Intent
import com.dmer.neoreaderrecords.AutoRefreshAlarmReceiver
import com.dmer.neoreaderrecords.AutoRefreshConfig
import com.dmer.neoreaderrecords.AutoRefreshScheduler
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlarmManager
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [35])
class KOReaderDailySchedulerTest {
    private lateinit var context: Context
    private lateinit var manager: AlarmManager
    private fun prefs() = context.getSharedPreferences(AutoRefreshConfig.PREFS_NAME, Context.MODE_PRIVATE)
    private val now = 1795845600000L
    @Before fun setup() {
        context = RuntimeEnvironment.getApplication()
        manager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        ShadowAlarmManager.setAutoSchedule(false)
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        shadowOf(context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).setBackgroundRestricted(false)
        prefs().edit().clear().putString("source_mode", "KOREADER")
            .putBoolean(AutoRefreshConfig.KEY_AUTO_ENABLED, true)
            .putString(AutoRefreshConfig.KEY_AUTO_MODE, AutoRefreshConfig.MODE_DAILY)
            .putString(AutoRefreshConfig.KEY_DAILY_TIME, "22:30")
            .putLong(AutoRefreshConfig.KEY_LAST_TRIGGER_MS, 123L)
            .putLong(AutoRefreshConfig.KEY_WEREAD_LAST_PREWARM_MS, 456L).commit()
    }
    private fun alarms() = shadowOf(manager).scheduledAlarms
    private fun pending() = shadowOf(alarms().single().operation).savedIntent
    private fun oldClocksUnchanged() {
        assertEquals(123L, prefs().getLong(AutoRefreshConfig.KEY_LAST_TRIGGER_MS, 0L))
        assertEquals(456L, prefs().getLong(AutoRefreshConfig.KEY_WEREAD_LAST_PREWARM_MS, 0L))
    }

    @Test fun requestsOneExactIdleAllowedAlarmWithoutUsingOriginalReceiverOrClocks() {
        KOReaderDailyScheduler.reschedule(context, now)
        val alarm = alarms().single()
        assertEquals(AlarmManager.RTC_WAKEUP, alarm.type)
        assertEquals(0L, alarm.windowLengthMs)
        assertEquals(0L, alarm.interval)
        assertTrue(alarm.allowWhileIdle)
        assertEquals(KOReaderDailyAlarmReceiver::class.java.name, pending().component?.className)
        assertEquals(alarm.triggerAtTime, prefs().getLong(KOReaderDailyScheduler.NEXT, 0L))
        oldClocksUnchanged()
    }

    @Test fun missingExactCapabilityCancelsOldPlanAndReportsFailureWithoutInexactFallback() {
        KOReaderDailyScheduler.reschedule(context, now)
        ShadowAlarmManager.setCanScheduleExactAlarms(false)
        KOReaderDailyScheduler.reschedule(context, now)
        assertTrue(alarms().isEmpty())
        assertEquals(0L, prefs().getLong(KOReaderDailyScheduler.NEXT, -1L))
        assertTrue(KOReaderDailyScheduler.statusText(context).contains("系统未允许"))
        oldClocksUnchanged()
    }

    @Test fun residualUidRestrictionIsReportedEvenWhenExactCapabilityIsAllowed() {
        shadowOf(context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).setBackgroundRestricted(true)
        KOReaderDailyScheduler.reschedule(context, now)
        assertTrue(alarms().isEmpty())
        assertTrue(KOReaderDailyScheduler.statusText(context).contains("后台运行受限"))
    }

    @Test fun disablingAutoOrSelectingScreenOffCancelsDailyPlan() {
        KOReaderDailyScheduler.reschedule(context, now)
        prefs().edit().putBoolean(AutoRefreshConfig.KEY_AUTO_ENABLED, false).commit()
        KOReaderDailyScheduler.reschedule(context, now)
        assertTrue(alarms().isEmpty())
        prefs().edit().putBoolean(AutoRefreshConfig.KEY_AUTO_ENABLED, true)
            .putString(AutoRefreshConfig.KEY_AUTO_MODE, AutoRefreshConfig.MODE_SCREEN_OFF).commit()
        KOReaderDailyScheduler.reschedule(context, now)
        assertTrue(alarms().isEmpty())
    }

    @Test fun validDeliverySchedulesNextDayBeforeEnqueueAndRejectsDuplicateDelivery() {
        KOReaderDailyScheduler.reschedule(context, now)
        val intent = pending()
        val at = prefs().getLong(KOReaderDailyScheduler.NEXT, 0L)
        var count = 0
        KOReaderDailyScheduler.receive(context, intent, at + 1000) {
            assertTrue(prefs().getLong(KOReaderDailyScheduler.NEXT, 0L) > at)
            count++
        }
        KOReaderDailyScheduler.receive(context, intent, at + 2000) { count++ }
        assertEquals(1, count)
        assertEquals(1, alarms().size)
        oldClocksUnchanged()
    }

    @Test fun staleWrongActionEarlyAndOtherSourceBroadcastsNeverEnqueue() {
        KOReaderDailyScheduler.reschedule(context, now)
        val old = Intent(pending())
        val at = prefs().getLong(KOReaderDailyScheduler.NEXT, 0L)
        var count = 0
        KOReaderDailyScheduler.receive(context, old, at - 1) { count++ }
        KOReaderDailyScheduler.receive(context, Intent(old).setAction("wrong"), at) { count++ }
        prefs().edit().putString(AutoRefreshConfig.KEY_DAILY_TIME, "21:30").commit()
        KOReaderDailyScheduler.reschedule(context, now)
        KOReaderDailyScheduler.receive(context, old, at) { count++ }
        val current = Intent(pending())
        prefs().edit().putString("source_mode", "WEREAD").commit()
        KOReaderDailyScheduler.receive(context, current, at) { count++ }
        assertEquals(0, count)
        oldClocksUnchanged()
    }

    @Test fun otherSourcesUseOriginalReceiverWithExactDailyAlarmAndCancelKoReaderPlan() {
        AutoRefreshScheduler.reschedule(context)
        assertEquals(KOReaderDailyAlarmReceiver::class.java.name, pending().component?.className)
        for (source in listOf("DURATION", "WEREAD", "MIXED")) {
            prefs().edit().putString("source_mode", source).commit()
            AutoRefreshScheduler.reschedule(context)
            val alarm = alarms().single()
            assertEquals(0L, alarm.interval)
            assertEquals(0L, alarm.windowLengthMs)
            assertTrue(alarm.allowWhileIdle)
            assertEquals(AutoRefreshAlarmReceiver::class.java.name, pending().component?.className)
            assertEquals(0L, prefs().getLong(KOReaderDailyScheduler.NEXT, -1L))
        }
        oldClocksUnchanged()
    }

    @Test fun dailyTimeMovesToNextLocalDayAndHandlesDstWithoutFixed24HourDrift() {
        val zone = TimeZone.getTimeZone("America/New_York")
        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).apply { timeZone = zone }
        val before = fmt.parse("2026-03-07 08:00:00")!!.time
        val next = KOReaderDailyScheduler.nextTrigger("08:00", before, zone)
        assertEquals("2026-03-08 08:00:00", fmt.format(next))
        assertEquals(23L * 60 * 60 * 1000, next - before)
        val later = fmt.parse("2026-11-28 23:59:59")!!.time
        assertEquals("2026-11-29 00:01:00", fmt.format(KOReaderDailyScheduler.nextTrigger("00:01", later, zone)))
    }

    @Test fun clockAndUpgradeEventsOnlyReplanKoReaderAndLeaveOriginalAlarmUntouched() {
        AutoRefreshScheduler.reschedule(context)
        val receiver = KOReaderDailyClockReceiver()
        receiver.onReceive(context, Intent(Intent.ACTION_MY_PACKAGE_REPLACED))
        assertEquals(KOReaderDailyAlarmReceiver::class.java.name, pending().component?.className)
        val next = prefs().getLong(KOReaderDailyScheduler.NEXT, 0L)
        receiver.onReceive(context, Intent("unrelated"))
        assertEquals(next, prefs().getLong(KOReaderDailyScheduler.NEXT, 0L))
        prefs().edit().putString("source_mode", "WEREAD").commit()
        AutoRefreshScheduler.reschedule(context)
        val oldAlarm = alarms().single()
        receiver.onReceive(context, Intent(Intent.ACTION_TIMEZONE_CHANGED))
        assertSame(oldAlarm, alarms().single())
        oldClocksUnchanged()
    }
}

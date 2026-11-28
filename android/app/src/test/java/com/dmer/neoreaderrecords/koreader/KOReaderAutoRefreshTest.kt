package com.dmer.neoreaderrecords.koreader

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.graphics.Bitmap
import com.dmer.neoreaderrecords.AutoRefreshConfig
import com.dmer.neoreaderrecords.AutoRefreshRunner
import com.dmer.neoreaderrecords.AutoWallpaperGenerator
import com.dmer.neoreaderrecords.WallpaperFileStore
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [28])
class KOReaderAutoRefreshTest {
    private lateinit var context: Context
    private lateinit var output: File
    private fun prefs() = context.getSharedPreferences(AutoRefreshConfig.PREFS_NAME, Context.MODE_PRIVATE)
    private var time = 1_000_000L
    private var inputSignature = "data-1"
    private var builds = 0
    private var saves = 0
    private val waits = mutableListOf<Long>()

    @Before fun setup() {
        context = RuntimeEnvironment.getApplication()
        output = File(context.cacheDir, "ko-auto-existing-wallpaper").apply { writeText("original-image") }
        prefs().edit().clear().putString("source_mode", "KOREADER").putString("wallpaper_mode", "STATS")
            .putBoolean(AutoRefreshConfig.KEY_AUTO_ENABLED, true).putString(AutoRefreshConfig.KEY_AUTO_MODE, AutoRefreshConfig.MODE_SCREEN_OFF)
            .putInt(AutoRefreshConfig.KEY_SCREEN_OFF_MIN_INTERVAL, 1)
            .putLong(AutoRefreshConfig.KEY_LAST_TRIGGER_MS, 12345L).putString(AutoRefreshConfig.KEY_LAST_REASON, "original-source")
            .putLong(AutoRefreshConfig.KEY_WEREAD_LAST_PREWARM_MS, 6789L).commit()
        context.getSharedPreferences(KOReaderWallpaperSource.PREFS, Context.MODE_PRIVATE).edit().clear()
            .putString("path", File(context.cacheDir, "missing-auto-statistics.sqlite3").path).commit()
    }
    private fun image(signature: String = inputSignature) = AutoWallpaperGenerator.PreviewResult(
        Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888), "fixture", signature)
    private fun build(decide: (String) -> Boolean): AutoWallpaperGenerator.PreviewResult? {
        builds++
        return if (decide(inputSignature)) image() else null
    }
    private fun save(bitmap: Bitmap, reason: String): WallpaperFileStore.SaveResult {
        assertFalse(bitmap.isRecycled); saves++; output.writeText("$inputSignature:$reason")
        return WallpaperFileStore.SaveResult(true, output.path, "saved")
    }
    private fun engine() = KOReaderAutoRefreshEngine(context, build = ::build, save = ::save, delay = { waits += it }, now = { time })

    @Test fun successfulScreenOffUsesIndependentClockAndDoesNotTouchNeoOrWeReadState() {
        assertEquals(AutoRefreshRunner.Outcome.SUCCESS, engine().run("screen_off", "test"))
        assertEquals(1, saves); assertEquals(listOf(1500L), waits)
        assertEquals(time, prefs().getLong(KOReaderAutoRefresh.LAST_SUCCESS, 0L))
        assertEquals(12345L, prefs().getLong(AutoRefreshConfig.KEY_LAST_TRIGGER_MS, 0L))
        assertEquals("original-source", prefs().getString(AutoRefreshConfig.KEY_LAST_REASON, ""))
        assertEquals(6789L, prefs().getLong(AutoRefreshConfig.KEY_WEREAD_LAST_PREWARM_MS, 0L))
    }

    @Test fun unchangedWakeSkipsRenderAndSaveWithoutAdvancingSuccessfulClock() {
        engine().run("screen_off", "test")
        time += 2000L; engine().run("user_present_prewarm", "test")
        assertEquals(1, saves)
        assertEquals(1_000_000L, prefs().getLong(KOReaderAutoRefresh.LAST_SUCCESS, 0L))
        assertEquals("unchanged", prefs().getString(KOReaderAutoRefresh.LAST_STATUS, ""))
    }

    @Test fun screenOffIntervalIsHonoredAndChangedWakeCanRepairLateFlush() {
        engine().run("screen_off", "test")
        time += 1000; inputSignature = "late-flush-data"
        engine().run("screen_off", "test")
        assertEquals(1, saves); assertEquals("interval", prefs().getString(KOReaderAutoRefresh.LAST_STATUS, ""))
        engine().run("user_present_prewarm", "test")
        assertEquals(2, saves); assertEquals(inputSignature, prefs().getString(KOReaderAutoRefresh.LAST_SIGNATURE, ""))
    }

    @Test fun removedWallpaperIsRebuiltEvenWhenReadingDataDidNotChange() {
        engine().run("screen_off", "test")
        assertTrue(output.delete())
        time += 1000
        engine().run("user_present_prewarm", "test")
        assertEquals(2, saves); assertTrue(output.isFile)
    }

    @Test fun wallpaperOverwrittenByAnotherSourceIsRestoredWithoutTouchingItsClock() {
        engine().run("screen_off", "test")
        output.writeText("Neo or WeRead image")
        time += 1000
        engine().run("screen_off", "test")
        assertEquals(2, saves); assertTrue(output.readText().startsWith(inputSignature))
        assertEquals(12345L, prefs().getLong(AutoRefreshConfig.KEY_LAST_TRIGGER_MS, 0L))
    }

    @Test fun disabledWrongSourceAndUnrelatedOnyxEventsNeverBuild() {
        prefs().edit().putBoolean(AutoRefreshConfig.KEY_AUTO_ENABLED, false).commit()
        engine().run("screen_off", "test")
        prefs().edit().putBoolean(AutoRefreshConfig.KEY_AUTO_ENABLED, true).putString("source_mode", "DURATION").commit()
        engine().run("screen_off", "test")
        prefs().edit().putString("source_mode", "KOREADER").commit()
        engine().run("book_content_changed", "test")
        assertEquals(0, builds); assertEquals(0, saves)
    }

    @Test fun dailyModeUsesAlarmOnlyAndDoesNotUseScreenOffDebounce() {
        prefs().edit().putString(AutoRefreshConfig.KEY_AUTO_MODE, AutoRefreshConfig.MODE_DAILY)
            .putLong(KOReaderAutoRefresh.LAST_SUCCESS, time - 1).commit()
        engine().run("screen_off", "test"); engine().run("user_present_prewarm", "test")
        assertEquals(0, builds)
        engine().run("daily_alarm", "test")
        assertEquals(1, saves)
        assertFalse(KOReaderAutoRefresh.accepts(AutoRefreshConfig.MODE_SCREEN_OFF, "daily_alarm"))
    }

    @Test fun busyDatabaseRetriesBoundedlyAndOnlySuccessAdvancesClock() {
        val worker = KOReaderAutoRefreshEngine(context, build = { decide ->
            builds++
            if (builds < 3) throw KOReaderReadException("ACTIVE_JOURNAL", "busy")
            if (decide(inputSignature)) image() else null
        }, save = ::save, delay = { waits += it }, now = { time })
        assertEquals(AutoRefreshRunner.Outcome.SUCCESS, worker.run("screen_off", "test"))
        assertEquals(3, builds); assertEquals(1, saves)
        assertEquals(listOf(1500L, 700L, 1400L), waits)
    }

    @Test fun exhaustedBusyDatabaseKeepsOldImageAndRequestsWorkManagerRetry() {
        val worker = KOReaderAutoRefreshEngine(context, build = { builds++; throw KOReaderReadException("SOURCE_CHANGED", "changed") },
            save = ::save, delay = { waits += it }, now = { time })
        assertEquals(AutoRefreshRunner.Outcome.RETRY, worker.run("screen_off", "test"))
        assertEquals(3, builds); assertEquals(0, saves)
        assertEquals("original-image", output.readText())
        assertFalse(prefs().contains(KOReaderAutoRefresh.LAST_SUCCESS))
    }

    @Test fun realMissingSourceIsNotRetriedOrAllowedToOverwriteExistingWallpaper() {
        val worker = KOReaderAutoRefreshEngine(context, save = ::save, delay = {}, now = { time })
        assertEquals(AutoRefreshRunner.Outcome.SUCCESS, worker.run("screen_off", "test"))
        assertEquals(0, saves); assertEquals("original-image", output.readText())
        assertTrue(prefs().getString(KOReaderAutoRefresh.LAST_ERROR, "")!!.contains("NOT_FOUND"))
        assertFalse(prefs().contains(KOReaderAutoRefresh.LAST_SUCCESS))
    }

    @Test fun switchingSourceDuringBuildDiscardsBitmapInsteadOfPublishingOldKOReaderResult() {
        val bitmap = image()
        val worker = KOReaderAutoRefreshEngine(context, build = { decide ->
            assertTrue(decide(inputSignature)); prefs().edit().putString("source_mode", "MIXED").commit(); bitmap
        }, save = ::save, delay = {}, now = { time })
        worker.run("screen_off", "test")
        assertTrue(bitmap.bitmap.isRecycled); assertEquals(0, saves)
        assertEquals("original-image", output.readText())
    }

    @Test fun changingRenderSettingsOrCancellationDuringBuildAlsoDiscardsResult() {
        for (cancelled in listOf(false, true)) {
            var stopped = false
            val worker = KOReaderAutoRefreshEngine(context, isStopped = { stopped }, build = { decide ->
                assertTrue(decide(inputSignature))
                if (cancelled) stopped = true else prefs().edit().putString("receipt_title", "changed-title").commit()
                image()
            }, save = ::save, delay = {}, now = { time })
            worker.run("screen_off", "test")
            assertEquals(0, saves)
        }
    }

    @Test fun failedSaveDoesNotAdvanceSuccessfulClockOrFingerprint() {
        val worker = KOReaderAutoRefreshEngine(context, build = ::build, save = { _, _ -> WallpaperFileStore.SaveResult(false, "", "disk full") },
            delay = {}, now = { time })
        assertEquals(AutoRefreshRunner.Outcome.RETRY, worker.run("screen_off", "test"))
        assertFalse(prefs().contains(KOReaderAutoRefresh.LAST_SUCCESS)); assertFalse(prefs().contains(KOReaderAutoRefresh.LAST_SIGNATURE))
    }

    @Test fun sharedRunnerDispatchesKOReaderBeforeNeoStoreMaintenanceAndKeepsOldRemoteSkip() {
        prefs().edit().putBoolean(AutoRefreshConfig.KEY_READING_DATA_STORE_ENABLED, true).commit()
        assertEquals(AutoRefreshRunner.Outcome.SUCCESS, AutoRefreshRunner.run(context, "book_content_changed", "test"))
        assertFalse(prefs().contains("reading_store_last_sync_attempt_ms"))
        for (source in listOf("WEREAD", "MIXED")) {
            prefs().edit().putString("source_mode", source).putString("wallpaper_mode", "CALENDAR").commit()
            assertEquals(AutoRefreshRunner.Outcome.SUCCESS, AutoRefreshRunner.run(context, "screen_off", "test"))
            assertEquals(12345L, prefs().getLong(AutoRefreshConfig.KEY_LAST_TRIGGER_MS, 0L))
            assertEquals(6789L, prefs().getLong(AutoRefreshConfig.KEY_WEREAD_LAST_PREWARM_MS, 0L))
        }
        prefs().edit().putString("source_mode", "DURATION").putString("wallpaper_mode", "COVER")
            .putBoolean(AutoRefreshConfig.KEY_READING_DATA_STORE_ENABLED, false).putString("auto_last_book_key", "empty").commit()
        assertEquals(AutoRefreshRunner.Outcome.SUCCESS, AutoRefreshRunner.run(context, "screen_off", "test"))
        assertFalse(prefs().contains(KOReaderAutoRefresh.LAST_SUCCESS))
    }

    @Test fun fingerprintChangesWithProgressStatusRangeAndRenderSettingsEvenIfStatisticsAreUnchanged() {
        val source = File(context.cacheDir, "signature.sqlite3").apply { delete() }
        SQLiteDatabase.openOrCreateDatabase(source, null).use { db ->
            db.execSQL("CREATE TABLE book(id INTEGER,title TEXT,authors TEXT)")
            db.execSQL("CREATE TABLE page_stat_data(id_book INTEGER,start_time INTEGER,duration INTEGER)")
        }
        val report = KOReaderStatisticsReader(KOReaderSnapshotReader(context.cacheDir)).read(source)
        val book = KOReaderBookMetadata(File(context.cacheDir, "book.epub"), "a".repeat(32), "book", null, KOReaderBookState.READING, 0.25, emptyList())
        val metadata = KOReaderMetadataReport(mapOf(1L to book), listOf(book), emptyList())
        val initial = KOReaderAutoSignature.create(report, metadata, "settings1")
        assertNotEquals(initial, KOReaderAutoSignature.create(report, metadata.copy(matched = mapOf(1L to book.copy(progress = 0.5))), "settings1"))
        assertNotEquals(initial, KOReaderAutoSignature.create(report, metadata.copy(matched = mapOf(1L to book.copy(state = KOReaderBookState.COMPLETE))), "settings1"))
        assertNotEquals(initial, KOReaderAutoSignature.create(report.copy(range = KOReaderDateRange(1, 2)), metadata, "settings1"))
        assertNotEquals(initial, KOReaderAutoSignature.create(report, metadata, "settings2"))
        assertEquals(initial, KOReaderAutoSignature.create(report, metadata, "settings1"))
    }
}

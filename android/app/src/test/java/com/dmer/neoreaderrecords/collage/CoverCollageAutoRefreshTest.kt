package com.dmer.neoreaderrecords.collage

import android.content.Context
import android.graphics.Bitmap
import com.dmer.neoreaderrecords.*
import com.dmer.neoreaderrecords.koreader.KOReaderReadException
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [24, 33])
class CoverCollageAutoRefreshTest {
    private lateinit var context: Context
    private lateinit var output: File
    private var time = 1_000_000L
    private var signature = "data-1"
    private var builds = 0
    private var saves = 0
    private val waits = mutableListOf<Long>()
    private fun prefs() = context.getSharedPreferences(AutoRefreshConfig.PREFS_NAME, Context.MODE_PRIVATE)
    @Before fun setup() {
        context = RuntimeEnvironment.getApplication()
        output = File(context.cacheDir, "collage-auto-existing.png").apply { writeText("old-wallpaper") }
        prefs().edit().clear().putString("wallpaper_mode", "COLLAGE").putString("source_mode", "DURATION")
            .putString("period_mode", "LAST_30_DAYS").putInt(CoverCollagePolicy.COUNT_PREF, 20)
            .putBoolean(AutoRefreshConfig.KEY_AUTO_ENABLED, true).putString(AutoRefreshConfig.KEY_AUTO_MODE, AutoRefreshConfig.MODE_SCREEN_OFF)
            .putInt(AutoRefreshConfig.KEY_SCREEN_OFF_MIN_INTERVAL, 1).putLong(AutoRefreshConfig.KEY_LAST_TRIGGER_MS, 123L)
            .putLong(AutoRefreshConfig.KEY_WEREAD_LAST_PREWARM_MS, 456L).putLong("koreader_auto_last_success_ms", 789L).commit()
        WeReadClient.saveApiKey(context, "fixture-only")
    }
    private fun image() = AutoWallpaperGenerator.PreviewResult(Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888), "fixture", signature)
    private fun build(request: CollageRequest, decide: (String) -> Boolean, current: () -> Boolean): AutoWallpaperGenerator.PreviewResult? {
        builds++; assertTrue(current()); assertEquals(prefs().getInt(CoverCollagePolicy.COUNT_PREF, 20), request.maxBooks)
        assertEquals(CollageAreaLimits.from(prefs().getInt(CollageAreaLimits.MIN_PREF, 20), prefs().getInt(CollageAreaLimits.MAX_PREF, 400)), request.areaLimits)
        return if (decide(signature)) image() else null
    }
    private fun save(bitmap: Bitmap, reason: String): WallpaperFileStore.SaveResult {
        assertFalse(bitmap.isRecycled); assertTrue(reason.startsWith("collage_auto_")); saves++
        output.writeText("$signature:$reason"); return WallpaperFileStore.SaveResult(true, output.path, "saved")
    }
    private fun engine() = CoverCollageAutoRefreshEngine(context, build = ::build, save = ::save, delay = { waits += it }, now = { time })
    private fun otherClocksUnchanged() {
        assertEquals(123L, prefs().getLong(AutoRefreshConfig.KEY_LAST_TRIGGER_MS, 0L))
        assertEquals(456L, prefs().getLong(AutoRefreshConfig.KEY_WEREAD_LAST_PREWARM_MS, 0L))
        assertEquals(789L, prefs().getLong("koreader_auto_last_success_ms", 0L))
    }
    @Test fun localScreenOffSavesAndKeepsOtherWallpaperClocksSeparate() {
        assertEquals(AutoRefreshRunner.Outcome.SUCCESS, engine().run("screen_off", "test"))
        assertEquals(1, builds); assertEquals(1, saves)
        assertEquals(time, prefs().getLong(CoverCollageAutoRefresh.LAST_SUCCESS, 0L)); otherClocksUnchanged()
    }
    @Test fun unchangedWakeSkipsSaveAndDoesNotAdvanceTheSuccessClock() {
        engine().run("screen_off", "test"); time += 2000
        engine().run("user_present_prewarm", "test")
        assertEquals(1, saves); assertEquals(1_000_000L, prefs().getLong(CoverCollageAutoRefresh.LAST_SUCCESS, 0L))
        assertEquals("unchanged", prefs().getString(CoverCollageAutoRefresh.LAST_STATUS, ""))
    }
    @Test fun screenOffDebounceDoesNotPreventWakeFromRepairingLateData() {
        engine().run("screen_off", "test"); time += 1000; signature = "new-reading"
        engine().run("screen_off", "test"); assertEquals(1, builds); assertEquals(1, saves)
        engine().run("screen_on_prewarm", "test"); assertEquals(2, saves)
    }
    @Test fun removedOrOverwrittenSavedOutputIsRebuiltEvenWithTheSameReadingData() {
        engine().run("screen_off", "test"); time += 1000; output.writeText("other-type")
        engine().run("screen_off", "test"); assertEquals(2, saves)
        output.delete(); engine().run("user_present_prewarm", "test"); assertEquals(3, saves)
    }
    @Test fun booxRebuildsAnOldCalendarEvenIfAnOldSuffixedMediaUriStillHasTheCollage() {
        org.robolectric.shadows.ShadowBuild.setManufacturer("ONYX")
        output = File(android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_PICTURES),
            "NeoReader/neoreader_wallpaper.png").apply { parentFile!!.mkdirs(); writeText("calendar") }
        engine().run("screen_off", "test")
        val collageBytes = output.readBytes()
        val stale = android.net.Uri.parse("content://stale-collage/old-copy")
        org.robolectric.Shadows.shadowOf(context.contentResolver).registerInputStreamSupplier(stale) {
            java.io.ByteArrayInputStream(collageBytes)
        }
        prefs().edit().putString(CoverCollageAutoRefresh.LAST_URI, stale.toString()).commit()
        output.writeText("old-calendar")
        time += 1000; engine().run("user_present_prewarm", "test")
        assertEquals(2, saves); assertTrue(output.readText().startsWith("data-1:collage_auto_"))
        time += 1000; engine().run("screen_on_prewarm", "test"); assertEquals(2, saves)
        output.delete(); engine().run("screen_off", "test"); assertEquals(3, saves)
    }

    @Test fun changedCountReachesTheBackgroundRequestAndRefreshesOnWake() {
        engine().run("screen_off", "test"); prefs().edit().putInt(CoverCollagePolicy.COUNT_PREF, 12).commit()
        signature = "twelve-covers"; time += 1000; engine().run("user_present_prewarm", "test")
        assertEquals(2, saves); assertEquals("twelve-covers", prefs().getString(CoverCollageAutoRefresh.LAST_SIGNATURE, ""))
    }
    @Test fun changedAreaBoundsReachWakeRefreshAndCancelAnOutdatedBuild() {
        engine().run("screen_off", "test")
        prefs().edit().putInt(CollageAreaLimits.MIN_PREF, 50).putInt(CollageAreaLimits.MAX_PREF, 800).commit()
        signature = "custom-area"; time += 2000
        engine().run("user_present_prewarm", "test")
        assertEquals(2, saves)
        val bytes = output.readBytes()
        val stale = CoverCollageAutoRefreshEngine(context, build = { _, _, current ->
            prefs().edit().putInt(CollageAreaLimits.MIN_PREF, 90).commit()
            assertFalse(current()); image()
        }, save = ::save, delay = {}, now = { time + 10000 })
        stale.run("user_present_prewarm", "test")
        assertEquals(2, saves)
        assertArrayEquals(bytes, output.readBytes())
    }
    @Test fun disabledAndWrongWallpaperTypeNeverReadCovers() {
        prefs().edit().putBoolean(AutoRefreshConfig.KEY_AUTO_ENABLED, false).commit(); engine().run("screen_off", "test")
        prefs().edit().putBoolean(AutoRefreshConfig.KEY_AUTO_ENABLED, true).putString("wallpaper_mode", "STATS").commit()
        engine().run("screen_off", "test"); assertEquals(0, builds); assertEquals(0, saves)
    }
    @Test fun dailyModeAcceptsOnlyTheAlarmAndIgnoresScreenOffDebounce() {
        prefs().edit().putString(AutoRefreshConfig.KEY_AUTO_MODE, AutoRefreshConfig.MODE_DAILY).commit()
        engine().run("screen_off", "test"); engine().run("screen_on_prewarm", "test"); assertEquals(0, builds)
        engine().run("daily_alarm", "test"); signature = "daily-update"; time += 1; engine().run("daily_alarm", "test")
        assertEquals(2, saves)
    }
    @Test fun remoteSourcesNeverFetchAtScreenOffAndWakeUsesTheExistingNetworkSettleDelay() {
        for (source in listOf("WEREAD", "MIXED")) {
            prefs().edit().putString("source_mode", source).commit(); builds = 0
            engine().run("screen_off", "test"); engine().run("book_content_changed", "test"); assertEquals(0, builds)
            time += 6000; engine().run("user_present_prewarm", "test"); assertEquals(1, builds)
        }
        assertEquals(listOf(3500L, 3500L), waits)
    }
    @Test fun duplicateRemoteWakeSkipsButAChangedCountIsNotSuppressed() {
        prefs().edit().putString("source_mode", "WEREAD").commit()
        engine().run("screen_on_prewarm", "test"); engine().run("user_present_prewarm", "test"); assertEquals(1, builds)
        prefs().edit().putInt(CoverCollagePolicy.COUNT_PREF, 12).commit(); signature = "changed-count"
        engine().run("user_present_prewarm", "test"); assertEquals(2, builds); assertEquals(2, saves)
    }
    @Test fun cancelledRemoteWaitDoesNotSuppressTheReplacementWorker() {
        prefs().edit().putString("source_mode", "WEREAD").commit(); var stopped = false
        CoverCollageAutoRefreshEngine(context, isStopped = { stopped }, build = ::build, save = ::save,
            delay = { stopped = true }, now = { time }).run("screen_on_prewarm", "test")
        assertEquals(0, builds); assertFalse(prefs().contains(CoverCollageAutoRefresh.LAST_CHECK))
        engine().run("user_present_prewarm", "test"); assertEquals(1, saves)
    }
    @Test fun aFailedSaveDoesNotDebounceAwayItsImmediateReplacement() {
        prefs().edit().putString("source_mode", "WEREAD").commit()
        engine().run("screen_on_prewarm", "test"); time += 6000; signature = "new-content"
        val failing = CoverCollageAutoRefreshEngine(context, build = ::build,
            save = { _, _ -> WallpaperFileStore.SaveResult(false, "", "disk full") }, delay = {}, now = { time })
        assertEquals(AutoRefreshRunner.Outcome.RETRY, failing.run("user_present_prewarm", "test"))
        engine().run("user_present_prewarm", "test")
        assertEquals(2, saves); assertEquals("new-content", prefs().getString(CoverCollageAutoRefresh.LAST_SIGNATURE, ""))
    }
    @Test fun missingWeReadKeyPreservesTheExistingImageWithoutReadingOrRetrying() {
        prefs().edit().putString("source_mode", "WEREAD").commit(); WeReadClient.saveApiKey(context, "")
        assertEquals(AutoRefreshRunner.Outcome.SUCCESS, engine().run("screen_on_prewarm", "test"))
        assertEquals(0, builds); assertEquals("old-wallpaper", output.readText()); assertFalse(prefs().contains(CoverCollageAutoRefresh.LAST_SUCCESS))
    }
    @Test fun networkFailureRetriesBoundedlyAndPreservesImageAndSuccessClock() {
        prefs().edit().putString("source_mode", "WEREAD").commit()
        val worker = CoverCollageAutoRefreshEngine(context, build = { _, _, _ -> builds++; throw IOException("offline") },
            save = ::save, delay = { waits += it }, now = { time })
        assertEquals(AutoRefreshRunner.Outcome.RETRY, worker.run("screen_on_prewarm", "test"))
        assertEquals(5, builds); assertEquals(0, saves); assertEquals("old-wallpaper", output.readText())
        assertFalse(prefs().contains(CoverCollageAutoRefresh.LAST_SUCCESS)); otherClocksUnchanged()
    }
    @Test fun busyKOReaderSourceRetriesAndOnlySuccessfulSaveMovesTheClock() {
        prefs().edit().putString("source_mode", "KOREADER").commit()
        val worker = CoverCollageAutoRefreshEngine(context, build = { r, decide, current ->
            if (builds++ < 2) throw KOReaderReadException("ACTIVE_JOURNAL", "busy")
            assertTrue(current()); assertTrue(decide(signature)); image()
        }, save = ::save, delay = { waits += it }, now = { time })
        assertEquals(AutoRefreshRunner.Outcome.SUCCESS, worker.run("screen_off", "test"))
        assertEquals(3, builds); assertEquals(1, saves); assertEquals(listOf(1500L,700L,1400L), waits); otherClocksUnchanged()
    }
    @Test fun emptyPeriodOrAllMissingImagesDoNotPublishOrClaimSuccess() {
        val worker = CoverCollageAutoRefreshEngine(context, build = { _, _, _ -> throw IllegalArgumentException("no covers") },
            save = ::save, delay = {}, now = { time })
        assertEquals(AutoRefreshRunner.Outcome.SUCCESS, worker.run("screen_off", "test"))
        assertEquals(0, saves); assertEquals("old-wallpaper", output.readText()); assertFalse(prefs().contains(CoverCollageAutoRefresh.LAST_SUCCESS))
    }
    @Test fun cancellationOrChangesToCountSourceTypeAndSaveLocationDiscardTheOldBitmap() {
        val changes: List<() -> Unit> = listOf(
            { prefs().edit().putInt(CoverCollagePolicy.COUNT_PREF,12).commit(); Unit },
            { prefs().edit().putString("source_mode","WEREAD").commit(); Unit },
            { prefs().edit().putString("wallpaper_mode","STATS").commit(); Unit },
            { prefs().edit().putString(WallpaperFileStore.PREF_KEY_CUSTOM_TREE_URI,"different").commit(); Unit },
            { prefs().edit().putBoolean(AutoRefreshConfig.KEY_AUTO_ENABLED,false).commit(); Unit }
        )
        for (change in changes) {
            setup(); val bitmap = image()
            CoverCollageAutoRefreshEngine(context, build = { _, decide, _ -> assertTrue(decide(signature)); change(); bitmap },
                save = ::save, delay = {}, now = { time }).run("screen_off","test")
            assertTrue(bitmap.bitmap.isRecycled); assertEquals("old-wallpaper",output.readText())
        }
        setup(); var stopped=false; val bitmap=image()
        CoverCollageAutoRefreshEngine(context,isStopped={stopped},build={_,_,_->stopped=true;bitmap},save=::save,delay={},now={time}).run("screen_off","test")
        assertTrue(bitmap.bitmap.isRecycled); assertEquals("old-wallpaper",output.readText())
    }
    @Test fun failedSaveKeepsItsOldSignatureAndDoesNotAdvanceSuccess() {
        val worker=CoverCollageAutoRefreshEngine(context,build=::build,save={_,_->WallpaperFileStore.SaveResult(false,"","disk full")},delay={},now={time})
        assertEquals(AutoRefreshRunner.Outcome.RETRY,worker.run("screen_off","test"))
        assertFalse(prefs().contains(CoverCollageAutoRefresh.LAST_SIGNATURE)); assertFalse(prefs().contains(CoverCollageAutoRefresh.LAST_SUCCESS))
    }
    @Test fun allSourceKindsShareTheCollageEngineWithoutReusingOtherClocks() {
        for(source in listOf("DURATION","PATH_SESSION","METADATA_ACCESS","WEREAD","MIXED","KOREADER")){
            setup();prefs().edit().putString("source_mode",source).putString(AutoRefreshConfig.KEY_AUTO_MODE,AutoRefreshConfig.MODE_DAILY).commit()
            engine().run("daily_alarm","test");assertEquals("saved",prefs().getString(CoverCollageAutoRefresh.LAST_STATUS,""));otherClocksUnchanged()
        }
    }
}

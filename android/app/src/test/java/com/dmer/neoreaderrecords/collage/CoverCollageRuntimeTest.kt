package com.dmer.neoreaderrecords.collage

import android.content.Context
import com.dmer.neoreaderrecords.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [24, 33])
class CoverCollageRuntimeTest {
    @Test fun collageSkipsAllBackgroundSourcesWithoutChangingTheStoredAutoPreferenceOrSuccessClocks() {
        val context = RuntimeEnvironment.getApplication()
        val prefs = context.getSharedPreferences(AutoRefreshConfig.PREFS_NAME, Context.MODE_PRIVATE)
        for (source in listOf("DURATION", "WEREAD", "MIXED", "KOREADER")) {
            prefs.edit().clear().putBoolean(AutoRefreshConfig.KEY_AUTO_ENABLED, true)
                .putString("wallpaper_mode", COVER_COLLAGE_MODE).putString("source_mode", source)
                .putLong(AutoRefreshConfig.KEY_LAST_TRIGGER_MS, 123).putLong("koreader_auto_last_success_ms", 456).commit()
            assertFalse(AutoRefreshConfig.isEnabled(context))
            assertEquals(AutoRefreshRunner.Outcome.SUCCESS, AutoRefreshRunner.run(context, "screen_off", "test"))
            assertTrue(prefs.getBoolean(AutoRefreshConfig.KEY_AUTO_ENABLED, false))
            assertEquals(123L, prefs.getLong(AutoRefreshConfig.KEY_LAST_TRIGGER_MS, 0))
            assertEquals(456L, prefs.getLong("koreader_auto_last_success_ms", 0))
            prefs.edit().putString("wallpaper_mode", "STATS").commit()
            assertTrue(AutoRefreshConfig.isEnabled(context))
        }
    }
    @Test fun collageCountIsIndependentOfStatisticsTopNAndSurvivesTypeChanges() {
        val context = RuntimeEnvironment.getApplication()
        val prefs = context.getSharedPreferences(AutoRefreshConfig.PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().clear().putString("period_mode", "LAST_30_DAYS").putInt("top_n", 5).commit()
        assertEquals(20, AutoWallpaperGenerator.collageRequest(context).maxBooks)
        prefs.edit().putInt(CoverCollagePolicy.COUNT_PREF, 37).commit()
        for (mode in listOf("COLLAGE", "STATS", "CALENDAR", "COLLAGE")) {
            prefs.edit().putString("wallpaper_mode", mode).commit()
            assertEquals(37, AutoWallpaperGenerator.collageRequest(context).maxBooks)
            assertEquals(5, prefs.getInt("top_n", 0))
        }
        prefs.edit().putInt(CoverCollagePolicy.COUNT_PREF, 1000).commit()
        assertEquals(60, AutoWallpaperGenerator.collageRequest(context).maxBooks)
    }

}

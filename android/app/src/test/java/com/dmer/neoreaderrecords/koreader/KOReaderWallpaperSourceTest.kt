package com.dmer.neoreaderrecords.koreader

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import com.dmer.neoreaderrecords.AutoRefreshConfig
import com.dmer.neoreaderrecords.AutoWallpaperGenerator
import com.dmer.neoreaderrecords.BooxDevicePresets
import org.junit.Assert.*
import org.junit.Before
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [28])
class KOReaderWallpaperSourceTest {
    private lateinit var context: Context
    private lateinit var source: File
    private lateinit var originalZone: TimeZone
    private fun ms(value: String) = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).parse(value)!!.time
    private fun prefs() = context.getSharedPreferences("wallpaper_settings", Context.MODE_PRIVATE)

    @Before fun setup() {
        originalZone = TimeZone.getDefault()
        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Shanghai"))
        context = RuntimeEnvironment.getApplication()
        source = File(context.cacheDir, "wallpaper-source.sqlite3").apply { delete() }
        SQLiteDatabase.openOrCreateDatabase(source, null).use { db ->
            db.execSQL("CREATE TABLE book(id INTEGER PRIMARY KEY,title TEXT,authors TEXT)")
            db.execSQL("CREATE TABLE page_stat_data(id_book INTEGER,start_time INTEGER,duration INTEGER)")
            db.execSQL("INSERT INTO book VALUES (1,'同名书','甲'),(2,'同名书','乙')")
            db.execSQL("INSERT INTO page_stat_data VALUES (1,?,20),(1,?,30),(2,?,35),(1,?,90)",
                arrayOf(ms("2026-08-11 00:01:00") / 1000, ms("2026-08-11 23:59:59") / 1000,
                    ms("2026-08-11 12:00:00") / 1000, ms("2026-08-12 00:00:00") / 1000))
        }
        context.getSharedPreferences(KOReaderWallpaperSource.PREFS, Context.MODE_PRIVATE).edit().clear()
            .putString(KOReaderWallpaperSource.PATH, source.path).commit()
        prefs().edit().clear().putString("source_mode", "KOREADER").putString("wallpaper_mode", "STATS")
            .putString("period_mode", "CUSTOM").putString("week_start", "2026-08-11").putString("week_end", "2026-08-11")
            .putInt("top_n", 1).putInt("min_duration_minutes", 240).putString("reading_filter_mode", "FINISHED_ONLY")
            .putBoolean(AutoRefreshConfig.KEY_AUTO_ENABLED, true).putBoolean(AutoRefreshConfig.KEY_READING_DATA_STORE_ENABLED, false).commit()
    }

    @After fun restoreZone() { TimeZone.setDefault(originalZone) }

    @Test fun rangeUsesPageEventsKeepsShortRowsAndDailyLatestTime() {
        val before = source.readBytes()
        val report = KOReaderWallpaperSource.read(context, ms("2026-08-11 00:00:00"), ms("2026-08-11 23:59:59") + 999)
        assertEquals(85L, report.rangeSeconds)
        assertEquals(3L, report.rangeRows)
        assertEquals(85L, report.hourlyEvents.sumOf { it.second })
        assertEquals(3, report.hourlyEvents.size)
        assertEquals(ms("2026-08-11 23:59:59") / 1000, report.dailyBooks.first { it.bookId == 1L }.lastReadSeconds)
        assertNotEquals(KOReaderWallpaperSource.bookKey(report, 1L), KOReaderWallpaperSource.bookKey(report, 2L))
        assertArrayEquals(before, source.readBytes())
    }

    @Test fun statsUsePeriodTotalBeforeTopNAndIgnoreUnknownStatusAndNeoThreshold() {
        val result = AutoWallpaperGenerator.buildKOReaderPreviewFromPrefs(context)
        assertTrue(result.summary, result.summary.contains("共2本，显示1本，85秒，3条"))
        assertEquals("FINISHED_ONLY", prefs().getString("reading_filter_mode", ""))
        assertEquals(240, prefs().getInt("min_duration_minutes", 0))
        assertFalse(AutoRefreshConfig.isReadingDataStoreEnabled(context))
        result.bitmap.recycle()
    }

    @Test fun bothCalendarTemplatesUseMonthRecordsWithoutAppStoreOrStateFilter() {
        for (template in listOf("CLASSIC", "ROUNDED_CARD")) {
            prefs().edit().putString("wallpaper_mode", "CALENDAR").putString("calendar_template", template).commit()
            val result = AutoWallpaperGenerator.buildKOReaderPreviewFromPrefs(context)
            assertTrue(result.summary, result.summary.contains("共2本，显示2本，175秒，4条"))
            result.bitmap.recycle()
        }
    }

    @Test fun allThreeStatsTemplatesWorkWithUnknownMetadataAndNoExcerptSources() {
        prefs().edit().putString("footer_note_source", "DATA_SOURCE").putString("book_note_mode", "AUTO")
            .putString("last_book_order_0", "原来源书目").commit()
        for (template in listOf("RECEIPT", "EXCERPT_MENU", "READING_MENU")) {
            prefs().edit().putString("stats_template", template).commit()
            val result = AutoWallpaperGenerator.buildKOReaderPreviewFromPrefs(context)
            assertTrue(result.summary, result.summary.contains("共2本，显示1本，85秒，3条"))
            assertEquals("原来源书目", prefs().getString("last_book_order_0", ""))
            result.bitmap.recycle()
        }
    }

    @Test fun emptyPeriodIsSuccessfulEmptyDataInsteadOfOldSourceFallback() {
        prefs().edit().putString("week_start", "2026-11-01").putString("week_end", "2026-11-28").commit()
        val result = AutoWallpaperGenerator.buildKOReaderPreviewFromPrefs(context)
        assertTrue(result.summary, result.summary.contains("共0本，显示0本，0秒，0条"))
        assertTrue(result.summary.contains("没有阅读记录"))
        result.bitmap.recycle()
    }

    @Test fun thirtyBooksReachTheSharedRendererAndTheBackgroundSettingsDoNotClampToFive() {
        SQLiteDatabase.openOrCreateDatabase(source, null).use { db ->
            for (id in 3..35) {
                db.execSQL("INSERT INTO book VALUES (?,?,?)", arrayOf<Any>(id, "第${id}本", "作者"))
                db.execSQL("INSERT INTO page_stat_data VALUES (?,?,?)", arrayOf<Any>(id, ms("2026-08-11 12:00:00") / 1000, id * 60))
            }
        }
        for (template in listOf("RECEIPT", "READING_MENU", "EXCERPT_MENU")) {
            prefs().edit().putInt("top_n", 30).putString("stats_template", template).putString("reading_filter_mode", "ALL").commit()
            val result = AutoWallpaperGenerator.buildKOReaderPreviewFromPrefs(context)
            assertTrue(result.summary, result.summary.contains("共35本，显示30本"))
            assertEquals(BooxDevicePresets.byKey(BooxDevicePresets.DEFAULT_KEY).heightPx, result.bitmap.height)
            result.bitmap.recycle()
        }
    }

    @Test fun failedPathAndUnsupportedModeSurfaceErrors() {
        prefs().edit().putString("wallpaper_mode", "COVER").commit()
        try { AutoWallpaperGenerator.buildKOReaderPreviewFromPrefs(context); fail() } catch (_: IllegalArgumentException) { }
        prefs().edit().putString("wallpaper_mode", "STATS").commit()
        source.delete()
        try { AutoWallpaperGenerator.buildKOReaderPreviewFromPrefs(context); fail() }
        catch (error: KOReaderReadException) { assertEquals("NOT_FOUND", error.code) }
    }

    @Test fun autoFollowsStoredSwitchAndGenericNeoEntryStillRejectsKOReader() {
        assertTrue(AutoRefreshConfig.isEnabled(context))
        assertTrue(prefs().getBoolean(AutoRefreshConfig.KEY_AUTO_ENABLED, false))
        assertNull(AutoWallpaperGenerator.buildPreviewFromPrefs(context))
        for (source in listOf("DURATION", "PATH_SESSION", "METADATA_ACCESS", "WEREAD", "MIXED")) {
            prefs().edit().putString("source_mode", source).commit()
            assertTrue(source, AutoRefreshConfig.isEnabled(context))
            prefs().edit().putBoolean(AutoRefreshConfig.KEY_AUTO_ENABLED, false).commit()
            assertFalse(source, AutoRefreshConfig.isEnabled(context))
            prefs().edit().putBoolean(AutoRefreshConfig.KEY_AUTO_ENABLED, true).commit()
        }
    }
}

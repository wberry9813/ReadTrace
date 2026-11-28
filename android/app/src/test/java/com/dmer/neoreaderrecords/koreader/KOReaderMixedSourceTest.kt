package com.dmer.neoreaderrecords.koreader

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.graphics.Bitmap
import com.dmer.neoreaderrecords.AutoRefreshConfig
import com.dmer.neoreaderrecords.AutoWallpaperGenerator
import com.dmer.neoreaderrecords.ReadingDataStore
import com.dmer.neoreaderrecords.WeReadClient
import com.dmer.neoreaderrecords.WeReadStatusContext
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
class KOReaderMixedSourceTest {
    private lateinit var context: Context
    private lateinit var root: File
    private lateinit var source: File
    private lateinit var zone: TimeZone
    private fun ms(s: String) = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).parse(s)!!.time
    private fun prefs() = context.getSharedPreferences(AutoRefreshConfig.PREFS_NAME, Context.MODE_PRIVATE)
    private fun invoke(name: String, vararg args: Any): Any? = AutoWallpaperGenerator.javaClass.declaredMethods
        .single { it.name == name && it.parameterCount == args.size }.apply { isAccessible = true }
        .invoke(AutoWallpaperGenerator, *args)
    private fun prop(value: Any, name: String): Any? = value.javaClass.getDeclaredMethod(name).apply { isAccessible = true }.invoke(value)

    @Before fun setup() {
        zone = TimeZone.getDefault(); TimeZone.setDefault(TimeZone.getTimeZone("Asia/Shanghai"))
        context = RuntimeEnvironment.getApplication()
        root = File(context.cacheDir, "mixed-ko").apply { deleteRecursively(); mkdirs() }
        source = File(root, "koreader/settings/statistics.sqlite3").apply { parentFile!!.mkdirs() }
        val paths = (1..2).map { id ->
            val file = File(root, "Books/book$id.epub").apply { parentFile!!.mkdirs(); writeText("fixture-$id") }
            val side = File(file.path.removeSuffix(".epub") + ".sdr/metadata.epub.lua").apply { parentFile!!.mkdirs() }
            val state = if (id == 1) "complete" else "reading"
            val progress = if (id == 1) "0.12" else "1"
            side.writeText("""return { doc_path="${file.path}", partial_md5_checksum="${KOReaderBookMetadataReader.partialMd5(file)}",
                percent_finished=$progress, doc_props={title="同名书"}, summary={status="$state"} }""")
            Bitmap.createBitmap(3, 4, Bitmap.Config.ARGB_8888).also { bmp ->
                File(side.parentFile, "cover.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }; bmp.recycle()
            }
            file
        }
        File(root, "koreader/history.lua").writeText("return { " + paths.mapIndexed { i, f -> "[${i+1}]={file=\"${f.path}\"}" }.joinToString(",") + " }")
        SQLiteDatabase.openOrCreateDatabase(source, null).use { db ->
            db.execSQL("CREATE TABLE book(id INTEGER PRIMARY KEY,title TEXT,authors TEXT,md5 TEXT)")
            db.execSQL("CREATE TABLE page_stat_data(id_book INTEGER,start_time INTEGER,duration INTEGER)")
            paths.forEachIndexed { i, f -> db.execSQL("INSERT INTO book VALUES (?,'同名书','甲',?)", arrayOf<Any>(i+1, KOReaderBookMetadataReader.partialMd5(f))) }
            db.execSQL("INSERT INTO page_stat_data VALUES (1,?,20),(1,?,30),(2,?,35),(2,?,90)", arrayOf(
                ms("2026-08-11 00:01:00")/1000, ms("2026-08-11 23:59:59")/1000,
                ms("2026-08-11 12:00:00")/1000, ms("2026-08-12 00:00:00")/1000))
        }
        context.getSharedPreferences(KOReaderWallpaperSource.PREFS, Context.MODE_PRIVATE).edit().clear().putString(KOReaderWallpaperSource.PATH, source.path).commit()
        context.getSharedPreferences("weread_settings", Context.MODE_PRIVATE).edit().clear().commit()
        context.deleteDatabase("readtrace_reading.db")
        prefs().edit().clear().putString("source_mode", "MIXED").putString("wallpaper_mode", "STATS")
            .putString("period_mode", "CUSTOM").putString("week_start", "2026-08-11").putString("week_end", "2026-08-11")
            .putString("reading_filter_mode", "ALL").putString("koreader_reading_filter_mode", "FINISHED_ONLY")
            .putInt("min_duration_minutes", 240).putInt("top_n", 5).commit()
    }
    @After fun restore() { TimeZone.setDefault(zone) }

    @Test fun optionalMissingSourceDoesNotBlockExistingMixedAndEmptyRangeIsDistinct() {
        val data = KOReaderMixedSource.read(context, ms("2026-11-01 00:00:00"), ms("2026-11-28 23:59:59"))!!
        assertEquals(0L, data.report.rangeSeconds)
        source.delete()
        assertNull(KOReaderMixedSource.read(context, 0, System.currentTimeMillis()))
        val preview = AutoWallpaperGenerator.buildMixedPreviewFromPrefs(context)!!
        assertTrue(preview.summary, preview.summary.contains("KOReader=未找到统计库")); preview.bitmap.recycle()
    }

    @Test fun realSnapshotKeepsShortRowsSourceBytesAndIndependentStatuses() {
        val before = source.readBytes()
        val data = KOReaderMixedSource.read(context, ms("2026-08-11 00:00:00"), ms("2026-08-11 23:59:59")+999)!!
        assertEquals(85L, data.report.rangeSeconds); assertEquals(85L, data.report.hourlyEvents.sumOf { it.second })
        assertEquals(listOf(1L), data.books("FINISHED_ONLY").map { it.id })
        assertEquals("12%", data.metadata.matched[1L]!!.progressText)
        assertEquals(listOf(2L), data.books("READING_ONLY").map { it.id })
        assertEquals("100%", data.metadata.matched[2L]!!.progressText)
        assertNotEquals(data.key(1L), data.key(2L)); assertArrayEquals(before, source.readBytes())
    }

    @Test fun statsTemplatesUseFullPeriodTotalBeforeGlobalTopNAndSharedMixedFilter() {
        val before = source.readBytes()
        for (template in listOf("RECEIPT", "READING_MENU", "EXCERPT_MENU")) {
            prefs().edit().putString("stats_template", template).putInt("top_n", 1).commit()
            val result = AutoWallpaperGenerator.buildMixedPreviewFromPrefs(context)!!
            assertTrue(result.summary, result.summary.contains("KOReader=2本/85秒/3条"))
            assertTrue(result.summary.contains("书籍=1")); result.bitmap.recycle()
        }
        prefs().edit().putString("reading_filter_mode", "READING_ONLY").commit()
        val data = invoke("buildMixedStatsForSettings", context, invoke("readSettings", context)!!)!!
        val books = prop(data, "getBooks") as List<*>
        assertEquals(1, books.size); assertEquals(1, prop(books.single()!!,"getStatus"))
        assertEquals("100%",prop(books.single()!!,"getProgressText"))
        assertEquals("KOReader",prop(books.single()!!,"getSourceLabel"))
        assertEquals("FINISHED_ONLY",prefs().getString("koreader_reading_filter_mode", ""))
        assertArrayEquals(before, source.readBytes())
    }

    @Test fun sameTitleKoReaderAndWeReadRemainSeparateAndNotesDoNotUseWeReadId() {
        val settings = invoke("readSettings", context)!!
        val data = invoke("buildMixedStatsForSettings", context, settings)!!
        val koBooks = prop(data,"getBooks") as List<*>
        assertEquals(2,koBooks.size)
        val items = koBooks.map { it!! to 1000L }.toMutableList()
        WeReadStatusContext(context,"", { WeReadClient.ShelfSnapshotResult(false,"fixture", emptyList()) }).use { statuses ->
            val we = invoke("toWeReadBookItem", WeReadClient.WallpaperBook("weread-id","同名书","甲",1),statuses)!!
            items += we to 2000L
            val merged = invoke("mergeScoredBooksWithScores",items,5,"HOUR") as List<*>
            assertEquals(3,merged.size)
            for (book in koBooks) {
                assertNull(prop(book!!,"getBookId"))
                assertTrue((invoke("stableBookKeys",book) as List<*>).single().toString().startsWith("koreader:"))
            }
        }
    }

    @Test fun calendarsAddAllThreeSourcesAndKeepKoIdentityUnderBothTemplates() {
        prefs().edit().putBoolean(AutoRefreshConfig.KEY_READING_DATA_STORE_ENABLED,true).commit()
        val date="2026-08-11"; val at=ms("2026-08-11 10:00:00")
        val rows=listOf(ReadingDataStore.DailyBookRecord(date,"NEO","/fixture/neo.epub","同名书","甲",null,10000,"10%",1,"fixture",at),
            ReadingDataStore.DailyBookRecord(date,"WEREAD","we-id","同名书","甲",null,20000,"20%",1,"fixture",at))
        assertEquals(2,ReadingDataStore.upsertDailyBooks(context,rows,"test"))
        ReadingDataStore.replaceDailyTotalsForRange(context,"WEREAD",date,date,
            listOf(ReadingDataStore.DailyTotalRecord(date,"WEREAD",20000,"fixture",at)),"test")
        for (template in listOf("CLASSIC","ROUNDED_CARD")) {
            prefs().edit().putString("wallpaper_mode","CALENDAR").putString("calendar_template",template).commit()
            val result=AutoWallpaperGenerator.buildMixedPreviewFromPrefs(context)!!
            assertTrue(result.summary,result.summary.contains("totalMs=205000"))
            assertTrue(result.summary,result.summary.contains("mixedDays=1"))
            assertTrue(result.summary,result.summary.contains("KOReader=2本/175秒/4条")); result.bitmap.recycle()
        }
        assertEquals(rows,ReadingDataStore.queryDailyBooks(context,"NEO",date,date)+ReadingDataStore.queryDailyBooks(context,"WEREAD",date,date))
    }

    @Test fun mixedCoverCanUseRealKoReaderImageAndOriginalSourceIsNotChanged() {
        prefs().edit().putString("wallpaper_mode","COVER").commit()
        val result=AutoWallpaperGenerator.buildMixedPreviewFromPrefs(context)!!
        assertTrue(result.summary,result.summary.startsWith("混合封面：KOReader"));result.bitmap.recycle()
        assertEquals("MIXED",prefs().getString("source_mode",""))
    }

    @Test fun busyOrInvalidExistingDatabaseCannotPublishPartialMixedData() {
        val before=source.readBytes()
        File(source.path+"-wal").writeText("fixture-active")
        assertNull(AutoWallpaperGenerator.buildMixedPreviewFromPrefs(context))
        assertFalse(AutoWallpaperGenerator.generateAndSaveMixed(context,"user_present_prewarm"))
        assertEquals(0L,prefs().getLong(AutoRefreshConfig.KEY_LAST_TRIGGER_MS,0L))
        assertArrayEquals(before,source.readBytes())
        File(source.path+"-wal").delete(); source.writeText("fixture-corrupt")
        assertNull(AutoWallpaperGenerator.buildMixedPreviewFromPrefs(context))
    }
}

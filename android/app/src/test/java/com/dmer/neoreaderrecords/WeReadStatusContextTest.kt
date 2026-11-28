package com.dmer.neoreaderrecords

import android.content.Context
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [28])
class WeReadStatusContextTest {
    private lateinit var context: Context
    private val key = "test-account-not-a-real-key"

    @Before fun setup() {
        context = RuntimeEnvironment.getApplication()
        context.getSharedPreferences("weread_book_status", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences(AutoRefreshConfig.PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit()
        context.deleteDatabase("readtrace_reading.db")
    }

    private fun shelf(finished: Boolean) = WeReadClient.ShelfSnapshotResult(true, "fixture", listOf(
        WeReadClient.ShelfBook("book-a", "测试书", "测试作者", "", 1_000L, if (finished) 2 else 1, finished)
    ))
    private fun failure() = WeReadClient.ShelfSnapshotResult(false, "fixture failure", emptyList())

    @Test fun databaseDisabledStillUsesLiveFlagAndPersistentFallback() {
        assertFalse(AutoRefreshConfig.isReadingDataStoreEnabled(context))
        var calls = 0
        WeReadStatusContext(context, key, { calls++; shelf(true) }).use {
            assertEquals(2, it.resolve("book-a", 80).status)
            assertEquals(2, it.resolve("book-a").status)
        }
        assertEquals(1, calls)
        assertFalse(context.getDatabasePath("readtrace_reading.db").exists())
        WeReadStatusContext(context, key, ::failure).use {
            val state = it.resolve("book-a")
            assertEquals(2, state.status)
            assertEquals(80, state.progressPercent)
            assertEquals(-1, it.resolve("never-seen", hasReadingEvidence = true).status)
        }
        assertFalse(context.getDatabasePath("readtrace_reading.db").exists())
    }

    @Test fun accountSwitchDoesNotReuseAnotherAccountsStatus() {
        WeReadStatusContext(context, key, { shelf(true) }).use { it.resolve("book-a", 80) }
        WeReadStatusContext(context, "different-key", ::failure).use {
            assertEquals(-1, it.resolve("book-a").status)
        }
    }

    @Test fun overlappingContextsMergeDifferentBooksAndProgressLoadsOnce() {
        var progressCalls = 0
        val first = WeReadStatusContext(context, key, { shelf(true) }, {
            progressCalls++
            WeReadClient.BookProgressResult(true, 80, 0, 0, "fixture")
        })
        val second = WeReadStatusContext(context, key, { shelf(true).copy(books = shelf(true).books.map { it.copy(bookKey = "book-b") }) })
        first.use {
            assertEquals(80, it.progress("book-a")?.progressPercent)
            assertEquals(80, it.progress("book-a")?.progressPercent)
            it.resolve("book-a", 80)
        }
        second.use { it.resolve("book-b", 60) }
        assertEquals(1, progressCalls)
        WeReadStatusContext(context, key, ::failure).use {
            assertEquals(2, it.resolve("book-a").status)
            assertEquals(2, it.resolve("book-b").status)
        }
    }

    @Test fun cancellationPersistsEvenWithUnchangedReadTimeAndFullProgress() {
        WeReadStatusContext(context, key, { shelf(true) }).use { it.resolve("book-a", 100) }
        WeReadStatusContext(context, key, { shelf(false) }).use { assertEquals(1, it.resolve("book-a", 100).status) }
        WeReadStatusContext(context, key, ::failure).use { assertEquals(1, it.resolve("book-a").status) }
        assertFalse(context.getDatabasePath("readtrace_reading.db").exists())
    }

    private fun property(target: Any, getter: String): Any? = target.javaClass.getDeclaredMethod(getter).apply {
        isAccessible = true
    }.invoke(target)

    private fun statisticsBook(statusContext: WeReadStatusContext): Any = AutoWallpaperGenerator.javaClass
        .getDeclaredMethod("toWeReadBookItem", WeReadClient.WallpaperBook::class.java, WeReadStatusContext::class.java)
        .apply { isAccessible = true }
        .invoke(AutoWallpaperGenerator, WeReadClient.WallpaperBook("book-a", "测试书", "测试作者", 60L), statusContext)

    @Test fun actualStatsMappingShowsManualFinishAndUnknownWithoutDatabase() {
        WeReadStatusContext(context, key, { shelf(true) }, {
            WeReadClient.BookProgressResult(true, 80, 0, 0, "fixture")
        }).use {
            val book = statisticsBook(it)
            assertEquals(2, property(book, "getStatus"))
            assertEquals("80%", property(book, "getProgressText"))
        }
        WeReadStatusContext(context, key, { shelf(false) }, {
            WeReadClient.BookProgressResult(true, 100, 0, 0, "fixture")
        }).use {
            val book = statisticsBook(it)
            assertEquals(1, property(book, "getStatus"))
            assertEquals("100%", property(book, "getProgressText"))
        }
        WeReadStatusContext(context, "new-account", ::failure, {
            WeReadClient.BookProgressResult(false, null, 0, 0, "fixture failure")
        }).use {
            val book = statisticsBook(it)
            assertEquals(-1, property(book, "getStatus"))
            assertEquals("未知", property(book, "getProgressText"))
        }
        assertFalse(context.getDatabasePath("readtrace_reading.db").exists())
    }

    private fun enableStore() {
        context.getSharedPreferences(AutoRefreshConfig.PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putBoolean(AutoRefreshConfig.KEY_READING_DATA_STORE_ENABLED, true).commit()
    }

    @Test fun actualCalendarAndStatsAgreeWithoutRewritingHistoricalDailyRow() {
        enableStore()
        val start = 1_793_462_400_000L // 2026-11-01 UTC
        val date = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(start))
        val old = ReadingDataStore.DailyBookRecord(date, "WEREAD", "book-a", "测试书", "测试作者",
            null, 60_000, "80%", 1, "SHELF_EVENT", start)
        assertEquals(1, ReadingDataStore.upsertDailyBooks(context, listOf(old), "test"))
        var shelfCalls = 0
        for (storeEnabled in listOf(true, false)) {
            context.getSharedPreferences(AutoRefreshConfig.PREFS_NAME, Context.MODE_PRIVATE).edit()
                .putBoolean(AutoRefreshConfig.KEY_READING_DATA_STORE_ENABLED, storeEnabled).commit()
            WeReadStatusContext(context, key, { shelfCalls++; shelf(true) }, {
                WeReadClient.BookProgressResult(true, 80, 0, 0, "fixture")
            }).use { statusContext ->
            val book = statisticsBook(statusContext)
            val settings = AutoWallpaperGenerator.javaClass.getDeclaredMethod("readSettings", Context::class.java)
                .apply { isAccessible = true }.invoke(AutoWallpaperGenerator, context)
            val data = AutoWallpaperGenerator.javaClass.getDeclaredMethod("buildStoredWeReadCalendarData",
                Context::class.java, settings.javaClass, Long::class.javaPrimitiveType, Long::class.javaPrimitiveType,
                Int::class.javaPrimitiveType, Long::class.javaPrimitiveType, WeReadStatusContext::class.java)
                .apply { isAccessible = true }
                .invoke(AutoWallpaperGenerator, context, settings, start, start + 6 * 86_400_000L, 1, start, statusContext)
            val cells = property(data, "getCells") as List<*>
            val books = property(cells.first()!!, "getBooks") as List<*>
            assertEquals(2, property(books.first()!!, "getStatus"))
            assertEquals(property(book, "getStatus"), property(books.first()!!, "getStatus"))
            }
        }
        assertEquals(2, shelfCalls) // 每次构建一次，而非每个模板或每条日记录一次。
        assertEquals(listOf(old), ReadingDataStore.queryDailyBooks(context, "WEREAD", date, date))
    }

    @Test fun snapshotStatusOnlyChangeDoesNotCreateEventsOrDurations() {
        enableStore()
        val now = System.currentTimeMillis()
        val month = Calendar.getInstance().apply {
            set(Calendar.DAY_OF_MONTH, 1); set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }
        val monthStart = month.timeInMillis
        val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val periodStart = fmt.format(Date(monthStart))
        month.add(Calendar.MONTH, 1); month.add(Calendar.DAY_OF_MONTH, -1)
        val periodEnd = fmt.format(month.time)
        val readTime = (now - 60_000L).coerceAtLeast(monthStart)
        val readDate = fmt.format(Date(readTime))
        val initial = ReadingDataStore.WeReadSnapshotBook("book-a", "测试书", "测试作者", null,
            readTime, readDate, 60_000L, 0L, "80%", 1)
        assertNotNull(ReadingDataStore.applyWeReadSnapshot(context, periodStart, periodEnd, readDate, listOf(initial)))
        val before = ReadingDataStore.queryDailyBooks(context, "WEREAD", periodStart, periodEnd)
        val stats = WeReadClient.WallpaperStatsResult(true, "ok", "fixture", "monthly", monthStart / 1000,
            60, 1, emptyList(), emptyList())
        for (finished in listOf(true, false)) {
            context.getSharedPreferences(AutoRefreshConfig.PREFS_NAME, Context.MODE_PRIVATE).edit()
                .remove("weread_snapshot_last_capture_ms").commit()
            val snapshot = shelf(finished).copy(books = shelf(finished).books.map { it.copy(readUpdateTimeMs = readTime) })
            WeReadStatusContext(context, key, { snapshot }).use {
                assertTrue(WeReadReadingSync.captureCurrentMonth(context, monthStart, stats, it))
            }
            assertEquals(before, ReadingDataStore.queryDailyBooks(context, "WEREAD", periodStart, periodEnd))
            android.database.sqlite.SQLiteDatabase.openDatabase(context.getDatabasePath("readtrace_reading.db").path,
                null, android.database.sqlite.SQLiteDatabase.OPEN_READONLY).use { db ->
                db.rawQuery("SELECT status, last_read_at FROM weread_book_state WHERE book_key = 'book-a'", null).use { c ->
                    assertTrue(c.moveToFirst())
                    assertEquals(if (finished) 2 else 1, c.getInt(0))
                    assertEquals(readTime, c.getLong(1))
                }
            }
        }
    }
}

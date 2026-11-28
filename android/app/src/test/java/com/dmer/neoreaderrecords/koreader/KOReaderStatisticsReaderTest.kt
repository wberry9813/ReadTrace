package com.dmer.neoreaderrecords.koreader

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.io.RandomAccessFile
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [28])
class KOReaderStatisticsReaderTest {
    private lateinit var context: Context
    private lateinit var sourceDir: File
    private lateinit var source: File
    private val zone = TimeZone.getTimeZone("Asia/Shanghai")
    private fun time(value: String): Long = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).apply { timeZone = zone }.parse(value)!!.time / 1000

    @Before fun setup() {
        context = RuntimeEnvironment.getApplication()
        sourceDir = File(context.cacheDir, "koreader-unit-source").apply { deleteRecursively(); mkdirs() }
        source = File(sourceDir, "statistics.sqlite3")
    }

    private fun fixture(empty: Boolean = false) {
        SQLiteDatabase.openOrCreateDatabase(source, null).use { db ->
            db.execSQL("CREATE TABLE book(id INTEGER PRIMARY KEY, title TEXT, authors TEXT, total_read_time INTEGER)")
            db.execSQL("CREATE TABLE page_stat_data(id_book INTEGER, page INTEGER, start_time INTEGER, duration INTEGER, total_pages INTEGER)")
            db.execSQL("CREATE VIEW page_stat AS SELECT id_book, start_time, duration * 99 AS duration FROM page_stat_data")
            db.execSQL("PRAGMA user_version = 20221111")
            if (!empty) {
                db.execSQL("INSERT INTO book VALUES (1,'同名书','同作者',999999), (2,'同名书','同作者',999999)")
                fun row(id: Long, timestamp: Long, duration: Long) {
                    db.execSQL("INSERT INTO page_stat_data VALUES (?,1,?,?,100)", arrayOf(id, timestamp, duration))
                }
                val t = time("2026-07-01 00:00:00")
                row(1, t, 20); row(1, t + 30, 30)
                row(2, time("2026-07-01 23:59:59"), 90)
                row(999, time("2026-07-02 00:00:00"), 40)
                row(1, t + 60, 0); row(1, 0, 10); row(1, t + 120, -1)
                db.execSQL("INSERT INTO page_stat_data VALUES (1,1,?,'bad',100)", arrayOf(t + 180))
            }
        }
    }

    private fun read(start: String = "", end: String = "") = KOReaderStatisticsReader(KOReaderSnapshotReader(context.cacheDir))
        .read(source, KOReaderDateRange.parse(start, end, zone), zone)

    @Test fun preservesShortRowsAndNeverAddsLifetimeTotalsOrScaledView() {
        fixture()
        val report = read()
        assertEquals(2L, report.bookCount)
        assertEquals(8L, report.rawRows)
        assertEquals(4L, report.validRows)
        assertEquals(4L, report.invalidRows)
        assertEquals(180L, report.totalSeconds)
        assertEquals(3L, report.shortRows)
        assertEquals(90L, report.shortSeconds)
        assertEquals(180L, report.rangeSeconds)
        assertEquals(3, report.books.size) // 同名同作者的不同ID不合并；另含元数据缺失条目。
        assertEquals(1L, report.orphanRows)
        assertEquals(180L, report.dailyBooks.sumOf { it.seconds })
    }

    @Test fun inclusiveLocalDateEndAndHalfOpenEpochBoundaries() {
        fixture()
        val day = read("2026-07-01", "2026-07-01")
        assertEquals(3L, day.rangeRows)
        assertEquals(140L, day.rangeSeconds)
        assertEquals(180L, day.totalSeconds)
        assertTrue(day.dailyBooks.all { it.date == "2026-07-01" })
        assertEquals(40L, read("2026-07-02", "2026-07-02").rangeSeconds)
        assertEquals(0L, read("2026-11-01", "2026-11-28").rangeRows)
    }

    @Test fun timezoneChangesTheRangeNotTheSourceTotal() {
        fixture()
        val utc = TimeZone.getTimeZone("UTC")
        val report = KOReaderStatisticsReader(KOReaderSnapshotReader(context.cacheDir))
            .read(source, KOReaderDateRange.parse("2026-07-01", "2026-07-01", utc), utc)
        assertEquals(130L, report.rangeSeconds)
        assertEquals(180L, report.totalSeconds)
    }

    @Test fun dateParsingHandlesDstAndRejectsInvalidRanges() {
        val ny = TimeZone.getTimeZone("America/New_York")
        val spring = KOReaderDateRange.parse("2026-03-08", "2026-03-08", ny)!!
        val fall = KOReaderDateRange.parse("2026-11-01", "2026-11-01", ny)!!
        assertEquals(23 * 3600L, spring.endExclusiveSeconds - spring.startSeconds)
        assertEquals(25 * 3600L, fall.endExclusiveSeconds - fall.startSeconds)
        for ((start, end) in listOf("2026-02-30" to "2026-03-01", "2026-07-02" to "2026-07-01", "2026-07-01" to "", "2026-7-1" to "2026-07-01")) {
            assertEquals("INVALID_RANGE", assertThrows(KOReaderReadException::class.java) { KOReaderDateRange.parse(start, end, zone) }.code)
        }
    }

    @Test fun sourceContentsMtimeAndFilesStayUnchangedAndTemporaryCopyIsRemoved() {
        fixture()
        val hash = KOReaderSnapshotReader.sha256(source)
        val mtime = source.lastModified()
        val files = sourceDir.list()!!.toSet()
        val report = read()
        assertEquals(hash, report.sha256)
        assertEquals(hash, KOReaderSnapshotReader.sha256(source))
        assertEquals(mtime, source.lastModified())
        assertEquals(files, sourceDir.list()!!.toSet())
        assertTrue(File(context.cacheDir, "koreader-read-snapshots").listFiles().orEmpty().isEmpty())
    }

    @Test fun nonEmptyWalOrRollbackJournalFailsClosedWithoutChangingSource() {
        fixture()
        val hash = KOReaderSnapshotReader.sha256(source)
        for (suffix in listOf("-wal", "-journal")) {
            val journal = File(source.path + suffix).apply { writeText("pending transaction") }
            assertEquals("ACTIVE_JOURNAL", assertThrows(KOReaderReadException::class.java) { read() }.code)
            assertEquals(hash, KOReaderSnapshotReader.sha256(source))
            assertEquals("pending transaction", journal.readText())
            journal.delete()
        }
    }

    @Test fun sourceChangeDuringCopyIsRejectedAndTemporaryCopyIsCleaned() {
        fixture()
        val snapshots = KOReaderSnapshotReader(context.cacheDir) { from, to ->
            from.copyTo(to)
            from.appendBytes(byteArrayOf(0)) // 只改变本测试创建的夹具，验证防竞争保护。
        }
        assertEquals("SOURCE_CHANGED", assertThrows(KOReaderReadException::class.java) {
            KOReaderStatisticsReader(snapshots).read(source)
        }.code)
        assertTrue(File(context.cacheDir, "koreader-read-snapshots").listFiles().orEmpty().isEmpty())
    }

    @Test fun journalCreatedDuringCopyIsRejected() {
        fixture()
        val snapshots = KOReaderSnapshotReader(context.cacheDir) { from, to ->
            from.copyTo(to)
            File(from.path + "-wal").writeText("new transaction")
        }
        assertEquals("ACTIVE_JOURNAL", assertThrows(KOReaderReadException::class.java) {
            KOReaderStatisticsReader(snapshots).read(source)
        }.code)
    }

    @Test fun malformedAndMissingFilesDoNotBecomeEmptySuccess() {
        assertEquals("NOT_FOUND", assertThrows(KOReaderReadException::class.java) { read() }.code)
        source.writeBytes(ByteArray(100) { 65 })
        assertEquals("INVALID_SQLITE", assertThrows(KOReaderReadException::class.java) { read() }.code)
    }

    @Test fun unsupportedSchemaIsNotSilentlyTreatedAsNoReading() {
        SQLiteDatabase.openOrCreateDatabase(source, null).use { db -> db.execSQL("CREATE TABLE book(id INTEGER)") }
        assertEquals("SCHEMA", assertThrows(KOReaderReadException::class.java) { read() }.code)
    }

    @Test fun sizeLimitIsCheckedBeforeCopying() {
        RandomAccessFile(source, "rw").use { it.setLength(129L * 1024 * 1024) }
        assertEquals("FILE_SIZE", assertThrows(KOReaderReadException::class.java) { read() }.code)
    }

    @Test fun emptyValidDatabaseAndFutureCompatibleColumnsAreReportedHonestly() {
        fixture(empty = true)
        SQLiteDatabase.openDatabase(source.path, null, SQLiteDatabase.OPEN_READWRITE).use { it.execSQL("PRAGMA user_version = 20990101") }
        val report = read()
        assertEquals(0L, report.rangeRows)
        assertEquals(0L, report.totalSeconds)
        assertTrue(report.toDisplayText().contains("非已验证版本"))
    }

    @Test fun readingDataStoreSwitchDoesNotAffectReaderOrCreateAppReadingDatabase() {
        fixture()
        context.getSharedPreferences("wallpaper_settings", Context.MODE_PRIVATE).edit()
            .putBoolean("reading_data_store_enabled", false).putInt("min_duration_minutes", 999).commit()
        context.deleteDatabase("readtrace_reading.db")
        assertEquals(180L, read().rangeSeconds)
        assertFalse(context.getDatabasePath("readtrace_reading.db").exists())
    }
}

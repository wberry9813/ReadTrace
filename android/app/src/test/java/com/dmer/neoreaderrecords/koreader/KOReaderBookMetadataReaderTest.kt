package com.dmer.neoreaderrecords.koreader

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.graphics.Bitmap
import com.dmer.neoreaderrecords.AutoWallpaperGenerator
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [28])
class KOReaderBookMetadataReaderTest {
    private lateinit var context: Context
    private lateinit var root: File
    private lateinit var book: File
    private lateinit var stats: File
    private lateinit var side: File
    private fun literal(value: String) = "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

    @Before fun setup() {
        context = RuntimeEnvironment.getApplication()
        root = File(context.cacheDir, "metadata-test").apply { deleteRecursively(); mkdirs() }
        book = File(root, "Books/same.epub").apply { parentFile!!.mkdirs(); writeText("fixture-content") }
        stats = File(root, "koreader/settings/statistics.sqlite3").apply { parentFile!!.mkdirs() }
        side = File(book.path.removeSuffix(".epub") + ".sdr/metadata.epub.lua").apply { parentFile!!.mkdirs() }
        File(root, "koreader/history.lua").writeText("return { [1] = { file=${literal(book.path)} } }")
        context.getSharedPreferences("wallpaper_settings", Context.MODE_PRIVATE).edit().clear().commit()
        fixtureStats()
    }

    private fun fixtureStats(sum: String = KOReaderBookMetadataReader.partialMd5(book)) {
        stats.delete()
        SQLiteDatabase.openOrCreateDatabase(stats, null).use { db ->
            db.execSQL("CREATE TABLE book(id INTEGER PRIMARY KEY,title TEXT,authors TEXT,md5 TEXT)")
            db.execSQL("CREATE TABLE page_stat_data(id_book INTEGER,start_time INTEGER,duration INTEGER)")
            db.execSQL("INSERT INTO book VALUES (1,'same','author',?)", arrayOf(sum))
            db.execSQL("INSERT INTO page_stat_data VALUES (1,1786406400,35)")
        }
    }
    private fun sidecar(state: String = "reading", progress: String = "0.25", sum: String = KOReaderBookMetadataReader.partialMd5(book)) {
        side.writeText("""return { doc_path=${literal(book.path)}, partial_md5_checksum="$sum", percent_finished=$progress,
            doc_props={title="same"}, summary={status="$state"}, annotations={{text='summary={status="complete"}'}} }""")
    }
    private fun report() = KOReaderStatisticsReader(KOReaderSnapshotReader(context.cacheDir)).read(stats)
    private fun read() = KOReaderBookMetadataReader(context.cacheDir).read(report())

    @Test fun explicitCompletionWinsWithoutChangingActualProgressAndHundredPercentCanRemainReading() {
        sidecar("complete", "0.12")
        var data = read()
        assertEquals(KOReaderBookState.COMPLETE, data.state(1))
        assertEquals("12%", data.matched[1L]!!.progressText)
        assertTrue(data.matches(1L, "FINISHED_ONLY")); assertFalse(data.matches(1L, "READING_ONLY"))
        sidecar("reading", "1")
        data = read()
        assertEquals(KOReaderBookState.READING, data.state(1))
        assertEquals("100%", data.matched[1L]!!.progressText)
    }

    @Test fun abandonedUnknownAndInvalidProgressAreNotMisclassified() {
        sidecar("abandoned", "0.5")
        var data = read()
        assertEquals(KOReaderBookState.ABANDONED, data.state(1L))
        assertFalse(data.matches(1L, "READING_ONLY")); assertFalse(data.matches(1L, "FINISHED_ONLY"))
        assertTrue(data.matches(1L, "ALL"))
        sidecar("future_status", "2")
        data = read()
        assertEquals(KOReaderBookState.UNKNOWN, data.state(1L)); assertNull(data.matched[1L]!!.progress)
    }

    @Test fun sameTitleDoesNotOverrideChecksumAndReplacedBookCannotReuseOldMetadata() {
        sidecar(sum = "a".repeat(32))
        var data = read()
        assertEquals(KOReaderBookState.UNKNOWN, data.state(1L))
        assertNull(data.matched[1L]?.sidecar)
        sidecar(); book.writeText("different-content")
        data = read()
        assertFalse(data.matched.containsKey(1L))
    }

    @Test fun ignoresVersionedSyncCopiesAndDoesNotCreateMissingStatusFromProgress() {
        val archive = File(book.parentFile, ".stversions/same.sdr/metadata.epub.lua").apply { parentFile!!.mkdirs() }
        sidecar("complete"); side.copyTo(archive); side.delete()
        assertEquals(KOReaderBookState.UNKNOWN, read().state(1L))
        sidecar("", "1")
        assertEquals(KOReaderBookState.UNKNOWN, read().state(1L))
    }

    @Test fun conflictingCopiesStayUnknownAndPrimaryWinsOverOldBackup() {
        sidecar("reading", "0.2")
        val backup = File(side.path + ".old").apply { writeText(side.readText().replace("reading", "complete")); setLastModified(System.currentTimeMillis() + 60_000) }
        assertEquals(KOReaderBookState.READING, read().state(1L))
        val other = File(book.parentFile, "copy.epub").apply { book.copyTo(this) }
        val copySide = File(other.path.removeSuffix(".epub") + ".sdr/metadata.epub.lua").apply { parentFile!!.mkdirs() }
        copySide.writeText(backup.readText().replace(book.path, other.path))
        File(root, "koreader/history.lua").writeText("return {{file=${literal(book.path)}},{file=${literal(other.path)}}}")
        assertFalse(read().matched.containsKey(1L))
    }

    @Test fun malformedSidecarFailsSafelyAndNeverChangesSourceFiles() {
        side.writeText("return {summary={status=os.execute('no')}}")
        val beforeStats = stats.readBytes(); val beforeSide = side.readBytes()
        val data = read()
        assertEquals(KOReaderBookState.UNKNOWN, data.state(1L)); assertTrue(data.warnings.isNotEmpty())
        assertArrayEquals(beforeStats, stats.readBytes()); assertArrayEquals(beforeSide, side.readBytes())
    }

    @Test fun epubCoverIsDecodedFromManifestAndCustomCoverOverridesIt() {
        val png = png(30, 40)
        ZipOutputStream(book.outputStream()).use { zip ->
            fun entry(name: String, bytes: ByteArray) { zip.putNextEntry(ZipEntry(name)); zip.write(bytes); zip.closeEntry() }
            entry("META-INF/container.xml", "<container><rootfiles><rootfile full-path='OPS/content.opf'/></rootfiles></container>".toByteArray())
            entry("OPS/content.opf", "<package><metadata><title>A &amp; B</title><meta name='cover' content='cover-image'/></metadata><manifest><item id='cover-image' href='img/cover.png' media-type='image/png'/></manifest></package>".toByteArray())
            entry("OPS/img/cover.png", png)
        }
        fixtureStats(); sidecar()
        val detail = read().matched[1L]!!
        detail.cover()!!.also { assertEquals(30, it.width); assertEquals(40, it.height); it.recycle() }
        File(side.parentFile, "cover.png").writeBytes(png(20, 25))
        detail.cover()!!.also { assertEquals(20, it.width); it.recycle() }
    }

    @Test fun rejectsRemoteZipPathsAndHandlesMissingOrNonEpubCovers() {
        for (path in listOf("https://host/cover.jpg", "//host/cover.jpg", "../cover.jpg", "%2e%2e/cover.jpg")) {
            try { KOReaderCoverReader.safePath("", path); fail(path) } catch (_: IllegalArgumentException) { }
        }
        sidecar()
        assertNull(read().matched[1L]!!.cover())
    }

    @Test fun statusFilteringUsesIndependentPreferenceAndKeepsPeriodTotals() {
        sidecar("complete", "0.12")
        val prefs = context.getSharedPreferences("wallpaper_settings", Context.MODE_PRIVATE)
        context.getSharedPreferences(KOReaderWallpaperSource.PREFS, Context.MODE_PRIVATE).edit().putString("path", stats.path).commit()
        prefs.edit().putString("source_mode", "KOREADER").putString("wallpaper_mode", "STATS")
            .putString("period_mode", "CUSTOM").putString("week_start", "2026-08-11").putString("week_end", "2026-08-11")
            .putString("reading_filter_mode", "READING_ONLY").putString("koreader_reading_filter_mode", "FINISHED_ONLY").commit()
        var result = AutoWallpaperGenerator.buildKOReaderPreviewFromPrefs(context)
        assertTrue(result.summary, result.summary.contains("显示1本，35秒")); result.bitmap.recycle()
        prefs.edit().putString("koreader_reading_filter_mode", "READING_ONLY").commit()
        result = AutoWallpaperGenerator.buildKOReaderPreviewFromPrefs(context)
        assertTrue(result.summary, result.summary.contains("显示0本，35秒")); result.bitmap.recycle()
        assertEquals("READING_ONLY", prefs.getString("reading_filter_mode", ""))
    }

    private fun png(width: Int, height: Int): ByteArray = ByteArrayOutputStream().use { out ->
        Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { it.compress(Bitmap.CompressFormat.PNG, 100, out); it.recycle() }
        out.toByteArray()
    }
}

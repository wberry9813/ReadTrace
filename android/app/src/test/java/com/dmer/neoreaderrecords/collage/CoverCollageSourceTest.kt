package com.dmer.neoreaderrecords.collage

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import com.dmer.neoreaderrecords.AutoWallpaperGenerator
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [24])
class CoverCollageSourceTest {
    private val start = 1_700_000_000_000L
    private fun install(eventsFail: Boolean = false) {
        val metadata = object : ReadOnlyProvider() {
            override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, order: String?): Cursor =
                MatrixCursor(arrayOf("nativeAbsolutePath", "title", "authors", "readingStatus", "lastAccess", "idString")).apply {
                    for (i in 0..9) addRow(arrayOf<Any>("/book$i.epub", "书$i", "作者", 0, if (i < 7) start + 1000 else start - 1000, "id$i"))
                }
        }
        val events = object : ReadOnlyProvider() {
            override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, order: String?): Cursor {
                if (eventsFail) throw SecurityException("unavailable history")
                return MatrixCursor(arrayOf("path", "eventTime")).apply {
                    addRow(arrayOf<Any>("/book7.epub", start + 2000))
                    addRow(arrayOf<Any>("id8", start + 2000))
                    addRow(arrayOf<Any>("/book1.epub", start + 3000))
                    addRow(arrayOf<Any>("/book9.epub", start - 1000))
                    addRow(arrayOf<Any>("", start + 4000))
                }
            }
        }
        ShadowContentResolver.registerProviderInternal("com.onyx.content.database.ContentProvider", metadata)
        ShadowContentResolver.registerProviderInternal("com.onyx.kreader.statistics.provider", events)
    }
    @Test fun moreThanFiveOpenedBooksAndHistoricalPathEventsAreIncludedWithoutCalendarOrDurationThresholds() {
        install()
        val books = AutoWallpaperGenerator.collageNeoBooks(RuntimeEnvironment.getApplication(), start, start + 5000)
        assertEquals((0..8).map { "/book$it.epub" }.toSet(), books.map { it.id }.toSet())
        assertEquals(9, books.size)
    }
    @Test fun inaccessibleEventHistoryDoesNotDiscardConfirmedRecentOpenRecords() {
        install(eventsFail = true)
        val books = AutoWallpaperGenerator.collageNeoBooks(RuntimeEnvironment.getApplication(), start, start + 5000)
        assertEquals(7, books.size)
        assertTrue(books.all { it.lastReadAt in start..start + 5000 })
    }
    private abstract class ReadOnlyProvider : ContentProvider() {
        override fun onCreate() = true
        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = error("read only")
        override fun delete(uri: Uri, selection: String?, args: Array<out String>?): Int = error("read only")
        override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?): Int = error("read only")
    }
}

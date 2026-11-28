package com.dmer.neoreaderrecords

import android.content.Context
import android.graphics.Typeface
import android.net.Uri
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [24])
class WallpaperTypefaceLoaderCompatibilityTest {
    private lateinit var context: Context
    private val uri = Uri.parse("content://fixture-font/document/font.ttf")
    private fun temporaryFiles() = context.cacheDir.listFiles().orEmpty()
        .filter { it.name.startsWith("wallpaper-font-") }.map { it.name }.toSet()

    @Before fun setup() { context = RuntimeEnvironment.getApplication() }

    @Test fun android7ReadsContentUriThroughTemporaryFileAndCleansItAfterLoading() {
        // Typeface解码由Robolectric模拟；这里验证URI读取、旧API加载及临时文件生命周期。
        var closed = false
        val input = object : ByteArrayInputStream("fixture-font-bytes".toByteArray()) {
            override fun close() { closed = true; super.close() }
        }
        shadowOf(context.contentResolver).registerInputStream(uri, input)
        val before = temporaryFiles()
        val face = WallpaperTypefaceLoader.resolve(context, uri.toString(), false)
        assertTrue(shadowOf(face).fontDescription.familyName.startsWith("wallpaper-font-"))
        assertEquals(0, input.available())
        assertTrue(closed)
        assertEquals(before, temporaryFiles())
    }

    @Test fun interruptedContentReadFallsBackToRequestedStyleAndLeavesNoTemporaryFile() {
        var closed = false
        shadowOf(context.contentResolver).registerInputStream(uri, object : InputStream() {
            override fun read(): Int = throw IOException("fixture read failure")
            override fun close() { closed = true }
        })
        val before = temporaryFiles()
        val face = WallpaperTypefaceLoader.resolve(context, uri.toString(), true)
        assertEquals(Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD), face)
        assertTrue(closed)
        assertEquals(before, temporaryFiles())
    }

    @Test fun deniedContentPermissionFallsBackWithoutKeepingTemporaryData() {
        shadowOf(context.contentResolver).registerInputStreamSupplier(uri) { throw SecurityException("fixture denied") }
        val before = temporaryFiles()
        assertEquals(Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL),
            WallpaperTypefaceLoader.resolve(context, uri.toString(), false))
        assertEquals(before, temporaryFiles())
    }
}

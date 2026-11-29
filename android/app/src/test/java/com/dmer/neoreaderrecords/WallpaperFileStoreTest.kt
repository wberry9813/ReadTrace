package com.dmer.neoreaderrecords

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowBuild
import org.robolectric.shadows.ShadowContentResolver
import java.io.ByteArrayOutputStream
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [24, 33])
class WallpaperFileStoreTest {
    private lateinit var context: Context
    private lateinit var fixed: File
    private lateinit var mirror: File
    private lateinit var provider: FixtureMediaProvider
    @Before fun setup() {
        context = RuntimeEnvironment.getApplication()
        ShadowBuild.setManufacturer("fixture"); ShadowBuild.setBrand("fixture"); ShadowBuild.setModel("fixture")
        fixed = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), "NeoReader/neoreader_wallpaper.png")
        fixed.parentFile!!.mkdirs(); fixed.writeText("old-calendar".repeat(5000))
        mirror = File(context.getExternalFilesDir(Environment.DIRECTORY_PICTURES), "NeoReader/neoreader_wallpaper.png")
        provider = FixtureMediaProvider()
        provider.attachInfo(context, android.content.pm.ProviderInfo().apply { authority = "media" })
        ShadowContentResolver.registerProviderInternal("media", provider)
        context.getSharedPreferences(AutoRefreshConfig.PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit()
    }
    private fun image() = Bitmap.createBitmap(12, 16, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.GREEN) }

    @Test fun booxReplacesTheFixedFileEvenWhenMediaStoreCannotSeeTheOldOwner() {
        ShadowBuild.setManufacturer("ONYX")
        val beforeLength = fixed.length()
        val bitmap = image(); val result = WallpaperFileStore.save(context, bitmap, "collage_auto_screen_on_prewarm"); bitmap.recycle()
        assertTrue(result.ok); assertFalse(result.fallback); assertEquals(fixed.absolutePath, result.path)
        assertEquals(0, provider.inserts); assertTrue(result.detail.contains("saved=public"))
        assertArrayEquals(mirror.readBytes(), fixed.readBytes()); assertTrue(fixed.length() < beforeLength)
        assertFalse(File(fixed.path + ".new").exists()); assertFalse(File(fixed.path + ".bak").exists())
    }

    @Test fun booxVerificationRequiresTheFixedFileButKeepsCustomTargetsAndOtherDevicesUnchanged() {
        assertFalse(DeviceCompatibilityPolicy.wallpaperMustMatchPublicPath(fixed.path))
        ShadowBuild.setManufacturer("ONYX")
        assertTrue(DeviceCompatibilityPolicy.wallpaperMustMatchPublicPath(fixed.path))
        assertFalse(DeviceCompatibilityPolicy.wallpaperMustMatchPublicPath(mirror.path))
        assertFalse(DeviceCompatibilityPolicy.wallpaperMustMatchPublicPath("自定义目录/neoreader_wallpaper.png"))
    }

    @Test @Config(sdk = [33]) fun mediaStoreCollisionIsRemovedAndFallsBackToTheRealFixedPath() {
        provider.insertName = "neoreader_wallpaper (1).png"
        val bitmap = image(); val result = WallpaperFileStore.save(context, bitmap); bitmap.recycle()
        assertTrue(result.ok); assertEquals(1, provider.inserts); assertEquals(1, provider.deletes)
        assertTrue(result.detail.contains("saved=public")); assertEquals(fixed.path, result.path)
        assertArrayEquals(mirror.readBytes(), fixed.readBytes())
    }

    @Test @Config(sdk = [33]) fun nonBooxStillUsesMediaStoreWhenTheReturnedTargetHasTheExactName() {
        val old = fixed.readBytes(); val output = ByteArrayOutputStream()
        shadowOf(context.contentResolver).registerOutputStream(provider.uri, output)
        val bitmap = image(); val result = WallpaperFileStore.save(context, bitmap); bitmap.recycle()
        assertTrue(result.ok); assertEquals(provider.uri.toString(), result.contentUri)
        assertEquals(1, provider.inserts); assertEquals(0, provider.deletes)
        assertTrue(result.detail.contains("saved=MediaStore")); assertTrue(output.size() > 0)
        assertArrayEquals(old, fixed.readBytes()); assertArrayEquals(output.toByteArray(), mirror.readBytes())
    }

    @Test fun failedBitmapEncodingDoesNotReplaceTheExistingFixedWallpaper() {
        val old = fixed.readBytes()
        assertThrows(java.io.IOException::class.java) {
            WallpaperFileStore.writeAtomically(fixed) { out ->
                out.write("partial-new-image".toByteArray())
                throw java.io.IOException("fixture encoder interrupted")
            }
        }
        assertArrayEquals(old, fixed.readBytes())
        assertFalse(File(fixed.path + ".new").exists()); assertFalse(File(fixed.path + ".bak").exists())
    }

    class FixtureMediaProvider : ContentProvider() {
        val uri: Uri = Uri.parse("content://media/external_primary/images/media/42")
        var insertName = "neoreader_wallpaper.png"
        var inserts = 0
        var deletes = 0
        override fun onCreate() = true
        override fun getType(uri: Uri) = "image/png"
        override fun insert(uri: Uri, values: ContentValues?): Uri { inserts++; return this.uri }
        override fun delete(uri: Uri, selection: String?, args: Array<out String>?): Int { deletes++; return 1 }
        override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?): Int = 1
        override fun query(uri: Uri, columns: Array<out String>?, selection: String?, args: Array<out String>?, order: String?): Cursor {
            return MatrixCursor(columns ?: arrayOf("_id")).apply {
                if (uri == this@FixtureMediaProvider.uri) addRow(Array<Any>(columnNames.size) { index -> when (columnNames[index]) {
                    MediaStore.Images.Media.DISPLAY_NAME -> insertName
                    MediaStore.Images.Media.RELATIVE_PATH -> "Pictures/NeoReader/"
                    else -> 42
                } })
            }
        }
    }
}

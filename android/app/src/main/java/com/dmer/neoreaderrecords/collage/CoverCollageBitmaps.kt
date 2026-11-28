package com.dmer.neoreaderrecords.collage

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.File
import java.io.InputStream

internal object CoverCollageBitmaps {
    const val MAX_EDGE = 1600
    fun decodeFile(path: String): Bitmap? = decode { File(path).inputStream() }
    fun decode(open: () -> InputStream): Bitmap? {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        open().use { BitmapFactory.decodeStream(it, null, options) }
        if (options.outWidth <= 0 || options.outHeight <= 0 || options.outWidth.toLong() * options.outHeight > 64_000_000L) return null
        options.inJustDecodeBounds = false
        while (maxOf(options.outWidth, options.outHeight) / options.inSampleSize.coerceAtLeast(1) > MAX_EDGE) {
            options.inSampleSize = options.inSampleSize.coerceAtLeast(1) * 2
        }
        return open().use { BitmapFactory.decodeStream(it, null, options) }
    }
}

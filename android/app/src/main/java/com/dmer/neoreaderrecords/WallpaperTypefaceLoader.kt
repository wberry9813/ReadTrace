package com.dmer.neoreaderrecords

import android.content.Context
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import java.io.File

/** 字体兼容入口；Android 8以上沿用文件描述符加载，旧系统使用短期私有副本。 */
internal object WallpaperTypefaceLoader {
    fun resolve(context: Context, spec: String, boldDefault: Boolean): Typeface {
        fun fallback() = Typeface.create(Typeface.SANS_SERIF, if (boldDefault) Typeface.BOLD else Typeface.NORMAL)
        return when (spec) {
            "SERIF_BOLD" -> Typeface.create(Typeface.SERIF, Typeface.BOLD)
            "SANS" -> fallback()
            "MONO" -> Typeface.create(Typeface.MONOSPACE, if (boldDefault) Typeface.BOLD else Typeface.NORMAL)
            else -> try {
                if (spec.startsWith("content://")) fromContentUri(context, Uri.parse(spec)) ?: fallback()
                else Typeface.createFromFile(spec)
            } catch (_: Exception) {
                fallback()
            }
        }
    }

    private fun fromContentUri(context: Context, uri: Uri): Typeface? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            return context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                Typeface.Builder(pfd.fileDescriptor).build()
            }
        }
        val copy = File.createTempFile("wallpaper-font-", ".tmp", context.cacheDir)
        return try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                copy.outputStream().use { output -> input.copyTo(output) }
            } ?: return null
            Typeface.createFromFile(copy)
        } finally {
            copy.delete()
        }
    }
}

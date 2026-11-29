package com.dmer.neoreaderrecords

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.util.AtomicFile
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.security.DigestOutputStream
import java.security.MessageDigest

object WallpaperFileStore {
    private const val FILE_NAME = "neoreader_wallpaper.png"
    private const val DIR_NAME = "NeoReader"
    private const val MIME_TYPE = "image/png"
    const val PREF_KEY_CUSTOM_TREE_URI = "wallpaper_save_tree_uri"

    data class SaveResult(
        val ok: Boolean,
        val path: String,
        val detail: String,
        val fallback: Boolean = false,
        val contentUri: String? = null
    )

    fun save(context: Context, bitmap: Bitmap, reason: String = "manual"): SaveResult {
        val errors = mutableListOf<String>()
        val customTreeUri = context.getSharedPreferences(AutoRefreshConfig.PREFS_NAME, Context.MODE_PRIVATE)
            .getString(PREF_KEY_CUSTOM_TREE_URI, "")
            .orEmpty()
            .trim()
        if (customTreeUri.isNotBlank()) {
            runCatching {
                return withDevicePipeline(context, bitmap, saveToCustomTree(context, bitmap, customTreeUri), reason)
            }.onFailure {
                errors += "CustomTree ${it.javaClass.simpleName}:${it.message.orEmpty().take(120)}"
            }
        }
        val preferPublic = DeviceCompatibilityPolicy.wallpaperPrefersDirectPublicSave()
        if (preferPublic) {
            runCatching { return withDevicePipeline(context, bitmap, saveToPublicPictures(context, bitmap), reason) }
                .onFailure { errors += "FixedPublic ${it.javaClass.simpleName}:${it.message.orEmpty().take(120)}" }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching { return withDevicePipeline(context, bitmap, saveWithMediaStore(context, bitmap), reason) }
                .onFailure { errors += "MediaStore ${it.javaClass.simpleName}:${it.message.orEmpty().take(120)}" }
        }
        if (!preferPublic) {
            runCatching { return withDevicePipeline(context, bitmap, saveToPublicPictures(context, bitmap), reason) }
                .onFailure { errors += "PublicPictures ${it.javaClass.simpleName}:${it.message.orEmpty().take(120)}" }
        }
        runCatching { return withDevicePipeline(context, bitmap, saveToAppPictures(context, bitmap, errors.joinToString("；")), reason) }
            .onFailure { errors += "AppPictures ${it.javaClass.simpleName}:${it.message.orEmpty().take(120)}" }
        return SaveResult(
            ok = false,
            path = "",
            detail = errors.joinToString("；").ifBlank { "未知保存错误" },
            fallback = true
        )
    }

    private fun saveToCustomTree(context: Context, bitmap: Bitmap, treeUriText: String): SaveResult {
        val treeUri = Uri.parse(treeUriText)
        val resolver = context.contentResolver
        val parentUri = android.provider.DocumentsContract.buildDocumentUriUsingTree(
            treeUri,
            android.provider.DocumentsContract.getTreeDocumentId(treeUri)
        )
        findExistingTreeChild(context, treeUri, FILE_NAME)?.let { existing ->
            runCatching { android.provider.DocumentsContract.deleteDocument(resolver, existing) }
        }
        val uri = android.provider.DocumentsContract.createDocument(resolver, parentUri, MIME_TYPE, FILE_NAME)
            ?: error("createDocument returned null")
        resolver.openOutputStream(uri, "w")?.use { out ->
            if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) error("bitmap compress failed")
        } ?: error("openOutputStream returned null")
        return SaveResult(
            ok = true,
            path = "自定义目录/$FILE_NAME",
            detail = "saved=custom_tree uri=$uri",
            contentUri = uri.toString()
        )
    }

    private fun findExistingTreeChild(context: Context, treeUri: Uri, displayName: String): Uri? {
        val resolver = context.contentResolver
        val treeDocId = android.provider.DocumentsContract.getTreeDocumentId(treeUri)
        val childrenUri = android.provider.DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, treeDocId)
        resolver.query(
            childrenUri,
            arrayOf(
                android.provider.DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                android.provider.DocumentsContract.Document.COLUMN_DISPLAY_NAME
            ),
            null,
            null,
            null
        )?.use { c ->
            while (c.moveToNext()) {
                if (c.getString(1) == displayName) {
                    return android.provider.DocumentsContract.buildDocumentUriUsingTree(treeUri, c.getString(0))
                }
            }
        }
        return null
    }

    private fun withDevicePipeline(
        context: Context,
        bitmap: Bitmap,
        primary: SaveResult,
        reason: String
    ): SaveResult {
        val hanvon = HanvonWallpaperPipeline.install(context, bitmap, primary.path, reason)
        if (!hanvon.active) return primary
        val allPaths = (listOf(primary.path) + hanvon.paths).filter { it.isNotBlank() }.distinct()
        return primary.copy(
            path = allPaths.joinToString("\n"),
            detail = "${primary.detail}；${hanvon.detail}",
            fallback = primary.fallback || !hanvon.ok
        )
    }

    private fun saveWithMediaStore(context: Context, bitmap: Bitmap): SaveResult {
        val resolver = context.contentResolver
        val collection = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val relativePath = "${Environment.DIRECTORY_PICTURES}/$DIR_NAME/"
        val existing = findExistingMediaUri(context, collection, relativePath)
        val uri = existing ?: resolver.insert(collection, ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, FILE_NAME)
                put(MediaStore.Images.Media.MIME_TYPE, MIME_TYPE)
                put(MediaStore.Images.Media.RELATIVE_PATH, relativePath)
                put(MediaStore.Images.Media.IS_PENDING, 1)
            })
            ?: error("insert returned null")

        if (existing == null) {
            // Scoped storage can hide another owner's fixed file and silently insert "(1)".
            // Such a URI must not be reported as the lock screen's fixed output path.
            try {
                resolver.query(uri, arrayOf(MediaStore.Images.Media.DISPLAY_NAME, MediaStore.Images.Media.RELATIVE_PATH),
                    null, null, null)?.use { cursor ->
                    check(cursor.moveToFirst() && cursor.getString(0) == FILE_NAME &&
                        cursor.getString(1)?.trimEnd('/') == relativePath.trimEnd('/')) {
                        "系统为壁纸创建了重名副本，未更新固定壁纸文件"
                    }
                } ?: throw IOException("无法核验系统壁纸保存路径")
            } catch (error: Exception) {
                runCatching { resolver.delete(uri, null, null) }
                throw error
            }
        }
        try {
            resolver.openOutputStream(uri, "rwt")?.use { out ->
                if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) error("bitmap compress failed")
            } ?: error("openOutputStream returned null")
            resolver.update(uri, ContentValues().apply {
                put(MediaStore.Images.Media.IS_PENDING, 0)
            }, null, null)
        } catch (e: Throwable) {
            runCatching { resolver.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null) }
            throw e
        }
        val path = "${Environment.getExternalStorageDirectory().absolutePath}/${Environment.DIRECTORY_PICTURES}/$DIR_NAME/$FILE_NAME"
        val mirrorDetail = mirrorToAppPictures(context, bitmap)
        val detail = listOf("saved=MediaStore uri=$uri", mirrorDetail).filterNotNull().joinToString("；")
        return SaveResult(ok = true, path = path, detail = detail, contentUri = uri.toString())
    }

    private fun findExistingMediaUri(context: Context, collection: Uri, relativePath: String): Uri? {
        val projection = arrayOf(MediaStore.Images.Media._ID, MediaStore.Images.Media.RELATIVE_PATH)
        val selection = "${MediaStore.Images.Media.DISPLAY_NAME}=? AND (${MediaStore.Images.Media.RELATIVE_PATH}=? OR ${MediaStore.Images.Media.RELATIVE_PATH}=?)"
        val args = arrayOf(FILE_NAME, relativePath, relativePath.trimEnd('/'))
        context.contentResolver.query(collection, projection, selection, args, "${MediaStore.Images.Media.DATE_MODIFIED} DESC")?.use { c ->
            if (c.moveToFirst()) {
                val id = c.getLong(c.getColumnIndexOrThrow(MediaStore.Images.Media._ID))
                return Uri.withAppendedPath(collection, id.toString())
            }
        }
        return null
    }

    private fun saveToPublicPictures(context: Context, bitmap: Bitmap): SaveResult {
        val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), DIR_NAME)
        if (!dir.exists() && !dir.mkdirs()) error("mkdirs failed: ${dir.absolutePath}")
        val file = File(dir, FILE_NAME)
        writeAtomically(file) { output -> bitmap.compress(Bitmap.CompressFormat.PNG, 100, output) }
        scan(context, file.absolutePath)
        val mirrorDetail = mirrorToAppPictures(context, bitmap)
        val detail = listOf("saved=public", mirrorDetail).filterNotNull().joinToString("；")
        return SaveResult(ok = true, path = file.absolutePath, detail = detail, contentUri = fileProviderUri(context, file))
    }

    /** Keep the previous lock-screen image if encoding fails, then verify the committed file. */
    internal fun writeAtomically(file: File, write: (OutputStream) -> Boolean) {
        val atomic = AtomicFile(file)
        val output = atomic.startWrite()
        val expected = MessageDigest.getInstance("SHA-256")
        try {
            check(write(DigestOutputStream(output, expected))) { "bitmap compress failed" }
            atomic.finishWrite(output)
        } catch (error: Throwable) {
            atomic.failWrite(output)
            throw error
        }
        // AtomicFile can log a failed rename without throwing. Do not report the old file as saved.
        val actual = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(65536)
            while (true) { val n = input.read(buffer); if (n < 0) break; actual.update(buffer, 0, n) }
        }
        check(MessageDigest.isEqual(expected.digest(), actual.digest())) { "固定壁纸文件未成功更新" }
    }

    private fun saveToAppPictures(context: Context, bitmap: Bitmap, priorErrors: String): SaveResult {
        val base = context.getExternalFilesDir(Environment.DIRECTORY_PICTURES) ?: context.filesDir
        val dir = File(base, DIR_NAME)
        if (!dir.exists() && !dir.mkdirs()) error("mkdirs failed: ${dir.absolutePath}")
        val file = File(dir, FILE_NAME)
        FileOutputStream(file).use { out ->
            if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) error("bitmap compress failed")
        }
        scan(context, file.absolutePath)
        return SaveResult(
            ok = true,
            path = file.absolutePath,
            detail = "saved=app_fallback；publicSaveFailed=$priorErrors",
            fallback = true,
            contentUri = fileProviderUri(context, file)
        )
    }

    private fun mirrorToAppPictures(context: Context, bitmap: Bitmap): String? {
        return runCatching {
            val base = context.getExternalFilesDir(Environment.DIRECTORY_PICTURES) ?: context.filesDir
            val dir = File(base, DIR_NAME)
            if (!dir.exists() && !dir.mkdirs()) error("mkdirs failed: ${dir.absolutePath}")
            val file = File(dir, FILE_NAME)
            FileOutputStream(file).use { out ->
                if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) error("bitmap compress failed")
            }
            "mirror=app_pictures path=${file.absolutePath}"
        }.getOrElse {
            "mirror=app_pictures_failed ${it.javaClass.simpleName}:${it.message.orEmpty().take(120)}"
        }
    }

    private fun fileProviderUri(context: Context, file: File): String? {
        return runCatching {
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file).toString()
        }.getOrNull()
    }

    private fun scan(context: Context, path: String) {
        runCatching {
            android.media.MediaScannerConnection.scanFile(
                context,
                arrayOf(path),
                arrayOf(MIME_TYPE)
            ) { _, _ -> }
        }
    }
}

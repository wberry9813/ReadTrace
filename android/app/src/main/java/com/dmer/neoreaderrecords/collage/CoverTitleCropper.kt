package com.dmer.neoreaderrecords.collage

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.Rect
import com.dmer.neoreaderrecords.AutoRefreshLog
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import com.google.mlkit.vision.text.japanese.JapaneseTextRecognizerOptions
import org.json.JSONObject
import java.io.Closeable
import java.io.File
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit

/** Bundled offline models. Only compact normalized crop coordinates are retained between runs. */
internal class CoverTitleCropper(private val context: Context) : Closeable {
    private val clients = mutableListOf<TextRecognizer>()
    private fun models(): List<TextRecognizer> {
        if (clients.isEmpty()) {
            clients += TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
            clients += TextRecognition.getClient(JapaneseTextRecognizerOptions.Builder().build())
        }
        return clients
    }
    fun crop(book: CollageBook, bitmap: Bitmap): CoverTitleLocator.Result {
        val key = fingerprint(bitmap, book.title, book.author)
        val directory = File(context.cacheDir, "cover_collage/crops").apply { mkdirs() }
        val file = File(directory, "$key.json")
        read(file)?.let { return it }
        val lines = mutableListOf<CoverTitleLocator.Line>()
        return try {
            models().forEachIndexed { model, recognizer ->
                for (rotation in listOf(0, 90, 270)) {
                    val working = if (rotation == 0) bitmap.copy(Bitmap.Config.ARGB_8888, false)
                    else Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, Matrix().apply { postRotate(rotation.toFloat()) }, true)
                    val task = recognizer.process(InputImage.fromBitmap(working, 0))
                    try {
                        val text = Tasks.await(task, 60, TimeUnit.SECONDS)
                        text.textBlocks.flatMap { it.lines }.forEach { line ->
                            line.boundingBox?.let { rect -> lines += CoverTitleLocator.Line(line.text, originalBox(rect, rotation, bitmap.width, bitmap.height), model, rotation) }
                        }
                    } finally {
                        // A timed-out native task still owns its bitmap until completion.
                        if (task.isComplete) working.recycle()
                        else task.addOnCompleteListener(Executor { it.run() }) { working.recycle() }
                    }
                }
            }
            CoverTitleLocator.find(book.title, book.author, bitmap.width, bitmap.height, lines).also { result ->
                runCatching {
                    val box = result.box
                    val json = JSONObject().put("cropped", result.cropped).put("left", box.left).put("top", box.top).put("right", box.right).put("bottom", box.bottom)
                    val staging = File(directory, "$key.new")
                    staging.writeText(json.toString())
                    if (!staging.renameTo(file)) staging.delete()
                }
            }
        } catch (error: Exception) {
            AutoRefreshLog.e(context, "Collage OCR unavailable; retain full cover", error)
            CoverTitleLocator.Result(CollageBox.FULL, false)
        }
    }
    private fun read(file: File): CoverTitleLocator.Result? = runCatching {
        if (!file.isFile || file.length() > 2048) return null
        val json = JSONObject(file.readText())
        val box = CollageBox(json.getDouble("left").toFloat(), json.getDouble("top").toFloat(), json.getDouble("right").toFloat(), json.getDouble("bottom").toFloat())
        if (listOf(box.left, box.top, box.right, box.bottom).any { !it.isFinite() || it !in 0f..1f } || box.width <= 0 || box.height <= 0) return null
        CoverTitleLocator.Result(box, json.getBoolean("cropped"))
    }.getOrNull()
    private fun fingerprint(bitmap: Bitmap, title: String, author: String?): String {
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update("title-block-v7-author-regions-cn16.0.1-jp16.0.1|${bitmap.width}|${bitmap.height}|$title|$author".toByteArray())
        val pixels = ByteBuffer.allocate(bitmap.byteCount)
        bitmap.copyPixelsToBuffer(pixels)
        digest.update(pixels.array())
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
    override fun close() { clients.forEach { it.close() }; clients.clear() }

    companion object {
        internal fun originalBox(rect: Rect, rotation: Int, width: Int, height: Int): CollageBox = when (rotation) {
            90 -> CollageBox(rect.top.toFloat(), (height - rect.right).toFloat(), rect.bottom.toFloat(), (height - rect.left).toFloat())
            270 -> CollageBox((width - rect.bottom).toFloat(), rect.left.toFloat(), (width - rect.top).toFloat(), rect.right.toFloat())
            else -> CollageBox(rect.left.toFloat(), rect.top.toFloat(), rect.right.toFloat(), rect.bottom.toFloat())
        }
    }
}

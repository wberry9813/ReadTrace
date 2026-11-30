package com.dmer.neoreaderrecords.collage

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import com.dmer.neoreaderrecords.AutoRefreshLog
import com.dmer.neoreaderrecords.AutoWallpaperGenerator
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.CancellationException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.max
import kotlin.math.roundToInt

internal object CoverCollageGenerator {
    private val running = AtomicBoolean(false)
    private data class Prepared(val file: File, val width: Int, val height: Int, val crop: CollageBox, val cropped: Boolean)

    fun build(context: Context, request: CollageRequest, progress: (Int, Int) -> Unit): AutoWallpaperGenerator.PreviewResult =
        requireNotNull(buildInternal(context, request, { CoverCollageSource.read(context, request) }, progress))

    /** Replay a fixed real-cover selection through exactly the same OCR, staging and rendering path. */
    fun buildFromSelection(context: Context, request: CollageRequest, selection: CoverCollageSource.Selection, progress: (Int, Int) -> Unit): AutoWallpaperGenerator.PreviewResult =
        requireNotNull(buildInternal(context, request, { selection }, progress))

    fun buildAuto(context: Context, request: CollageRequest, shouldRender: (String) -> Boolean, current: () -> Boolean): AutoWallpaperGenerator.PreviewResult? =
        buildInternal(context, request, {
            CoverCollageSource.read(context, request).also {
                if (!it.readyForAuto) throw IOException("微信数据未成功读取，自动拼贴保留原壁纸")
            }
        }, { _, _ -> }, shouldRender, current)

    private fun buildInternal(context: Context, request: CollageRequest, read: () -> CoverCollageSource.Selection, progress: (Int, Int) -> Unit,
        shouldRender: (String) -> Boolean = { true }, current: () -> Boolean = { true }): AutoWallpaperGenerator.PreviewResult? {
        if (!running.compareAndSet(false, true)) throw CoverCollageBusyException()
        fun checkCurrent() { if (!current() || Thread.currentThread().isInterrupted) throw CancellationException("拼贴任务已取消或参数已变化") }
        var directory: File? = null
        try {
            checkCurrent()
            val selected = read()
            checkCurrent()
            require(selected.books.isNotEmpty()) { "所选周期没有可确认的阅读或打开记录，未覆盖原壁纸" }
            val root = File(context.cacheDir, "cover_collage/render").apply { mkdirs() }
            directory = File(root, "${System.nanoTime()}").apply { mkdirs() }
            val limit = CoverCollagePolicy.count(request.maxBooks)
            var cropped = 0
            val prepared = CoverTitleCropper(context).use { cropper ->
                CoverCollagePolicy.prepareNewest(selected.books, limit) { book, index ->
                    checkCurrent()
                    progress(index + 1, minOf(limit, selected.books.size))
                    val bitmap = runCatching { book.loadCover() }.onFailure { AutoRefreshLog.e(context, "Collage cover unavailable", it) }.getOrNull() ?: return@prepareNewest null
                    try {
                        val result = if (limit == 1 || selected.books.size == 1) CoverTitleLocator.Result(CollageBox.FULL, false) else cropper.crop(book, bitmap)
                        checkCurrent()
                        val file = File(directory, "$index.jpg")
                        FileOutputStream(file).use { check(bitmap.compress(Bitmap.CompressFormat.JPEG, 95, it)) { "封面临时文件写入失败" } }
                        if (result.cropped) cropped++
                        Prepared(file, bitmap.width, bitmap.height, result.box, result.cropped)
                    } finally { bitmap.recycle() }
                }
            }
            val covers = prepared.covers
            require(covers.isNotEmpty()) { "所选周期的${selected.books.size}本书均没有可用封面，未覆盖原壁纸" }
            require(covers.size <= request.width.toLong() * request.height / 64) { "当前分辨率无法容纳这些封面，请缩短周期" }
            checkCurrent()
            val digest = MessageDigest.getInstance("SHA-256")
            digest.update(request.renderKey.toByteArray())
            covers.forEach { item ->
                checkCurrent()
                digest.update("${item.width}|${item.height}|${if (covers.size == 1) CollageBox.FULL else item.crop}|".toByteArray())
                item.file.inputStream().use { stream ->
                    val buffer = ByteArray(65536)
                    while (true) { val count = stream.read(buffer); if (count < 0) break; digest.update(buffer, 0, count) }
                }
            }
            val signature = digest.digest().joinToString("") { "%02x".format(it) }
            if (!shouldRender(signature)) return null
            checkCurrent()
            val single = covers.size == 1
            val ratios = covers.map { if (single) it.width.toFloat() / it.height else it.width * it.crop.width / (it.height * it.crop.height) }
            val tiles = CoverCollageLayout.arrange(ratios, request.width, request.height, request.areaLimits)
            val output = Bitmap.createBitmap(request.width, request.height, Bitmap.Config.ARGB_8888)
            try {
                val canvas = Canvas(output).apply { drawColor(Color.WHITE) }
                val paint = Paint(Paint.FILTER_BITMAP_FLAG)
                tiles.forEach { tile ->
                    checkCurrent()
                    val item = covers[tile.index]
                    val bitmap = requireNotNull(CoverCollageBitmaps.decodeFile(item.file.path)) { "封面临时文件不可读" }
                    try { drawTile(canvas, bitmap, if (single) CollageBox.FULL else item.crop, tile.box, paint) } finally { bitmap.recycle() }
                }
                val format = SimpleDateFormat("yyyy.MM.dd", Locale.US)
                val missing = prepared.attempted - covers.size
                val excluded = selected.books.size - prepared.attempted
                val summary = "封面拼贴 ${format.format(Date(request.start))}～${format.format(Date(request.end))}：纳入${covers.size}本（上限${limit}本），缺封面跳过${missing}本，按数量未取${excluded}本，" +
                    "${if (single) 0 else cropped}本标题裁剪，其余保留整封面；面积${request.areaLimits.minPercent}%～${request.areaLimits.maxPercent}%；${request.width}×${request.height}" +
                    selected.notes.joinToString(separator = "；", prefix = if (selected.notes.isEmpty()) "" else "\n")
                AutoRefreshLog.i(context, "Collage generated source=${request.source} books=${covers.size} limit=$limit candidates=${selected.books.size} attempted=${prepared.attempted} excluded=$excluded missing=$missing cropped=$cropped size=${request.width}x${request.height}")
                checkCurrent()
                return AutoWallpaperGenerator.PreviewResult(output, summary, signature)
            } catch (error: Throwable) { output.recycle(); throw error }
        } finally {
            directory?.deleteRecursively()
            running.set(false)
        }
    }

    internal fun drawTile(canvas: Canvas, bitmap: Bitmap, normalized: CollageBox, tile: CollageBox, paint: Paint) {
        val target = RectF(tile.left.roundToInt().toFloat(), tile.top.roundToInt().toFloat(), tile.right.roundToInt().toFloat(), tile.bottom.roundToInt().toFloat())
        if (target.width() < 1 || target.height() < 1) return
        val roi = CollageBox(normalized.left * bitmap.width, normalized.top * bitmap.height, normalized.right * bitmap.width, normalized.bottom * bitmap.height)
        val aspect = target.width() / target.height()
        val height = max(roi.height, roi.width / aspect)
        val width = height * aspect
        val src: Rect
        val dst: RectF
        if (width <= bitmap.width && height <= bitmap.height) {
            val x = ((roi.left + roi.right - width) / 2).coerceIn(0f, bitmap.width - width)
            val y = ((roi.top + roi.bottom - height) / 2).coerceIn(0f, bitmap.height - height)
            src = Rect(x.toInt(), y.toInt(), (x + width).roundToInt().coerceAtMost(bitmap.width), (y + height).roundToInt().coerceAtMost(bitmap.height))
            dst = target
        } else {
            src = Rect(roi.left.toInt().coerceAtLeast(0), roi.top.toInt().coerceAtLeast(0), roi.right.roundToInt().coerceAtMost(bitmap.width), roi.bottom.roundToInt().coerceAtMost(bitmap.height))
            val scale = minOf(target.width() / src.width().coerceAtLeast(1), target.height() / src.height().coerceAtLeast(1))
            val w = src.width() * scale; val h = src.height() * scale
            dst = RectF(target.centerX() - w / 2, target.centerY() - h / 2, target.centerX() + w / 2, target.centerY() + h / 2)
        }
        if (src.width() > 0 && src.height() > 0) canvas.drawBitmap(bitmap, src, dst, paint)
    }
}

internal class CoverCollageBusyException : IllegalStateException("封面拼贴正在生成，请稍候")

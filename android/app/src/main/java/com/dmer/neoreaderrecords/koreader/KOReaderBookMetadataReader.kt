package com.dmer.neoreaderrecords.koreader

import android.database.sqlite.SQLiteDatabase
import android.graphics.Bitmap
import java.io.File
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.Locale
import kotlin.math.roundToInt

internal enum class KOReaderBookState(val code: Int, val label: String) {
    UNKNOWN(-1, "未知"), READING(1, "在读"), COMPLETE(2, "读完"), ABANDONED(3, "搁置");
    companion object {
        fun from(value: Any?) = when (value) { "reading" -> READING; "complete" -> COMPLETE; "abandoned" -> ABANDONED; else -> UNKNOWN }
    }
}

internal data class KOReaderBookMetadata(
    val file: File, val checksum: String, val title: String, val sidecar: File?,
    val state: KOReaderBookState, val progress: Double?, val sidecarDirs: List<File>, val ignoreCover: Boolean = false
) {
    val progressText: String get() = progress?.let { "${(it * 100).roundToInt()}%" } ?: "未知"
    fun cover(): Bitmap? = runCatching {
        if (file.exists() && KOReaderBookMetadataReader.partialMd5(file) != checksum) return null
        KOReaderCoverReader.read(file, sidecarDirs, ignoreCover)
    }.getOrNull()
}

internal data class KOReaderMetadataReport(
    val matched: Map<Long?, KOReaderBookMetadata>, val indexed: List<KOReaderBookMetadata>, val warnings: List<String>
) {
    fun state(id: Long?) = matched[id]?.state ?: KOReaderBookState.UNKNOWN
    fun matches(id: Long?, filter: String): Boolean = when (filter) {
        "READING_ONLY" -> state(id) == KOReaderBookState.READING
        "FINISHED_ONLY" -> state(id) == KOReaderBookState.COMPLETE
        else -> true
    }
    fun toDisplayText(stats: KOReaderDiagnosticReport): String = buildString {
        appendLine("\n封面与状态诊断（显示当前旁路快照，不改写历史时长）")
        appendLine("范围书籍${stats.books.size}本，身份核验匹配${matched.size}本，未确认${stats.books.size - matched.size}本。")
        appendLine("元数据索引${indexed.size}本，其中旁路${indexed.count { it.sidecar != null }}本、读完${indexed.count { it.state == KOReaderBookState.COMPLETE }}本；索引不代表周期书单。")
        stats.books.take(20).forEach { book ->
            val meta = matched[book.id]
            val bitmap = meta?.cover()
            appendLine("ID=${book.id} ${book.title}：${state(book.id).label}，进度${meta?.progressText ?: "未知"}，封面${if (bitmap != null) "可读 ${bitmap.width}x${bitmap.height}" else "占位"}")
            bitmap?.recycle()
            if (meta != null) appendLine("  身份=partialMD5，元数据=${meta.sidecar?.path ?: "无旁路状态"}")
        }
        val examples = indexed.filter { it.state == KOReaderBookState.COMPLETE }.take(5)
        if (examples.isNotEmpty()) appendLine("已读完旁路样本（不自动加入书单）：")
        examples.forEach { appendLine("${it.title}：${it.state.label}，进度${it.progressText}") }
        warnings.take(10).forEach { appendLine("提示：$it") }
        append("读完以summary.status为准，进度不推导状态；缺失、冲突或身份无法确认时显示未知。封面优先自定义图片，其次EPUB内嵌封面，未解码Zstd封面缓存。")
    }
    companion object { val EMPTY = KOReaderMetadataReport(emptyMap(), emptyList(), emptyList()) }
}

/** 只从历史/封面索引和它们所在目录定位旁路文件；不全盘递归，不读取同步软件历史版本。 */
internal class KOReaderBookMetadataReader(private val cacheDir: File) {
    fun read(stats: KOReaderDiagnosticReport): KOReaderMetadataReport {
        val root = File(stats.sourcePath).parentFile!!.parentFile!!
        val warnings = mutableListOf<String>()
        fun warn(value: String) { if (warnings.size < 20) warnings += value }
        val paths = linkedSetOf<File>()
        val ignoredCovers = mutableSetOf<String>()
        val history = File(root, "history.lua")
        if (history.isFile) runCatching {
            KOReaderLuaTable(text(history)).read().values.forEach { row ->
                ((row as? Map<*, *>)?.get("file") as? String)?.let { addPath(paths, it) }
            }
        }.onFailure { warn("阅读历史索引不可读，尝试其它索引。") }
        val cache = File(File(stats.sourcePath).parentFile, "bookinfo_cache.sqlite3")
        if (cache.isFile) runCatching {
            KOReaderSnapshotReader(cacheDir).read(cache) { snapshot ->
                SQLiteDatabase.openDatabase(snapshot.file.path, null, SQLiteDatabase.OPEN_READONLY or SQLiteDatabase.NO_LOCALIZED_COLLATORS).use { db ->
                    val columns = mutableSetOf<String>()
                    db.rawQuery("PRAGMA table_info(bookinfo)", null).use { c -> while (c.moveToNext()) columns += c.getString(1) }
                    require(columns.containsAll(setOf("directory", "filename")))
                    val ignore = if ("ignore_cover" in columns) "ignore_cover" else "NULL"
                    db.rawQuery("SELECT directory,filename,$ignore FROM bookinfo LIMIT 20001", null).use { c ->
                        var count = 0
                        while (c.moveToNext()) {
                            require(++count <= 20_000)
                            val path = File(c.getString(0).orEmpty(), c.getString(1).orEmpty())
                            addPath(paths, path.path)
                            if (c.getString(2) == "Y") ignoredCovers += path.canonicalPath
                        }
                    }
                }
            }
        }.onFailure { warn("封面路径索引不可读或正在写入，已跳过；基础统计仍可使用。") }

        val candidates = linkedSetOf<File>()
        fun addSidecar(path: File) {
            if (path.isFile && candidates.size < 3000) candidates += path.canonicalFile
            val backup = File(path.path + ".old")
            if (backup.isFile && candidates.size < 3000) candidates += backup.canonicalFile
        }
        paths.forEach { book -> sidecarDirs(root, book, null).forEach { dir -> addSidecar(File(dir, "metadata.${book.extension}.lua")) } }
        paths.mapNotNull { it.parentFile }.distinct().take(64).forEach { parent ->
            parent.listFiles()?.take(3000)?.filter { it.isDirectory && it.name.endsWith(".sdr") && !it.name.startsWith('.') }?.forEach { dir ->
                dir.listFiles()?.take(100)?.filter { it.name.startsWith("metadata.") && it.name.endsWith(".lua") }?.forEach { addSidecar(it) }
            }
        }
        stats.books.mapNotNull { it.partialMd5 }.filter { CHECKSUM.matches(it) }.distinct().forEach { sum ->
            val dir = File(root, "hashdocsettings/${sum.take(2)}/$sum.sdr")
            dir.listFiles()?.take(100)?.filter { it.name.startsWith("metadata.") && it.name.endsWith(".lua") }?.forEach { addSidecar(it) }
        }
        var bytes = 0L
        val parsed = mutableListOf<KOReaderBookMetadata>()
        // 原位置/集中位置按mtime选择；同一主文件与.old的优先级始终主文件在前。
        val ordered = candidates.sortedWith(compareByDescending<File> { file ->
            val primary = File(file.path.removeSuffix(".old"))
            if (file.name.endsWith(".old") && primary.isFile) minOf(file.lastModified(), primary.lastModified()) else file.lastModified()
        }.thenBy { it.name.endsWith(".old") })
        val selectedPaths = mutableSetOf<String>()
        val digestCache = mutableMapOf<String, String?>()
        fun digest(file: File): String? = digestCache.getOrPut(file.canonicalPath) { runCatching { partialMd5(file) }.getOrNull() }
        ordered.forEach { sidecar ->
            if (bytes + sidecar.length() > 16L * 1024 * 1024) { warn("元数据读取达到16MiB上限，剩余条目显示未知。"); return@forEach }
            bytes += sidecar.length()
            runCatching {
                val data = KOReaderLuaTable(text(sidecar)).read()
                val checksum = (data["partial_md5_checksum"] as? String)?.lowercase(Locale.ROOT) ?: return@runCatching
                if (!CHECKSUM.matches(checksum)) return@runCatching
                val docPath = data["doc_path"] as? String ?: return@runCatching
                val file = File(docPath).canonicalFile
                if (hidden(file) || !file.isAbsolute || file.path in selectedPaths) return@runCatching
                // 文件存在时再核验当前内容，防止同一路径换成了另一本书。
                if (file.exists() && digest(file) != checksum) { warn("发现书籍内容与旁路身份不符，已忽略该状态与封面。"); return@runCatching }
                val state = KOReaderBookState.from((data["summary"] as? Map<*, *>)?.get("status"))
                val progress = (data["percent_finished"] as? Number)?.toDouble()?.takeIf { it.isFinite() && it in 0.0..1.0 }
                val title = (data["doc_props"] as? Map<*, *>)?.get("title") as? String ?: file.nameWithoutExtension
                parsed += KOReaderBookMetadata(file, checksum, title, sidecar, state, progress,
                    sidecarDirs(root, file, checksum), file.path in ignoredCovers)
                selectedPaths += file.path
            }.onFailure { warn("有旁路文件不符合字面量格式或正在变化，已跳过。") }
        }
        val sums = stats.books.mapNotNull { it.partialMd5 }.toSet()
        paths.filter { it.isFile && it.path !in selectedPaths }.forEach { file ->
            val checksum = digest(file)
            if (checksum in sums && checksum != null) parsed += KOReaderBookMetadata(file, checksum, file.nameWithoutExtension, null,
                KOReaderBookState.UNKNOWN, null, sidecarDirs(root, file, checksum), file.path in ignoredCovers)
        }
        val byChecksum = parsed.groupBy { it.checksum }
        val matched = linkedMapOf<Long?, KOReaderBookMetadata>()
        stats.books.forEach { book ->
            val matches = byChecksum[book.partialMd5].orEmpty().distinctBy { it.file.path }
            if (matches.size == 1) matched[book.id] = matches.single()
            if (matches.size > 1) warn("同一统计身份对应多个书籍文件，未猜测当前状态，请在诊断中核对副本。")
        }
        return KOReaderMetadataReport(matched, parsed.distinctBy { it.file.path }, warnings.distinct())
    }

    private fun addPath(paths: MutableSet<File>, path: String) {
        if (paths.size >= 2000) return
        val file = File(path)
        if (!file.isAbsolute || hidden(file) || file.extension.lowercase() !in FORMATS) return
        paths += file.canonicalFile
    }

    private fun hidden(file: File) = file.path.split('/').any { it.startsWith('.') && it != "." && it != ".." }

    private fun text(file: File): String {
        val first = KOReaderCoverReader.stableBytes(file, 4 * 1024 * 1024)
        val second = KOReaderCoverReader.stableBytes(file, 4 * 1024 * 1024)
        require(first.contentEquals(second)) { "读取期间元数据变化" }
        return first.toString(Charsets.UTF_8)
    }

    companion object {
        private val CHECKSUM = Regex("[0-9a-f]{32}")
        private val FORMATS = setOf("epub", "pdf", "mobi", "azw", "azw3", "fb2", "txt", "html", "htm", "djvu", "cbz", "cbr")
        fun sidecarDirs(root: File, book: File, checksum: String?): List<File> {
            val stem = book.path.substringBeforeLast('.', book.path)
            return listOfNotNull(File("$stem.sdr"), File(root, "docsettings/${stem.removePrefix("/")}.sdr"),
                checksum?.takeIf { CHECKSUM.matches(it) }?.let { File(root, "hashdocsettings/${it.take(2)}/$it.sdr") })
        }

        /** KOReader util.partialMD5 的相同采样位置，每次最多读取12KiB。 */
        fun partialMd5(file: File): String {
            val length = file.length(); val modified = file.lastModified()
            val md5 = MessageDigest.getInstance("MD5")
            RandomAccessFile(file, "r").use { input ->
                val buffer = ByteArray(1024)
                for (offset in listOf(0L) + (0..10).map { 1024L shl (2 * it) }) {
                    KOReaderSnapshotReader.checkInterrupted()
                    if (offset >= length) break
                    input.seek(offset)
                    val count = input.read(buffer); if (count < 0) break
                    md5.update(buffer, 0, count)
                }
            }
            require(length == file.length() && modified == file.lastModified()) { "书籍文件变化" }
            return md5.digest().joinToString("") { "%02x".format(it) }
        }
    }
}

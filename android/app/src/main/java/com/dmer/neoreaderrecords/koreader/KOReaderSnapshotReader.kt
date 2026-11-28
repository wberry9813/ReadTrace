package com.dmer.neoreaderrecords.koreader

import java.io.File
import java.security.MessageDigest
import java.util.UUID

internal class KOReaderReadException(val code: String, message: String) : Exception(message)

/** 不以SQLite连接打开原库；仅在无未合并事务且内容稳定时读取私有副本。 */
internal class KOReaderSnapshotReader(
    private val cacheDir: File,
    private val copyFile: (File, File) -> Unit = { source, target ->
        source.inputStream().use { input -> target.outputStream().use { output ->
            val buffer = ByteArray(64 * 1024)
            var copied = 0L
            while (true) {
                checkInterrupted()
                val n = input.read(buffer)
                if (n < 0) break
                copied += n
                if (copied > MAX_BYTES) throw KOReaderReadException("FILE_SIZE", "读取期间文件超过128 MiB，请缩小源文件后重试。")
                output.write(buffer, 0, n)
            }
        } }
    }
) {
    data class Snapshot(val file: File, val bytes: Long, val sha256: String)

    fun <T> read(source: File, block: (Snapshot) -> T): T {
        if (!source.isFile) throw KOReaderReadException("NOT_FOUND", "统计库不存在或路径不可访问，请核对路径和文件权限。")
        if (!source.canRead()) throw KOReaderReadException("ACCESS_DENIED", "App无读取权限，请在系统设置允许文件访问。")
        val sourceFile = source.canonicalFile
        val length = sourceFile.length()
        if (length < 100L || length > MAX_BYTES) {
            throw KOReaderReadException("FILE_SIZE", "数据库大小异常；本诊断入口最多读取128 MiB。")
        }
        val mtime = sourceFile.lastModified()
        checkJournal(sourceFile)
        val root = File(cacheDir, "koreader-read-snapshots").apply { check(mkdirs() || isDirectory) }
        val temporary = File(root, UUID.randomUUID().toString()).apply { check(mkdir()) }
        try {
            val copy = File(temporary, "statistics.sqlite3")
            copyFile(sourceFile, copy)
            checkInterrupted()
            if (copy.length() != length) changed()
            val digest = sha256(copy)
            // mtime/大小之外再比对内容，避免同大小写入被漏检。
            if (sourceFile.length() != length || sourceFile.lastModified() != mtime || sha256(sourceFile) != digest) changed()
            checkJournal(sourceFile)
            if (sourceFile.length() != length || sourceFile.lastModified() != mtime) changed()
            val header = ByteArray(16)
            val n = copy.inputStream().use { it.read(header) }
            if (n != 16 || !header.contentEquals("SQLite format 3\u0000".toByteArray(Charsets.US_ASCII))) {
                throw KOReaderReadException("INVALID_SQLITE", "所选文件不是SQLite3数据库。")
            }
            return block(Snapshot(copy, length, digest))
        } finally {
            // 仅删除本次创建的App私有副本；从不删除或修改原库及其旁路文件。
            temporary.deleteRecursively()
        }
    }

    private fun checkJournal(source: File) {
        for (suffix in listOf("-wal", "-journal")) {
            val journal = File(source.path + suffix)
            if (journal.exists() && (!journal.isFile || !journal.canRead() || journal.length() > 0L)) {
                throw KOReaderReadException("ACTIVE_JOURNAL", "发现非空或不可读的$suffix。请先正常退出KOReader并让它完成落盘，再重试；本阶段不合并在线事务日志。")
            }
        }
    }

    private fun changed(): Nothing = throw KOReaderReadException("SOURCE_CHANGED", "读取期间统计库发生变化，请正常退出KOReader后重试。")

    companion object {
        private const val MAX_BYTES = 128L * 1024L * 1024L

        fun checkInterrupted() {
            if (Thread.currentThread().isInterrupted) throw KOReaderReadException("CANCELLED", "诊断已取消。")
        }

        fun sha256(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    checkInterrupted()
                    val n = input.read(buffer)
                    if (n < 0) break
                    digest.update(buffer, 0, n)
                }
            }
            return digest.digest().joinToString("") { "%02x".format(it) }
        }
    }
}

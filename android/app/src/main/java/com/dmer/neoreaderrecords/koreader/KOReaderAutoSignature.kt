package com.dmer.neoreaderrecords.koreader

import java.io.File
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** 只描述KOReader输入；不使用随机操作编号或Neo/微信刷新时间。 */
internal object KOReaderAutoSignature {
    fun create(stats: KOReaderDiagnosticReport, metadata: KOReaderMetadataReport, settingsKey: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
        fun add(value: Any?) {
            val bytes = value.toString().toByteArray(Charsets.UTF_8)
            digest.update("${bytes.size}:".toByteArray(Charsets.US_ASCII)); digest.update(bytes)
        }
        add(settingsKey); add(stats.sourcePath); add(stats.sha256); add(stats.range)
        add(TimeZone.getDefault().id); add(SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date()))
        metadata.matched.entries.sortedBy { it.key ?: Long.MIN_VALUE }.forEach { (id, book) ->
            add(id); add(book.checksum); add(book.state); add(book.progress); add(book.ignoreCover)
            fun file(file: File?) { add(file?.path); add(file?.length()); add(file?.lastModified()) }
            file(book.file); file(book.sidecar)
            book.sidecarDirs.forEach { dir ->
                dir.listFiles()?.filter { it.isFile && it.nameWithoutExtension == "cover" }
                    ?.sortedBy { it.name }?.forEach { file(it) }
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}

package com.dmer.neoreaderrecords.koreader

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.net.URI
import java.util.zip.ZipFile

/** 读取用户自定义封面或已核验身份的 EPUB 原始封面；不执行文档，不生成伪封面。 */
internal object KOReaderCoverReader {
    fun read(book: File, sidecarDirs: List<File>, ignored: Boolean): Bitmap? {
        if (ignored) return null
        return runCatching {
            for (dir in sidecarDirs) {
                val image = dir.listFiles()?.filter { it.isFile && it.nameWithoutExtension == "cover" && it.extension.lowercase() in setOf("jpg", "jpeg", "png", "webp") }
                    ?.sortedBy { it.name }?.firstOrNull() ?: continue
                decode(stableBytes(image, MAX_IMAGE))?.let { return it }
            }
            if (book.extension.lowercase() != "epub" || !book.isFile) return null
            val size = book.length(); val mtime = book.lastModified()
            val bitmap = ZipFile(book).use { zip ->
                require(zip.size() <= 30_000)
                fun entry(path: String, max: Int): ByteArray {
                    val item = requireNotNull(zip.getEntry(path)); require(!item.isDirectory && item.size <= max)
                    return zip.getInputStream(item).use { bounded(it, max) }
                }
                var opf: String? = null
                xml(entry("META-INF/container.xml", MAX_XML)) { parser ->
                    if (parser.name == "rootfile" && opf == null) opf = parser.getAttributeValue(null, "full-path")
                }
                val packagePath = safePath("", requireNotNull(opf))
                data class Item(val id: String, val href: String, val media: String, val properties: String)
                val manifest = mutableListOf<Item>()
                var coverId: String? = null
                xml(entry(packagePath, MAX_XML)) { parser ->
                    if (parser.name == "meta" && parser.getAttributeValue(null, "name") == "cover") coverId = parser.getAttributeValue(null, "content")
                    if (parser.name == "item") manifest += Item(parser.getAttributeValue(null, "id").orEmpty(),
                        parser.getAttributeValue(null, "href").orEmpty(), parser.getAttributeValue(null, "media-type").orEmpty(),
                        parser.getAttributeValue(null, "properties").orEmpty())
                }
                val images = manifest.filter { it.media.startsWith("image/") }
                val cover = images.firstOrNull { "cover-image" in it.properties.split(Regex("\\s+")) }
                    ?: images.firstOrNull { it.id == coverId }
                    ?: images.singleOrNull { it.id.equals("cover", true) || File(URI(it.href).path.orEmpty()).nameWithoutExtension.equals("cover", true) }
                    ?: return null
                decode(entry(safePath(packagePath, cover.href), MAX_IMAGE))
            }
            if (size != book.length() || mtime != book.lastModified()) { bitmap?.recycle(); return null }
            bitmap
        }.getOrNull()
    }

    private fun xml(data: ByteArray, onTag: (XmlPullParser) -> Unit) {
        val parser = Xml.newPullParser().apply {
            setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
            setInput(ByteArrayInputStream(data), null)
        }
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            require(event != XmlPullParser.DOCDECL) { "不支持XML文档类型声明" }
            require(event != XmlPullParser.ENTITY_REF || parser.name in setOf("amp", "lt", "gt", "apos", "quot") || parser.name.startsWith("#")) { "不支持XML自定义实体" }
            if (event == XmlPullParser.START_TAG) onTag(parser)
            event = parser.nextToken()
        }
    }

    internal fun safePath(base: String, href: String): String {
        val uri = URI(href)
        require(!uri.isAbsolute && uri.authority == null && uri.query == null)
        val resolved = URI(null, null, "/$base", null).resolve(uri).normalize().path.removePrefix("/")
        require(resolved.isNotBlank() && resolved.split('/').none { it == ".." } && '\\' !in resolved)
        return resolved
    }

    internal fun stableBytes(file: File, max: Int): ByteArray {
        require(file.isFile && file.length() in 1L..max.toLong()) { "文件不可读或超过大小上限" }
        val size = file.length(); val modified = file.lastModified()
        val data = file.inputStream().use { bounded(it, max) }
        require(data.size.toLong() == size && size == file.length() && modified == file.lastModified()) { "读取期间文件变化" }
        return data
    }

    private fun bounded(input: InputStream, max: Int): ByteArray {
        val output = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        while (true) {
            KOReaderSnapshotReader.checkInterrupted()
            val count = input.read(buffer); if (count < 0) break
            require(output.size() + count <= max) { "解压内容超过上限" }
            output.write(buffer, 0, count)
        }
        return output.toByteArray()
    }

    private fun decode(data: ByteArray): Bitmap? {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(data, 0, data.size, options)
        require(options.outWidth > 0 && options.outHeight > 0 && options.outWidth.toLong() * options.outHeight <= 32_000_000L)
        options.inJustDecodeBounds = false
        options.inSampleSize = 1
        while (maxOf(options.outWidth, options.outHeight) / options.inSampleSize > 768) options.inSampleSize *= 2
        return BitmapFactory.decodeByteArray(data, 0, data.size, options)
    }

    private const val MAX_XML = 1024 * 1024
    private const val MAX_IMAGE = 8 * 1024 * 1024
}

package com.dmer.neoreaderrecords.koreader

import java.io.ByteArrayOutputStream

/** 只解析 KOReader dump 的字面量数据，不加载 Lua 引擎，不执行表达式或函数。 */
internal class KOReaderLuaTable(private val input: String) {
    private var pos = 0
    private var nodes = 0

    fun read(): Map<Any, Any?> {
        require(input.length <= 4 * 1024 * 1024) { "Lua元数据过大" }
        word("return")
        val result = value(0) as? Map<*, *> ?: error("Lua根节点不是表")
        skip(); if (peek() == ';') { pos++; skip() }
        require(pos == input.length) { "Lua包含非字面量内容" }
        @Suppress("UNCHECKED_CAST")
        return result as Map<Any, Any?>
    }

    private fun value(depth: Int): Any? {
        require(depth <= 64 && ++nodes <= 200_000) { "Lua结构超过解析上限" }
        skip()
        return when (peek()) {
            '{' -> table(depth + 1)
            '"', '\'' -> quoted()
            '[' -> longString() ?: error("无效Lua字符串")
            else -> {
                for ((text, result) in listOf("true" to true, "false" to false, "nil" to null)) {
                    if (atWord(text)) { pos += text.length; return result }
                }
                val number = NUMBER.find(input, pos)?.takeIf { it.range.first == pos }?.value ?: error("Lua包含非字面量表达式")
                pos += number.length
                number.toDouble().also { require(it.isFinite()) }
            }
        }
    }

    private fun table(depth: Int): Map<Any, Any?> {
        expect('{')
        val result = linkedMapOf<Any, Any?>()
        var index = 1.0
        while (true) {
            skip(); if (peek() == '}') { pos++; return result }
            val key: Any
            val item: Any?
            if (peek() == '[' && longOpenAt(pos) == null) {
                pos++; key = requireNotNull(value(depth)); expect(']'); expect('='); item = value(depth)
            } else {
                val name = IDENTIFIER.find(input, pos)?.takeIf { it.range.first == pos }?.value
                val saved = pos
                if (name != null) { pos += name.length; skip() }
                if (name != null && peek() == '=') {
                    pos++; key = name; item = value(depth)
                } else {
                    pos = saved; key = index++; item = value(depth)
                }
            }
            require(key is String || key is Double || key is Boolean) { "Lua表键类型不支持" }
            require(!result.containsKey(key)) { "Lua表键重复" }
            result[key] = item
            skip()
            if (peek() == ',' || peek() == ';') pos++ else require(peek() == '}') { "Lua表缺少分隔符" }
        }
    }

    private fun quoted(): String {
        val quote = input[pos++]
        val out = ByteArrayOutputStream()
        val chunk = StringBuilder()
        fun flush() { out.write(chunk.toString().toByteArray(Charsets.UTF_8)); chunk.setLength(0) }
        while (pos < input.length) {
            val ch = input[pos++]
            if (ch == quote) { flush(); return out.toString("UTF-8") }
            if (ch != '\\') { require(ch != '\n' && ch != '\r'); chunk.append(ch); continue }
            require(pos < input.length)
            val escaped = input[pos++]
            when {
                escaped.isDigit() -> {
                    var digits = escaped.toString()
                    while (digits.length < 3 && peek() in '0'..'9') digits += input[pos++]
                    val byte = digits.toInt(); require(byte <= 255); flush(); out.write(byte)
                }
                escaped == 'x' -> {
                    require(pos + 2 <= input.length); val byte = input.substring(pos, pos + 2).toInt(16)
                    pos += 2; flush(); out.write(byte)
                }
                escaped == 'z' -> while (peek()?.isWhitespace() == true) pos++
                escaped == '\r' -> { if (peek() == '\n') pos++; chunk.append('\n') }
                else -> chunk.append(when (escaped) {
                    'a' -> '\u0007'; 'b' -> '\b'; 'f' -> '\u000c'; 'n' -> '\n'; 'r' -> '\r'; 't' -> '\t'; 'v' -> '\u000b'
                    '\n', '\\', '"', '\'' -> escaped
                    else -> error("不支持的Lua转义")
                })
            }
        }
        error("Lua字符串未结束")
    }

    private fun longOpenAt(offset: Int): Pair<Int, String>? {
        val match = LONG_OPEN.find(input, offset)?.takeIf { it.range.first == offset } ?: return null
        return match.value.length to "]${match.groupValues[1]}]"
    }

    private fun longString(): String? {
        val (length, close) = longOpenAt(pos) ?: return null
        pos += length
        if (peek() == '\r') { pos++; if (peek() == '\n') pos++ } else if (peek() == '\n') pos++
        val end = input.indexOf(close, pos); require(end >= 0) { "Lua长字符串未结束" }
        return input.substring(pos, end).also { pos = end + close.length }
    }

    private fun skip() {
        while (true) {
            while (peek()?.isWhitespace() == true) pos++
            if (!input.startsWith("--", pos)) return
            pos += 2
            if (longOpenAt(pos) != null) longString() else {
                while (peek() != null && peek() != '\n' && peek() != '\r') pos++
            }
        }
    }
    private fun atWord(text: String) = input.startsWith(text, pos) && input.getOrNull(pos + text.length)?.let { !it.isLetterOrDigit() && it != '_' } != false
    private fun word(text: String) { skip(); require(atWord(text)); pos += text.length }
    private fun expect(ch: Char) { skip(); require(peek() == ch) { "无效Lua数据结构" }; pos++ }
    private fun peek(): Char? = input.getOrNull(pos)
    companion object {
        private val NUMBER = Regex("[+-]?(?:[0-9]+(?:\\.[0-9]*)?|\\.[0-9]+)(?:[eE][+-]?[0-9]+)?")
        private val IDENTIFIER = Regex("[a-zA-Z_][a-zA-Z_0-9]*")
        private val LONG_OPEN = Regex("\\[(=*)\\[")
    }
}

package com.dmer.neoreaderrecords

import android.content.SharedPreferences

/** Ratios belong to the generated receipt, independent of the app window and barcode stripes. */
internal data class ReceiptLayoutOptions(
    val topSpacePercent: Int,
    val lineSpacingPercent: Int,
    val bookSpacingPercent: Int
) {
    init {
        require(topSpacePercent in 0..50 && lineSpacingPercent in 75..200 && bookSpacingPercent in 0..200)
    }
    companion object {
        const val TOP_KEY = "receipt_top_space_percent"
        const val LINE_KEY = "receipt_line_spacing_percent"
        const val BOOK_KEY = "receipt_book_spacing_percent"
        const val DEVICE_NAME_KEY = "custom_device_name"
        val DEFAULT = from(0, 100, 100)
        fun from(top: Int, line: Int, book: Int) = ReceiptLayoutOptions(
            top.coerceIn(0, 50), line.coerceIn(75, 200), book.coerceIn(0, 200)
        )
        fun read(prefs: SharedPreferences) = from(
            prefs.getInt(TOP_KEY, 0), prefs.getInt(LINE_KEY, 100), prefs.getInt(BOOK_KEY, 100)
        )
        fun deviceName(raw: String): String {
            val text = raw.replace(Regex("[\\s\\p{Cc}]+"), " ").trim()
            val end = text.offsetByCodePoints(0, minOf(40, text.codePointCount(0, text.length)))
            return text.substring(0, end)
        }
        fun deviceLabel(raw: String) = deviceName(raw).ifBlank { "自定义" }
    }
}

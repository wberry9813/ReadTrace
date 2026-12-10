package com.dmer.neoreaderrecords

import android.graphics.Paint
import android.graphics.Typeface

/** One measured plan is used for fitting and drawing, including all footer minimum sizes. */
internal object ReceiptLayout {
    data class Row(val titleY: Float, val detailYs: List<Float>, val excerpt: List<String>, val bottom: Float)
    data class Plan(
        val scale: Float, val left: Float, val right: Float, val titleX: Float, val titleWidth: Float,
        val authorX: Float, val authorWidth: Float, val priceX: Float, val priceWidth: Float,
        val qtyX: Float, val unitX: Float,
        val headingY: Float, val serialY: Float, val metaYs: List<Float>, val headerRule: Float,
        val columnY: Float, val columnRule: Float, val rows: List<Row>, val summaryRule: Float,
        val summaryNoteY: Float?, val totalY: Float, val chartTop: Float, val chartBottom: Float,
        val footerLine: Float, val footerTop: Float, val footerNoteY: Float, val qrSize: Int,
        val bottom: Float
    )

    fun paint(size: Float, face: Typeface) = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = size; typeface = face }
    private fun Paint.height() = fontMetrics.descent - fontMetrics.ascent

    private fun ellipsize(text: String, paint: Paint, width: Float): String {
        if (paint.measureText(text) <= width) return text
        val mark = "…"
        if (paint.measureText(mark) > width) return ""
        var count = paint.breakText(text, true, (width - paint.measureText(mark)).coerceAtLeast(0f), null)
        if (count in 1 until text.length && text[count - 1].isHighSurrogate() && text[count].isLowSurrogate()) count--
        var prefix = text.take(count).trimEnd()
        while (prefix.isNotEmpty() && paint.measureText(prefix + mark) > width)
            prefix = prefix.substring(0, prefix.offsetByCodePoints(prefix.length, -1)).trimEnd()
        return prefix + mark
    }

    fun wrap(raw: String, paint: Paint, width: Float, maxLines: Int): List<String> {
        var remaining = raw.trim()
        val lines = mutableListOf<String>()
        while (remaining.isNotEmpty() && lines.size < maxLines) {
            if (lines.size == maxLines - 1) {
                lines += ellipsize(remaining.replace('\n', ' '), paint, width)
                break
            }
            val newline = remaining.indexOf('\n').let { if (it < 0) remaining.length else it }
            var count = paint.breakText(remaining, true, width, null).coerceAtLeast(1).coerceAtMost(newline)
            // Do not cut a supplementary character in half.
            if (count in 1 until remaining.length && remaining[count - 1].isHighSurrogate() && remaining[count].isLowSurrogate()) count--
            if (count == 0 && newline != 0) count = Character.charCount(remaining.codePointAt(0))
            lines += remaining.take(count).trimEnd()
            remaining = remaining.drop(count).trimStart()
        }
        return lines
    }

    fun create(
        width: Int, height: Int, options: ReceiptLayoutOptions, bodySize: Float, headingSize: Float,
        serialSize: Float, bodyFace: Typeface, titleFace: Typeface, excerpts: List<String>,
        noteTemplate: Boolean, maxLines: Int, showAuthor: Boolean, showProgress: Boolean,
        excerptMenu: Boolean, hasFooter: Boolean, hasBarcode: Boolean, hasNote: Boolean,
        integratedNote: Boolean, drawChart: Boolean
    ): Plan {
        val boldFace = Typeface.create(bodyFace, Typeface.BOLD)
        val unscaledBold = paint((bodySize * 1.35f).coerceIn(24f, 90f), boldFace)
        val numberWidth = unscaledBold.measureText("NO.30")
        val priceWidthBase = maxOf(90f, unscaledBold.measureText("¥999"))
        val minimumWidth = 120f + numberWidth + maxOf(160f, unscaledBold.measureText("四字书名")) +
            (if (noteTemplate) 215f + (if (excerptMenu) priceWidthBase + 24f else 0f) else 84f + 84f + 24f) + 48f

        fun measure(scale: Float): Plan {
            fun s(value: Float) = value * scale
            val body = paint(s(bodySize), bodyFace)
            val bold = paint(s((bodySize * 1.35f).coerceIn(24f, 90f)), boldFace)
            val heading = paint(s(headingSize), titleFace)
            val serial = paint(s(serialSize), boldFace)
            val mono = paint(s((bodySize * .88f).coerceIn(16f, 56f)), bodyFace)
            val excerpt = paint(s((bodySize * .98f).coerceIn(18f, 64f)), bodyFace)
            val left = s(60f)
            val right = width - s(60f)
            val titleX = left + s(numberWidth + 24f)
            val priceWidth = s(priceWidthBase)
            val priceX = right - priceWidth / 2
            val authorWidth = s(215f)
            val authorRight = right - if (excerptMenu) priceWidth + s(24f) else 0f
            val authorX = authorRight - authorWidth / 2
            val unitX = right - s(42f)
            val qtyX = right - s(84f + 24f + 42f)
            val titleRight = if (noteTemplate) authorRight - authorWidth - s(24f) else qtyX - s(42f + 24f)
            val titleWidth = (titleRight - titleX).coerceAtLeast(s(1f))
            val offset = height * options.topSpacePercent / 100f
            val headingY = offset + maxOf(s(110f), s(24f) - heading.ascent())
            val serialY = headingY + maxOf(s(70f), heading.descent() - minOf(serial.ascent(), bold.ascent()) + s(8f))
            val meta1 = serialY + maxOf(s(55f), maxOf(serial.descent(), bold.descent()) - body.ascent() + s(8f))
            val metaStep = maxOf(s(50f), maxOf(body.height(), bold.height()) + s(8f))
            val metaYs = listOf(meta1, meta1 + metaStep, meta1 + 2 * metaStep)
            val headerRule = metaYs.last() + maxOf(s(55f), body.descent() + s(24f))
            val columnY = headerRule + maxOf(s(48f), s(12f) - body.ascent())
            val columnRule = columnY + maxOf(s(28f), body.descent() + s(12f))
            var cursor = columnRule
            val linePitch = maxOf(excerpt.height() * 1.05f,
                maxOf(s(42f), excerpt.height() * 1.1f) * options.lineSpacingPercent / 100f)
            val detailPitch = maxOf(mono.height() * 1.05f,
                maxOf(s(42f), mono.height() * 1.1f) * options.lineSpacingPercent / 100f)
            val rows = excerpts.mapIndexed { index, text ->
                cursor += if (index == 0) s(28f) else s(28f) * options.bookSpacingPercent / 100f
                val titleY = cursor - bold.ascent()
                cursor = titleY + bold.descent()
                val detailYs = mutableListOf<Float>()
                val lines = if (noteTemplate && text.isNotBlank()) wrap(text, excerpt, titleWidth, maxLines) else emptyList()
                if (lines.isNotEmpty()) {
                    cursor += s(12f) - excerpt.ascent()
                    lines.forEachIndexed { line, _ -> detailYs += cursor + line * linePitch }
                    cursor = detailYs.last() + excerpt.descent()
                } else if (!noteTemplate) {
                    repeat((if (showAuthor) 1 else 0) + (if (showProgress) 1 else 0)) {
                        cursor += s(8f) - mono.ascent()
                        detailYs += cursor
                        cursor += mono.descent() + (detailPitch - mono.height()).coerceAtLeast(0f)
                    }
                }
                Row(titleY, detailYs, lines, cursor)
            }
            val summaryRule = cursor + s(30f)
            val summaryNoteY = if (integratedNote && hasNote) summaryRule + maxOf(s(52f), s(12f) - mono.ascent()) else null
            val totalY = if (summaryNoteY != null) summaryNoteY + mono.descent() - bold.ascent() + s(12f)
                else summaryRule + maxOf(s(60f), s(12f) - bold.ascent())
            cursor = totalY + bold.descent()
            val chartTop = cursor + maxOf(s(32f), mono.height() + s(18f))
            val chartBottom = chartTop + if (drawChart) s(220f) else 0f
            if (drawChart) cursor = chartBottom + maxOf(s(56f), mono.height() + s(24f))
            val footerLine = cursor + s(24f)
            val footerTop = footerLine + s(if (excerptMenu) 28f else 18f)
            val qrSize = if (!hasFooter || !hasBarcode) 0 else if (excerptMenu)
                minOf(184f, width * .145f, s(168f)).coerceAtLeast(72f).toInt()
                else s(168f).toInt().coerceAtLeast(120)
            val footerNoteY = if (hasBarcode) footerTop + qrSize + maxOf(s(34f), s(8f) - mono.ascent())
                else footerLine + maxOf(s(58f), s(12f) - body.ascent())
            if (hasFooter) cursor = if (hasBarcode) {
                if (hasNote && !integratedNote) footerNoteY + mono.descent() else footerTop + qrSize
            } else footerNoteY + body.descent()
            return Plan(scale, left, right, titleX, titleWidth, authorX, authorWidth, priceX, priceWidth, qtyX, unitX,
                headingY, serialY, metaYs, headerRule, columnY, columnRule, rows, summaryRule, summaryNoteY,
                totalY, chartTop, chartBottom, footerLine, footerTop, footerNoteY, qrSize,
                cursor + maxOf(s(56f), 28f))
        }
        var high = minOf(1f, width / minimumWidth)
        var plan = measure(high)
        if (plan.bottom <= height) return plan
        var low = .00001f
        repeat(22) {
            val mid = (low + high) / 2
            val candidate = measure(mid)
            if (candidate.bottom <= height) low = mid else high = mid
        }
        plan = measure(low)
        return plan
    }
}

package com.dmer.neoreaderrecords

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Typeface
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [33])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ReceiptLayoutTest {
    private val face = Typeface.MONOSPACE
    private val longExcerpt = "这是用于排版验证的构造摘录，包含标点、长句与第二行。\n独立换行也需要保持字形完整。"
    private fun plan(w: Int = 1080, h: Int = 4000, size: Float = 34f, count: Int = 2,
        template: String = "EXCERPT_MENU", barcode: Boolean = false,
        options: ReceiptLayoutOptions = ReceiptLayoutOptions.DEFAULT): ReceiptLayout.Plan =
        ReceiptLayout.create(w, h, options, size, 120f, 140f, face, Typeface.SERIF,
            List(count) { if (it % 3 == 2) "" else longExcerpt }, template != "RECEIPT", 3,
            true, true, template == "EXCERPT_MENU", barcode, barcode, barcode,
            barcode && template == "EXCERPT_MENU", template != "EXCERPT_MENU")

    @Test fun absentOptionsKeepDefaultsAndNamesRemainSingleLineAndUnicodeSafe() {
        val prefs = RuntimeEnvironment.getApplication().getSharedPreferences("empty-layout", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        assertEquals(ReceiptLayoutOptions.DEFAULT, ReceiptLayoutOptions.read(prefs))
        assertEquals(ReceiptLayoutOptions.from(0, 75, 200), ReceiptLayoutOptions.from(-1, 1, 999))
        assertEquals("自定义", ReceiptLayoutOptions.deviceLabel(" \n "))
        assertEquals("手机 阅读器", ReceiptLayoutOptions.deviceName(" 手机\n阅读器 "))
        assertEquals("📖".repeat(40), ReceiptLayoutOptions.deviceName("📖".repeat(45)))
    }

    @Test fun measuredFontsKeepEveryColumnRowAndFooterInsideCommonScreens() {
        for ((w, h) in listOf(300 to 300, 758 to 1024, 1072 to 1448, 1080 to 2344,
            1264 to 1680, 2400 to 3200, 1680 to 1264)) {
            for (size in listOf(34f, 48f, 60f)) for (count in listOf(1, 5, 30))
                for (template in listOf("RECEIPT", "READING_MENU", "EXCERPT_MENU")) for (barcode in listOf(false, true)) {
                    val p = plan(w, h, size, count, template, barcode, ReceiptLayoutOptions.from(25, 200, 200))
                    val label = "$w/$h/$size/$count/$template/$barcode"
                    assertTrue(label, p.bottom <= h + .05f)
                    assertTrue(label, p.titleWidth > 0)
                    if (template != "RECEIPT") {
                        assertTrue(label, p.titleX + p.titleWidth < p.authorX - p.authorWidth / 2)
                        if (template == "EXCERPT_MENU") assertTrue(label, p.authorX + p.authorWidth / 2 < p.priceX - p.priceWidth / 2)
                    }
                    val bold = ReceiptLayout.paint((size * 1.35f).coerceIn(24f, 90f) * p.scale, Typeface.create(face, Typeface.BOLD))
                    val excerpt = ReceiptLayout.paint((size * .98f).coerceIn(18f, 64f) * p.scale, face)
                    assertTrue(label, p.rows.first().titleY + bold.ascent() > h * .25f)
                    p.rows.forEachIndexed { i, row ->
                        if (i > 0) assertTrue(label, row.titleY + bold.ascent() >= p.rows[i - 1].bottom - .01f)
                        if (row.excerpt.isNotEmpty()) {
                            row.excerpt.forEach { assertTrue("Excerpt exceeds its column $label", excerpt.measureText(it) <= p.titleWidth + .1f) }
                            assertTrue(label, row.detailYs.first() + excerpt.ascent() > row.titleY + bold.descent())
                            row.detailYs.zipWithNext().forEach { (a, b) -> assertTrue(label, b + excerpt.ascent() >= a + excerpt.descent()) }
                        }
                    }
                    assertTrue(label, p.summaryRule > p.rows.last().bottom)
                    if (barcode) assertTrue(label, p.footerTop + p.qrSize < h)
                }
        }
    }

    @Test fun topMarginAndBothSpacingControlsAreIndependentOfBarcode() {
        val base = plan()
        val bar = plan(barcode = true)
        assertEquals(1f, base.scale, 0f)
        assertEquals(base.rows, bar.rows)
        val line = plan(options = ReceiptLayoutOptions.from(0, 180, 100))
        val books = plan(options = ReceiptLayoutOptions.from(0, 100, 180))
        fun pitch(p: ReceiptLayout.Plan) = p.rows.first().detailYs[1] - p.rows.first().detailYs[0]
        assertTrue(pitch(line) > pitch(base))
        assertEquals(pitch(base), pitch(books), .01f)
        assertTrue(books.rows[1].titleY - books.rows[0].bottom > base.rows[1].titleY - base.rows[0].bottom)
        val top = plan(options = ReceiptLayoutOptions.from(25, 100, 100))
        assertEquals(1000f, top.headingY - base.headingY, .01f)
        val extreme = plan(1080, 2344, 60f, 30, barcode = true, options = ReceiptLayoutOptions.from(50, 200, 200))
        assertTrue(extreme.bottom <= 2344.05f)
    }

    @Test fun realReceiptRendererUsesConstructedDataForAllTemplatesAndControls() {
        val context = RuntimeEnvironment.getApplication()
        val prefs = context.getSharedPreferences("wallpaper_settings", Context.MODE_PRIVATE)
        prefs.edit().clear().putBoolean("reading_data_store_enabled", false)
            .putString("source_mode", "DURATION").putString("boox_device_preset", "CUSTOM")
            .putInt("custom_wallpaper_width", 1080).putInt("custom_wallpaper_height", 2344)
            .putString(ReceiptLayoutOptions.DEVICE_NAME_KEY, "样例手机")
            .putString("receipt_title", "排版测试样例").putString("serial_number_mode", "CUSTOM")
            .putString("serial_number_custom", "0108").putString("body_font", "MONO")
            .putString("note_text", "构造数据，验证留白、长书名和条码").putString("footer_note_source", "CUSTOM").commit()
        val owner = AutoWallpaperGenerator::class.java
        val bookType = owner.declaredClasses.single { it.simpleName == "BookItem" }
        val ctor = bookType.declaredConstructors.single { it.parameterCount == 13 }.apply { isAccessible = true }
        val titles = listOf("超长中文书名：城市中的阅读者与漫长旅途——特别增订纪念版本".repeat(3),
            "A_very_long_unbreakable_English_book_title_".repeat(5), "📖 混合文字书名与 Emoji", "短书名", "第五本测试书")
        fun books(count: Int) = (0 until count).map { i -> ctor.newInstance(null, titles[i % titles.size],
            if (i % 3 == 0) "非常长的作者姓名以及其他共同作者" else "测试作者", "42", 1, "42%", "1h",
            if (i % 5 == 3) "" else longExcerpt, "¥18", listOf("fixture:$i"), "在读", "fixture:$i", "Neo") }
        val chartType = owner.declaredClasses.single { it.simpleName == "ChartStats" }
        val chart = chartType.declaredConstructors.single { it.parameterCount == 3 }.apply { isAccessible = true }
            .newInstance(3_600_000L, longArrayOf(3_600_000L, 600_000L, 1_800_000L), listOf("12-01", "12-05", "12-10"))
        val read = owner.getDeclaredMethod("readSettings", Context::class.java).apply { isAccessible = true }
        val draw = owner.declaredMethods.single { it.name == "draw" && it.parameterCount == 7 }.apply { isAccessible = true }
        val root = System.getenv("READTRACE_RECEIPT_SAMPLES")?.let { File(it).apply { mkdirs() } }
        val cases = listOf(
            Triple("excerpt-48-no-barcode", "EXCERPT_MENU", "NONE"), Triple("excerpt-48-barcode", "EXCERPT_MENU", "BARCODE"),
            Triple("excerpt-60", "EXCERPT_MENU", "NOTE"), Triple("reading-menu", "READING_MENU", "BARCODE"),
            Triple("receipt", "RECEIPT", "BARCODE_ONLY"), Triple("phone-top25", "EXCERPT_MENU", "NONE"),
            Triple("thirty-books", "EXCERPT_MENU", "BARCODE"))
        val keyBefore = AutoWallpaperGenerator.koReaderSettingsKey(context)
        for ((name, template, footer) in cases) {
            prefs.edit().putString("stats_template", template).putString("footer_mode", footer)
                .putFloat("receipt_body_size", if (name == "excerpt-60") 60f else 48f)
                .putInt(ReceiptLayoutOptions.TOP_KEY, if (name == "phone-top25") 25 else 0)
                .putInt(ReceiptLayoutOptions.LINE_KEY, if (name == "phone-top25") 160 else 100)
                .putInt(ReceiptLayoutOptions.BOOK_KEY, if (name == "phone-top25") 160 else 100).commit()
            val bitmap = draw.invoke(AutoWallpaperGenerator, context, 1_796_054_400_000L, 1_796_832_000_000L,
                chart, books(if (name == "thirty-books") 30 else 5), read.invoke(AutoWallpaperGenerator, context), "M") as Bitmap
            try {
                assertEquals(1080, bitmap.width); assertEquals(2344, bitmap.height)
                assertTrue(name, bitmap.getPixel(0, 0) == android.graphics.Color.WHITE)
                root?.let { File(it, "$name.png").outputStream().use { out -> assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) } }
                assertEquals(titles[4], prefs.getString(if (name == "thirty-books") "last_book_order_29" else "last_book_order_4", ""))
                if (name == "phone-top25") {
                    val blank = IntArray(bitmap.width * (bitmap.height / 4 - 1))
                    bitmap.getPixels(blank, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height / 4 - 1)
                    assertTrue("Top quarter must remain blank", blank.all { it == android.graphics.Color.WHITE })
                }
                if (template == "EXCERPT_MENU") {
                    val count = if (name == "thirty-books") 30 else 5
                    val bodySize = if (name == "excerpt-60") 60f else 48f
                    val bodyFace = WallpaperTypefaceLoader.resolve(context, "MONO", false)
                    val titleFace = WallpaperTypefaceLoader.resolve(context, "SERIF_BOLD", true)
                    val p = ReceiptLayout.create(1080, 2344, ReceiptLayoutOptions.read(prefs), bodySize, 74f, 46f,
                        bodyFace, titleFace, List(count) { if (it % 5 == 3) "" else "摘：$longExcerpt" }, true,
                        if (count > 5) 2 else 3, true, true, true, footer != "NONE", footer == "BARCODE",
                        true, footer == "BARCODE", false)
                    val left = kotlin.math.ceil(p.titleX + p.titleWidth).toInt() + 2
                    val right = kotlin.math.floor(p.authorX - p.authorWidth / 2).toInt() - 2
                    val title = ReceiptLayout.paint(bodySize * 1.35f * p.scale, Typeface.create(bodyFace, Typeface.BOLD))
                    if (right > left) for (row in p.rows) {
                        val top = (row.titleY + title.ascent()).toInt().coerceAtLeast(0)
                        val bottom = kotlin.math.ceil(row.bottom).toInt().coerceAtMost(bitmap.height)
                        val gap = IntArray((right - left) * (bottom - top))
                        bitmap.getPixels(gap, 0, right - left, left, top, right - left, bottom - top)
                        assertTrue("Text painted across its column in $name", gap.all { it == android.graphics.Color.WHITE })
                    }
                }
            } finally { bitmap.recycle() }
        }
        assertNotEquals(keyBefore, AutoWallpaperGenerator.koReaderSettingsKey(context))
        assertTrue(AutoWallpaperGenerator.koReaderSettingsKey(context).contains("customDeviceName=样例手机"))
    }
}

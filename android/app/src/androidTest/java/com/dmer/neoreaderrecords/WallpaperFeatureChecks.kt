package com.dmer.neoreaderrecords

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.RadioGroup
import android.widget.ScrollView
import com.dmer.neoreaderrecords.collage.*
import java.io.File
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Locale

/** Device-only fixtures. Never reads a real source or writes a wallpaper file. */
internal object WallpaperFeatureChecks {
    fun run(context: Context, activity: MainActivity, artifacts: File, ui: (() -> Unit) -> Unit, shot: (String) -> Unit) {
        check(context.packageName == "com.dmer.neoreaderrecords.ui108preview")
        val prefs = context.getSharedPreferences("wallpaper_settings", Context.MODE_PRIVATE)
        val original = prefs.all.toMap()
        @Suppress("UNCHECKED_CAST") fun <T> field(name: String) = MainActivity::class.java.getDeclaredField(name).apply { isAccessible = true }.get(activity) as T
        fun all(v: View): List<View> = listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { all(v.getChildAt(it)) } else emptyList()
        fun scrollToEditor(label: String) = ui {
            val editor = all(activity.window.decorView).filterIsInstance<EditText>().single { it.contentDescription == label }
            editor.requestRectangleOnScreen(Rect(0, 0, editor.width, editor.height), true)
        }
        fun save(name: String, bitmap: Bitmap): String {
            val file = File(artifacts, "$name.png")
            file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            return MessageDigest.getInstance("SHA-256").digest(file.readBytes()).joinToString("") { "%02x".format(it) }
        }
        try {
            ui {
                activity.window.decorView.findViewWithTag<View>("nav:settings").performClick()
                field<RadioGroup>("wallpaperModeGroup").check(1201)
                field<EditText>("topNInput").setText("30")
                field<List<EditText>>("bookNoteInputs")[29].setText("第30本测试备注")
            }
            check(prefs.getInt("top_n", 0) == 30 && prefs.getString("book_note_29", "") == "第30本测试备注")
            scrollToEditor("Top N（最多显示书籍数量）")
            shot("statistics-topn30")
            ui {
                field<RadioGroup>("wallpaperModeGroup").check(1205)
                field<EditText>("collageMinAreaInput").setText("5")
                field<EditText>("collageMaxAreaInput").setText("800")
            }
            check(AutoWallpaperGenerator.collageRequest(context).areaLimits == CollageAreaLimits.from(5, 800))
            scrollToEditor("最大封面面积（%）")
            shot("collage-custom-area")
            ui { all(activity.window.decorView).filterIsInstance<Button>().single { it.text.toString().startsWith("恢复默认封面尺寸") }.performClick() }
            check(AutoWallpaperGenerator.collageRequest(context).areaLimits.isDefault)

            val owner = AutoWallpaperGenerator::class.java
            val bookType = owner.declaredClasses.single { it.simpleName == "BookItem" }
            val bookCtor = bookType.declaredConstructors.single { it.parameterCount == 13 }.apply { isAccessible = true }
            val books = (1..30).map { index -> bookCtor.newInstance(null, "第${index.toString().padStart(2, '0')}本测试书籍", "测试作者", "42", 1,
                "42%", "1h", "这是第${index}本的备注，包含需要验证的第二行文字", "¥1", listOf("fixture:$index"), "在读", "fixture:$index", "Neo") }
            val chartType = owner.declaredClasses.single { it.simpleName == "ChartStats" }
            val chart = chartType.declaredConstructors.single { it.parameterCount == 3 }.apply { isAccessible = true }
                .newInstance(30 * 3600000L, longArrayOf(36000000L, 36000000L, 36000000L), listOf("11-01", "11-15", "11-30"))
            val read = owner.getDeclaredMethod("readSettings", Context::class.java).apply { isAccessible = true }
            val draw = owner.declaredMethods.single { it.name == "draw" && it.parameterCount == 7 }.apply { isAccessible = true }
            val start = SimpleDateFormat("yyyy-MM-dd", Locale.US).parse("2026-11-01")!!.time
            val end = SimpleDateFormat("yyyy-MM-dd", Locale.US).parse("2026-11-30")!!.time
            for (template in listOf("RECEIPT", "READING_MENU", "EXCERPT_MENU")) {
                prefs.edit().putString("source_mode", "DURATION").putString("stats_template", template).putInt("top_n", 30).commit()
                val bitmap = draw.invoke(AutoWallpaperGenerator, context, start, end, chart, books, read.invoke(AutoWallpaperGenerator, context), "N") as Bitmap
                try {
                    // The fixture deliberately exceeds its fixed 180-minute axis (600 minutes).
                    // A chart bar must not paint into the final book rows above the plot.
                    if (template != "EXCERPT_MENU") {
                        val plan = ReceiptLayout.create(bitmap.width, bitmap.height, ReceiptLayoutOptions.read(prefs),
                            prefs.getFloat("receipt_body_size", 34f), prefs.getFloat("receipt_title_size", 74f),
                            prefs.getFloat("serial_number_size", 46f),
                            WallpaperTypefaceLoader.resolve(context, prefs.getString("body_font", "MONO").orEmpty(), false),
                            WallpaperTypefaceLoader.resolve(context, prefs.getString("title_font", "SERIF_BOLD").orEmpty(), true),
                            (1..30).map { "这是第${it}本的备注，包含需要验证的第二行文字" }, template == "READING_MENU", 2,
                            true, true, false, true, true, true, false, true)
                        val bookAreaY = plan.rows.last().bottom + 15f * plan.scale
                        check(bitmap.getPixel(bitmap.width / 2, bookAreaY.toInt()) == Color.WHITE) { "Chart overlaps the last book rows" }
                    }
                    save("stats30-${template.lowercase(Locale.ROOT)}", bitmap)
                } finally { bitmap.recycle() }
                check(prefs.getString("last_book_order_29", "") == "第30本测试书籍")
            }

            val aspects = listOf(220 to 90, 120 to 280, 240 to 160, 80 to 320, 200 to 200)
            val selection = CoverCollageSource.Selection((0 until 20).map { index ->
                CollageBook("FIXTURE", "$index", "未绘文字的测试封面$index", null, 100L - index) {
                    val (w, h) = aspects[index % aspects.size]
                    Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { bitmap ->
                        Canvas(bitmap).apply {
                            drawColor(Color.rgb(35 + index * 9, 45 + index * 7, 55 + index * 6))
                            drawRect(w * .15f, h * .15f, w * .85f, h * .85f, Paint().apply { color = Color.rgb(220, 220, 220) })
                        }
                    }
                }
            }, emptyList())
            var defaultHash = ""
            val hashes = org.json.JSONObject()
            for ((name, limits) in listOf("default" to CollageAreaLimits.DEFAULT, "uniform" to CollageAreaLimits.from(100, 100),
                "small-range" to CollageAreaLimits.from(5, 200), "large-range" to CollageAreaLimits.from(40, 800), "reset-default" to CollageAreaLimits.DEFAULT)) {
                val result = CoverCollageGenerator.buildFromSelection(context, CollageRequest("DURATION", start, end, 1264, 1680, 20, limits), selection) { _, _ -> }
                try {
                    val hash = save("collage-$name", result.bitmap)
                    hashes.put(name, hash)
                    if (name == "default") defaultHash = hash
                    if (name == "reset-default") check(hash == defaultHash) { "Restoring defaults changed the default image" }
                } finally { result.bitmap.recycle() }
            }
            File(artifacts, "feature-checks.json").writeText(org.json.JSONObject().put("result", "PASS").put("top_n", 30)
                .put("manual_notes", 30).put("collage_hashes", hashes).toString(2))
        } finally {
            val edit = prefs.edit().clear()
            original.forEach { (key, value) -> when (value) {
                is String -> edit.putString(key, value)
                is Int -> edit.putInt(key, value)
                is Long -> edit.putLong(key, value)
                is Float -> edit.putFloat(key, value)
                is Boolean -> edit.putBoolean(key, value)
                is Set<*> -> @Suppress("UNCHECKED_CAST") edit.putStringSet(key, value as Set<String>)
            } }
            edit.commit()
        }
    }
}

package com.dmer.neoreaderrecords

import android.app.Instrumentation
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.EditText
import android.widget.RadioGroup
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Constructed data only. The caller must restore the isolated app's preferences after testing. */
internal object ReceiptFeatureChecks {
    fun run(test: Instrumentation, activity: MainActivity, artifacts: File, ui: (() -> Unit) -> Unit, shot: (String) -> Unit) {
        val context = test.targetContext
        check(context.packageName == "com.dmer.neoreaderrecords.ui108preview")
        val prefs = context.getSharedPreferences("wallpaper_settings", Context.MODE_PRIVATE)
        check(!prefs.getBoolean(AutoRefreshConfig.KEY_READING_DATA_STORE_ENABLED, false))
        check(!prefs.getBoolean(AutoRefreshConfig.KEY_AUTO_ENABLED, false))
        @Suppress("UNCHECKED_CAST") fun <T> field(name: String) = MainActivity::class.java.getDeclaredField(name).apply { isAccessible = true }.get(activity) as T
        fun all(view: View): List<View> = listOf(view) + if (view is ViewGroup) (0 until view.childCount).flatMap { all(view.getChildAt(it)) } else emptyList()
        fun scrollInput(label: String) {
            val editor = all(activity.window.decorView).filterIsInstance<EditText>().single { it.contentDescription == label }
            editor.requestRectangleOnScreen(Rect(0, 0, editor.width, editor.height), true)
        }
        fun settleAndScroll(label: String) {
            val laidOut = CountDownLatch(1)
            ui {
                val root = activity.window.decorView
                root.viewTreeObserver.addOnGlobalLayoutListener(object : ViewTreeObserver.OnGlobalLayoutListener {
                    override fun onGlobalLayout() {
                        root.viewTreeObserver.removeOnGlobalLayoutListener(this)
                        laidOut.countDown()
                    }
                })
                root.requestLayout()
            }
            check(laidOut.await(5, TimeUnit.SECONDS)) { "Settings did not finish layout" }
            ui { scrollInput(label) }
            ui {
                val editor = all(activity.window.decorView).filterIsInstance<EditText>().single { it.contentDescription == label }
                val visible = Rect()
                check(editor.getGlobalVisibleRect(visible) && visible.height() >= editor.height - 1) { "New control is not visible: $label" }
            }
        }
        fun nav(tag: String) = activity.window.decorView.findViewWithTag<View>(tag)
        val center = IntArray(2)
        ui {
            val root = activity.window.decorView.findViewWithTag<View>("layout:page")
            val bars = checkNotNull(ViewCompat.getRootWindowInsets(root)).getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            val button = nav("nav:common")
            button.getLocationOnScreen(center)
            check(center[1] >= bars.top) { "Navigation intersects system status bar" }
            center[0] += button.width / 2; center[1] += button.height / 2
        }
        // Inject a real touch rather than performClick(), so an overlapping system bar cannot pass.
        val down = SystemClock.uptimeMillis()
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, center[0].toFloat(), center[1].toFloat(), 0).let { event ->
                try { test.sendPointerSync(event) } finally { event.recycle() }
            }
        }
        test.waitForIdleSync()
        check(field<View>("commonSettingsPage").visibility == View.VISIBLE)
        ui {
            field<RadioGroup>("booxDevicePresetGroup").check(1301)
            field<EditText>("customDeviceNameInput").setText("构造测试手机")
        }
        check(prefs.getString(ReceiptLayoutOptions.DEVICE_NAME_KEY, "") == "构造测试手机")
        settleAndScroll("设备显示名称（可选）")
        shot("custom-device-name")
        ui {
            nav("nav:settings").performClick()
            field<RadioGroup>("wallpaperModeGroup").check(1201)
            field<EditText>("receiptTopSpaceInput").setText("25")
            field<EditText>("receiptLineSpacingInput").setText("160")
            field<EditText>("receiptBookSpacingInput").setText("180")
        }
        check(ReceiptLayoutOptions.read(prefs) == ReceiptLayoutOptions.from(25, 160, 180))
        settleAndScroll("书籍间距（%）")
        shot("receipt-spacing")
        val owner = AutoWallpaperGenerator::class.java
        val bookType = owner.declaredClasses.single { it.simpleName == "BookItem" }
        val ctor = bookType.declaredConstructors.single { it.parameterCount == 13 }.apply { isAccessible = true }
        val titles = listOf("构造样例：这是一本用于验证大字号与作者列边界的很长很长的中文书名", "LongUnbreakableEnglishTitle".repeat(5), "📖 中英混合测试书名", "短书名", "第五本测试书")
        val books = (0 until 5).map { i -> ctor.newInstance(null, titles[i], "用于验证的很长作者姓名", "42", 1, "42%", "1h",
            if (i == 3) "" else "这是一段用于测试行距的构造摘录。\n第二行的内容仍应保持清楚，不与上下文字重叠。", "¥18", listOf("layout-fixture:$i"), "在读", "layout-fixture:$i", "Neo") }
        val chartType = owner.declaredClasses.single { it.simpleName == "ChartStats" }
        val chart = chartType.declaredConstructors.single { it.parameterCount == 3 }.apply { isAccessible = true }
            .newInstance(3_600_000L, longArrayOf(3_600_000L), listOf("12-10"))
        val read = owner.getDeclaredMethod("readSettings", Context::class.java).apply { isAccessible = true }
        val draw = owner.declaredMethods.single { it.name == "draw" && it.parameterCount == 7 }.apply { isAccessible = true }
        for (font in listOf(34f, 48f, 60f)) for (footer in listOf("NONE", "BARCODE")) {
            prefs.edit().putString("source_mode", "DURATION").putString("boox_device_preset", "POKE7")
                .putString("stats_template", "EXCERPT_MENU").putFloat("receipt_body_size", font)
                .putString("receipt_title", "构造数据排版测试").putString("footer_mode", footer)
                .putInt(ReceiptLayoutOptions.TOP_KEY, 0).putInt(ReceiptLayoutOptions.LINE_KEY, 100)
                .putInt(ReceiptLayoutOptions.BOOK_KEY, 100).commit()
            val bitmap = draw.invoke(AutoWallpaperGenerator, context, 1_796_054_400_000L, 1_796_832_000_000L,
                chart, books, read.invoke(AutoWallpaperGenerator, context), "M") as Bitmap
            try {
                check(bitmap.width == 1072 && bitmap.height == 1448)
                File(artifacts, "device-excerpt-${font.toInt()}-$footer.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            } finally { bitmap.recycle() }
        }
        prefs.edit().putString("boox_device_preset", "CUSTOM").putInt("custom_wallpaper_width", 1080)
            .putInt("custom_wallpaper_height", 2344).putString("footer_mode", "NONE")
            .putFloat("receipt_body_size", 48f).putInt(ReceiptLayoutOptions.TOP_KEY, 25)
            .putInt(ReceiptLayoutOptions.LINE_KEY, 160).putInt(ReceiptLayoutOptions.BOOK_KEY, 180).commit()
        val phone = draw.invoke(AutoWallpaperGenerator, context, 1_796_054_400_000L, 1_796_832_000_000L,
            chart, books, read.invoke(AutoWallpaperGenerator, context), "M") as Bitmap
        try {
            val blank = IntArray(phone.width * (phone.height / 4 - 1))
            phone.getPixels(blank, 0, phone.width, 0, 0, phone.width, phone.height / 4 - 1)
            check(blank.all { it == android.graphics.Color.WHITE })
            File(artifacts, "device-phone-top25.png").outputStream().use { phone.compress(Bitmap.CompressFormat.PNG, 100, it) }
        } finally { phone.recycle() }
    }
}

package com.dmer.neoreaderrecords.ui

import android.content.res.Configuration
import android.app.Activity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowCompat
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Robolectric
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [24, 33])
class InkPageLayoutTest {
    private fun View.all(): List<View> = listOf(this) + if (this is ViewGroup) (0 until childCount).flatMap { getChildAt(it).all() } else emptyList()
    private fun layout(view: View, width: Int, height: Int) {
        view.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
        view.layout(0, 0, width, height)
    }

    @Test fun readerResolutionAndDensityMatrixKeepsMarginsControlsAndScrollableContentUsable() {
        // Resolutions already supported by the app; DPI values exercise different Android scaling.
        val screens = listOf(
            Triple(720, 1440, 360), Triple(758, 1024, 160), Triple(1072, 1448, 320),
            Triple(824, 1648, 320), Triple(1264, 1680, 320), Triple(1404, 1872, 320),
            Triple(1860, 2480, 240), Triple(2400, 3200, 320), Triple(1680, 1264, 320)
        )
        for ((width, height, dpi) in screens) for (fontScale in listOf(1f, 1.3f)) {
            val config = Configuration(RuntimeEnvironment.getApplication().resources.configuration).apply {
                densityDpi = dpi
                screenWidthDp = width * 160 / dpi
                screenHeightDp = height * 160 / dpi
                smallestScreenWidthDp = minOf(screenWidthDp, screenHeightDp)
                this.fontScale = fontScale
            }
            val context = RuntimeEnvironment.getApplication().createConfigurationContext(config)
            val ui = InkSettingsLayout(context, config.screenWidthDp <= 420)
            val page = InkPageLayout(context)
            fun attach(view: View): View {
                (view.parent as? ViewGroup)?.removeView(view)
                page.addView(view)
                return view
            }
            val nav = attach(ui.choices("", listOf(1 to "壁纸设置", 2 to "通用设置", 3 to "预览"), { 1 }, {}))
            attach(ui.choices("", listOf(4 to "统计", 5 to "封面", 6 to "月历", 7 to "拼贴"), { 4 }, {}))
            val sources = attach(ui.choices("", listOf(8 to "Neo 阅读器", 9 to "微信读书", 10 to "KOReader", 11 to "混合来源"), { 8 }, {}))
            val content = ui.column()
            ui.root = content
            val number = ui.number("最小时长阈值（分钟，作用于按阅读时长事件）", EditText(context).apply { setText("2000") }, 1, 2000)
            val notes = ui.edit("备注文本 / 条码内容", EditText(context).apply { setText("第一行\n第二行") })
            val scroll = ui.page(content)
            page.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
            val actions = attach(ui.choices("", listOf(12 to "刷新预览", 13 to "生成壁纸"), { 13 }, {}))
            layout(page, width, height)
            val label = "$width x $height dpi=$dpi font=$fontScale"
            assertTrue(label, page.paddingLeft >= ui.dp(16))
            assertEquals(label, page.paddingLeft, page.paddingRight)
            assertTrue(label, width - page.paddingLeft - page.paddingRight <= ui.dp(840) + 1)
            assertEquals(label, page.paddingLeft, nav.left)
            assertEquals(label, nav.left, scroll.left)
            assertEquals(label, nav.right, actions.right)
            assertTrue("Scroll viewport $label", scroll.height >= ui.dp(100))
            listOf(nav, sources, actions).forEach { group ->
                val buttons = group.all().filterIsInstance<Button>()
                assertEquals(label, 1, buttons.map { it.height }.distinct().size)
                buttons.forEach { button ->
                    assertTrue("Touch width $label", button.width >= ui.dp(48))
                    assertTrue("Touch height $label", button.height >= ui.dp(48))
                    val text = button.layout
                    assertTrue("Clipped label ${button.text} $label", text.height <= button.height - button.compoundPaddingTop - button.compoundPaddingBottom)
                    for (line in 0 until text.lineCount) assertEquals(label, 0, text.getEllipsisCount(line))
                }
            }
            for (row in listOf(number, notes)) {
                row.all().filterIsInstance<EditText>().forEach { editor ->
                    assertTrue("Editor outside row $label", editor.right <= (editor.parent as View).width)
                    assertTrue("Clipped input $label", editor.layout.height <= editor.height - editor.compoundPaddingTop - editor.compoundPaddingBottom)
                }
            }
        }
    }

    @Test fun resizingUsesTheActualWindowWidthAndCentersWideLayouts() {
        val context = RuntimeEnvironment.getApplication()
        val ui = InkSettingsLayout(context, false)
        val page = InkPageLayout(context)
        page.addView(View(context), LinearLayout.LayoutParams(-1, -1))
        for (width in listOf(320, 1200, 600, 412)) {
            layout(page, ui.dp(width), ui.dp(900))
            assertEquals(page.paddingLeft, page.paddingRight)
            assertTrue(page.getChildAt(0).width <= ui.dp(840) + 1)
            assertTrue(page.getChildAt(0).width >= ui.dp(minOf(280, width - 32)))
        }
    }

    @Test @Config(sdk = [33]) fun systemCutoutAndKeyboardInsetsKeepTheirOwnSpaceOutsideTheContentGutter() {
        val context = RuntimeEnvironment.getApplication()
        val ui = InkSettingsLayout(context, false)
        val page = InkPageLayout(context)
        val insets = WindowInsetsCompat.Builder()
            .setInsets(WindowInsetsCompat.Type.systemBars(), Insets.of(ui.dp(10), ui.dp(24), ui.dp(6), ui.dp(16)))
            .setInsets(WindowInsetsCompat.Type.displayCutout(), Insets.of(ui.dp(18), 0, 0, 0))
            .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, ui.dp(240)))
            .build()
        ViewCompat.dispatchApplyWindowInsets(page, insets)
        layout(page, ui.dp(600), ui.dp(900))
        assertTrue(page.paddingLeft >= ui.dp(18 + 20))
        assertTrue(page.paddingRight >= ui.dp(6 + 20))
        assertTrue(page.paddingTop >= ui.dp(24 + 12))
        assertTrue(page.paddingBottom >= ui.dp(240 + 12))
    }

    @Test @Config(sdk = [33]) fun attachedPhoneNavigationRemainsTouchableWhenSystemBarsChange() {
        val controller = Robolectric.buildActivity(Activity::class.java).setup()
        val activity = controller.get()
        WindowCompat.setDecorFitsSystemWindows(activity.window, false)
        val page = InkPageLayout(activity)
        val ui = InkSettingsLayout(activity, true)
        var clicks = 0
        val nav = ui.choices("", listOf(1 to "壁纸设置", 2 to "通用设置", 3 to "预览"), { 1 }, { if (it == 2) clicks++ })
        (nav.parent as? ViewGroup)?.removeView(nav)
        page.addView(nav)
        page.addView(View(activity), LinearLayout.LayoutParams(-1, 0, 1f))
        activity.setContentView(page)
        for ((index, top) in listOf(24, 52, 0, 32).withIndex()) {
            ViewCompat.dispatchApplyWindowInsets(page, WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.systemBars(), Insets.of(0, ui.dp(top), 0, ui.dp(24)))
                .setInsets(WindowInsetsCompat.Type.displayCutout(), Insets.of(ui.dp(if (index == 3) 32 else 0), 0, 0, 0))
                .build())
            layout(page, ui.dp(if (index == 3) 700 else 360), ui.dp(800))
            assertTrue(nav.top >= ui.dp(top + 12))
            assertTrue(page.paddingTop < ui.dp(top + 13)) // no double-added status-bar padding
            val button = nav.all().filterIsInstance<Button>()[1]
            val bounds = android.graphics.Rect()
            button.getDrawingRect(bounds)
            page.offsetDescendantRectToMyCoords(button, bounds)
            assertTrue(bounds.top >= ui.dp(top))
            for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
                val event = MotionEvent.obtain(1, 2, action, bounds.exactCenterX(), bounds.exactCenterY(), 0)
                try { page.dispatchTouchEvent(event) } finally { event.recycle() }
            }
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            assertEquals(index + 1, clicks)
        }
        controller.pause().stop().destroy()
    }
}

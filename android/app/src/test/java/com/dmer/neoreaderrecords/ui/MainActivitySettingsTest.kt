package com.dmer.neoreaderrecords.ui

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.view.View
import android.view.ViewGroup
import android.widget.*
import com.dmer.neoreaderrecords.*
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [24])
class MainActivitySettingsTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val prefs get() = context.getSharedPreferences("wallpaper_settings", Context.MODE_PRIVATE)
    private val provider = CountingProvider()

    class CountingProvider : ContentProvider() {
        var queries = 0
        override fun onCreate() = true
        override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, sort: String?): Cursor {
            queries++
            return MatrixCursor(projection ?: arrayOf("_id"))
        }
        override fun getType(uri: Uri): String? = null
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun delete(uri: Uri, selection: String?, args: Array<out String>?) = 0
        override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?) = 0
    }

    @Before fun prepare() {
        context.getSharedPreferences("github_release_update", Context.MODE_PRIVATE).edit().clear().putLong("update_last_check_ms", System.currentTimeMillis()).commit()
        context.getSharedPreferences("ui_state", Context.MODE_PRIVATE).edit().clear().commit()
        prefs.edit().clear()
            .putBoolean("auto_refresh_enabled", false).putBoolean("reading_data_store_enabled", false)
            .putString("source_mode", "DURATION").putString("wallpaper_mode", "STATS")
            .putString("period_mode", "CUSTOM").putString("week_start", "2026-10-01").putString("week_end", "2026-10-31")
            .putString("reading_filter_mode", "READING_ONLY").putString("koreader_reading_filter_mode", "FINISHED_ONLY")
            .putBoolean("include_unread", true).putInt("min_duration_minutes", 17).putInt("top_n", 3).putInt("cover_collage_count", 37)
            .putString("stats_template", "READING_MENU").putString("calendar_template", "ROUNDED_CARD")
            .putString("calendar_feature_book_rule", "LATEST").putString("calendar_stack_order", "SHORTEST_TOP")
            .putString("cover_fit_mode", "CROP").putString("progress_mode", "PERCENT").putString("time_unit", "MINUTE")
            .putString("receipt_title", "保留我的账单").putFloat("receipt_title_size", 88f).putFloat("receipt_body_size", 28f)
            .putString("serial_number_mode", "CUSTOM").putString("serial_number_custom", "012345").putFloat("serial_number_size", 56f)
            .putString("boox_device_preset", BooxDevicePresets.CUSTOM_KEY).putBoolean("boox_device_preset_user_set", true)
            .putInt("custom_wallpaper_width", 824).putInt("custom_wallpaper_height", 1648)
            .putBoolean("show_chart", true).putBoolean("show_progress_status", false).putBoolean("show_author", false).putBoolean("show_book_duration", false)
            .putString("chart_style_mode", "BAR").putBoolean("show_peak_label", false).putString("y_axis_mode", "FIXED").putInt("y_axis_fixed_max_minutes", 777)
            .putString("footer_mode", "BARCODE").putString("note_text", "第一行\n第二行").putString("book_note_mode", "MANUAL")
            .putString("footer_note_source", "CUSTOM").putBoolean("footer_show_book_title", false).putString("excerpt_source_mode", "POPULAR_ONLY")
            .putFloat("barcode_width_scale", 1.2f).putString("barcode_gap_mode", "LOOSE")
            .putString("title_font", "SERIF_BOLD").putString("body_font", "MONO").putString("book_note_0", "原有书籍备注\n保留第二行")
            .putString(AutoRefreshConfig.KEY_AUTO_MODE, AutoRefreshConfig.MODE_DAILY)
            .putString(AutoRefreshConfig.KEY_DAILY_TIME, "18:45").putInt(AutoRefreshConfig.KEY_SCREEN_OFF_MIN_INTERVAL, 11)
            .putString(WallpaperFileStore.PREF_KEY_CUSTOM_TREE_URI, "content://example/tree/retained")
            .putString("future_option_to_keep", "do-not-clear")
            .commit()
        WeReadClient.saveApiKey(context, "test-key-kept-on-device")
        context.getSharedPreferences(com.dmer.neoreaderrecords.koreader.KOReaderWallpaperSource.PREFS, Context.MODE_PRIVATE)
            .edit().putString("path", "/example/koreader/statistics.sqlite3").commit()
        ShadowContentResolver.registerProviderInternal("com.onyx.content.database.ContentProvider", provider)
        ShadowContentResolver.registerProviderInternal("com.onyx.kreader.statistics.provider", provider)
    }

    @Suppress("UNCHECKED_CAST") private fun <T> MainActivity.field(name: String): T = MainActivity::class.java.getDeclaredField(name).apply { isAccessible = true }.get(this) as T
    private fun MainActivity.settings(): MainActivity.Settings = MainActivity::class.java.getDeclaredMethod("readSettingsFromUi").apply { isAccessible = true }.invoke(this) as MainActivity.Settings
    private fun View.all(): List<View> = listOf(this) + if (this is ViewGroup) (0 until childCount).flatMap { getChildAt(it).all() } else emptyList()
    private fun MainActivity.click(tag: String) { window.decorView.findViewWithTag<View>(tag).performClick() }

    private fun assertScreenLayout(widthDp: Int, heightDp: Int) {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()
        val page = activity.window.decorView.findViewWithTag<InkPageLayout>("layout:page")
        val density = activity.resources.displayMetrics.density
        val width = (widthDp * density + .5f).toInt()
        val height = (heightDp * density + .5f).toInt()
        fun verify(view: View) {
            if (view.visibility != View.VISIBLE) return
            val parent = view.parent as? ViewGroup
            if (parent != null && view !== page) {
                assertTrue("Left overflow ${view.javaClass.simpleName} $widthDp", view.left >= 0)
                assertTrue("Right overflow ${view.javaClass.simpleName} $widthDp", view.right <= parent.width)
            }
            if (view is Button || view is EditText) {
                val text = (view as TextView).layout
                assertTrue("Clipped text ${view.text} $widthDp", text.height <= view.height - view.compoundPaddingTop - view.compoundPaddingBottom)
            }
            if (view is ViewGroup) (0 until view.childCount).forEach { verify(view.getChildAt(it)) }
        }
        fun measure() {
            page.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
            page.layout(0, 0, width, height)
            verify(page)
        }
        for (mode in listOf(1201, 1202, 1204, 1205)) {
            activity.field<RadioGroup>("wallpaperModeGroup").check(mode)
            measure()
            assertTrue(activity.field<ScrollView>("wallpaperScroll").height > 0)
        }
        activity.click("nav:common")
        measure()
        assertTrue(activity.field<ScrollView>("commonScroll").height > 0)
        controller.pause().stop().destroy()
    }

    @Test @Config(qualifiers = "w320dp-h640dp-mdpi") fun narrowReaderFitsAllActualSettingsPages() = assertScreenLayout(320, 640)
    @Test @Config(qualifiers = "w600dp-h800dp-xhdpi") fun standardReaderFitsAllActualSettingsPages() = assertScreenLayout(600, 800)
    @Test @Config(qualifiers = "w1200dp-h1600dp-xhdpi") fun largeReaderFitsAllActualSettingsPages() = assertScreenLayout(1200, 1600)

    @Test fun editingSettingsDoesNotReadReadingProvidersOrRenderPreview() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val a = controller.get()
        val startupDiagnosticQueries = provider.queries
        assertNull(a.field<android.graphics.Bitmap?>("previewBitmap"))
        a.field<EditText>("titleInput").setText("直接修改")
        a.field<EditText>("topNInput").setText("4")
        assertEquals("直接修改", prefs.getString("receipt_title", ""))
        assertEquals(4, prefs.getInt("top_n", 0))
        assertEquals(startupDiagnosticQueries, provider.queries)
        assertNull(a.field<android.graphics.Bitmap?>("previewBitmap"))
        controller.pause().stop().destroy()
    }

    @Test fun allExistingSavedRenderValuesSurviveOpeningAndRecreation() {
        val expected = prefs.all.toMap()
        var controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        expected.forEach { (key, value) -> assertEquals(key, value, prefs.all[key]) }
        val initial = controller.get().settings()
        assertEquals(37, initial.collageCount)
        assertEquals("test-key-kept-on-device", WeReadClient.loadApiKey(context))
        assertEquals("/example/koreader/statistics.sqlite3", com.dmer.neoreaderrecords.koreader.KOReaderWallpaperSource.path(context))
        assertEquals("原有书籍备注\n保留第二行", prefs.getString("book_note_0", ""))
        controller.pause().stop().destroy()
        controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        assertEquals(initial, controller.get().settings())
        expected.forEach { (key, value) -> assertEquals(key, value, prefs.all[key]) }
        controller.pause().stop().destroy()
    }

    @Test fun typeAndSourceChangesKeepDensityStatisticsAndKoReaderFiltersIndependent() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val a = controller.get()
        val startupDiagnosticQueries = provider.queries
        val mode = a.field<RadioGroup>("wallpaperModeGroup")
        val source = a.field<RadioGroup>("sourceGroup")
        listOf(1205, 1204, 1201).forEach { mode.check(it); assertEquals(37, a.settings().collageCount); assertEquals(3, a.settings().topN) }
        source.check(1006)
        assertEquals(MainActivity.ReadingFilterMode.FINISHED_ONLY, a.settings().readingFilterMode)
        source.check(1001)
        assertEquals(MainActivity.ReadingFilterMode.READING_ONLY, a.settings().readingFilterMode)
        assertEquals("FINISHED_ONLY", prefs.getString("koreader_reading_filter_mode", ""))
        assertEquals(startupDiagnosticQueries, provider.queries)
        controller.pause().stop().destroy()
    }

    @Test fun settingsCommonAndPreviewAreSeparateAndNavigationDoesNotRender() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val a = controller.get()
        val page = a.window.decorView.findViewWithTag<InkPageLayout>("layout:page")
        assertNotNull(page)
        assertFalse(page.all().filterIsInstance<TextView>().any { it.text.toString() == "阅迹壁纸" })
        assertSame(a.window.decorView.findViewWithTag<View>("nav:settings").parent, page.getChildAt(0))
        val startupDiagnosticQueries = provider.queries
        a.click("nav:common")
        assertEquals(View.GONE, a.field<View>("settingsPage").visibility)
        assertEquals(View.VISIBLE, a.field<View>("commonSettingsPage").visibility)
        assertEquals(View.GONE, a.field<View>("previewPage").visibility)
        val text = a.field<View>("commonSettingsPage").all().filterIsInstance<TextView>().map { it.text.toString() }
        for (label in listOf("读取统计测试", "缓存最近封面测试", "清理所有封面缓存", "导出诊断包", "管理阅读记录", "保存 Key", "测试连接", "检查后台与定时权限")) assertTrue(label, text.contains(label))
        a.click("nav:preview")
        assertEquals(View.GONE, a.field<View>("settingsPage").visibility)
        assertEquals(View.GONE, a.field<View>("commonSettingsPage").visibility)
        assertEquals(View.VISIBLE, a.field<View>("previewPage").visibility)
        assertTrue(a.field<TextView>("previewText").text.contains("尚未生成"))
        a.click("nav:settings")
        assertEquals(View.VISIBLE, a.field<View>("settingsPage").visibility)
        assertEquals(startupDiagnosticQueries, provider.queries)
        controller.pause().stop().destroy()
    }

    @Test fun commonSettingsPrioritizeDeviceFontsAndRefreshAndKeepDiagnosticsBelow() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val a = controller.get()
        a.click("nav:common")
        val common = a.field<ScrollView>("commonScroll").getChildAt(0) as ViewGroup
        val tags = (0 until common.childCount).map { common.getChildAt(it).tag }
        assertEquals(listOf("section:设备与输出", "section:字体", "section:自动刷新"), tags.take(3))
        val fonts = a.window.decorView.findViewWithTag<View>("section:字体")
        assertTrue(fonts.all().contains(a.field<Spinner>("titleFontSpinner")))
        assertTrue(fonts.all().contains(a.field<Spinner>("bodyFontSpinner")))
        val diagnostics = a.window.decorView.findViewWithTag<View>("section:详细测试与诊断")
        assertTrue(diagnostics.all().contains(a.field<TextView>("fontScanText")))
        assertFalse(common.all().filterIsInstance<TextView>().any { it.text.toString() == "微信摘录策略" })
        controller.pause().stop().destroy()
    }

    @Test fun excerptPolicyFollowsWeReadWallpaperSourceAndPersistsAcrossSourceAndTypeChanges() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val a = controller.get()
        val section = a.window.decorView.findViewWithTag<View>("section:微信读书")
        assertTrue(a.field<View>("settingsPage").all().contains(section))
        assertEquals(View.GONE, section.visibility)
        a.field<RadioGroup>("sourceGroup").check(1004)
        assertEquals(View.VISIBLE, section.visibility)
        a.field<RadioGroup>("excerptSourceModeGroup").check(3223)
        assertEquals("POPULAR_ONLY", prefs.getString("excerpt_source_mode", ""))
        for (mode in listOf(1201, 1202, 1204, 1205)) {
            a.field<RadioGroup>("wallpaperModeGroup").check(mode)
            assertEquals(View.VISIBLE, section.visibility)
        }
        a.field<RadioGroup>("sourceGroup").check(1005)
        assertEquals(View.VISIBLE, section.visibility)
        a.field<RadioGroup>("sourceGroup").check(1006)
        assertEquals(View.GONE, section.visibility)
        a.field<RadioGroup>("sourceGroup").check(1004)
        assertEquals("POPULAR_ONLY", a.settings().excerptSourceMode)
        assertNull(a.field<android.graphics.Bitmap?>("previewBitmap"))
        controller.pause().stop().destroy()
    }

    @Test fun automaticCoverFallbackCanBeEditedWithoutSwitchingTheActiveMode() {
        prefs.edit().putString("wallpaper_mode", "AUTO_COVER").commit()
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val a = controller.get()
        val button = a.field<View>("settingsPage").all().filterIsInstance<Button>().single { it.text == "编辑回退账单设置" }
        button.performClick()
        assertEquals("AUTO_COVER", a.settings().wallpaperMode)
        a.field<EditText>("titleInput").setText("回退账单标题")
        assertEquals("AUTO_COVER", prefs.getString("wallpaper_mode", ""))
        assertEquals("回退账单标题", prefs.getString("receipt_title", ""))
        controller.pause().stop().destroy()
    }

    @Test fun previewIdentityIncludesSourcePathsKeysFontResourcesAndDataStoreWithoutExposingSecrets() {
        prefs.edit().putString("source_mode", "MIXED").commit()
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val a = controller.get()
        val method = MainActivity::class.java.getDeclaredMethod("previewConfigurationKey", MainActivity.Settings::class.java).apply { isAccessible = true }
        fun key() = method.invoke(a, a.settings()) as String
        val initial = key()
        assertEquals(64, initial.length)
        assertFalse(initial.contains("test-key"))
        a.field<EditText>("koreaderPathInput").setText("/another/statistics.sqlite3")
        val afterPath = key()
        assertNotEquals(initial, afterPath)
        a.field<EditText>("wereadApiKeyInput").setText("another-test-key")
        val afterKey = key()
        assertNotEquals(afterPath, afterKey)
        MainActivity::class.java.getDeclaredField("selectedFontDirUri").apply { isAccessible = true }.set(a, "content://fonts/new")
        assertNotEquals(afterKey, key())
        controller.pause().stop().destroy()
    }

    @Test fun inlineBookNotesPersistImmediatelyWithoutRenderingAndInvalidateTheirPreview() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val a = controller.get()
        val startupQueries = provider.queries
        a.field<List<EditText>>("bookNoteInputs")[0].setText("直接编辑第一行\n保留第二行")
        assertEquals("直接编辑第一行\n保留第二行", prefs.getString("book_note_0", ""))
        assertTrue(a.field<Boolean>("previewDirty"))
        assertNull(a.field<android.graphics.Bitmap?>("previewBitmap"))
        assertEquals(startupQueries, provider.queries)
        controller.pause().stop().destroy()
    }

    @Test fun topNThirtyAndTheThirtiethNotePersistWithoutChangingCollageDensity() {
        prefs.edit().putInt("top_n", 30).putString("book_note_29", "保留第30本备注").commit()
        var controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val a = controller.get()
        assertEquals(30, a.settings().topN)
        assertEquals(37, a.settings().collageCount)
        val notes = a.field<List<EditText>>("bookNoteInputs")
        assertEquals(30, notes.size)
        assertEquals("保留第30本备注", notes[29].text.toString())
        val thirtiethEditor = a.window.decorView.all().filterIsInstance<EditText>().single { it.contentDescription == "NO.30 备注" }
        assertEquals(View.VISIBLE, (thirtiethEditor.parent as View).visibility)
        notes[29].setText("第30本修改后\n保留换行")
        assertEquals("第30本修改后\n保留换行", prefs.getString("book_note_29", ""))
        a.field<EditText>("topNInput").setText("999")
        assertEquals(30, a.settings().topN)
        assertEquals(30, prefs.getInt("top_n", 0))
        controller.pause().stop().destroy()
        controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        assertEquals(30, controller.get().settings().topN)
        assertEquals("第30本修改后\n保留换行", controller.get().field<List<EditText>>("bookNoteInputs")[29].text.toString())
        controller.pause().stop().destroy()
    }

    @Test fun collageAreaLimitsPersistResetIndependentlyAndMarkPreviewStale() {
        prefs.edit().putInt("cover_collage_min_area_percent", 5).putInt("cover_collage_max_area_percent", 800).commit()
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val a = controller.get()
        assertEquals(5, a.settings().collageMinAreaPercent)
        assertEquals(800, a.settings().collageMaxAreaPercent)
        a.field<RadioGroup>("wallpaperModeGroup").check(1205)
        a.field<EditText>("collageMinAreaInput").setText("85")
        a.field<EditText>("collageMaxAreaInput").setText("120")
        assertEquals(85, prefs.getInt("cover_collage_min_area_percent", 0))
        assertEquals(120, AutoWallpaperGenerator.collageRequest(context).areaLimits.maxPercent)
        assertTrue(a.field<Boolean>("previewDirty"))
        assertNull(a.field<android.graphics.Bitmap?>("previewBitmap"))
        a.field<RadioGroup>("wallpaperModeGroup").check(1201)
        assertEquals(85, a.settings().collageMinAreaPercent)
        a.field<RadioGroup>("wallpaperModeGroup").check(1205)
        a.window.decorView.all().filterIsInstance<Button>().single { it.text.toString().startsWith("恢复默认封面尺寸") }.performClick()
        assertEquals(20, a.settings().collageMinAreaPercent)
        assertEquals(400, a.settings().collageMaxAreaPercent)
        assertEquals(37, a.settings().collageCount)
        assertEquals(3, a.settings().topN)
        controller.pause().stop().destroy()
    }

    @Test fun unchangedNotesAreNotRewrittenToTheDatabaseOnEverySettingsEdit() {
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val a = controller.get()
        prefs.edit().putBoolean(AutoRefreshConfig.KEY_READING_DATA_STORE_ENABLED, true)
            .putString("last_book_keys_0", "NEO:note-fixture").putString("last_book_order_0", "测试书籍").commit()
        val save = MainActivity::class.java.getDeclaredMethod("saveBookNotesFromUi").apply { isAccessible = true }
        save.invoke(a)
        val first = requireNotNull(ReadingDataStore.queryBookNote(context, listOf("NEO:note-fixture")))
        org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofSeconds(2))
        save.invoke(a)
        assertEquals(first.updatedAt, ReadingDataStore.queryBookNote(context, listOf("NEO:note-fixture"))!!.updatedAt)
        val initializing = MainActivity::class.java.getDeclaredField("isInitializingUi").apply { isAccessible = true }
        initializing.setBoolean(a, true)
        a.field<List<EditText>>("bookNoteInputs")[0].setText("只写入发生变化的备注")
        initializing.setBoolean(a, false)
        save.invoke(a)
        assertEquals("只写入发生变化的备注", ReadingDataStore.queryBookNote(context, listOf("NEO:note-fixture"))!!.note)
        controller.pause().stop().destroy()
    }

    @Test fun receiptSpacingAndCustomDeviceNamePersistIndependentlyAndInvalidatePreview() {
        var controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val a = controller.get()
        assertEquals(0, a.settings().receiptTopSpacePercent)
        assertEquals(100, a.settings().receiptLineSpacingPercent)
        assertEquals(100, a.settings().receiptBookSpacingPercent)
        val before = prefs.all.toMap()
        for ((field, value) in listOf("receiptTopSpaceInput" to "25", "receiptLineSpacingInput" to "160",
            "receiptBookSpacingInput" to "180", "customDeviceNameInput" to " 我的手机 ")) {
            val method = MainActivity::class.java.getDeclaredMethod("previewConfigurationKey", MainActivity.Settings::class.java).apply { isAccessible = true }
            val oldKey = method.invoke(a, a.settings())
            a.field<EditText>(field).setText(value)
            assertNotEquals(oldKey, method.invoke(a, a.settings()))
        }
        assertTrue(a.field<Boolean>("previewDirty"))
        assertNull(a.field<android.graphics.Bitmap?>("previewBitmap"))
        assertEquals(25, prefs.getInt(ReceiptLayoutOptions.TOP_KEY, -1))
        assertEquals(160, prefs.getInt(ReceiptLayoutOptions.LINE_KEY, -1))
        assertEquals(180, prefs.getInt(ReceiptLayoutOptions.BOOK_KEY, -1))
        assertEquals("我的手机", prefs.getString(ReceiptLayoutOptions.DEVICE_NAME_KEY, ""))
        val changed = setOf(ReceiptLayoutOptions.TOP_KEY, ReceiptLayoutOptions.LINE_KEY, ReceiptLayoutOptions.BOOK_KEY, ReceiptLayoutOptions.DEVICE_NAME_KEY)
        before.filterKeys { it !in changed }.forEach { (key, value) -> assertEquals(key, value, prefs.all[key]) }
        assertTrue(AutoWallpaperGenerator.koReaderSettingsKey(context).contains("topSpacePercent=25"))
        controller.pause().stop().destroy()
        controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        assertEquals("我的手机", controller.get().settings().customDeviceName)
        assertEquals(25, controller.get().settings().receiptTopSpacePercent)
        assertEquals(160, controller.get().settings().receiptLineSpacingPercent)
        assertEquals(180, controller.get().settings().receiptBookSpacingPercent)
        controller.pause().stop().destroy()
    }
}

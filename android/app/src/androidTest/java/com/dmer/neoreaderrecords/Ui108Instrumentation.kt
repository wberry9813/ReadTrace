package com.dmer.neoreaderrecords

import android.accessibilityservice.AccessibilityService
import android.app.Activity
import android.app.Instrumentation
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.RadioGroup
import android.widget.ScrollView
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Isolated debug-package UI smoke test. It refuses to write any formal-package configuration. */
class Ui108Instrumentation : Instrumentation() {
    private lateinit var activity: MainActivity
    private val activityCreated = CountDownLatch(1)
    private lateinit var artifacts: File
    private var shots = 0
    private var seedOnly = false
    private var preserveExisting = false

    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        seedOnly = arguments?.getString("seedOnly") == "true"
        preserveExisting = arguments?.getString("preserveExisting") == "true"
        start()
    }

    override fun callActivityOnCreate(activity: Activity, state: Bundle?) {
        super.callActivityOnCreate(activity, state)
        if (activity is MainActivity) {
            this.activity = activity
            activityCreated.countDown()
        }
    }

    @Suppress("UNCHECKED_CAST") private fun <T> field(name: String): T = MainActivity::class.java.getDeclaredField(name).apply { isAccessible = true }.get(activity) as T
    private fun all(view: View): List<View> = listOf(view) + if (view is ViewGroup) (0 until view.childCount).flatMap { all(view.getChildAt(it)) } else emptyList()
    private fun onUi(action: () -> Unit) { runOnMainSync(action); waitForIdleSync() }
    private fun clickTag(tag: String) = onUi { checkNotNull(activity.window.decorView.findViewWithTag<View>(tag)) { "Missing $tag" }.performClick() }
    private fun choose(group: String, id: Int) = onUi { field<RadioGroup>(group).check(id) }
    private fun checkPage(settings: Int, common: Int, preview: Int) = onUi {
        check(field<View>("settingsPage").visibility == settings)
        check(field<View>("commonSettingsPage").visibility == common)
        check(field<View>("previewPage").visibility == preview)
    }
    private fun screenshot(name: String) {
        sendStatus(0, Bundle().apply { putString("phase", "screenshot:$name") })
        val foregroundDeadline = System.currentTimeMillis() + 6_000
        var returnedFromPermissions = false
        while (uiAutomation.rootInActiveWindow?.packageName?.toString() != targetContext.packageName && System.currentTimeMillis() < foregroundDeadline) {
            if (!returnedFromPermissions && uiAutomation.rootInActiveWindow?.packageName?.toString() == "com.android.settings") {
                uiAutomation.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
                returnedFromPermissions = true
            }
            Thread.sleep(100)
            waitForIdleSync()
        }
        check(uiAutomation.rootInActiveWindow?.packageName?.toString() == targetContext.packageName) {
            "The test app is not in the foreground for $name: root=${uiAutomation.rootInActiveWindow?.packageName}, finishing=${activity.isFinishing}"
        }
        val frameReady = CountDownLatch(1)
        onUi {
            val decor = activity.window.decorView
            val afterDraw = Runnable { decor.postOnAnimation { decor.postOnAnimation { frameReady.countDown() } } }
            if (android.os.Build.VERSION.SDK_INT >= 29 && decor.isHardwareAccelerated) {
                decor.viewTreeObserver.registerFrameCommitCallback(afterDraw)
            } else {
                val listener = object : android.view.ViewTreeObserver.OnDrawListener {
                    override fun onDraw() { decor.post { decor.viewTreeObserver.removeOnDrawListener(this); afterDraw.run() } }
                }
                decor.viewTreeObserver.addOnDrawListener(listener)
            }
            decor.invalidate()
        }
        check(frameReady.await(5, TimeUnit.SECONDS)) { "No committed frame for $name" }
        waitForIdleSync()
        // BOOX can present a frame after the view tree is idle. Verify visible selected-tab pixels.
        val expected = mutableListOf<Triple<Int, Int, Boolean>>()
        onUi {
            val tags = mutableListOf("nav:settings", "nav:common", "nav:preview")
            if (field<View>("settingsPage").visibility == View.VISIBLE) tags += listOf("choice:1201", "choice:1202", "choice:1204", "choice:1205")
            tags.forEach { tag ->
                val view = activity.window.decorView.findViewWithTag<View>(tag)
                val point = IntArray(2)
                view.getLocationOnScreen(point)
                expected += Triple(point[0] + maxOf(8, view.width / 20), point[1] + view.height / 2, view.isSelected)
            }
        }
        fun matches(image: Bitmap): Boolean = expected.all { (x, y, selected) ->
            if (x !in 0 until image.width || y !in 0 until image.height) false else {
                val pixel = image.getPixel(x, y)
                val lightness = (Color.red(pixel) + Color.green(pixel) + Color.blue(pixel)) / 3
                if (selected) lightness < 80 else lightness > 180
            }
        }
        val deadline = System.currentTimeMillis() + 5_000
        var bitmap = checkNotNull(uiAutomation.takeScreenshot()) { "Screenshot unavailable" }
        while (!matches(bitmap) && System.currentTimeMillis() < deadline) {
            bitmap.recycle()
            Thread.sleep(100)
            bitmap = checkNotNull(uiAutomation.takeScreenshot())
        }
        check(matches(bitmap)) { "Screenshot did not show the selected page/type for $name" }
        File(artifacts, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        bitmap.recycle()
        shots++
    }

    override fun onStart() {
        val result = Bundle()
        var resultCode = Activity.RESULT_OK
        try {
            check(targetContext.packageName == "com.dmer.neoreaderrecords.ui108preview") { "Refusing to alter the formal application" }
            artifacts = File(targetContext.filesDir, "ui108-verification").apply { mkdirs() }
            val prefs = targetContext.getSharedPreferences("wallpaper_settings", Context.MODE_PRIVATE)
            if (!preserveExisting) {
                prefs.edit().clear().putBoolean(AutoRefreshConfig.KEY_AUTO_ENABLED, false)
                .putBoolean(AutoRefreshConfig.KEY_READING_DATA_STORE_ENABLED, false)
                .putString("source_mode", "DURATION").putString("wallpaper_mode", "STATS")
                .putString("period_mode", "LAST_30_DAYS").putInt("top_n", 3).putInt("cover_collage_count", 37)
                .putString("stats_template", "RECEIPT").putString("calendar_template", "ROUNDED_CARD")
                .putString("receipt_title", "我的阅读账单").putFloat("receipt_title_size", 82f).putFloat("receipt_body_size", 30f)
                .putString("serial_number_mode", "CUSTOM").putString("serial_number_custom", "001108")
                .putString("footer_mode", "BARCODE").putString("note_text", "原有备注第一行\n保留第二行")
                .putString("book_note_0", "原有书籍备注").putString("reading_filter_mode", "READING_ONLY")
                .putString("koreader_reading_filter_mode", "FINISHED_ONLY")
                .putBoolean("include_unread", true).putInt("min_duration_minutes", 1)
                .putBoolean("show_chart", true).putBoolean("show_progress_status", true).putBoolean("show_author", true).putBoolean("show_book_duration", true)
                .putString("progress_mode", "PERCENT").putString("time_unit", "HOUR").putFloat("serial_number_size", 52f)
                .putString("boox_device_preset", BooxDevicePresets.DEFAULT_KEY).putBoolean("boox_device_preset_user_set", true)
                .putInt("custom_wallpaper_width", 824).putInt("custom_wallpaper_height", 1648)
                .putString("cover_fit_mode", "CROP").putString("calendar_feature_book_rule", "LATEST").putString("calendar_stack_order", "LATEST_TOP")
                .putString("book_note_mode", "MANUAL").putString("footer_note_source", "CUSTOM").putBoolean("footer_show_book_title", true)
                .putString("excerpt_source_mode", "POPULAR_ONLY").putString("chart_style_mode", "BAR").putBoolean("show_peak_label", true)
                .putString("y_axis_mode", "FIXED").putInt("y_axis_fixed_max_minutes", 180)
                .putFloat("barcode_width_scale", 1.2f).putString("barcode_gap_mode", "LOOSE")
                .putString("title_font", "SERIF_BOLD").putString("body_font", "MONO")
                .putString(AutoRefreshConfig.KEY_AUTO_MODE, AutoRefreshConfig.MODE_DAILY)
                .putString(AutoRefreshConfig.KEY_DAILY_TIME, "22:30").putInt(AutoRefreshConfig.KEY_SCREEN_OFF_MIN_INTERVAL, 7)
                .putString("future_option_to_keep", "upgrade-retained").commit()
                WeReadClient.saveApiKey(targetContext, "ui108-upgrade-test-key-not-real")
                // seedOnly ends without an Activity lifecycle; flush apply() before instrumentation exits.
                targetContext.getSharedPreferences("weread_settings", Context.MODE_PRIVATE).edit()
                    .putString("weread_api_key", "ui108-upgrade-test-key-not-real").putString("weread_stats_mode", "annually").commit()
                targetContext.getSharedPreferences("koreader_diagnostics", Context.MODE_PRIVATE).edit().putString("path", "/ui108-fixture/statistics.sqlite3").commit()
                val snapshot = org.json.JSONObject()
                for (file in listOf("wallpaper_settings", "weread_settings", "koreader_diagnostics")) {
                    val values = org.json.JSONObject()
                    targetContext.getSharedPreferences(file, Context.MODE_PRIVATE).all.forEach { (key, value) -> values.put(key, value.toString()) }
                    snapshot.put(file, values)
                }
                File(artifacts, "upgrade-settings.json").writeText(snapshot.toString())
            }
            fun verifyUpgradeSettings() {
                val snapshot = org.json.JSONObject(File(artifacts, "upgrade-settings.json").readText())
                for (file in listOf("wallpaper_settings", "weread_settings", "koreader_diagnostics")) {
                    val expected = snapshot.getJSONObject(file)
                    val actual = targetContext.getSharedPreferences(file, Context.MODE_PRIVATE).all
                    expected.keys().forEach { key -> check(expected.getString(key) == actual[key]?.toString()) { "Upgrade changed $file/$key" } }
                }
            }
            verifyUpgradeSettings()
            if (seedOnly) {
                result.putString("result", "PASS: isolated v1.0.7 preferences seeded and snapshotted without launching activity")
                finish(Activity.RESULT_OK, result)
                return
            }
            targetContext.getSharedPreferences("github_release_update", Context.MODE_PRIVATE).edit().putLong("update_last_check_ms", System.currentTimeMillis()).commit()
            targetContext.getSharedPreferences("ui_state", Context.MODE_PRIVATE).edit().clear().commit()
            // onCreate opens system permissions before MainActivity is resumed. Blocking only
            // that intent in this test keeps the app visible for screen verification;
            // it neither grants a permission nor changes the production permission flow.
            for (action in listOf(android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, android.provider.Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)) {
                val filter = IntentFilter(action).apply {
                    if (action == android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION) addDataScheme("package")
                }
                addMonitor(filter, ActivityResult(Activity.RESULT_CANCELED, null), true)
            }
            // Explicit MAIN avoids action-less intents matching the permission ActivityMonitor.
            val intent = Intent(targetContext, MainActivity::class.java).setAction(Intent.ACTION_MAIN).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            sendStatus(0, Bundle().apply { putString("phase", "launch") })
            targetContext.startActivity(intent)
            check(activityCreated.await(10, TimeUnit.SECONDS)) { "MainActivity did not finish onCreate" }
            waitForIdleSync()
            // screenshot() waits for the actual permission page before returning; never send Back speculatively.
            onUi {
                activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON or WindowManager.LayoutParams.FLAG_DISMISS_KEYGUARD)
                if (android.os.Build.VERSION.SDK_INT >= 27) { activity.setShowWhenLocked(true); activity.setTurnScreenOn(true) }
            }
            checkPage(View.VISIBLE, View.GONE, View.GONE)
            verifyUpgradeSettings()
            check(field<Bitmap?>("previewBitmap") == null)
            screenshot("statistics-top")
            onUi { field<ScrollView>("wallpaperScroll").fullScroll(View.FOCUS_DOWN) }
            screenshot("statistics-detail")
            val scrollBefore = field<ScrollView>("wallpaperScroll").scrollY
            clickTag("nav:preview")
            checkPage(View.GONE, View.GONE, View.VISIBLE)
            clickTag("nav:settings")
            check(field<ScrollView>("wallpaperScroll").scrollY == scrollBefore) { "Settings scroll position changed" }
            onUi { field<ScrollView>("wallpaperScroll").scrollTo(0, 0) }

            choose("wallpaperModeGroup", 1204)
            screenshot("calendar")
            choose("wallpaperModeGroup", 1205)
            check(field<EditText>("collageCountInput").text.toString() == "37")
            screenshot("collage")
            choose("wallpaperModeGroup", 1203)
            val editFallback = all(field("settingsPage")).filterIsInstance<Button>().single { it.text == "编辑回退账单设置" }
            onUi { editFallback.performClick() }
            check(prefs.getString("wallpaper_mode", "") == "AUTO_COVER")
            onUi { editFallback.performClick() }
            screenshot("cover")
            choose("sourceGroup", 1006)
            check(prefs.getString("wallpaper_mode", "") == "STATS")
            check(prefs.getString("koreader_reading_filter_mode", "") == "FINISHED_ONLY")
            choose("sourceGroup", 1001)
            check(prefs.getString("reading_filter_mode", "") == "READING_ONLY")
            choose("sourceGroup", 1004)
            choose("sourceGroup", 1005)
            choose("sourceGroup", 1001)
            check(field<Bitmap?>("previewBitmap") == null) { "Settings navigation rendered an image" }

            clickTag("nav:common")
            checkPage(View.GONE, View.VISIBLE, View.GONE)
            screenshot("common-source")
            val labels = all(field("commonSettingsPage")).filterIsInstance<Button>().map { it.text.toString() }
            for (label in listOf("读取统计测试", "缓存最近封面测试", "清理所有封面缓存", "预览微信账单测试", "生成微信账单测试", "导出诊断包", "管理阅读记录", "保存 Key", "测试连接", "检查后台与定时权限")) check(labels.contains(label)) { "Lost action $label" }
            onUi { field<ScrollView>("commonScroll").fullScroll(View.FOCUS_DOWN) }
            screenshot("common-maintenance")
            check(prefs.getString("receipt_title", "") == "我的阅读账单")
            check(prefs.getString("serial_number_custom", "") == "001108")
            check(prefs.getString("note_text", "") == "原有备注第一行\n保留第二行")
            check(prefs.getString("book_note_0", "") == "原有书籍备注")
            check(prefs.getInt("top_n", 0) == 3 && prefs.getInt("cover_collage_count", 0) == 37)

            clickTag("nav:settings")
            choose("wallpaperModeGroup", 1201)
            clickTag("action:refresh")
            val deadline = System.currentTimeMillis() + 45_000
            while (field<Boolean>("isBuildingLocal") && System.currentTimeMillis() < deadline) { Thread.sleep(100); waitForIdleSync() }
            check(!field<Boolean>("isBuildingLocal")) { "Local preview did not finish" }
            check(field<Bitmap?>("previewBitmap") != null) { "Local preview failed" }
            checkPage(View.GONE, View.GONE, View.VISIBLE)
            screenshot("preview")
            clickTag("nav:settings")
            onUi { field<EditText>("titleInput").setText("设置已修改，等待刷新") }
            check(field<Boolean>("previewDirty"))
            clickTag("nav:preview")
            screenshot("preview-stale")
            onUi { field<EditText>("titleInput").setText("我的阅读账单") }
            WallpaperFeatureChecks.run(targetContext, activity, artifacts, ::onUi, ::screenshot)
            ReceiptFeatureChecks.run(this, activity, artifacts, ::onUi, ::screenshot)
            SettingsOrderChecks.run(activity, ::onUi, ::screenshot)
            result.putString("result", "PASS: isolated settings retained; four types and sources; separate preview; stale state; scroll restoration; TopN30 and 30 notes; native statistics render; custom collage areas and pixel-identical default reset")
            result.putInt("screenshots", shots)
            File(artifacts, "result.txt").writeText(result.getString("result").orEmpty())
        } catch (error: Throwable) {
            resultCode = Activity.RESULT_CANCELED
            result.putString("failure", error.stackTraceToString())
            if (::artifacts.isInitialized) File(artifacts, "failure.txt").writeText(error.stackTraceToString())
            if (::artifacts.isInitialized) runCatching {
                uiAutomation.takeScreenshot()?.let { bitmap ->
                    File(artifacts, "failure-screen.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
                    bitmap.recycle()
                }
            }
        } finally {
            if (::activity.isInitialized) runCatching {
                onUi {
                    activity.window.decorView.findViewWithTag<View>("nav:settings")?.performClick()
                    field<ScrollView>("wallpaperScroll").scrollTo(0, 0)
                    activity.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON or WindowManager.LayoutParams.FLAG_DISMISS_KEYGUARD)
                    activity.finish()
                }
                targetContext.getSharedPreferences("wallpaper_settings", Context.MODE_PRIVATE).edit().commit()
                // The host restores the original sleep state after receiving the result;
                // sleeping here can freeze this process before finish() reaches ActivityManager on BOOX.
            }
        }
        finish(resultCode, result)
    }
}

package com.dmer.neoreaderrecords

import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.Spinner

internal object SettingsOrderChecks {
    fun run(activity: MainActivity, ui: (() -> Unit) -> Unit, shot: (String) -> Unit) {
        check(activity.packageName == "com.dmer.neoreaderrecords.ui108preview")
        @Suppress("UNCHECKED_CAST") fun <T> field(name: String) = MainActivity::class.java.getDeclaredField(name).apply { isAccessible = true }.get(activity) as T
        fun all(view: View): List<View> = listOf(view) + if (view is ViewGroup) (0 until view.childCount).flatMap { all(view.getChildAt(it)) } else emptyList()
        fun nav(key: String) = activity.window.decorView.findViewWithTag<View>("nav:$key").performClick()
        val source = field<RadioGroup>("sourceGroup")
        val mode = field<RadioGroup>("wallpaperModeGroup")
        val strategy = field<RadioGroup>("excerptSourceModeGroup")
        val original = listOf(source.checkedRadioButtonId, mode.checkedRadioButtonId, strategy.checkedRadioButtonId)
        try {
            ui {
                nav("common")
                field<RadioGroup>("booxDevicePresetGroup").check(1302)
                val common = field<ScrollView>("commonScroll").getChildAt(0) as ViewGroup
                check((0..2).map { common.getChildAt(it).tag } == listOf("section:设备与输出", "section:字体", "section:自动刷新"))
                val fonts = activity.window.decorView.findViewWithTag<View>("section:字体")
                check(all(fonts).contains(field<Spinner>("titleFontSpinner")))
                check(all(fonts).contains(field<Spinner>("bodyFontSpinner")))
                check(common.findViewWithTag<View>("section:微信读书") == null)
                field<ScrollView>("commonScroll").scrollTo(0, 0)
            }
            shot("common-priority")
            ui {
                nav("settings")
                source.check(1004); mode.check(1202); strategy.check(3222)
                check(activity.getSharedPreferences("wallpaper_settings", Context.MODE_PRIVATE).getString("excerpt_source_mode", "") == "PERSONAL_THEN_POPULAR")
                val section = activity.window.decorView.findViewWithTag<View>("section:微信读书")
                check(section.visibility == View.VISIBLE)
                source.check(1005); check(section.visibility == View.VISIBLE)
                source.check(1001); check(section.visibility == View.GONE)
                source.check(1004); check(strategy.checkedRadioButtonId == 3222)
                field<ScrollView>("wallpaperScroll").scrollTo(0, 0)
            }
            shot("weread-excerpt-policy")
        } finally {
            ui { source.check(original[0]); mode.check(original[1]); strategy.check(original[2]) }
        }
    }
}

package com.dmer.neoreaderrecords.ui

import android.graphics.Color
import android.graphics.Typeface
import android.widget.TextView

/** UI text only; does not change any saved wallpaper font or rendered wallpaper size. */
internal object InkTypography {
    const val DETAIL_SP = 14f
    val secondaryColor = Color.rgb(32, 32, 32)
    private val medium = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    fun bodySp(compact: Boolean) = if (compact) 18f else 20f
    fun apply(view: TextView, size: Float, secondary: Boolean = false, bold: Boolean = false) {
        view.textSize = size
        view.typeface = if (bold) Typeface.create(Typeface.DEFAULT, Typeface.BOLD) else medium
        view.setTextColor(if (secondary) secondaryColor else Color.BLACK)
        view.setHintTextColor(Color.rgb(80, 80, 80))
    }
}

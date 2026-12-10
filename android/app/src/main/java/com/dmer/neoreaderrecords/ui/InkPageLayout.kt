package com.dmer.neoreaderrecords.ui

import android.content.Context
import android.graphics.Color
import android.widget.LinearLayout
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat

/** Window-based spacing, independent of the selected wallpaper output resolution or device brand. */
internal class InkPageLayout(context: Context) : LinearLayout(context) {
    private var systemBars = Insets.NONE
    private var keyboardBottom = 0

    init {
        tag = "layout:page"
        orientation = VERTICAL
        setBackgroundColor(Color.WHITE)
        isFocusableInTouchMode = true
        ViewCompat.setOnApplyWindowInsetsListener(this) { _, insets ->
            systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            keyboardBottom = insets.getInsets(WindowInsetsCompat.Type.ime()).bottom
            updateSpacing(width)
            WindowInsetsCompat.CONSUMED
        }
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density + .5f).toInt()

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        // Request fresh system-bar bounds after attachment, including recreated phone windows.
        ViewCompat.requestApplyInsets(this)
    }

    private fun updateSpacing(measuredWidth: Int) {
        val density = resources.displayMetrics.density
        val availableWidth = (measuredWidth - systemBars.left - systemBars.right).coerceAtLeast(0)
        val widthDp = if (availableWidth > 0) (availableWidth / density).toInt() else resources.configuration.screenWidthDp
        val gutter = maxOf(when {
            widthDp < 360 -> dp(16)
            widthDp < 600 -> dp(20)
            widthDp < 840 -> dp(28)
            else -> dp(40)
        }, (availableWidth - dp(840)) / 2)
        val left = systemBars.left + gutter
        val top = systemBars.top + dp(12)
        val right = systemBars.right + gutter
        val bottom = maxOf(systemBars.bottom, keyboardBottom) + dp(12)
        if (paddingLeft != left || paddingTop != top || paddingRight != right || paddingBottom != bottom) {
            setPadding(left, top, right, bottom)
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        updateSpacing(MeasureSpec.getSize(widthMeasureSpec))
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }
}

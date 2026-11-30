package com.dmer.neoreaderrecords.ui

import android.app.AlertDialog
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView

/** Compact native controls with no animation or preview rendering in control callbacks. */
internal class InkSettingsLayout(private val context: Context, private val compact: Boolean) {
    var root: LinearLayout = column()
    private val bindings = mutableListOf<() -> Unit>()
    private val fontSize get() = InkTypography.bodySp(compact)

    fun dp(value: Int): Int = (value * context.resources.displayMetrics.density + .5f).toInt()

    private fun explain(title: String, message: CharSequence) {
        val dialog = AlertDialog.Builder(context).setTitle(title).setMessage(message).setPositiveButton("知道了", null).show()
        dialog.findViewById<TextView>(android.R.id.message)?.let { InkTypography.apply(it, 18f) }
    }

    fun column(): LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
    }

    fun page(content: LinearLayout): ScrollView = ScrollView(context).apply {
        isFillViewport = true
        isSmoothScrollingEnabled = false
        setBackgroundColor(Color.WHITE)
        // The page owns horizontal safe margins so tabs, content and actions align.
        content.setPadding(0, 0, 0, dp(16))
        addView(content)
    }

    fun border(selected: Boolean = false): GradientDrawable = GradientDrawable().apply {
        setColor(if (selected) Color.BLACK else Color.WHITE)
        setStroke(dp(1), if (selected) Color.BLACK else Color.LTGRAY)
        cornerRadius = dp(2).toFloat()
    }

    fun section(title: String, hint: String? = null): LinearLayout {
        val block = column()
        block.setPadding(0, dp(16), 0, 0)
        block.addView(View(context).apply { setBackgroundColor(Color.LTGRAY) }, LinearLayout.LayoutParams(-1, dp(1)))
        block.addView(TextView(context).apply {
            text = title
            InkTypography.apply(this, fontSize + 1f, bold = true)
            setPadding(0, dp(10), 0, dp(4))
        })
        root.addView(block)
        if (hint != null) {
            val previous = root
            root = block
            this.hint(hint)
            root = previous
        }
        return block
    }

    /** Full text remains present and accessible; long explanations open without crowding the settings list. */
    fun hint(value: String): TextView = TextView(context).apply {
        text = value
        InkTypography.apply(this, InkTypography.DETAIL_SP, secondary = true)
        maxLines = 2
        ellipsize = TextUtils.TruncateAt.END
        setPadding(0, dp(3), 0, dp(7))
        setOnClickListener {
            explain("完整说明", text)
        }
        root.addView(this)
    }

    private fun line(label: String): LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = dp(48)
        setPadding(0, dp(3), 0, dp(3))
        addView(TextView(context).apply {
            text = label
            InkTypography.apply(this, fontSize)
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8) }
        })
        root.addView(this)
    }

    fun toggle(label: String, target: CheckBox): LinearLayout {
        (target.parent as? ViewGroup)?.removeView(target)
        val row = column()
        target.apply {
            text = label
            InkTypography.apply(this, fontSize)
            buttonTintList = android.content.res.ColorStateList.valueOf(Color.BLACK)
            minimumHeight = dp(48)
            layoutParams = LinearLayout.LayoutParams(-1, -2)
        }
        row.addView(target)
        root.addView(row)
        return row
    }

    fun choices(label: String, options: List<Pair<Int, String>>, selected: () -> Int, onSelect: (Int) -> Unit, columns: Int = options.size): LinearLayout {
        val wrap = column()
        if (label.isNotBlank()) wrap.addView(TextView(context).apply {
            text = label
            InkTypography.apply(this, fontSize)
            setPadding(0, dp(5), 0, dp(4))
        })
        val buttons = mutableListOf<Pair<Int, Button>>()
        options.chunked(columns.coerceAtLeast(1)).forEach { chunk ->
            val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
            chunk.forEachIndexed { index, (id, description) ->
                val button = Button(context).apply {
                    text = description.substringBefore('\n')
                    tag = "choice:$id"
                    contentDescription = description.replace('\n', ' ')
                    InkTypography.apply(this, if (options.size >= 4) 16f else 17f)
                    isAllCaps = false
                    minWidth = 0
                    minimumWidth = 0
                    minHeight = dp(48)
                    minimumHeight = dp(48)
                    setPadding(dp(3), dp(6), dp(3), dp(6))
                    background = border()
                    setTextColor(Color.BLACK)
                    setOnClickListener { onSelect(id); refresh() }
                    setOnLongClickListener {
                        explain(label.ifBlank { "选项说明" }, description)
                        true
                    }
                }
                buttons += id to button
                row.addView(button, LinearLayout.LayoutParams(0, -1, 1f).apply { setMargins(if (index == 0) 0 else dp(6), dp(3), 0, dp(3)) })
            }
            wrap.addView(row)
        }
        bindings += {
            buttons.forEach { (id, button) ->
                val active = id == selected()
                if (button.isSelected != active) {
                    button.isSelected = active
                    button.background = border(active)
                    button.setTextColor(if (active) Color.WHITE else Color.BLACK)
                }
            }
        }
        root.addView(wrap)
        refresh()
        return wrap
    }

    fun choices(label: String, target: RadioGroup, options: List<Pair<Int, String>>, columns: Int = options.size): LinearLayout =
        choices(label, options, { target.checkedRadioButtonId }, { target.check(it) }, columns)

    fun inputRow(label: String, value: () -> String, onClick: () -> Unit): Pair<LinearLayout, TextView> {
        val row = line(label)
        val text = TextView(context).apply {
            this.text = value()
            InkTypography.apply(this, fontSize)
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            minimumHeight = dp(44)
            setPadding(dp(4), dp(6), 0, dp(6))
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
            setOnClickListener { onClick() }
        }
        row.addView(text)
        row.setOnClickListener { onClick() }
        bindings += { val next = value(); if (text.text.toString() != next) text.text = next }
        return row to text
    }

    fun edit(label: String, target: EditText, numeric: Boolean = false, maxDigits: Int? = null): LinearLayout {
        val row = line(label)
        val editor = EditText(context).apply {
            setText(target.text)
            val multiline = !numeric && (label.contains("备注") || label.contains("条码内容"))
            setSingleLine(!multiline)
            if (multiline) maxLines = 3
            inputType = if (numeric) InputType.TYPE_CLASS_NUMBER else InputType.TYPE_CLASS_TEXT or
                InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or (if (multiline) InputType.TYPE_TEXT_FLAG_MULTI_LINE else 0)
            InkTypography.apply(this, fontSize)
            if (maxDigits != null) filters = arrayOf(android.text.InputFilter.LengthFilter(maxDigits))
            imeOptions = if (multiline) EditorInfo.IME_ACTION_NONE else EditorInfo.IME_ACTION_DONE
            contentDescription = label
            layoutParams = LinearLayout.LayoutParams(0, -2, 1.3f)
        }
        var updating = false
        editor.watch { if (!updating && target.text.toString() != it) target.setText(it) }
        target.watch {
            if (editor.text.toString() != it) {
                updating = true
                editor.setText(it)
                updating = false
            }
        }
        row.addView(editor)
        return row
    }

    fun secret(label: String, target: EditText, masked: () -> String): LinearLayout = inputRow(label, masked) {
        val editor = EditText(context).apply {
            setText(target.text)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setSingleLine(true)
            InkTypography.apply(this, fontSize)
        }
        AlertDialog.Builder(context).setTitle(label).setView(editor).setNegativeButton("取消", null)
            .setPositiveButton("确定") { _, _ -> target.setText(editor.text); refresh() }.show()
    }.first

    fun number(label: String, target: EditText, min: Int, max: Int): LinearLayout {
        val row = line(label)
        fun current() = (target.text.toString().toIntOrNull() ?: min).coerceIn(min, max)
        fun numberText(value: Int) = String.format(java.util.Locale.ROOT, "%d", value)
        val controls = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        val editor = EditText(context).apply {
            setText(numberText(current()))
            contentDescription = label
            InkTypography.apply(this, fontSize)
            gravity = Gravity.CENTER
            inputType = InputType.TYPE_CLASS_NUMBER
            imeOptions = EditorInfo.IME_ACTION_DONE
            setSingleLine(true)
            minimumHeight = dp(48)
            setPadding(dp(4), dp(8), dp(4), dp(8))
        }
        fun commit() {
            val next = (editor.text.toString().toIntOrNull() ?: current()).coerceIn(min, max).toString()
            if (target.text.toString() != next) target.setText(next)
            if (editor.text.toString() != next) editor.setText(next)
        }
        editor.watch { raw -> raw.toIntOrNull()?.takeIf { it in min..max }?.let { if (target.text.toString() != raw) target.setText(raw) } }
        editor.setOnFocusChangeListener { _, focused -> if (!focused) commit() }
        editor.setOnEditorActionListener { _, action, _ -> if (action == EditorInfo.IME_ACTION_DONE) { commit(); editor.clearFocus(); true } else false }
        target.watch { if (editor.text.toString().toIntOrNull() != it.toIntOrNull()) editor.setText(it) }
        fun step(text: String, delta: Int) = Button(context).apply {
            this.text = text
            contentDescription = "${if (delta < 0) "减少" else "增加"}$label"
            InkTypography.apply(this, 20f)
            minWidth = 0
            minimumWidth = 0
            minHeight = dp(48)
            minimumHeight = dp(48)
            setPadding(0, 0, 0, 0)
            background = border()
            setTextColor(Color.BLACK)
            setOnClickListener {
                target.setText(numberText((current() + delta).coerceIn(min, max)))
                editor.setText(numberText(current()))
            }
        }
        controls.addView(step("−", -1), LinearLayout.LayoutParams(dp(48), -1))
        controls.addView(editor, LinearLayout.LayoutParams(dp(72), -2))
        controls.addView(step("＋", 1), LinearLayout.LayoutParams(dp(48), -1))
        row.addView(controls)
        return row
    }

    fun spinner(label: String, spinner: Spinner): LinearLayout {
        (spinner.parent as? ViewGroup)?.removeView(spinner)
        val row = line(label)
        spinner.minimumHeight = dp(44)
        spinner.contentDescription = label
        row.addView(spinner, LinearLayout.LayoutParams(0, -2, 1.3f))
        return row
    }

    fun refresh() { bindings.forEach { it() } }

    private fun EditText.watch(onChange: (String) -> Unit) = addTextChangedListener(object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = onChange(s?.toString().orEmpty())
        override fun afterTextChanged(s: Editable?) = Unit
    })
}

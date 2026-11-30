package com.dmer.neoreaderrecords.ui

import android.text.InputType
import android.view.View
import android.view.ViewGroup
import android.widget.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlertDialog

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [24, 33])
class InkSettingsLayoutTest {
    private val context get() = RuntimeEnvironment.getApplication()

    private fun View.descendants(): List<View> = listOf(this) + if (this is ViewGroup) (0 until childCount).flatMap { getChildAt(it).descendants() } else emptyList()

    @Test fun visibleToggleUsesOriginalControlAndPreservesListener() {
        val ui = InkSettingsLayout(context, false)
        val target = CheckBox(context).apply { isChecked = true }
        var changes = 0
        target.setOnCheckedChangeListener { _, _ -> changes++ }
        val row = ui.toggle("保留原开关", target)
        assertSame(target, row.getChildAt(0))
        target.performClick()
        assertFalse(target.isChecked)
        assertEquals(1, changes)
    }

    @Test fun selectionReflectsProgrammaticChangesWithoutFiringAnotherCallback() {
        val ui = InkSettingsLayout(context, true)
        val group = RadioGroup(context)
        listOf(21, 22).forEach { group.addView(RadioButton(context).apply { id = it }) }
        group.check(22)
        var changes = 0
        group.setOnCheckedChangeListener { _, _ -> changes++ }
        val choices = ui.choices("模板", group, listOf(21 to "甲\n完整说明", 22 to "乙"))
        val buttons = choices.descendants().filterIsInstance<Button>()
        assertTrue(buttons[1].isSelected)
        assertEquals(0, changes)
        group.check(21)
        val afterSelection = changes
        ui.refresh()
        assertTrue(buttons[0].isSelected)
        assertTrue(afterSelection > 0)
        assertEquals(afterSelection, changes)
        assertEquals("甲 完整说明", buttons[0].contentDescription)
    }

    @Test fun numberSupportsDirectEditingAndEnforcesBothStepBounds() {
        val ui = InkSettingsLayout(context, false)
        val original = EditText(context).apply { setText("20") }
        val row = ui.number("封面数量", original, 1, 60)
        val controls = row.descendants()
        val editor = controls.filterIsInstance<EditText>().single()
        editor.setText("37")
        assertEquals("37", original.text.toString())
        original.setText("60")
        controls.filterIsInstance<Button>().single { it.text == "＋" }.performClick()
        assertEquals("60", original.text.toString())
        original.setText("1")
        controls.filterIsInstance<Button>().single { it.text == "−" }.performClick()
        assertEquals("1", original.text.toString())
        editor.setText("999")
        assertEquals("1", original.text.toString())
    }

    @Test fun editingTextDoesNotChangeTheBackingValueUntilUserChangesIt() {
        val ui = InkSettingsLayout(context, false)
        val target = EditText(context).apply { setText("原有标题") }
        val row = ui.edit("标题", target)
        val editor = row.descendants().filterIsInstance<EditText>().single()
        assertEquals("原有标题", target.text.toString())
        editor.setText("新标题")
        assertEquals("新标题", target.text.toString())
        target.setText("恢复标题")
        assertEquals("恢复标题", editor.text.toString())
    }

    @Test fun longExplanationKeepsFullTextAndCanBeOpened() {
        val ui = InkSettingsLayout(context, true)
        val full = "完整说明".repeat(100)
        val text = ui.hint(full)
        assertEquals(full, text.text.toString())
        assertEquals(2, text.maxLines)
        text.performClick()
        assertEquals(full, ShadowAlertDialog.getLatestAlertDialog().findViewById<TextView>(android.R.id.message).text.toString())
    }

    @Test fun secretEditorUsesPasswordInputAndNeverPlacesSecretOnTheRow() {
        val ui = InkSettingsLayout(context, false)
        val target = EditText(context).apply { setText("sensitive-example") }
        val row = ui.secret("API Key", target) { "sens…ple" }
        assertFalse(row.descendants().filterIsInstance<TextView>().any { it.text.toString().contains("sensitive-example") })
        row.performClick()
        val editor = ShadowAlertDialog.getLatestAlertDialog().window!!.decorView.descendants().filterIsInstance<EditText>().single()
        assertEquals(InputType.TYPE_TEXT_VARIATION_PASSWORD, editor.inputType and InputType.TYPE_MASK_VARIATION)
    }
}

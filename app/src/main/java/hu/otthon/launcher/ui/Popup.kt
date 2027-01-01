package hu.otthon.launcher.ui

import android.app.Activity
import android.app.Dialog
import android.text.InputType
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import hu.otthon.launcher.core.Lang
import hu.otthon.launcher.base.Motion
import hu.otthon.launcher.R

/** Floating popups in the launcher's own style, on glass ([Glass.under]). */
object Popup {
    /** The dark over the screen behind a panel. */
    const val SHADE = 0x73000000

    private fun shell(act: Activity, title: String, widthDp: Float): Triple<Dialog, LinearLayout, FrameLayout> {
        val d = Dialog(act, android.R.style.Theme_Translucent_NoTitleBar)
        val root = FrameLayout(act)
        root.setBackgroundColor(SHADE)
        val panel = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(act.dp(16f), act.dp(16f), act.dp(16f), act.dp(14f))
        }
        panel.addView(act.label(title, 15f, C.TEXT, bold = true).apply {
            setPadding(act.dp(4f), 0, act.dp(4f), act.dp(10f))
        })
        Glass.under(panel, act)
        FocusGlide.install(panel)
        root.addView(panel, FrameLayout.LayoutParams(act.dp(widthDp), -2, Gravity.CENTER))
        d.setContentView(root)
        d.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        d.window?.setWindowAnimations(0)
        if (Motion.level != Motion.OFF) {
            val full = Motion.level == Motion.FULL
            panel.alpha = 0f
            if (full) {
                panel.scaleX = 0.95f
                panel.scaleY = 0.95f
            }
            d.setOnShowListener {
                panel.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(if (full) 180L else 120L)
                    .setInterpolator(DecelerateInterpolator(2f)).withLayer().start()
            }
        }
        return Triple(d, panel, root)
    }

    fun menu(act: Activity, title: String, items: List<String>, selected: Int = -1, onClose: (() -> Unit)? = null, onPick: (Int) -> Unit) {
        val (d, panel, _) = shell(act, title, 340f)
        if (onClose != null) d.setOnDismissListener { onClose() }
        val list = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
        var first: View? = null
        items.forEachIndexed { i, s ->
            val row = RowView(act, s, null, if (selected >= 0) i == selected else null)
            row.setOnClickListener { d.dismiss(); onPick(i) }
            list.addView(row, LinearLayout.LayoutParams(-1, -2).apply { if (i > 0) topMargin = act.dp(4f) })
            if (i == selected || first == null) first = row
        }
        val scroll = ColScroller(act).apply { addView(list) }
        val maxH = act.dp(360f)
        val wanted = items.size * act.dp(38f)
        panel.addView(scroll, LinearLayout.LayoutParams(-1, if (wanted > maxH) maxH else -2))
        d.show()
        first?.requestFocus()
    }

    /** What the three dots of a page's header hold, right under them. */
    fun more(act: Activity, items: List<Pair<String, () -> Unit>>) {
        val (d, panel, _) = shell(act, "More", 280f)
        panel.layoutParams = FrameLayout.LayoutParams(act.dp(280f), -2, Gravity.TOP or Gravity.END).apply {
            topMargin = act.dp(Edge.TOP + Edge.HEAD + 8f)
            rightMargin = act.dp(Edge.SIDE)
        }
        items.forEachIndexed { i, (name, run) ->
            val row = RowView(act, name)
            row.setOnClickListener { d.dismiss(); run() }
            panel.addView(row, LinearLayout.LayoutParams(-1, -2).apply { if (i > 0) topMargin = act.dp(4f) })
        }
        d.show()
        panel.getChildAt(1)?.requestFocus()
    }

    /** Something to read; OK or Back closes it, up and down move what does not fit. [log]: lines of a program. */
    fun read(act: Activity, title: String, text: String, log: Boolean = false) {
        val (d, panel, _) = shell(act, title, if (log) 800f else 560f)
        (panel.layoutParams as FrameLayout.LayoutParams).setMargins(0, act.dp(Edge.TOP), 0, act.dp(Edge.TOP))
        val words = act.label(text, if (log) 12f else 13f, C.TEXT2).apply {
            setPadding(act.dp(4f), 0, act.dp(4f), 0)
            setLineSpacing(0f, 1.2f)
            if (log) typeface = android.graphics.Typeface.MONOSPACE
        }
        val scroll = ColScroller(act).apply { isFocusable = false; addView(words) }
        panel.addView(scroll, LinearLayout.LayoutParams(-1, -2, 1f))
        d.setOnKeyListener { _, code, e ->
            val by = when (code) { KeyEvent.KEYCODE_DPAD_DOWN -> 90f; KeyEvent.KEYCODE_DPAD_UP -> -90f; else -> return@setOnKeyListener false }
            if (e.action == KeyEvent.ACTION_DOWN) scroll.smoothScrollBy(0, act.dp(by))
            true
        }
        val close = RowView(act, "Close")
        close.setOnClickListener { d.dismiss() }
        panel.addView(close, LinearLayout.LayoutParams(-1, -2).apply { topMargin = act.dp(12f) })
        d.show()
        close.requestFocus()
    }

    /**
     * A line of text. A password ([secret]: by default when the title says so) is shown as dots.
     * The keyboard goes away when the typing is done, and the panel moves up above it meanwhile.
     */
    fun text(act: Activity, title: String, initial: String, hint: String = "", secret: Boolean = title.equals("Password", true), onDone: (String) -> Unit) {
        val (d, panel, _) = shell(act, title, 460f)
        // the panel is pushed up above the keyboard, not covered by it
        d.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        val edit = EditText(act).apply {
            setText(initial)
            setSelection(initial.length)
            this.hint = Lang.tr(hint)
            setHintTextColor(0x66FFFFFF)
            setTextColor(C.TEXT)
            textSize = 13f
            inputType = if (secret) InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                else InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            imeOptions = EditorInfo.IME_ACTION_DONE
            setSingleLine(true)
            background = rounded(0x1FFFFFFF, act.dp(Look.R_SMALL).toFloat(), 1, C.BORDER)
            setPadding(act.dp(12f), act.dp(10f), act.dp(12f), act.dp(10f))
        }
        panel.addView(edit, LinearLayout.LayoutParams(-1, -2))
        val save = RowView(act, "Save")
        val cancel = RowView(act, "Cancel")
        save.setOnClickListener { Keyboard.hide(edit); d.dismiss(); onDone(if (secret) edit.text.toString() else edit.text.toString().trim()) }
        cancel.setOnClickListener { Keyboard.hide(edit); d.dismiss() }
        Keyboard.putAwayOnDone(edit) { save }
        panel.addView(save, LinearLayout.LayoutParams(-1, -2).apply { topMargin = act.dp(10f) })
        panel.addView(cancel, LinearLayout.LayoutParams(-1, -2).apply { topMargin = act.dp(4f) })
        d.show()
        edit.requestFocus()
    }
}

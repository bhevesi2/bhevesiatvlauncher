package hu.otthon.launcher.kids

import android.app.Activity
import android.app.Dialog
import android.view.Gravity
import android.view.KeyEvent
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import hu.otthon.launcher.ui.C
import hu.otthon.launcher.R
import hu.otthon.launcher.ui.Glass
import hu.otthon.launcher.ui.Popup
import hu.otthon.launcher.ui.dp
import hu.otthon.launcher.ui.label
import hu.otthon.launcher.ui.rounded

/**
 * Four digits (or [ask]'s count of them), chosen with the arrows (up and down change, left and right move) or the remote's
 * number buttons; OK on the last digit is done. Works with every remote, even without numbers.
 */
object PinPad {
    /** [open]: the digits stay readable, for a code that is shown elsewhere anyway. */
    fun ask(act: Activity, title: String, note: String?, closed: (() -> Unit)? = null, count: Int = 4, open: Boolean = false, done: (String) -> Unit) {
        val d = Dialog(act, android.R.style.Theme_Translucent_NoTitleBar)
        if (closed != null) d.setOnDismissListener { closed() }
        val root = FrameLayout(act).apply { setBackgroundColor(Popup.SHADE) }
        val panel = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(act.dp(26f), act.dp(20f), act.dp(26f), act.dp(20f))
        }
        panel.addView(act.label(title, 16f, C.TEXT, bold = true).apply { gravity = Gravity.CENTER })
        if (note != null) panel.addView(act.label(note, 12f, C.TEXT3).apply { setPadding(0, act.dp(4f), 0, 0); gravity = Gravity.CENTER })
        val digits = IntArray(count)
        var pos = 0
        val boxes = ArrayList<TextView>()
        val row = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        fun paint() {
            boxes.forEachIndexed { i, b ->
                b.text = if (i < pos && !open) "•" else if (i <= pos) digits[i].toString() else ""
                b.background = rounded(if (i == pos) C.FOCUS_FILL else 0x1FFFFFFF, act.dp(10f).toFloat(), 1, C.BORDER)
                b.setTextColor(if (i == pos) C.DARK else C.TEXT)
            }
        }
        repeat(count) { i ->
            val b = act.label("", 26f, C.TEXT, bold = true).apply { gravity = Gravity.CENTER }
            boxes.add(b)
            row.addView(b, LinearLayout.LayoutParams(act.dp(52f), act.dp(64f)).apply { if (i > 0) leftMargin = act.dp(10f) })
        }
        panel.addView(row, LinearLayout.LayoutParams(-2, -2).apply { topMargin = act.dp(16f) })
        panel.addView(act.label("▲▼ choose  ·  ◀▶ move  ·  OK", 12f, C.TEXT3).apply { gravity = Gravity.CENTER; setPadding(0, act.dp(12f), 0, 0) })
        Glass.under(panel, act)
        root.addView(panel, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
        d.setContentView(root)
        d.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        fun finish() {
            d.dismiss()
            done(digits.joinToString(""))
        }
        d.setOnKeyListener { _, code, e ->
            if (e.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener code != KeyEvent.KEYCODE_BACK
            when (code) {
                KeyEvent.KEYCODE_DPAD_UP -> digits[pos] = (digits[pos] + 1) % 10
                KeyEvent.KEYCODE_DPAD_DOWN -> digits[pos] = (digits[pos] + 9) % 10
                KeyEvent.KEYCODE_DPAD_LEFT -> if (pos > 0) pos--
                KeyEvent.KEYCODE_DPAD_RIGHT -> if (pos < count - 1) pos++
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER ->
                    if (pos < count - 1) pos++ else { finish(); return@setOnKeyListener true }
                in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> {
                    digits[pos] = code - KeyEvent.KEYCODE_0
                    if (pos < count - 1) pos++ else { finish(); return@setOnKeyListener true }
                }
                KeyEvent.KEYCODE_BACK -> { d.dismiss(); return@setOnKeyListener true }
                else -> return@setOnKeyListener false
            }
            paint()
            true
        }
        paint()
        d.show()
    }
}

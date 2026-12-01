package hu.otthon.launcher.kids

import android.animation.ValueAnimator
import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.os.SystemClock
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.LocalTime
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random
import hu.otthon.launcher.ui.C
import hu.otthon.launcher.R
import hu.otthon.launcher.ui.dp
import hu.otthon.launcher.ui.label
import hu.otthon.launcher.ui.rounded

/**
 * Four digits, chosen with the arrows (up and down change, left and right move) or the remote's
 * number buttons; OK on the last digit is done. Works with every remote, even without numbers.
 */
object PinPad {
    fun ask(act: Activity, title: String, note: String?, closed: (() -> Unit)? = null, done: (String) -> Unit) {
        val d = Dialog(act, android.R.style.Theme_Translucent_NoTitleBar)
        if (closed != null) d.setOnDismissListener { closed() }
        val root = FrameLayout(act).apply { setBackgroundColor(0xC0000000.toInt()) }
        val panel = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            background = rounded(0xF516171C.toInt(), act.dp(18f).toFloat(), 1, C.BORDER)
            setPadding(act.dp(26f), act.dp(20f), act.dp(26f), act.dp(20f))
        }
        panel.addView(act.label(title, 16f, C.TEXT, bold = true))
        if (note != null) panel.addView(act.label(note, 11f, C.TEXT3).apply { setPadding(0, act.dp(4f), 0, 0); gravity = Gravity.CENTER })
        val digits = IntArray(4)
        var pos = 0
        val boxes = ArrayList<TextView>()
        val row = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        fun paint() {
            boxes.forEachIndexed { i, b ->
                b.text = if (i < pos) "•" else if (i == pos) digits[i].toString() else ""
                b.background = rounded(if (i == pos) C.FOCUS_FILL else 0x1FFFFFFF, act.dp(10f).toFloat(), 1, C.BORDER)
                b.setTextColor(if (i == pos) C.DARK else C.TEXT)
            }
        }
        repeat(4) { i ->
            val b = act.label("", 26f, C.TEXT, bold = true).apply { gravity = Gravity.CENTER }
            boxes.add(b)
            row.addView(b, LinearLayout.LayoutParams(act.dp(52f), act.dp(64f)).apply { if (i > 0) leftMargin = act.dp(10f) })
        }
        panel.addView(row, LinearLayout.LayoutParams(-2, -2).apply { topMargin = act.dp(16f) })
        panel.addView(act.label("▲▼ choose  ·  ◀▶ move  ·  OK", 10f, C.TEXT3).apply { setPadding(0, act.dp(12f), 0, 0) })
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
                KeyEvent.KEYCODE_DPAD_RIGHT -> if (pos < 3) pos++
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER ->
                    if (pos < 3) pos++ else { finish(); return@setOnKeyListener true }
                in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> {
                    digits[pos] = code - KeyEvent.KEYCODE_0
                    if (pos < 3) pos++ else { finish(); return@setOnKeyListener true }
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

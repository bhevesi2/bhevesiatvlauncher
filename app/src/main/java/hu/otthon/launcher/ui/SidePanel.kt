package hu.otthon.launcher.ui

import android.app.Activity
import android.app.Dialog
import android.graphics.Paint
import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import hu.otthon.launcher.base.LowRam
import hu.otthon.launcher.base.Motion

/**
 * A panel of glass at the right edge, built like the ones of the Magnus apps: a head with a sign
 * on a lit plate, then steps to read or lines to choose from. [picture] is the background behind
 * it (see [Glass.behind]). Back closes it.
 */
class SidePanel(private val act: Activity, picture: View?) {
    private val dialog = Dialog(act, android.R.style.Theme_Translucent_NoTitleBar)
    private val panel = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
    private val list = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
    private val scroll = ColScroller(act).apply { addView(list) }
    private val sign = ImageView(act)
    private val title = act.label("", 17f, C.TEXT, bold = true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
    private val under = act.label("", 12f, C.TEXT2).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
    private var chosen: View? = null
    var onClose: () -> Unit = {}
    val showing get() = dialog.isShowing

    init {
        val radius = act.dp(18f).toFloat()
        val glass = GlassDrawable(panel, radius)
        panel.background = glass
        Glass.behind(glass, act, picture, null)
        if (LowRam.tier == LowRam.HIGH) panel.elevation = act.dp(18f).toFloat()
        val pad = act.dp(16f)
        panel.setPadding(pad, pad, pad, pad)
        val head = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        head.addView(plate(sign, true))
        val words = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
        words.addView(title)
        words.addView(under, LinearLayout.LayoutParams(-1, -2).apply { topMargin = act.dp(2f) })
        head.addView(words, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = act.dp(12f) })
        panel.addView(head, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = act.dp(12f) })
        panel.addView(scroll, LinearLayout.LayoutParams(-1, -2))
        FocusGlide.install(panel)
        val root = FrameLayout(act)
        root.setBackgroundColor(0x4D000000)
        root.addView(panel, FrameLayout.LayoutParams(act.dp(360f), -2, Gravity.END or Gravity.BOTTOM).apply {
            setMargins(0, act.dp(Edge.TOP), act.dp(Edge.SIDE), act.dp(Edge.TOP))
        })
        dialog.setContentView(root)
        dialog.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        dialog.window?.setWindowAnimations(0)
        dialog.setOnDismissListener { onClose() }
        // with nothing to choose from, up and down move what does not fit
        dialog.setOnKeyListener { _, code, e ->
            val by = when (code) { KeyEvent.KEYCODE_DPAD_DOWN -> 60f; KeyEvent.KEYCODE_DPAD_UP -> -60f; else -> 0f }
            if (by == 0f || panel.hasFocus()) return@setOnKeyListener false
            if (e.action == KeyEvent.ACTION_DOWN) scroll.smoothScrollBy(0, act.dp(by))
            true
        }
    }

    fun head(icon: Int, name: String, line: String) {
        sign.setImageResource(icon)
        title.text = name
        under.text = line
        under.visibility = if (line.isEmpty()) View.GONE else View.VISIBLE
    }

    fun clear() {
        list.removeAllViews()
        chosen = null
    }

    private fun plate(icon: ImageView, lit: Boolean): View = FrameLayout(act).apply {
        background = rounded(if (lit) Skin.now.accent else 0x1AFFFFFF, act.dp(9f).toFloat())
        icon.setColorFilter(if (lit) Skin.now.onAccent else Skin.now.accent)
        addView(icon, FrameLayout.LayoutParams(act.dp(20f), act.dp(20f), Gravity.CENTER))
        layoutParams = LinearLayout.LayoutParams(act.dp(36f), act.dp(36f))
    }

    private fun put(v: View, gap: Float) = list.addView(v, LinearLayout.LayoutParams(-1, -2).apply { if (list.childCount > 0) topMargin = act.dp(gap) })

    /** Some sentences. */
    fun note(text: String, color: Int = C.TEXT2) = put(act.label(text, 12.5f, color).apply { setLineSpacing(0f, 1.15f); setPadding(act.dp(4f), 0, act.dp(4f), 0) }, 10f)

    class Step(val icon: Int, val title: String, val text: String)

    /** One after the other, a line from plate to plate in [color]. */
    fun steps(all: List<Step>, color: Int) {
        val box = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(0x14FFFFFF, act.dp(12f).toFloat())
            setPadding(act.dp(12f), act.dp(12f), act.dp(12f), act.dp(12f))
        }
        all.forEachIndexed { i, s ->
            val last = i == all.lastIndex
            val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color; strokeWidth = act.dp(2f).toFloat(); strokeCap = Paint.Cap.ROUND }
            val row = object : LinearLayout(act) {
                override fun onDraw(c: android.graphics.Canvas) {
                    val x = act.dp(18f).toFloat()
                    if (!last) c.drawLine(x, act.dp(40f).toFloat(), x, height - act.dp(4f).toFloat(), line)
                }
            }
            row.setWillNotDraw(false)
            row.setPadding(0, 0, 0, if (last) 0 else act.dp(13f))
            row.addView(plate(ImageView(act).apply { setImageResource(s.icon) }, false))
            val words = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_VERTICAL; minimumHeight = act.dp(36f) }
            words.addView(act.label(s.title, 13f, C.TEXT, bold = true))
            words.addView(act.label(s.text, 12f, C.TEXT2), LinearLayout.LayoutParams(-1, -2).apply { topMargin = act.dp(2f) })
            row.addView(words, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = act.dp(12f) })
            box.addView(row, LinearLayout.LayoutParams(-1, -2))
        }
        put(box, 10f)
    }

    /** A line to choose; [on]: it is the one now. The panel closes first. */
    fun choice(icon: Int, name: String, line: String, on: Boolean = false, run: () -> Unit) {
        val r = act.dp(12f).toFloat()
        val picture = ImageView(act).apply { setImageResource(icon) }
        val back = plate(picture, on)
        val row = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isFocusable = true
            isClickable = true
            setPadding(act.dp(10f), act.dp(7f), act.dp(12f), act.dp(7f))
            background = rounded(0x14FFFFFF, r)
        }
        val words = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
        fun line(t: TextView) = t.apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
        val top = line(act.label(name, 13.5f, C.TEXT))
        val low = line(act.label(line, 12f, C.TEXT2))
        words.addView(top)
        if (line.isNotEmpty()) words.addView(low, LinearLayout.LayoutParams(-1, -2).apply { topMargin = act.dp(2f) })
        row.addView(back)
        row.addView(words, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = act.dp(12f) })
        FocusGlide.shape(row, r)
        row.setOnFocusChangeListener { v, f ->
            v.background = if (f) FocusGlide.fill(v, r) else rounded(0x14FFFFFF, r)
            top.setTextColor(if (f) C.DARK else C.TEXT)
            low.setTextColor(if (f) C.DARK2 else C.TEXT2)
            if (!on) {
                picture.setColorFilter(if (f) C.DARK else Skin.now.accent)
                back.background = rounded(if (f) 0x1F141413 else 0x1AFFFFFF, act.dp(9f).toFloat())
            }
        }
        row.setOnClickListener { close(); run() }
        put(row, if (chosen == null) 11f else 6f)
        if (on || chosen == null) chosen = row
    }

    fun show() {
        if (Motion.level != Motion.OFF) {
            panel.alpha = 0f
            panel.translationX = act.dp(40f).toFloat()
            dialog.setOnShowListener { panel.animate().alpha(1f).translationX(0f).setDuration(220).setInterpolator(DecelerateInterpolator(2f)).start() }
        }
        dialog.show()
        chosen?.requestFocus()
    }

    fun close() = dialog.dismiss()
}

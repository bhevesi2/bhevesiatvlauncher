package hu.otthon.launcher.lovelace

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.text.TextPaint
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import hu.otthon.launcher.ui.C
import hu.otthon.launcher.ui.FocusGlide
import hu.otthon.launcher.ui.IconView
import hu.otthon.launcher.ui.dp
import hu.otthon.launcher.ui.label
import hu.otthon.launcher.ui.rounded

/**
 * Anything on the dashboard that takes the cursor: its background lights up while it has focus,
 * and the text registered with [ink] turns dark on it. A card, a row, a chip, a button.
 */
open class FocusBox(ctx: Context, val radius: Float, private val bg: Int) : LinearLayout(ctx) {
    private val inks = ArrayList<Pair<TextView, Int>>()
    private val keepColor = HashSet<TextView>()

    init {
        background = if (bg != 0) rounded(bg, radius) else null
    }

    /** [level] 1: main text, 2: secondary, 3: faint. */
    fun <T : TextView> ink(t: T, level: Int): T {
        inks.add(Pair(t, level))
        return t
    }

    /** A view whose own colour (an icon in a state colour) stays when focused. */
    fun keep(t: TextView, keep: Boolean) {
        if (keep) keepColor.add(t) else keepColor.remove(t)
        paint()
    }

    fun clickable(onClick: () -> Unit, onLong: (() -> Unit)?) {
        isFocusable = true
        isClickable = true
        FocusGlide.shape(this, radius)
        setOnFocusChangeListener { _, _ -> paint() }
        setOnClickListener { onClick() }
        if (onLong != null) setOnLongClickListener { onLong(); true }
    }

    fun paint() {
        val f = isFocused
        background = if (f) FocusGlide.fill(this, radius) else if (bg != 0) rounded(bg, radius) else null
        for ((t, level) in inks) {
            if (t in keepColor) continue
            t.setTextColor(
                if (f) (if (level == 1) C.DARK else C.DARK2)
                else when (level) { 1 -> C.TEXT; 2 -> C.TEXT3; else -> 0x99FFFFFF.toInt() }
            )
        }
    }
}

/** An icon in a round, softly tinted badge, as on Home Assistant's tiles. */
class IconBubble(ctx: Context, sizeDp: Float) : android.widget.FrameLayout(ctx) {
    val icon = IconView(ctx, sizeDp * 0.36f)
    private val size = ctx.dp(sizeDp)

    init {
        addView(icon, LayoutParams(-1, -1))
        set("mdi:help-circle-outline", C.TEXT2, false)
    }

    fun set(name: String?, color: Int, active: Boolean) {
        icon.icon = name
        icon.setTextColor(if (active) color else C.TEXT2)
        background = rounded(if (active) (color and 0x00FFFFFF) or 0x38000000 else 0x14FFFFFF, size / 2f)
    }
}

/**
 * A bar to set something from 0 to 100 (brightness, volume, position): Left and Right move it,
 * OK steps it up; at either end the key goes on, so the cursor can still leave sideways. What
 * was set is sent a moment after the last press, once.
 */
class LoveSlider(ctx: Context, private var color: Int, private val step: Float, private val format: (Float) -> String,
                 private val onSet: (Float) -> Unit) : View(ctx) {
    var min = 0f
    var max = 100f
    private var value = 0f
    private var touched = 0L
    private val d = resources.displayMetrics.density
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val t = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        textSize = 10f * d * resources.configuration.fontScale
    }
    private val rect = RectF()
    private val send = Runnable { onSet(value) }
    var dead = false
        set(v) { field = v; invalidate() }

    init {
        isFocusable = true
        isClickable = true
        FocusGlide.shape(this, 8f * d)
        setOnFocusChangeListener { _, _ -> invalidate() }
        setOnClickListener { nudge(1) }
    }

    fun tint(c: Int) {
        color = c
        invalidate()
    }

    /** The value from Home Assistant; ignored for a moment after a press, so it does not jump back. */
    fun show(v: Float) {
        if (System.currentTimeMillis() - touched < 2500) return
        value = v.coerceIn(min, max)
        invalidate()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        val dir = when (keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> -1
            KeyEvent.KEYCODE_DPAD_RIGHT -> 1
            else -> 0
        }
        if (dir != 0 && !dead && nudge(dir)) return true
        return super.onKeyDown(keyCode, event)
    }

    private fun nudge(dir: Int): Boolean {
        val next = (Math.round((value - min) / step) + dir) * step + min
        val v = next.coerceIn(min, max)
        if (Math.abs(v - value) < step / 100f) return false
        value = v
        touched = System.currentTimeMillis()
        invalidate()
        removeCallbacks(send)
        postDelayed(send, 450)
        return true
    }

    override fun onDraw(c: Canvas) {
        val f = isFocused
        val r = 8f * d
        rect.set(0f, 0f, width.toFloat(), height.toFloat())
        p.color = if (f) C.FOCUS_FILL else 0x1AFFFFFF
        if (!(f && FocusGlide.covers(this))) c.drawRoundRect(rect, r, r, p)
        val frac = if (max > min) (value - min) / (max - min) else 0f
        if (!dead && frac > 0f) {
            p.color = if (f) (color and 0x00FFFFFF) or 0xCC000000.toInt() else (color and 0x00FFFFFF) or 0x99000000.toInt()
            c.save()
            c.clipRect(0f, 0f, width * frac, height.toFloat())
            c.drawRoundRect(rect, r, r, p)
            c.restore()
        }
        t.color = if (f) C.DARK else C.TEXT
        val label = if (dead) "–" else format(value)
        val y = height / 2f - (t.ascent() + t.descent()) / 2f
        c.drawText(label, 10f * d, y, t)
        if (f) {
            val hint = "◀ ▶"
            t.color = C.DARK2
            c.drawText(hint, width - 10f * d - t.measureText(hint), y, t)
        }
    }
}

/** A small curve of a number's last hours (the trend graph, the sensor card). */
class Sparkline(ctx: Context) : View(ctx) {
    private var values = FloatArray(0)
    var color = 0xFF03A9F4.toInt()
        set(v) { field = v; invalidate() }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.8f * resources.displayMetrics.density
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private val area = Path()

    /** Points in time order; drawn as buckets across the width. */
    fun set(points: List<Pair<Long, Float>>, start: Long, end: Long) {
        val n = 48
        if (points.isEmpty() || end <= start) {
            values = FloatArray(0)
            invalidate()
            return
        }
        val out = FloatArray(n) { Float.NaN }
        var k = 0
        var last = Float.NaN
        for (b in 0 until n) {
            val until = start + (end - start) * (b + 1) / n
            var sum = 0.0
            var cnt = 0
            while (k < points.size && points[k].first <= until) {
                if (points[k].first >= start) {
                    sum += points[k].second
                    cnt++
                } else last = points[k].second
                k++
            }
            if (cnt > 0) last = (sum / cnt).toFloat()
            out[b] = last
        }
        values = out
        invalidate()
    }

    override fun onDraw(c: Canvas) {
        val v = values.filter { !it.isNaN() }
        if (v.size < 2) return
        val lo = v.minOrNull() ?: return
        val hi = v.maxOrNull() ?: return
        val span = if (hi - lo < 1e-6f) 1f else hi - lo
        val w = width.toFloat()
        val h = height.toFloat()
        val pad = line.strokeWidth
        path.reset()
        area.reset()
        var started = false
        var firstX = 0f
        var lastX = 0f
        for (i in values.indices) {
            val x0 = values[i]
            if (x0.isNaN()) continue
            val x = w * i / (values.size - 1)
            val y = pad + (h - 2 * pad) * (1f - (x0 - lo) / span)
            if (!started) {
                path.moveTo(x, y)
                area.moveTo(x, h)
                area.lineTo(x, y)
                firstX = x
                started = true
            } else {
                path.lineTo(x, y)
                area.lineTo(x, y)
            }
            lastX = x
        }
        area.lineTo(lastX, h)
        area.lineTo(firstX, h)
        area.close()
        fill.color = (color and 0x00FFFFFF) or 0x30000000
        c.drawPath(area, fill)
        line.color = color
        c.drawPath(path, line)
    }
}

/** A level between two ends (bar gauge, the gauge card's arc when [arc]). */
class LevelView(ctx: Context, private val arc: Boolean) : View(ctx) {
    var fraction = 0f
        set(v) { field = v.coerceIn(0f, 1f); invalidate() }
    var color = 0xFF03A9F4.toInt()
        set(v) { field = v; invalidate() }
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val oval = RectF()

    override fun onDraw(c: Canvas) {
        val d = resources.displayMetrics.density
        if (!arc) {
            val r = height / 2f
            p.style = Paint.Style.FILL
            p.color = 0x22FFFFFF
            c.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), r, r, p)
            p.color = color
            if (fraction > 0f) c.drawRoundRect(0f, 0f, Math.max(height.toFloat(), width * fraction), height.toFloat(), r, r, p)
            return
        }
        val stroke = 9f * d
        p.style = Paint.Style.STROKE
        p.strokeWidth = stroke
        p.strokeCap = Paint.Cap.ROUND
        val size = Math.min(width.toFloat(), height * 2f) - stroke
        val left = (width - size) / 2f
        oval.set(left, stroke / 2f, left + size, stroke / 2f + size)
        p.color = 0x22FFFFFF
        c.drawArc(oval, 180f, 180f, false, p)
        p.color = color
        if (fraction > 0f) c.drawArc(oval, 180f, 180f * fraction, false, p)
    }
}

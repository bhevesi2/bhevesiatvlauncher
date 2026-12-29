package hu.otthon.launcher.media

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.View

/** A turning arc: the film is loading. */
class Spinner(ctx: Context) : View(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val r = android.graphics.RectF()
    override fun onDraw(c: Canvas) {
        val w = width.toFloat()
        p.strokeWidth = w * 0.09f
        val inset = p.strokeWidth
        r.set(inset, inset, w - inset, height - inset)
        p.color = 0x33FFFFFF
        c.drawArc(r, 0f, 360f, false, p)
        val t = android.os.SystemClock.uptimeMillis()
        p.color = 0xFFFAC775.toInt()
        c.drawArc(r, (t % 1000) * 0.36f, 90f + 60f * Math.sin(t / 400.0).toFloat(), false, p)
        if (isShown) postInvalidateOnAnimation()
    }
}

/** The thin line under the film: what is played, what is loaded. */
class ProgressLine(ctx: Context) : View(ctx) {
    private var played = 0f
    private var loaded = 0f
    /** Where the chapters begin, as parts of the film. */
    var marks: List<Float> = emptyList()
        set(v) { field = v; invalidate() }
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    fun set(played: Float, loaded: Float) { this.played = played.coerceIn(0f, 1f); this.loaded = loaded.coerceIn(0f, 1f); invalidate() }
    override fun onDraw(c: Canvas) {
        val r = height / 2f
        p.color = 0x33FFFFFF
        c.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), r, r, p)
        p.color = 0x55FFFFFF
        c.drawRoundRect(0f, 0f, width * loaded, height.toFloat(), r, r, p)
        p.color = 0xFFFAC775.toInt()
        c.drawRoundRect(0f, 0f, width * played, height.toFloat(), r, r, p)
        // a gap in the line at each chapter
        val gap = height * 0.2f
        p.color = 0xE6000000.toInt()
        for (m in marks) if (m > 0.002f && m < 0.998f) c.drawRect(width * m - gap, 0f, width * m + gap, height.toFloat(), p)
        p.color = 0xFFFAC775.toInt()
        c.drawCircle((width * played).coerceAtLeast(r), r, r * 1.6f, p)
    }
}

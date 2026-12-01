package hu.otthon.launcher.home

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.View
import java.time.ZonedDateTime
import kotlin.math.cos
import kotlin.math.sin
import hu.otthon.launcher.ui.C
import hu.otthon.launcher.base.Guard

/**
 * The home screen's analog clock: a thin ring, the hour marks and two hands, in the same light
 * weight as the digital one. Drawn once a minute.
 */
class AnalogClock(ctx: Context) : View(ctx) {
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = 0x59FFFFFF }
    private val mark = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND; color = 0xB3FFFFFF.toInt() }
    private val hand = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND; color = C.TEXT }
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = C.TEXT }
    private var hour = 10
    private var minute = 10

    fun set(now: ZonedDateTime) {
        if (now.hour == hour && now.minute == minute) return
        hour = now.hour
        minute = now.minute
        contentDescription = "%d:%02d".format(hour, minute)
        invalidate()
    }

    // a background or a clock that cannot be drawn steps aside; the screen goes on without it
    override fun onDraw(c: Canvas) {
        if (!Guard.draw("AnalogClock", c) { drawUnguarded(c) }) post { visibility = GONE }
    }

    private fun drawUnguarded(c: Canvas) {
        val r = minOf(width, height) / 2f
        val cx = width / 2f
        val cy = height / 2f
        val shadow = 0x66000000
        ring.strokeWidth = r * 0.035f
        ring.setShadowLayer(r * 0.06f, 0f, r * 0.02f, shadow)
        c.drawCircle(cx, cy, r * 0.94f, ring)
        for (i in 0 until 12) {
            val a = Math.toRadians(i * 30.0)
            val big = i % 3 == 0
            mark.strokeWidth = r * (if (big) 0.07f else 0.04f)
            val r1 = r * (if (big) 0.68f else 0.74f)
            val r2 = r * 0.82f
            c.drawLine(cx + (sin(a) * r1).toFloat(), cy - (cos(a) * r1).toFloat(), cx + (sin(a) * r2).toFloat(), cy - (cos(a) * r2).toFloat(), mark)
        }
        hand.setShadowLayer(r * 0.06f, 0f, r * 0.03f, shadow)
        fun hand(turns: Double, len: Float, w: Float) {
            val a = turns * 2 * Math.PI
            hand.strokeWidth = r * w
            c.drawLine(cx - (sin(a) * r * 0.1f).toFloat(), cy + (cos(a) * r * 0.1f).toFloat(), cx + (sin(a) * r * len).toFloat(), cy - (cos(a) * r * len).toFloat(), hand)
        }
        hand(((hour % 12) + minute / 60.0) / 12.0, 0.48f, 0.085f)
        hand(minute / 60.0, 0.7f, 0.055f)
        c.drawCircle(cx, cy, r * 0.065f, dot)
    }
}

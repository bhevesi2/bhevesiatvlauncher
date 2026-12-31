package hu.otthon.launcher.music

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.view.View
import hu.otthon.launcher.base.Bg
import hu.otthon.launcher.base.LowRam
import hu.otthon.launcher.core.Lang
import hu.otthon.launcher.core.Levels
import hu.otthon.launcher.core.Needle
import hu.otthon.launcher.ui.dp
import java.util.Random
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Two level meters in the place of the cover, the same as in the Magnus apps: brushed aluminium,
 * printed cards lit from behind, glass. All that stands still is painted once, in the background,
 * into pictures; after that only the two needles are drawn, and only while they move.
 *
 * The high tier draws them with every picture of the screen, the medium one with every second. The
 * low tier with every third, keeps one picture instead of two and has no shadow under the needles.
 */
internal class MetersView(ctx: Context) : View(ctx) {
    /** How loud the track is; null: not known. */
    private var course: Levels? = null
    /** Null: nothing plays. */
    private var second: (() -> Double)? = null
    private var unknown = false

    private val plain = LowRam.lite
    /** Milliseconds to wait before the next movement; it then comes with the screen's next picture (60, 30 or 20 a second). */
    private val pause = when { plain -> 42L; LowRam.on -> 26L; else -> 10L }
    private val needles = arrayOf(Needle(), Needle())
    private val drawn = floatArrayOf(-1f, -1f)
    private var under: Bitmap? = null
    private var over: Bitmap? = null
    private var painting = 0
    private var bench: Bench? = null
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private var turning = false
    private var last = 0L

    /** [second]: where the music is now, null while it stands; [unknown]: say that the level is not known. */
    fun set(course: Levels?, second: (() -> Double)?, unknown: Boolean) {
        if (unknown != this.unknown) invalidate()
        this.course = course
        this.second = second
        this.unknown = unknown
        turn()
    }

    private val step = Runnable { move() }

    /** The needles go on moving, if they have a reason to and somebody can see them. */
    private fun turn() {
        if (turning || !isShown || !isAttachedToWindow || !moves()) return
        turning = true
        last = 0L
        postOnAnimationDelayed(step, pause)
    }

    private fun moves() = course != null && second != null || needles.any { !it.rests }

    private fun move() {
        if (!isShown || !isAttachedToWindow || !moves()) {
            turning = false
            return
        }
        val now = System.nanoTime()
        val passed = if (last == 0L) 0f else (now - last) / 1e9f
        last = now
        val c = course
        val at = second?.invoke()
        for ((side, n) in needles.withIndex()) n.move(if (c != null && at != null) Levels.deflection(c.at(at, side)) else 0f, passed)
        // the tip has moved by a good part of a pixel
        if (needles.indices.any { abs(needles[it].at - drawn[it]) * width > 0.4f }) invalidate()
        postOnAnimationDelayed(step, pause)
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        if (isVisible) turn()
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        removeCallbacks(step)
        turning = false
    }

    // half transparent (see NowPage) without a picture of its own for that with every movement
    override fun hasOverlappingRendering() = false

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        val size = min(w, h)
        if (size <= 0) return
        val mine = ++painting
        val made = Bench(size.toFloat())
        Bg.run({
            val a = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val b = if (plain) a else Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            made.under(Canvas(a))
            made.over(Canvas(b))
            a to b
        }) { r ->
            if (r == null || mine != painting) return@run
            under = r.first
            over = r.second.takeIf { !plain }
            bench = made
            invalidate()
        }
    }

    override fun onDraw(c: Canvas) {
        val b = bench ?: return
        c.drawBitmap(under ?: return, 0f, 0f, paint)
        for ((side, n) in needles.withIndex()) {
            b.needle(c, side, n.at, plain)
            drawn[side] = n.at
        }
        over?.let { c.drawBitmap(it, 0f, 0f, paint) }
        if (unknown) say(c)
    }

    private val words = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = ctx.dp(14f).toFloat(); textAlign = Paint.Align.CENTER }

    private fun say(c: Canvas) {
        val text = Lang.tr("The level of this music is not known.")
        words.textSize = context.dp(14f).toFloat()
        val room = width * 0.86f
        val wide = words.measureText(text)
        if (wide > room) words.textSize *= room / wide
        val half = min(wide, room) / 2 + context.dp(11f)
        val high = context.dp(16f)
        words.color = 0xE6101113.toInt()
        c.drawRoundRect(width / 2f - half, height / 2f - high, width / 2f + half, height / 2f + high, context.dp(8f).toFloat(), context.dp(8f).toFloat(), words)
        words.color = 0xFFF3F1EC.toInt()
        c.drawText(text, width / 2f, height / 2f - (words.ascent() + words.descent()) / 2, words)
    }
}

/** Two meters in a plate of brushed aluminium, [s] pixels wide and high; every size goes by the plate. */
private class Bench(private val s: Float) {
    private companion object {
        const val PRINT = 0xFF221A10.toInt()
        const val HOT = 0xFFB92A1A.toInt()
        const val WHITE = -1
        const val BLACK = 0xFF000000.toInt()
        /** How far the scale reaches to each side, radians. */
        const val LEAN = 0.82f
        const val DEGREES = 57.29578f
        val MARKS = intArrayOf(-20, -10, -7, -5, -3, -2, -1, 0, 1, 2, 3)
    }

    private val u = s / 400f
    private val faces = Array(2) { RectF(22 * u, (22 + it * 192) * u, 378 * u, (186 + it * 192) * u) }
    /** From the axle to the line of the scale. */
    private val far = 176 * u
    private val font = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    // the pictures are painted on another thread than the needles: each has its paint
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val blade = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shape = Path()

    private fun axleX(f: RectF) = f.centerX()
    private fun axleY(f: RectF) = f.top + 50 * u + far
    private fun angle(part: Float) = -LEAN + 2 * LEAN * part
    private fun spotX(f: RectF, q: Float, part: Float) = axleX(f) + q * sin(angle(part))
    private fun spotY(f: RectF, q: Float, part: Float) = axleY(f) - q * cos(angle(part))
    private fun Int.at(alpha: Float) = (this and 0xFFFFFF) or ((alpha.coerceIn(0f, 1f) * 255).roundToInt() shl 24)

    private fun fill(color: Int): Paint = p.apply { reset(); isAntiAlias = true; this.color = color }
    private fun fill(shader: Shader): Paint = fill(BLACK).apply { this.shader = shader }
    private fun stroke(color: Int, wide: Float): Paint = fill(color).apply { style = Paint.Style.STROKE; strokeWidth = wide }
    private fun down(from: Float, to: Float, vararg colors: Int) = LinearGradient(0f, from, 0f, to, colors, null, Shader.TileMode.CLAMP)

    private fun slab(c: Canvas, paint: Paint, f: RectF, out: Float, round: Float) {
        val o = out * u
        c.drawRoundRect(f.left - o, f.top - o, f.right + o, f.bottom + o, round * u, round * u, paint)
    }

    private inline fun inside(c: Canvas, f: RectF, draw: () -> Unit) {
        c.save()
        c.clipPath(Path().apply { addRoundRect(f, 5 * u, 5 * u, Path.Direction.CW) })
        draw()
        c.restore()
    }

    /** What lies under the needles. */
    fun under(c: Canvas) {
        plate(c)
        for ((i, f) in faces.withIndex()) {
            // the opening in the metal: dark where its upper edge throws a shadow, a bright line where the lower one catches the light
            slab(c, fill(down(f.top - 8 * u, f.bottom + 8 * u, 0xFF6E6B66.toInt(), WHITE)), f, 7.6f, 11f)
            slab(c, fill(down(f.top - 7 * u, f.bottom + 7 * u, 0xFF060606.toInt(), 0xFF1C1B1A.toInt(), 0xFF34322F.toInt())), f, 6.6f, 10f)
            slab(c, fill(down(f.top, f.bottom, 0xFF3A3835.toInt(), 0xFF161514.toInt())), f, 3.2f, 7.5f)
            slab(c, fill(0xFF050505.toInt()), f, 1.2f, 5.8f)
            inside(c, f) {
                paper(c, f, i)
                dial(c, f, i)
            }
        }
    }

    private fun plate(c: Canvas) {
        c.drawRect(0f, 0f, s, s, fill(LinearGradient(0f, 0f, s, s * 1.15f,
            intArrayOf(0xFFDAD8D3.toInt(), 0xFFF2F1ED.toInt(), 0xFFC3C0BA.toInt(), 0xFFE6E4DF.toInt(), 0xFFAEABA5.toInt()), floatArrayOf(0f, 0.22f, 0.48f, 0.74f, 1f), Shader.TileMode.CLAMP)))
        // the brush went from side to side: lines of any length, none like the next one
        val dice = Random(7)
        val fine = max(1f, 0.45f * u)
        stroke(WHITE, fine)
        var y = 0f
        while (y < s) {
            repeat(3) {
                val x = (dice.nextFloat() * 1.3f - 0.3f) * s
                val a = dice.nextFloat()
                p.color = (if (dice.nextBoolean()) WHITE else BLACK).at(0.012f + 0.085f * a * a)
                c.drawLine(x, y, x + (0.15f + dice.nextFloat()) * s, y, p)
            }
            y += fine
        }
        c.drawRect(0f, 0f, s, 2.2f * u, fill(down(0f, 2.2f * u, WHITE.at(0.75f), WHITE.at(0f))))
        c.drawRect(0f, s - 2.6f * u, s, s, fill(down(s - 2.6f * u, s, BLACK.at(0f), BLACK.at(0.45f))))
        for (n in 0..3) screw(c, (if (n % 2 == 0) 8.5f else 391.5f) * u, (if (n < 2) 8.5f else 391.5f) * u, 4.6f * u, 24f + n * 67)
    }

    /** A countersunk screw with a cross. */
    private fun screw(c: Canvas, x: Float, y: Float, r: Float, turn: Float) {
        c.drawCircle(x, y, r * 1.25f, fill(down(y - r * 1.25f, y + r * 1.25f, 0xFF55524D.toInt(), 0xFFFDFCFA.toInt())))
        c.drawCircle(x, y, r * 1.08f, fill(0xFF3B3935.toInt()))
        c.drawCircle(x, y, r, fill(RadialGradient(x - r * 0.35f, y - r * 0.45f, r * 1.6f, intArrayOf(0xFFF7F5F1.toInt(), 0xFFBBB7B0.toInt(), 0xFF7C7871.toInt()), floatArrayOf(0f, 0.6f, 1f), Shader.TileMode.CLAMP)))
        for (a in floatArrayOf(turn, turn + 90)) {
            c.save()
            c.rotate(a, x, y)
            c.drawLine(x - r * 0.62f, y + r * 0.13f, x + r * 0.62f, y + r * 0.13f, stroke(WHITE.at(0.7f), r * 0.26f))
            c.drawLine(x - r * 0.62f, y, x + r * 0.62f, y, stroke(0xFF24221F.toInt(), r * 0.24f))
            c.restore()
        }
    }

    /** Printed card, lit by two small lamps behind the lower edge. */
    private fun paper(c: Canvas, f: RectF, side: Int) {
        c.drawRect(f, fill(0xFFE9BE74.toInt()))
        fun glow(x: Float, y: Float, r: Float, a: Float) {
            val at = FloatArray(9) { it / 8f }
            val colors = IntArray(9) { val q = at[it]; 0xFFFFF4D6.toInt().at(a * (1 - q) * (1 - q) * (1 + 2 * q)) }
            c.drawRect(f, fill(RadialGradient(f.left + f.width() * x, f.top + f.height() * y, f.width() * r, colors, at, Shader.TileMode.CLAMP)))
        }
        glow(0.5f, 0.62f, 0.60f, 1f)
        glow(0.22f, 0.98f, 0.34f, 0.55f)
        glow(0.78f, 0.98f, 0.34f, 0.55f)
        glow(0.5f, 0.35f, 0.5f, 0.35f)
        val dice = Random(31L + side)
        val dot = max(1f, 0.5f * u)
        fill(WHITE)
        repeat(5200) {
            p.color = (if (dice.nextInt(3) == 0) WHITE else 0xFF5A3A10.toInt()).at(0.02f + 0.05f * dice.nextFloat())
            val x = f.left + dice.nextFloat() * f.width()
            val y = f.top + dice.nextFloat() * f.height()
            c.drawRect(x, y, x + dot * (1 + dice.nextInt(3)), y + dot, p)
        }
    }

    private fun dial(c: Canvas, f: RectF, side: Int) {
        fun arc(q: Float, from: Float, to: Float, color: Int, wide: Float) =
            c.drawArc(axleX(f) - q, axleY(f) - q, axleX(f) + q, axleY(f) + q, angle(from) * DEGREES - 90f, 2 * LEAN * (to - from) * DEGREES, false, stroke(color, wide))
        fun tick(part: Float, from: Float, to: Float, color: Int, wide: Float) =
            c.drawLine(spotX(f, far + from * u, part), spotY(f, far + from * u, part), spotX(f, far + to * u, part), spotY(f, far + to * u, part), stroke(color, wide * u))
        fun word(text: String, x: Float, y: Float, size: Float, color: Int, turn: Float = 0f, wide: Float = 0f) {
            fill(color).apply { typeface = font; textSize = size; textAlign = Paint.Align.CENTER; letterSpacing = wide; isFakeBoldText = true }
            c.save()
            c.rotate(turn, x, y)
            c.drawText(text, x, y - (p.ascent() + p.descent()) / 2, p)
            c.restore()
        }
        fun round(text: String, q: Float, part: Float, size: Float, color: Int, lean: Float = 0f) = word(text, spotX(f, q, part), spotY(f, q, part), size, color, angle(part) * DEGREES * lean)
        val zero = Levels.deflectionOfVu(0f)
        // above the line the volume units, below it the same in hundredths of the voltage
        arc(far, 0f, zero, PRINT, 1.3f * u)
        arc(far + 2.9f * u, zero, 1f, HOT, 7.2f * u)
        for (vu in MARKS) {
            val part = Levels.deflectionOfVu(vu.toFloat())
            val color = if (vu > 0) HOT else PRINT
            tick(part, -0.6f, if (vu > 0) 12.5f else 11f, color, if (vu == 0) 2f else 1.5f)
            round("${abs(vu)}", far + 20 * u, part, 13.5f * u, color, 0.55f)
        }
        for (vu in floatArrayOf(-15f, -8.5f, -6f, -4f, -2.5f, -1.5f, -0.5f)) tick(Levels.deflectionOfVu(vu), 0f, 6f, PRINT, 0.9f)
        for (vu in floatArrayOf(0.5f, 1.5f, 2.5f)) tick(Levels.deflectionOfVu(vu), 6f, 9.5f, HOT, 1f)
        arc(far - 7 * u, 0f, zero, PRINT.at(0.75f), 0.8f * u)
        for (n in 0..20) {
            val part = zero * n / 20
            val big = n % 4 == 0
            tick(part, -7f, if (big) -13f else -10f, PRINT.at(0.75f), if (big) 1.1f else 0.7f)
            if (big) round("${n * 5}", far - 19 * u, part, 7.4f * u, PRINT.at(0.8f), 0.55f)
        }
        round("%", far - 19 * u, zero + 0.055f, 7.4f * u, PRINT.at(0.8f))
        round("−", far + 5 * u, -0.05f, 17 * u, PRINT)
        round("+", far + 6 * u, 1.055f, 17 * u, HOT)
        word("VU", f.centerX(), f.top + 101 * u, 25 * u, PRINT)
        word(if (side == 0) "LEFT" else "RIGHT", f.left + 27 * u, f.bottom - 14 * u, 8.6f * u, PRINT.at(0.8f), wide = 0.12f)
        if (side == 0) word("MAGNUS", f.right - 32 * u, f.bottom - 14 * u, 8.6f * u, PRINT.at(0.8f), wide = 0.16f)
    }

    /**
     * Thin at the tip, a little thicker at the axle; its shadow falls on the card a few millimetres
     * behind it. [plain]: no shadow, and it begins at the edge of the works' cap, as nothing is
     * drawn over it.
     */
    fun needle(c: Canvas, side: Int, part: Float, plain: Boolean) {
        val f = faces[side]
        val a = angle(part)
        val begin = if (plain) 50 * u * cos(a) + sqrt(46 * u * 46 * u - 50 * u * sin(a) * 50 * u * sin(a)) else 40 * u
        val end = far + 9 * u
        // the needle stands upright on its axle and is turned with the canvas
        c.save()
        c.clipRect(f)
        fun put(x: Float, y: Float, grow: Float, color: Int) {
            c.save()
            c.translate(axleX(f) + x, axleY(f) + y)
            c.rotate(a * DEGREES)
            shape.rewind()
            shape.moveTo(-(1.25f + grow) * u, -begin)
            shape.lineTo(-(0.5f + grow) * u, -end)
            shape.lineTo((0.5f + grow) * u, -end)
            shape.lineTo((1.25f + grow) * u, -begin)
            shape.close()
            blade.color = color
            c.drawPath(shape, blade)
            c.restore()
        }
        if (!plain) for (k in 0..3) put(3.4f * u, 4.6f * u, k * 0.55f, 0xFF3A2408.toInt().at(0.085f))
        put(0f, 0f, 0f, 0xFF120E0A.toInt())
        c.restore()
    }

    /** What lies over the needles: the cap of the works, the shadow of the frame, the glass. */
    fun over(c: Canvas) {
        for ((i, f) in faces.withIndex()) inside(c, f) {
            val x = f.centerX()
            val y = f.bottom + 12 * u
            val r = 46 * u
            for (k in 1..7) c.drawCircle(x + 1.5f * u, y + 1.5f * u, r + k * 1.1f * u, fill(BLACK.at(0.05f)))
            c.drawCircle(x, y, r, fill(down(y - r, y - r + 9 * u, 0xFF6A6660.toInt(), 0xFF1B1A18.toInt())))
            c.drawCircle(x, y, r - 1.3f * u, fill(RadialGradient(x - r * 0.3f, y - r * 0.75f, r * 1.2f, intArrayOf(0xFF393733.toInt(), 0xFF211F1D.toInt(), 0xFF131211.toInt()), floatArrayOf(0f, 0.7f, 1f), Shader.TileMode.CLAMP)))
            screw(c, x, f.bottom - 13 * u, 5.4f * u, if (i == 0) 38f else 71f)
            // the frame stands higher than the card
            for (k in 0..11) {
                val w = k * 1.5f * u
                val top = f.top - 9 * u + w * 0.25f
                c.drawRoundRect(f.left - 9 * u, top, f.right + 9 * u, top + f.height() + 27 * u, 11 * u, 11 * u, stroke(BLACK.at(0.032f), 18 * u + w * 1.4f))
            }
            // a window somewhere to the left is seen in the glass
            val sheen = Path().apply {
                moveTo(f.left, f.top)
                lineTo(f.left + f.width() * 0.60f, f.top)
                cubicTo(f.left + f.width() * 0.50f, f.top + f.height() * 0.34f, f.left + f.width() * 0.24f, f.top + f.height() * 0.60f, f.left, f.top + f.height() * 0.74f)
                close()
            }
            c.drawPath(sheen, fill(LinearGradient(f.left, f.top, f.left + f.width() * 0.42f, f.top + f.height() * 0.62f, WHITE.at(0.30f), WHITE.at(0.05f), Shader.TileMode.CLAMP)))
            val edge = stroke(WHITE, 0.8f * u)
            edge.shader = down(f.top, f.bottom, WHITE.at(0.05f), WHITE.at(0f), WHITE.at(0.38f))
            c.drawRoundRect(f.left + 0.7f * u, f.top + 0.7f * u, f.right - 0.7f * u, f.bottom - 0.7f * u, 4.6f * u, 4.6f * u, edge)
        }
    }
}

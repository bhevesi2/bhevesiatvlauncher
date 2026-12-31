package hu.otthon.launcher.music

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import hu.otthon.launcher.R
import hu.otthon.launcher.base.LowRam
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/**
 * What the radio's front is made of, modelled and lit beforehand (tools/radio-parts of the Magnus
 * repository): sheets of squares, each part with the shadow it throws on the metal, and the grain
 * of aluminium and walnut. In memory only while the page is open; smaller on a TV with little.
 */
internal class RadioParts(ctx: Context) {
    class Sheet(val image: Bitmap, val rows: Int)
    /** [size]: how many dp one of its points covers. */
    class Grain(val image: Bitmap, val size: Float)

    private val res = ctx.resources
    // at the usual two pixels to a dp half the size is still more than is drawn
    private val less = if (res.displayMetrics.density <= 2f || LowRam.on) 2 else 1
    private fun read(id: Int, less: Int): Bitmap? = try {
        BitmapFactory.decodeResource(res, id, BitmapFactory.Options().apply { inScaled = false; inSampleSize = less })
    } catch (e: OutOfMemoryError) { null }
    private fun sheet(id: Int, rows: Int = 1, less: Int = this.less) = read(id, less)?.let { Sheet(it, rows) }
    private fun grain(id: Int) = (if (LowRam.on) 2 else 1).let { n -> read(id, n)?.let { Grain(it, n / 2f) } }

    val knob = sheet(R.drawable.radio_knob)
    val key = sheet(R.drawable.radio_key)
    val lever = sheet(R.drawable.radio_lever, 2)
    val screw = sheet(R.drawable.radio_screw, less = 1)
    val alu = grain(R.drawable.radio_alu)
    val walnut = grain(R.drawable.radio_walnut)
}

/** Where everything is on the front, in pixels. */
internal class RadioPlan(val set: RectF, val glass: RectF, val meter: RectF, val logo: RectF, val display: RectF, val key: Float)

/** Draws the parts of the front that stand still. It has its own tools, so it can work off the screen's thread. */
internal class RadioFront(private val d: Float, private val parts: RadioParts?) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val overlay = PorterDuffXfermode(PorterDuff.Mode.OVERLAY)
    private val box = RectF()

    private fun c(v: Long) = v.toInt()
    private fun round(c: Canvas, l: Float, t: Float, r: Float, b: Float, round: Float, shader: Shader?, color: Int = Color.BLACK) {
        p.color = color
        p.shader = shader
        box.set(l, t, r, b)
        if (round > 0) c.drawRoundRect(box, round, round, p) else c.drawRect(box, p)
        p.shader = null
    }
    private fun ring(c: Canvas, r: RectF, inside: Float, round: Float, wide: Float, shader: Shader) {
        line.color = Color.BLACK
        line.strokeWidth = wide
        line.shader = shader
        box.set(r)
        box.inset(inside, inside)
        c.drawRoundRect(box, round, round, line)
        line.shader = null
    }

    /** The case, the metal with its windows, and the lit sheet of the scale and the meter. */
    fun cabinet(c: Canvas, at: RadioPlan) {
        val s = at.set
        cased(c, RectF(s.left - CHEEK * d, s.top - RAIL * d, s.right + CHEEK * d, s.bottom + RAIL * d))
        metal(c, s, 4 * d, true, 0)
        for (i in 0 until 4) {
            val x = if (i % 2 == 0) s.left + 8 * d else s.right - 8 * d
            val y = if (i < 2) s.top + 8 * d else s.bottom - 8 * d
            p.color = 0x47000000; c.drawCircle(x, y, 4.2f * d, p)
            if (!piece(c, p, parts?.screw, 0, 0, x, y, 9.2f * d)) { p.color = c(0xFF9AA0A4); c.drawCircle(x, y, 3.6f * d, p) }
        }
        val g = at.glass
        sunk(c, RectF(g.left - 3 * d, g.top - 3 * d, g.right + 3 * d, g.bottom + 3 * d))
        for (w in listOf(at.meter, at.logo, at.display)) sunk(c, w)
        scale(c, g)
        meter(c, at.meter)
    }

    /** A sheet of cream colour, lit from below by a row of small lamps; along its upper edge the slot the needle runs in. */
    private fun scale(c: Canvas, g: RectF) {
        round(c, g.left, g.top, g.right, g.bottom, 3 * d, down(g.top, g.bottom, 0f to 0xFFD9A251, .45f to 0xFFF3CB7E, .8f to 0xFFFBDFA0, 1f to 0xFFE9B765))
        for (i in 0 until 3) round(c, g.left, g.top, g.right, g.bottom, 3 * d, RadialGradient(g.left + g.width() * (i + .5f) / 3, g.top + g.height() * .92f, g.height() * .9f,
            intArrayOf(c(0xB3FFF6DC), 0x4DFFF0C8, 0x00FFF0C8), floatArrayOf(0f, .5f, 1f), Shader.TileMode.CLAMP))
        round(c, g.left, g.top, g.right, g.top + 5 * d, 0f, null, c(0xFF0A0806))
        round(c, g.left, g.top + 5 * d, g.right, g.top + 5.8f * d, 0f, null, 0x40FFFFFF)
    }

    /** The meter's face, without its needle. */
    private fun meter(c: Canvas, m: RectF) {
        val u = m.height() / 92
        val r = m.height() * .80f
        val x = m.centerX()
        val y = m.top + m.height() * 1.08f
        c.save()
        c.clipRect(m.left + 3 * d, m.top + 3 * d, m.right - 3 * d, m.bottom - 3 * d)
        round(c, m.left, m.top, m.right, m.bottom, 0f, RadialGradient(x, m.top + m.height() * .8f, m.width() * .72f,
            intArrayOf(c(0xFFFFF4D2), c(0xFFF9D48A), c(0xFFB87428)), floatArrayOf(0f, .5f, 1f), Shader.TileMode.CLAMP))
        fun arc(share: Float, far: Float, color: Long, wide: Float) {
            line.color = c(color)
            line.strokeWidth = wide
            line.strokeCap = Paint.Cap.BUTT
            box.set(x - far, y - far, x + far, y + far)
            c.drawArc(box, -90 - 42 * share, 84 * share, false, line)
        }
        arc(1f, r, 0xFF2A1606, 1.3f * u)
        arc(1f, r - 5 * u, 0x732A1606, .7f * u)
        arc(.2f, r + 4.2f * u, 0xFFB3260C, 4 * u)
        for (i in -20..20) {
            val a = (i / 20f * 42 - 90) * PI.toFloat() / 180
            val far = r + (if (i % 10 == 0) 12f else if (i % 5 == 0) 9f else 5.5f) * u
            line.color = c(if (i in -4..4) 0xFFB3260C else 0xFF2A1606)
            line.strokeWidth = (if (i % 10 == 0) 2.2f else if (i % 5 == 0) 1.4f else .9f) * u
            c.drawLine(x + cos(a) * r, y + sin(a) * r, x + cos(a) * far, y + sin(a) * far, line)
        }
        line.strokeCap = Paint.Cap.ROUND
        c.restore()
    }

    /** What lies over the meter's needle: a dark cover at its foot, the lamp's frame, and the pane. */
    fun meterPane(c: Canvas, w: Float, h: Float) {
        val top = h * METER_FOOT
        round(c, 0f, top, w, h, 0f, down(top, h, 0f to 0xFF2B2927, 1f to 0xFF12100F))
        round(c, 0f, top, w, top + .8f * d, 0f, null, 0x61FFFFFF)
        p.color = c(0xFF3A3532); c.drawCircle(w - 10 * d, 9 * d, 4.6f * d, p)
        p.color = c(0xFF5A1D13); c.drawCircle(w - 10 * d, 9 * d, 3.6f * d, p)
        p.color = c(0xFFA8604E); c.drawCircle(w - 11 * d, 7.8f * d, 1.1f * d, p)
        pane(c, w, h, .16f, 8f)
    }

    /** Brushed aluminium with a polished edge: the grain lies along, so the light stands across it. [broad]: a whole front, which the lamps of the room light unevenly. */
    fun metal(c: Canvas, r: RectF, round: Float, broad: Boolean, seed: Int) {
        round(c, r.left, r.top, r.right, r.bottom, round, down(r.top, r.bottom, 0f to 0xFFDFE1E2, .5f to 0xFFC6C9CB, 1f to 0xFFB0B4B7))
        if (broad) round(c, r.left, r.top, r.right, r.bottom, round, along(r.left, r.right, 0f to 0x30000000L, .07f to 0x12000000L, .2f to 0x5CFFFFFFL, .31f to 0x1FFFFFFFL,
            .47f to 0x24000000L, .6f to 0x0AFFFFFFL, .74f to 0x66FFFFFFL, .86f to 0x14FFFFFFL, 1f to 0x3A000000L))
        laid(parts?.alu, r.left - seed * 97 * d, r.top - seed * 41 * d)?.let {
            p.xfermode = overlay
            round(c, r.left, r.top, r.right, r.bottom, round, it, c(0xD9000000))
            p.xfermode = null
        }
        ring(c, r, .75f * d, round, 1.5f * d, down(r.top, r.bottom, 0f to 0xFFFFFFFF, .25f to 0xFFDADDDF, .8f to 0xFF8C9296, 1f to 0xFF5C6266))
    }

    /** A grain, its first point at a place; [up]: it stands. */
    private fun laid(g: RadioParts.Grain?, x: Float, y: Float, up: Boolean = false): Shader? = g?.let {
        BitmapShader(it.image, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT).apply {
            setLocalMatrix(Matrix().apply { setScale(it.size * d, it.size * d); if (up) postRotate(90f); postTranslate(x, y) })
        }
    }

    /** The case of walnut round the front. */
    private fun cased(c: Canvas, r: RectF) {
        val side = CHEEK * d
        val rail = RAIL * d
        c.save()
        c.clipPath(Path().apply { addRoundRect(r, 8 * d, 8 * d, Path.Direction.CW) })
        round(c, r.left, r.top, r.right, r.bottom, 0f, null, c(0xFF54301B))
        laid(parts?.walnut, r.left, r.top)?.let { round(c, r.left, r.top, r.right, r.top + rail + d, 0f, it) }
        laid(parts?.walnut, r.left, r.bottom - rail - d)?.let { round(c, r.left, r.bottom - rail - d, r.right, r.bottom, 0f, it) }
        // the light on the varnish
        round(c, r.left, r.top, r.right, r.top + rail, 0f, down(r.top, r.top + rail, 0f to 0x47FFE2C0L, 1f to 0x00FFE2C0L))
        round(c, r.left, r.bottom - rail, r.right, r.bottom, 0f, down(r.bottom - rail, r.bottom, 0f to 0x26000000L, 1f to 0x99000000))
        for (x in floatArrayOf(r.left, r.right - side)) {
            // the grain of the cheeks stands
            laid(parts?.walnut, x + side, r.top - (if (x > r.left) 90 * d else 0f), true)?.let { round(c, x, r.top, x + side, r.bottom, 0f, it) }
            round(c, x, r.top, x + side, r.bottom, 0f, along(x, x + side, 0f to 0x80000000, .3f to 0x1AFFE2C0L, .55f to 0x24FFE2C0L, 1f to 0x73000000L))
        }
        for (x in floatArrayOf(r.left + side, r.right - side)) round(c, x - d / 2, r.top, x + d / 2, r.bottom, 0f, null, c(0x99000000))
        ring(c, r, d / 2, 8 * d, d, down(r.top, r.bottom, 0f to 0x80FFE9CF, .2f to 0x1FFFE9CFL, 1f to 0x66000000L))
        for (i in 1..5) round(c, r.left + side - i * .8f * d, r.top + rail - i * .4f * d, r.right - side + i * .8f * d, r.bottom - rail + i * 1.3f * d, (4 + i) * d, null, 0x26000000)
        c.restore()
    }

    /** A window let into the metal: a cut edge, a black frame, and dark behind. */
    private fun sunk(c: Canvas, r: RectF) {
        round(c, r.left - d, r.top - d, r.right + d, r.bottom + d, 6 * d, down(r.top, r.bottom, 0f to 0xFF3C4246, .5f to 0xFF8E9499, 1f to 0xFFFFFFFF))
        round(c, r.left, r.top, r.right, r.bottom, 5 * d, null, c(0xFF050505))
        ring(c, r, .8f * d, 5 * d, .8f * d, down(r.top, r.bottom, 0f to 0xFF000000, 1f to 0xFF34373A))
        round(c, r.left + 2 * d, r.top + 2 * d, r.right - 2 * d, r.bottom - 2 * d, 3 * d, down(r.top, r.bottom, 0f to 0xFF060504, 1f to 0xFF15100B))
    }

    /** The pane of a window: the frame throws its shadow on what is behind, and the windows of the room are seen in it. [gleam]: how clearly. */
    fun pane(c: Canvas, w: Float, h: Float, gleam: Float, deep: Float) {
        val q = deep * d
        round(c, 0f, 0f, w, q, 0f, down(0f, q, 0f to 0x99000000, .35f to 0x47000000L, 1f to 0L))
        round(c, 0f, h - q / 2, w, h, 0f, down(h - q / 2, h, 0f to 0L, 1f to 0x4D000000L))
        round(c, 0f, 0f, q * .8f, h, 0f, along(0f, q * .8f, 0f to 0x73000000L, 1f to 0L))
        round(c, w - q * .8f, 0f, w, h, 0f, along(w - q * .8f, w, 0f to 0L, 1f to 0x73000000L))
        val unit = max(h, w * .34f)
        val lean = h * .55f
        fun one(x: Float, wide: Float, a: Float) {
            fun white(k: Float) = ((a * k * 255).toLong() shl 24) or 0xFFFFFFL
            p.color = Color.BLACK
            p.shader = down(0f, h, 0f to white(1f), .6f to white(.35f), 1f to white(.12f))
            c.drawPath(Path().apply { moveTo(x + lean, 0f); lineTo(x + lean + wide, 0f); lineTo(x + wide, h); lineTo(x, h); close() }, p)
            p.shader = null
        }
        one(w * .06f, unit * .46f, gleam)
        one(w * .06f + unit * .5f, unit * .09f, gleam * .8f)
        if (w > 3 * h) one(w * .7f, unit * .2f, gleam * .6f)
    }

    companion object {
        /** How much of the case is seen beside the front, and over and under it, in dp. */
        const val CHEEK = 18f
        const val RAIL = 8f
        /** From here down the meter's cover, as a share of its height. */
        const val METER_FOOT = .72f

        private fun fade(x0: Float, y0: Float, x1: Float, y1: Float, all: Array<out Pair<Float, Long>>) =
            LinearGradient(x0, y0, x1, y1, IntArray(all.size) { all[it].second.toInt() }, FloatArray(all.size) { all[it].first }, Shader.TileMode.CLAMP)
        fun down(a: Float, b: Float, vararg all: Pair<Float, Long>) = fade(0f, a, 0f, b, all)
        fun along(a: Float, b: Float, vararg all: Pair<Float, Long>) = fade(a, 0f, b, 0f, all)

        private val from = ThreadLocal.withInitial { Rect() }
        private val to = ThreadLocal.withInitial { RectF() }
        /** One picture of a sheet, its middle at a place; false: the sheet is not here. */
        fun piece(c: Canvas, p: Paint, s: RadioParts.Sheet?, column: Int, row: Int, x: Float, y: Float, side: Float): Boolean {
            if (s == null) return false
            val n = s.image.height / s.rows
            val a = from.get()!!.apply { set(column * n, row * n, column * n + n, row * n + n) }
            val b = to.get()!!.apply { set(x - side / 2, y - side / 2, x + side / 2, y + side / 2) }
            p.color = Color.WHITE
            c.drawBitmap(s.image, a, b, p)
            return true
        }
    }
}

/** The still parts of the front as pictures, drawn once off the screen's thread: a frame then costs hardly more than laying them down. */
internal class RadioBaked(d: Float, parts: RadioParts, plan: RadioPlan) {
    /** The upper left corner of [cabinet] on the screen. */
    val x = plan.set.left - RadioFront.CHEEK * d
    val y = plan.set.top - RadioFront.RAIL * d
    val cabinet: Bitmap
    val scale: Bitmap
    val meter: Bitmap
    val logo: Bitmap
    val display: Bitmap
    val keys: List<Bitmap>

    init {
        val f = RadioFront(d, parts)
        fun of(w: Float, h: Float, small: Float = 1f, draw: (Canvas) -> Unit) =
            Bitmap.createBitmap(ceil(w * small).toInt().coerceAtLeast(1), ceil(h * small).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888).also { val c = Canvas(it); c.scale(small, small); draw(c) }
        cabinet = of(plan.set.width() + 2 * RadioFront.CHEEK * d, plan.set.height() + 2 * RadioFront.RAIL * d) { it.translate(-x, -y); f.cabinet(it, plan) }
        // only soft shades: half the size will do where memory is short
        scale = of(plan.glass.width(), plan.glass.height(), if (LowRam.on) .5f else 1f) { f.pane(it, plan.glass.width(), plan.glass.height(), .13f, 18f) }
        val e = 6 * d
        meter = of(plan.meter.width() - e, plan.meter.height() - e) { f.meterPane(it, plan.meter.width() - e, plan.meter.height() - e) }
        logo = of(plan.logo.width() - e, plan.logo.height() - e) { f.pane(it, plan.logo.width() - e, plan.logo.height() - e, .10f, 5f) }
        display = of(plan.display.width() - e, plan.display.height() - e) { f.pane(it, plan.display.width() - e, plan.display.height() - e, .09f, 8f) }
        keys = (1..3).map { n -> of(plan.key, 58 * d) { f.metal(it, RectF(0f, 0f, plan.key, 58 * d), 4 * d, false, n) } }
    }
}

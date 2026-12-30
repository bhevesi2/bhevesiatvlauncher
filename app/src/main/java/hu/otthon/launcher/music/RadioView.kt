package hu.otthon.launcher.music

import hu.otthon.launcher.ui.Edge
import hu.otthon.launcher.ui.C
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import android.graphics.Typeface
import android.view.View
import hu.otthon.launcher.base.LowRam
import hu.otthon.launcher.core.Radio
import hu.otthon.launcher.core.Station
import hu.otthon.launcher.core.Strip
import hu.otthon.launcher.core.Way
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin

/** The logos of the stations, on plaques of their own colour; in memory only, and only so many. */
internal class Logos(private val ctx: Context, private val does: RadioPage.Does) {
    private val size = (ctx.resources.displayMetrics.density * 80).roundToInt()
    private val most = if (LowRam.on) 70 else 140
    private val kept = object : LinkedHashMap<String, Bitmap>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Bitmap>?) = size > most
    }
    private val asked = HashSet<String>()
    /** When one did not come: it is asked for again only a while later. */
    private val failed = HashMap<String, Long>()
    private var turn = 0

    /** Null: there is none, or it is not here yet; [v] is drawn again when it comes. */
    fun of(icon: String, v: View): Bitmap? {
        if (icon.isEmpty()) return null
        kept[icon]?.let { return it }
        if (icon in asked || asked.size >= 8 || android.os.SystemClock.uptimeMillis() < (failed[icon] ?: 0L)) return null
        asked.add(icon)
        val mine = turn
        does.logo(icon, size) { b ->
            if (mine != turn) return@logo
            asked.remove(icon)
            if (b != null) kept[icon] = plaque(b) else failed[icon] = android.os.SystemClock.uptimeMillis() + 60_000
            v.invalidate()
        }
        return null
    }

    /** Whole, whatever shape it has, on the colour of its own corner. */
    private fun plaque(b: Bitmap): Bitmap {
        val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        val corner = b.getPixel(0, 0)
        p.color = if (Color.alpha(corner) < 128) Color.WHITE else corner or (0xFF shl 24)
        val all = RectF(0f, 0f, size.toFloat(), size.toFloat())
        val r = size * .16f
        c.drawRoundRect(all, r, r, p)
        val s = size / max(b.width, b.height).toFloat()
        val w = b.width * s
        val h = b.height * s
        p.color = Color.BLACK
        p.shader = BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply { setLocalMatrix(Matrix().apply { setScale(s, s); postTranslate((size - w) / 2, (size - h) / 2) }) }
        c.save()
        c.clipRect((size - w) / 2, (size - h) / 2, (size + w) / 2, (size + h) / 2)
        c.drawRoundRect(all, r, r, p)
        c.restore()
        return out
    }

    fun clear() {
        turn++
        kept.clear(); asked.clear(); failed.clear()
    }
}

/** What both pictures of the radio need: a station's plaque, and what plays. */
internal abstract class StationsView(ctx: Context, protected val logos: Logos) : RemoteView(ctx) {
    interface Does {
        fun play(station: Station)
        fun stop()
        fun menu(station: Station)
        /** The cursor is near the end of what is known. */
        fun more()
        fun about(station: Station)
        /** Among the favourites, or no longer. */
        fun keep(station: Station)
        /** From what is on the air to the internet, or back. */
        fun flip()
    }

    /** The address of the station that plays; null: none. */
    var live: String? = null
    /** Chosen just now, not heard yet. */
    var opening: String? = null
    /** What the station says it plays. */
    var song = ""
    var kept: Set<String> = emptySet()
    /** Loading, or why there is nothing. */
    var note = ""

    protected val print: Typeface = Typeface.create("sans-print-condensed", Typeface.BOLD)

    /** The station the cursor is at. */
    abstract val station: Station?
    /** Grounds for the ones without a logo. */
    private val inks = intArrayOf(0xFF8C3B2E.toInt(), 0xFF2F5D62.toInt(), 0xFF7A5C1E.toInt(), 0xFF44427A.toInt(), 0xFF3F6B3A.toInt(), 0xFF7A3560.toInt())

    protected fun plaque(c: Canvas, name: String, icon: String, x: Float, y: Float, size: Float, alpha: Float = 1f) {
        val b = logos.of(icon, this)
        box.set(x, y, x + size, y + size)
        if (b != null) {
            p.color = Color.WHITE
            p.alpha = (alpha * 255).toInt()
            c.drawBitmap(b, null, box, p)
            return
        }
        p.color = alpha(inks[Math.floorMod(name.hashCode(), inks.size)], alpha)
        c.drawRoundRect(box, size * .16f, size * .16f, p)
        write(c, Radio.initials(name), x + size / 2, y + size * .64f, size * .4f, CREAM, alpha, print, Paint.Align.CENTER)
    }

    protected fun write(c: Canvas, s: String, x: Float, y: Float, size: Float, color: Int, alpha: Float = 1f, face: Typeface = strong, align: Paint.Align = Paint.Align.LEFT, wide: Float = 0f) {
        if (s.isEmpty()) return
        text.textSize = size
        text.typeface = face
        text.textAlign = align
        text.style = Paint.Style.FILL
        text.color = alpha(color, alpha * (Color.alpha(color) / 255f))
        c.drawText(if (wide > 0) fit(s, wide) else s, x, y, text)
    }

    protected fun heart(c: Canvas, x: Float, y: Float, size: Float, color: Int) {
        p.color = color
        c.save()
        c.translate(x, y)
        c.scale(size / 24f, size / 24f)
        c.drawPath(HEART, p)
        c.restore()
    }

    /** "88,1 MHz, Budapest" or the town and the country. */
    protected fun where(s: Station?, mhz: Double, place: String): String = when {
        mhz > 0 -> listOf("${Radio.mhz(mhz)} MHz", place).filter { it.isNotEmpty() }.joinToString("  ·  ")
        s == null -> place
        else -> listOf(if (s.guess) "" else s.city, landOf(s)).filter { it.isNotEmpty() }.joinToString(", ")
    }

    protected fun about(s: Station?): String = if (s == null) "" else listOf(tr(Radio.kind(s.genre)), s.detail).filter { it.isNotEmpty() }.joinToString("  ·  ")

    protected fun press(does: Does) {
        val s = station ?: return
        if (live == s.url) does.stop() else { opening = s.url; does.play(s) }
        tell()
        invalidate()
    }

    override fun tell() {}

    protected companion object {
        const val CREAM = 0xFFFFEBC4.toInt()
        const val AMBER = 0xFFFFBE55.toInt()
        val HEART = android.graphics.Path().apply {
            moveTo(12f, 21f)
            cubicTo(5f, 15.4f, 2f, 12.4f, 2f, 8.4f)
            cubicTo(2f, 5.4f, 4.4f, 3f, 7.4f, 3f)
            cubicTo(9.2f, 3f, 10.9f, 3.9f, 12f, 5.3f)
            cubicTo(13.1f, 3.9f, 14.8f, 3f, 16.6f, 3f)
            cubicTo(19.6f, 3f, 22f, 5.4f, 22f, 8.4f)
            cubicTo(22f, 12.4f, 19f, 15.4f, 12f, 21f)
            close()
        }
    }
}

/** A country's name in the listener's language. */
internal fun landOf(s: Station): String = if (s.code.length == 2) landOf(s.code) else s.country
internal fun landOf(code: String): String = java.util.Locale("", code).getDisplayCountry(hu.otthon.launcher.core.Lang.locale)

/**
 * The radio as a receiver of the late seventies: a front of brushed aluminium, a scale lit
 * warmly from behind, and under it a tuning meter, a display of amber points, two keys and a
 * toggle switch; below, keys of metal for the favourites. Left and right turn to the next
 * station, OK plays it, down leads to the panel and then to the favourites.
 */
internal class RadioView(ctx: Context, logos: Logos, private val does: Does) : StationsView(ctx, logos) {
    var strip = Strip.EMPTY
        private set
    private var here = -1
    /** Where the needle is, in the scale's units (dp). */
    private var at = 0f
    private var goal = 0f
    private var turn = 0f

    private var keys: List<Station> = emptyList()
    /** The key the cursor is on; -1: it is on the scale. */
    private var key = -1
    /** Which part of the panel the cursor is on ([INFO], [HEART_KEY], [SWITCH]); -1: none. */
    var part = -1
        private set
    /** The server knows what is on the air: there is something to switch between. */
    private var airs = false
    /** Where the switch stands: over the air, or the internet. */
    private var fm = false
    /** The lever's place (-1: up, FM) and speed: it springs over. */
    private var lever = 1f
    private var speed = 0f
    /** How bright the lamp of the heart is. */
    private var lamp = 0f
    private var pressed = 0L

    /** The leftmost key, and where the row is on its way there. */
    private var start = 0
    private var first = 0f

    private var names = arrayOf<String>()
    private var wide = FloatArray(0)
    private var heights: Strip.Heights? = null

    // the set's places on this screen
    private val glass = RectF()
    private val set = RectF()
    private val edge = android.graphics.Path()
    private var logo = 1f
    private var high = 1f
    private val meter = RectF()
    private val display = RectF()
    private val info = RectF()
    private val like = RectF()
    private val toggle = RectF()
    private var cap: Shader? = null
    private var capDown: Shader? = null
    private var nut: Shader? = null
    private var bat: Shader? = null
    private val hexagon = android.graphics.Path()
    private val stick = android.graphics.Path()
    private val points = Points()
    private var metal: Shader? = null
    private var shine: Shader? = null
    private var lamps: Shader? = null
    private var shade: Shader? = null
    private var dial: Shader? = null
    private var keyMetal: Shader? = null
    private var screw: Shader? = null
    private var rim: Shader? = null
    private var turned: Shader? = null
    private val grain = BitmapShader(GRAIN, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)

    override val station: Station? get() = if (key >= 0) keys.getOrNull(key) else strip.spots.getOrNull(here)?.station

    /** Another scale, or the same with other stations; [to]: the one under the needle, by its key. */
    fun show(new: Strip, to: String?) {
        strip = new
        here = new.spots.indexOfFirst { it.key == to }
        if (here < 0) here = new.spots.size / 2 - (if (new.spots.isEmpty()) 1 else 0)
        goal = new.spots.getOrNull(here)?.x ?: 0f
        at = goal
        measureNames()
        invalidate()
    }

    /** The needle runs to a station; false: it is not on this scale. */
    fun tune(s: Station): Boolean {
        val i = strip.find(s)
        if (i < 0) return false
        here = i
        goal = strip.spots[i].x
        invalidate()
        return true
    }

    /** The cursor goes back from the keys to the scale. */
    fun leaveKeys() { key = -1; part = -1; invalidate() }

    /** The cursor stays on the panel, whatever [act] brings. */
    fun staying(act: () -> Unit) { val was = part; act(); part = was; invalidate() }

    /** What the switch shows; [airs] false: there is no switch. */
    fun switch(fm: Boolean, airs: Boolean) {
        this.fm = fm
        if (this.airs != airs) {
            this.airs = airs
            // it stands right at once when it appears
            lever = if (fm) -1f else 1f
            if (!airs && part == SWITCH) part = HEART_KEY
            layOut()
        }
        invalidate()
    }

    val under: String? get() = strip.spots.getOrNull(here)?.key

    fun keys(list: List<Station>) {
        val before = keys.isEmpty()
        keys = list
        if (key >= list.size) key = list.size - 1
        if (before != list.isEmpty()) layOut()
        invalidate()
    }

    override fun move(way: Way, fast: Boolean): Boolean {
        when (way) {
            Way.LEFT, Way.RIGHT -> if (part >= 0) part = (part + way.dx).coerceIn(INFO, if (airs) SWITCH else HEART_KEY)
            else if (key < 0) {
                val to = here + way.dx
                if (to !in strip.spots.indices) return true
                here = to
                goal = strip.spots[to].x
            } else {
                key = (key + way.dx).coerceIn(0, keys.size - 1)
                tune(keys[key])
            }
            Way.DOWN -> if (part >= 0) {
                if (keys.isEmpty()) return true
                part = -1
                val on = strip.spots.getOrNull(here)?.station?.url
                key = keys.indexOfFirst { it.url == on }.coerceAtLeast(0)
                tune(keys[key])
            } else if (key < 0) part = HEART_KEY
            Way.UP -> if (key >= 0) { key = -1; part = HEART_KEY } else if (part >= 0) part = -1 else return false
        }
        return true
    }

    override fun ok() {
        if (part < 0) return press(does)
        if (part == SWITCH) does.flip()
        else station?.let { pressed = android.os.SystemClock.uptimeMillis(); if (part == INFO) does.about(it) else does.keep(it) }
        invalidate()
    }
    override fun hold() { station?.let(does::menu) }
    override fun back(): Boolean = (key >= 0 || part >= 0).also { if (it) leaveKeys() }

    // ---------- the places ----------

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) = layOut()

    private fun layOut() {
        if (width == 0) return
        val low = if (keys.isEmpty()) 40 * d else 116 * d
        set.set(Edge.SIDE * d, 76 * d, width - Edge.SIDE * d, height - low)
        glass.set(set.left + 20 * d, set.top + 18 * d, set.right - 20 * d, set.bottom - 106 * d)
        val mid = (glass.bottom + set.bottom) / 2
        meter.set(glass.left, mid - 39 * d, glass.left + 112 * d, mid + 39 * d)
        toggle.set(set.right - 178 * d, meter.top, set.right - 116 * d, meter.bottom)
        val right = if (airs) toggle.left - 8 * d else set.right - 120 * d
        like.set(right - 44 * d, mid - 17 * d, right, mid + 27 * d)
        info.set(like)
        info.offset(-52 * d, 0f)
        display.set(meter.right + 106 * d, meter.top, info.left - 16 * d, meter.bottom)
        edge.rewind()
        edge.addRoundRect(glass, 4 * d, 4 * d, android.graphics.Path.Direction.CW)
        high = (glass.height() * .665f - 14 * d) / 3
        logo = minOf(high - 9 * d, 46 * d)
        fun down(a: Float, b: Float, vararg c: Int) = LinearGradient(0f, a, 0f, b, c, null, Shader.TileMode.CLAMP)
        metal = down(set.top, set.bottom, 0xFFE2E4E5.toInt(), 0xFFC3C7CA.toInt(), 0xFFABB0B4.toInt())
        // the grain lies along, so the light stands across it
        shine = LinearGradient(set.left, 0f, set.right, 0f, intArrayOf(0x26000000, 0x40FFFFFF, 0x00FFFFFF, 0x1A000000, 0x4DFFFFFF, 0x2E000000),
            floatArrayOf(0f, .16f, .34f, .58f, .78f, 1f), Shader.TileMode.CLAMP)
        // the scale and the meter have the same light behind them
        val lit = intArrayOf(0xFFFFF0C2.toInt(), 0xFFF7C76C.toInt(), 0xFFB06A1E.toInt())
        lamps = RadialGradient(glass.centerX(), glass.top + glass.height() * .95f, max(glass.width() * .72f, glass.height() * 1.15f), lit, floatArrayOf(0f, .55f, 1f), Shader.TileMode.CLAMP)
        shade = LinearGradient(0f, glass.top, 0f, glass.bottom, intArrayOf(0x40000000, 0, 0, 0x33000000), floatArrayOf(0f, .12f, .9f, 1f), Shader.TileMode.CLAMP)
        dial = RadialGradient(meter.centerX(), meter.top + meter.height() * .95f, meter.width() * .72f,
            lit, floatArrayOf(0f, .55f, 1f), Shader.TileMode.CLAMP)
        keyMetal = down(0f, 58 * d, 0xFFE2E4E5.toInt(), 0xFFC3C7CA.toInt(), 0xFFABB0B4.toInt())
        screw = LinearGradient(-4 * d, -4 * d, 4 * d, 4 * d, 0xFFF2F3F4.toInt(), 0xFF8D9398.toInt(), Shader.TileMode.CLAMP)
        rim = LinearGradient(-KNOB * d, -KNOB * d, KNOB * d, KNOB * d, 0xFFD5D8DA.toInt(), 0xFF6C7276.toInt(), Shader.TileMode.CLAMP)
        val light = intArrayOf(0xFFF6F7F7.toInt(), 0xFFA6ABAF.toInt(), 0xFFDDE0E1.toInt(), 0xFF979DA1.toInt())
        turned = SweepGradient(0f, 0f, light + light + light[0], null)
        cap = down(0f, 44 * d, 0xFFFAFBFB.toInt(), 0xFFC6CBCE.toInt(), 0xFFA0A6AA.toInt())
        capDown = down(0f, 44 * d, 0xFF9DA3A7.toInt(), 0xFFC9CDD0.toInt())
        nut = LinearGradient(-NUT * d, -NUT * d, NUT * d, NUT * d, 0xFFF7F8F8.toInt(), 0xFF8B9196.toInt(), Shader.TileMode.CLAMP)
        bat = LinearGradient(-BALL * d, 0f, BALL * d, 0f, intArrayOf(0xFF7B8287.toInt(), 0xFFFDFDFD.toInt(), 0xFFC3C8CB.toInt(), 0xFF5B6267.toInt()), floatArrayOf(0f, .3f, .55f, 1f), Shader.TileMode.CLAMP)
        hexagon.rewind()
        for (i in 0..5) {
            val a = i * PI.toFloat() / 3
            if (i == 0) hexagon.moveTo(cos(a) * NUT * d, sin(a) * NUT * d) else hexagon.lineTo(cos(a) * NUT * d, sin(a) * NUT * d)
        }
        hexagon.close()
        measureNames()
    }

    private fun measureNames() {
        if (width == 0) return
        text.textSize = 15 * d
        text.typeface = print
        names = Array(strip.spots.size) { fit(strip.spots[it].name, 128 * d) }
        wide = FloatArray(names.size) { logo + 7 * d + text.measureText(names[it]) }
        heights = strip.heights(3, logo / d, 10f) { wide[it] / d }
    }

    // ---------- the drawing ----------

    override fun paint(c: Canvas, w: Float, h: Float, dt: Float): Boolean {
        val was = at
        at += (goal - at) * ease(dt, 7f)
        if (abs(goal - at) < .3f) at = goal
        turn += (at - was) * .5f
        val s = strip.spots.getOrNull(here)
        val tuned = if (s == null) 0f else (1 - abs(s.x - at) / 34).coerceIn(0f, 1f)
        var moves = at != goal

        // the front
        p.color = 0x66000000
        box.set(set.left + 2 * d, set.top + 5 * d, set.right - 2 * d, set.bottom + 6 * d)
        c.drawRoundRect(box, 7 * d, 7 * d, p)
        p.color = Color.WHITE
        for (s1 in listOf(metal, grain, shine)) { p.shader = s1; c.drawRoundRect(set, 6 * d, 6 * d, p) }
        p.shader = null
        p.color = 0xD9FFFFFF.toInt()
        c.drawRect(set.left + 5 * d, set.top, set.right - 5 * d, set.top + 1.5f * d, p)
        p.color = 0x59000000
        c.drawRect(set.left + 5 * d, set.bottom - 1.5f * d, set.right - 5 * d, set.bottom, p)
        for (i in 0 until 4) screw(c, if (i % 2 == 0) set.left + 10 * d else set.right - 10 * d, if (i < 2) set.top + 10 * d else set.bottom - 10 * d, .5f + i * 1.1f)
        sunk(c, glass)
        glass(c, tuned)
        if (isFocused && key < 0 && part < 0) chosen(c, glass.left - 3 * d, glass.top - 3 * d, glass.right + 3 * d, glass.bottom + 3 * d)

        moves = under(c, tuned, dt) || moves
        if (keys.isNotEmpty()) moves = keysRow(c, h, dt) || moves
        val hint = when {
            part >= 0 -> listOf(
                when {
                    part == SWITCH -> if (fm) "OK: to the internet stations" else "OK: to the FM stations"
                    station == null -> ""
                    part == INFO -> "OK: about this station"
                    station?.url in kept -> "OK: remove from favourites"
                    else -> "OK: add to favourites"
                },
                "up: the scale",
                if (keys.isNotEmpty()) "down: my stations" else "",
            )
            strip.spots.isEmpty() && key < 0 -> listOf("down: the buttons")
            else -> listOf(
                if (key < 0) "Left and right: tune" else "Left and right: my stations",
                if (station == null) "" else if (live == station?.url) "OK: stop" else "OK: play",
                if (station == null) "" else "hold OK: more",
                if (key < 0) "down: the buttons" else "",
            )
        }.filter { it.isNotEmpty() }.joinToString("  ·  ") { tr(it) }
        write(c, hint, w / 2, h - 14 * d, 12 * d, 0xB3FFFFFF.toInt(), align = Paint.Align.CENTER)
        return moves
    }

    private fun glass(c: Canvas, tuned: Float) {
        val left = glass.left
        val top = glass.top
        val mid = glass.centerX()
        c.save()
        c.clipPath(edge)
        p.color = Color.WHITE
        p.shader = lamps
        c.drawRect(glass, p)
        p.shader = null
        light(c, mid, top + glass.height() * .6f, 210 * d, 0xFFFFF8DE.toInt(), .25f + .35f * tuned)
        // the needle, under the writing
        val foot = glass.bottom - 30 * d
        for (i in 3 downTo 1) { p.color = 0x1AD9290E; c.drawRect(mid - (1.5f + 3 * i) * d, top + 6 * d, mid + (1.5f + 3 * i) * d, foot, p) }
        p.color = 0xFFD9290E.toInt()
        c.drawRect(mid - 1.5f * d, top + 6 * d, mid + 1.5f * d, foot, p)

        val y = top + glass.height() * .665f
        if (strip.air) frequencies(c, mid, y) else places(c, mid, y)
        stations(c, mid, y, tuned)

        // a sliver of all, to see where on the scale this is
        val all = strip.spots
        if (all.size > 1) {
            val a = all.first().x
            val span = all.last().x - a
            fun bx(v: Float) = left + 24 * d + (v - a) / span * (glass.width() - 48 * d)
            p.color = 0xB32A1606.toInt()
            for (s in all) c.drawRect(bx(s.x) - d, glass.bottom - 14 * d, bx(s.x) + d, glass.bottom - 6 * d, p)
            p.color = 0xFFD9290E.toInt()
            val b = bx(at)
            c.drawRect(b - 1.5f * d, glass.bottom - 18 * d, b + 1.5f * d, glass.bottom - 3 * d, p)
        }
        p.color = Color.WHITE
        p.shader = shade
        c.drawRect(glass, p)
        p.shader = null
        if (note.isNotEmpty()) write(c, tr(note), mid, glass.centerY(), 17 * d, INK, align = Paint.Align.CENTER, wide = glass.width() - 60 * d)
        c.restore()
    }

    private fun near(x: Float) = max(0f, 1 - abs(x - glass.centerX()) / (glass.width() * .5f))

    /** Words of the scale; the needle passes behind them. */
    private fun scale(c: Canvas, s: String, x: Float, y: Float, size: Float, alpha: Float, wide: Float = 0f) {
        text.textSize = size
        text.typeface = print
        text.textAlign = Paint.Align.CENTER
        val t = if (wide > 0) fit(s, wide) else s
        if (abs(x - glass.centerX()) < text.measureText(t) / 2 + 6 * d) {
            text.style = Paint.Style.STROKE
            text.strokeWidth = 6 * d
            text.strokeJoin = Paint.Join.ROUND
            text.color = 0xFFFFF0C2.toInt()
            c.drawText(t, x, y, text)
        }
        text.style = Paint.Style.FILL
        text.color = alpha(INK, alpha)
        c.drawText(t, x, y, text)
    }

    private fun frequencies(c: Canvas, mid: Float, y: Float) {
        line.color = 0xBF2A1606.toInt()
        line.strokeWidth = 1.5f * d
        c.drawLine(glass.left, y, glass.right, y, line)
        val half = glass.width() / 2 / d
        val from = max(865, (((at - half) / Strip.MHZ + Strip.LOW) * 10).toInt() - 5)
        val to = minOf(1085, (((at + half) / Strip.MHZ + Strip.LOW) * 10).toInt() + 5)
        for (f in from..to) {
            val x = mid + (Strip.xOf(f / 10.0) - at) * d
            val big = f % 10 == 0
            line.color = alpha(INK, if (big) .95f else .6f)
            line.strokeWidth = (if (big) 2.5f else 1.2f) * d
            c.drawLine(x, y, x, y + (if (big) 18 else if (f % 5 == 0) 13 else 8) * d, line)
            if (big) scale(c, "${f / 10}", x, y + 39 * d, 21 * d, .8f + .2f * near(x))
        }
    }

    private fun places(c: Canvas, mid: Float, y: Float) {
        line.color = 0xBF2A1606.toInt()
        line.strokeWidth = 1.5f * d
        c.drawLine(glass.left, y, glass.right, y, line)
        val half = glass.width() / 2 / d
        line.color = alpha(INK, .4f)
        line.strokeWidth = d
        var k = floor((at - half) / 16).toInt()
        while (k * 16 < at + half) { val x = mid + (k * 16f - at) * d; c.drawLine(x, y, x, y + 5 * d, line); k++ }
        for (g in strip.groups) {
            val a = mid + (strip.spots[g.first].x - at) * d
            val b = mid + (strip.spots[g.last].x - at) * d
            if (b < glass.left - 160 * d || a > glass.right + 160 * d) continue
            val over = if (g.first < g.last) 12 * d else 0f
            val m = mid.coerceIn(a, b)
            line.color = alpha(INK, .9f)
            line.strokeWidth = 2.5f * d
            c.drawLine(a - over, y + 11 * d, b + over, y + 11 * d, line)
            c.drawLine(m, y, m, y + 11 * d, line)
            scale(c, strip.spots[g.first].place, m, y + 30 * d, 17 * d, .8f + .2f * near(m), 200 * d)
            val lon = strip.spots[g.first].lon?.roundToInt() ?: continue
            scale(c, if (lon == 0) "0°" else "${abs(lon)}${tr(if (lon < 0) "° W" else "° E")}", m, y + 44 * d, 11 * d, .85f)
        }
    }

    /** The stations with their logos and names, on three heights so that they do not touch. */
    private fun stations(c: Canvas, mid: Float, y: Float, tuned: Float) {
        val at3 = heights ?: return
        for (i in strip.spots.indices) if (i != here) station(c, i, mid, y, at3, 0f)
        if (here in strip.spots.indices) station(c, here, mid, y, at3, tuned)
    }

    private fun station(c: Canvas, i: Int, mid: Float, y: Float, at3: Strip.Heights, tuned: Float) {
        val s = strip.spots[i]
        val x = mid + (s.x - at) * d
        if (x < glass.left - 120 * d || x > glass.right + 120 * d) return
        val on = tuned > .25f
        val bare = at3.bare[i]
        val a = if (on) 1f else if (s.station == null) .5f else .82f + .18f * near(x)
        val side = logo * (if (on) 1 + .22f * tuned else 1f)
        val all = if (bare) side else wide[i] - logo + side
        val left = x - all / 2
        val foot = y - 9 * d - high * at3.row[i]
        val top = foot - side
        line.color = if (on) INK else alpha(INK, a * .55f)
        line.strokeWidth = (if (on) 2.5f else 1.2f) * d
        c.drawLine(x, foot + 2 * d, x, y, line)
        p.color = if (on) INK else alpha(INK, a)
        c.drawCircle(x, y, (if (on) 5.5f else 3.5f) * d, p)
        if (on) {
            p.color = 0xFF1C1006.toInt()
            box.set(left - 6 * d, top - 5 * d, left + all + 8 * d, foot + 5 * d)
            c.drawRoundRect(box, 9 * d, 9 * d, p)
        }
        plaque(c, s.name, s.icon, left, top, side, a)
        if (!bare) write(c, names[i], left + side + 7 * d, top + side / 2 + 5 * d, 15 * d, if (on) 0xFFFFFAF0.toInt() else INK, a, print)
    }

    /** Below the glass: the tuning meter, the logo, the display with the station's name, the knob. */
    /** True: something on it is still moving. */
    private fun under(c: Canvas, tuned: Float, dt: Float): Boolean {
        meter(c, tuned)
        knob(c, set.right - 62 * d, meter.centerY() - 1.5f * d)
        val s = station
        var moves = if (airs) switch(c, dt) else false
        val liked = s != null && s.url in kept
        val to = if (liked) 1f else 0f
        lamp += (to - lamp) * ease(dt, 14f)
        if (abs(to - lamp) < .02f) lamp = to else moves = true
        val down = android.os.SystemClock.uptimeMillis() - pressed < 160
        push(c, info, part == INFO, down, s != null, false)
        push(c, like, part == HEART_KEY, down, s != null, liked)
        sunk(c, display)
        val spot = strip.spots.getOrNull(here)
        val x = display.left + 14 * d
        val room = display.width() - 28 * d
        points.dark(c, x, display.top + 6 * d, room)
        val name = (if (key >= 0) s?.name else spot?.name) ?: return moves || down
        plaque(c, name, if (key >= 0) s?.icon ?: "" else spot?.icon ?: "", meter.right + 14 * d, meter.top, meter.height())
        val now = if (s == null) "" else if (live == s.url) song.ifEmpty { tr("Now playing") } else if (opening == s.url) tr("Opening…") else ""
        moves = points.lit(c, name, x, display.top + 6 * d, room) || moves
        // without the third line the second stands in the middle of its place
        val y = display.top + if (now.isEmpty()) 7 * d else 0f
        val same = spot != null && spot.key == s?.url
        val place = if (key >= 0 && !same) where(s, 0.0, "") else where(s, spot?.mhz ?: 0.0, spot?.place ?: "")
        write(c, (if (s == null) listOf(place, tr("Its stream on the internet is not known.")) else listOf(place, about(s))).filter { it.isNotEmpty() }.joinToString("  ·  "),
            x, y + 52 * d, 13 * d, 0xFFE6CFA4.toInt(), wide = room)
        write(c, now, x, y + 70 * d, 13.5f * d, 0xFFFFF3DC.toInt(), wide = room)
        return moves || down
    }

    /** A key of metal: the heart has a lamp over it, the other one tells about the station. */
    private fun push(c: Canvas, at: RectF, on: Boolean, pressed: Boolean, works: Boolean, liked: Boolean) {
        val down = on && pressed
        val heart = at === like
        c.save()
        c.translate(at.left, at.top)
        if (heart) {
            if (lamp > 0) light(c, 22 * d, -8 * d, 13 * d, 0xFFFF5A2A.toInt(), .75f * lamp)
            box.set(14 * d, -10.5f * d, 30 * d, -5.5f * d)
            p.color = 0xFF4A1A12.toInt(); c.drawRoundRect(box, 2 * d, 2 * d, p)
            p.color = alpha(0xFFFF6A38.toInt(), lamp); c.drawRoundRect(box, 2 * d, 2 * d, p)
        }
        box.set(0f, d, 44 * d, 45 * d)
        p.color = 0x80FFFFFF.toInt(); c.drawRoundRect(box, 5 * d, 5 * d, p)
        box.offset(0f, -d)
        p.color = 0xFF2C3134.toInt(); c.drawRoundRect(box, 5 * d, 5 * d, p)
        val sink = if (down) 1.5f * d else 0f
        box.set(2 * d, 2 * d + sink, 42 * d, 40.5f * d + sink)
        p.color = Color.WHITE
        p.shader = if (down) capDown else cap
        c.drawRoundRect(box, 4 * d, 4 * d, p)
        p.shader = null
        c.translate(22 * d, 21.2f * d + sink)
        val ink = if (!works) 0x5923282C else if (liked) 0xFFB3260C.toInt() else ENGRAVED
        line.color = ink
        if (heart) {
            c.scale(22 * d / 24, 22 * d / 24)
            c.translate(-12f, -12f)
            line.strokeWidth = 2f
            p.color = ink
            c.drawPath(HEART, if (liked) p else line)
        } else {
            line.strokeWidth = 1.8f * d
            c.drawCircle(0f, 0f, 9.5f * d, line)
            p.color = ink
            c.drawCircle(0f, -4.2f * d, 1.35f * d, p)
            c.drawRect(-.95f * d, -1.4f * d, .95f * d, 5 * d, p)
        }
        c.restore()
        if (on && isFocused) chosen(c, at.left - 3 * d, at.top - 3 * d, at.right + 3 * d, at.bottom + 3 * d)
    }

    /** The toggle switch between the air and the internet; true: the lever is on its way. */
    private fun switch(c: Canvas, dt: Float): Boolean {
        val to = if (fm) -1f else 1f
        // in small steps, so that a slow frame does not throw it off
        var left = dt.coerceIn(0f, .1f)
        while (left > 0) {
            val t = minOf(left, .008f)
            speed += (420 * (to - lever) - 25.4f * speed) * t
            lever += speed * t
            left -= t
        }
        val moves = abs(to - lever) > .005f || abs(speed) > .05f
        if (!moves) { lever = to; speed = 0f }
        val x = toggle.centerX()
        write(c, "FM", x, toggle.top + 11 * d, 12.5f * d, ENGRAVED, if (fm) 1f else .62f, if (fm) strong else print, Paint.Align.CENTER)
        write(c, "Internet", x, toggle.bottom - 3 * d, 12.5f * d, ENGRAVED, if (fm) .62f else 1f, if (fm) print else strong, Paint.Align.CENTER)
        c.save()
        c.translate(x, toggle.centerY() - .5f * d)
        p.color = 0x4D000000; c.drawCircle(0f, 1.5f * d, (NUT + 1.5f) * d, p)
        p.color = Color.WHITE
        p.shader = nut
        c.drawPath(hexagon, p)
        p.shader = null
        p.color = 0xFF4A5054.toInt(); c.drawCircle(0f, 0f, NUT * .66f * d, p)
        p.color = 0xFF15181A.toInt(); c.drawCircle(0f, 0f, NUT * .58f * d, p)
        val end = lever * 14 * d
        stick.rewind()
        stick.moveTo(-3 * d, 0f); stick.lineTo(-BALL * d, end); stick.lineTo(BALL * d, end); stick.lineTo(3 * d, 0f)
        stick.close()
        fun bat() { c.drawPath(stick, p); c.drawCircle(0f, end, BALL * d, p); c.drawCircle(0f, 0f, 3 * d, p) }
        c.save()
        c.translate(1.5f * d, 3 * d)
        p.color = 0x47000000; bat()
        c.restore()
        p.color = Color.WHITE
        p.shader = bat
        bat()
        p.shader = null
        p.color = 0xBFFFFFFF.toInt(); c.drawCircle(-BALL * .32f * d, end, BALL * .3f * d, p)
        c.restore()
        if (part == SWITCH && isFocused) chosen(c, toggle.left - d, toggle.top - 4 * d, toggle.right + d, toggle.bottom + 4 * d)
        return moves
    }

    /**
     * A display of points: the name is written small, and every dot of that becomes a lit point.
     * One that is too long runs across three times; on a weak TV its end is left out instead.
     */
    private inner class Points {
        private val rows = 20
        private val cell get() = max(2, (30 * d / rows).roundToInt())
        private var name = ""
        private var room = 0f
        private var image: Bitmap? = null
        private var since = 0L
        private var unlit: Shader? = null
        private val still = LowRam.on || !android.animation.ValueAnimator.areAnimatorsEnabled()

        /** The points that are dark now are seen faintly, over the whole width. */
        fun dark(c: Canvas, x: Float, y: Float, wide: Float) {
            val s = unlit ?: Bitmap.createBitmap(cell, cell, Bitmap.Config.ARGB_8888).let { b ->
                for (i in 0 until cell - 1) for (j in 0 until cell - 1) b.setPixel(i, j, alpha(AMBER, .05f))
                BitmapShader(b, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
            }.also { unlit = it }
            c.save()
            c.translate(floor(x), floor(y))
            p.color = Color.WHITE
            p.shader = s
            c.drawRect(0f, 0f, wide, (rows * cell).toFloat(), p)
            p.shader = null
            c.restore()
        }

        /** True: it runs. */
        fun lit(c: Canvas, text: String, x: Float, y: Float, wide: Float): Boolean {
            if (text != name || wide != room) { name = text; room = wide; image = make(text, wide); since = android.os.SystemClock.uptimeMillis() }
            val b = image ?: return false
            val gap = 24 * cell
            val far = b.width + gap
            val one = PAUSE + (far / (45 * d) * 1000).toLong()
            val t = android.os.SystemClock.uptimeMillis() - since
            val runs = b.width > wide && t < 3 * one
            // a whole number of points, as on a real one
            val by = if (runs) ((t % one - PAUSE).coerceAtLeast(0) / 1000f * 45 * d / cell).toInt() * cell else 0
            c.save()
            c.translate(floor(x), floor(y))
            c.clipRect(0f, 0f, wide, (rows * cell).toFloat())
            p.color = Color.WHITE
            c.drawBitmap(b, -by.toFloat(), 0f, p)
            if (by > 0) c.drawBitmap(b, (far - by).toFloat(), 0f, p)
            c.restore()
            if (runs && by == 0) postInvalidateDelayed((PAUSE - t % one).coerceAtLeast(16))
            return by > 0
        }

        private fun make(s: String, wide: Float): Bitmap? {
            if (s.isBlank()) return null
            text.textSize = rows * .84f
            text.typeface = print
            text.textAlign = Paint.Align.LEFT
            text.style = Paint.Style.FILL
            text.color = Color.WHITE
            val t = if (still) fit(s, wide / cell) else s.take(120)
            val m = text.fontMetrics
            val w = text.measureText(t).toInt() + 1
            val small = Bitmap.createBitmap(w, rows, Bitmap.Config.ARGB_8888)
            Canvas(small).drawText(t, 0f, (rows - m.ascent - m.descent) / 2, text)
            val dots = IntArray(w * rows)
            small.getPixels(dots, 0, w, 0, 0, w, rows)
            small.recycle()
            val out = Bitmap.createBitmap(w * cell, rows * cell, Bitmap.Config.ARGB_8888)
            val c = Canvas(out)
            val one = Paint()
            for (i in dots.indices) {
                val a = Color.alpha(dots[i]) / 255f
                if (a <= .16f) continue
                one.color = alpha(AMBER, minOf(1f, a * 1.5f))
                val l = (i % w * cell).toFloat()
                val o = (i / w * cell).toFloat()
                c.drawRect(l, o, l + cell - (if (cell > 2) .6f else 0f), o + cell - (if (cell > 2) .6f else 0f), one)
            }
            return out
        }
    }

    /** A window of black glass let into the metal. */
    private fun sunk(c: Canvas, r: RectF) {
        val e = 3 * d
        box.set(r.left - e, r.top - e + 1.5f * d, r.right + e, r.bottom + e + 1.5f * d)
        p.color = 0xB3FFFFFF.toInt(); c.drawRoundRect(box, 6 * d, 6 * d, p)
        box.offset(0f, -1.5f * d)
        p.color = 0xFF5E6468.toInt(); c.drawRoundRect(box, 6 * d, 6 * d, p)
        box.inset(1.5f * d, 1.5f * d)
        p.color = 0xFF0E0A07.toInt(); c.drawRoundRect(box, 5 * d, 5 * d, p)
    }

    /** Where the cursor is: orange, for white is lost on the metal. */
    private fun chosen(c: Canvas, l: Float, t: Float, r: Float, b: Float) {
        line.color = AMBER
        line.strokeWidth = 3.5f * d
        box.set(l, t, r, b)
        c.drawRoundRect(box, 6 * d, 6 * d, line)
    }

    private fun screw(c: Canvas, x: Float, y: Float, a: Float) {
        c.save()
        c.translate(x, y)
        p.color = 0xFF6B7176.toInt(); c.drawCircle(0f, 0f, 5 * d, p)
        p.color = Color.WHITE
        p.shader = screw
        c.drawCircle(0f, 0f, 4 * d, p)
        p.shader = null
        line.color = 0xFF3B4145.toInt()
        line.strokeWidth = 1.3f * d
        val dx = cos(a) * 3.1f * d
        val dy = sin(a) * 3.1f * d
        c.drawLine(-dx, -dy, dx, dy, line)
        c.restore()
    }

    /** Its needle stands in the middle on a station, and leans to the side where the station is; then the lamp is lit too. */
    private fun meter(c: Canvas, tuned: Float) {
        sunk(c, meter)
        c.save()
        c.clipRect(meter)
        p.color = Color.WHITE
        p.shader = dial
        c.drawRect(meter, p)
        p.shader = null
        val w = meter.width()
        val h = meter.height()
        val x = meter.centerX()
        val y = meter.top + h * 1.12f
        val r = h * .84f
        fun ray(k: Float, from: Float, to: Float, shift: Float = 0f) {
            val a = (k * 42 - 90) * PI.toFloat() / 180
            c.drawLine(x + cos(a) * from + shift, y + sin(a) * from + shift / 2, x + cos(a) * to + shift, y + sin(a) * to + shift / 2, line)
        }
        for (i in -5..5) {
            line.color = if (i == 0) 0xFFB3260C.toInt() else 0xFF2A1606.toInt()
            line.strokeWidth = (if (i == 0) 2.4f else 1.3f) * d
            ray(i / 5f, r, r + (if (i % 5 == 0) 7.5f else 4.5f) * d)
        }
        line.color = 0xFF2A1606.toInt()
        line.strokeWidth = 1.2f * d
        box.set(x - r, y - r, x + r, y + r)
        c.drawArc(box, -132f, 84f, false, line)
        // while the station is heard the needle trembles a little
        val sound = if (live != null && live == strip.spots.getOrNull(here)?.station?.url && tuned > .9f) .025f * sin(time * 5.9f) * sin(time * 2.4f) else 0f
        val off = (strip.spots.getOrNull(here)?.let { (it.x - at) / 44 } ?: 1f).coerceIn(-1f, 1f) + sound
        line.strokeWidth = 1.7f * d
        line.color = 0x40000000
        ray(off, h * .1f, r + 3 * d, 2 * d)
        line.color = 0xFF101416.toInt()
        ray(off, h * .1f, r + 3 * d)
        val top = meter.top + h * .74f
        p.color = 0xFF14100C.toInt()
        c.drawRect(meter.left, top, meter.right, meter.bottom, p)
        write(c, tr("Tuning"), x, top + 14.5f * d, 12 * d, CREAM, align = Paint.Align.CENTER, wide = w - 8 * d)
        val lx = meter.right - 10 * d
        val ly = meter.top + 10 * d
        if (tuned > .9f) light(c, lx, ly, 9 * d, 0xFFFF4A26.toInt(), .8f)
        p.color = if (tuned > .9f) 0xFFFF5A36.toInt() else 0xFF5A1D13.toInt()
        c.drawCircle(lx, ly, 3 * d, p)
        c.restore()
    }

    /** Turned from solid aluminium: the light on it stands still, its edge and its mark go round. */
    private fun knob(c: Canvas, x: Float, y: Float) {
        val r = KNOB * d
        c.save()
        c.translate(x, y)
        p.color = 0x21000000
        for (i in 1..3) c.drawCircle(0f, 2 * d, r + i * d, p)
        p.color = Color.WHITE
        p.shader = rim
        c.drawCircle(0f, 0f, r, p)
        p.shader = null
        line.color = 0xFF3A4044.toInt()
        line.strokeWidth = 1.3f * d
        for (i in 0 until 60) {
            val a = (i * 6 + turn) * PI.toFloat() / 180
            c.drawLine(cos(a) * r * .9f, sin(a) * r * .9f, cos(a) * r * .985f, sin(a) * r * .985f, line)
        }
        p.shader = turned
        c.drawCircle(0f, 0f, r * .87f, p)
        p.shader = null
        // left by the lathe
        line.strokeWidth = d
        for (i in 1..8) { line.color = if (i % 2 == 0) 0x1AFFFFFF else 0x1A000000; c.drawCircle(0f, 0f, r * (.1f + i * .088f), line) }
        line.color = 0xFF70767A.toInt()
        c.drawCircle(0f, 0f, r * .87f, line)
        val a = (turn - 90) * PI.toFloat() / 180
        p.color = 0xFF5C6266.toInt(); c.drawCircle(cos(a) * r * .64f, sin(a) * r * .64f, r * .11f, p)
        p.color = 0xFF1C2023.toInt(); c.drawCircle(cos(a) * r * .64f, sin(a) * r * .64f, r * .088f, p)
        c.restore()
    }

    /** The favourites as keys of metal; the one that plays stays down and its lamp is lit. */
    private fun keysRow(c: Canvas, h: Float, dt: Float): Boolean {
        val gap = 6 * d
        val wide = (set.width() - 5 * gap) / 6
        if (key >= 0) start = start.coerceIn(maxOf(0, key - 5), key)
        start = start.coerceIn(0, maxOf(0, keys.size - 6))
        val goal = start.toFloat()
        first += (goal - first) * ease(dt, 12f)
        if (abs(goal - first) < .01f) first = goal
        val y = h - 98 * d
        c.save()
        c.clipRect(set.left - 5 * d, y - 6 * d, set.right + 5 * d, y + 72 * d)
        for (i in keys.indices) {
            val x = set.left + (i - first) * (wide + gap)
            if (x > set.right || x + wide < set.left) continue
            val s = keys[i]
            val down = live == s.url
            val on = isFocused && i == key
            c.save()
            c.translate(x, y + if (down) 4 * d else 0f)
            p.color = 0xFF50565A.toInt()
            box.set(0f, 6 * d, wide, if (down) 60 * d else 64 * d)
            c.drawRoundRect(box, 5 * d, 5 * d, p)
            p.color = Color.WHITE
            box.set(0f, 0f, wide, 58 * d)
            for (s1 in listOf(keyMetal, grain)) { p.shader = s1; c.drawRoundRect(box, 4 * d, 4 * d, p) }
            p.shader = null
            if (down) { p.color = 0x1A000000; c.drawRoundRect(box, 4 * d, 4 * d, p) }
            plaque(c, s.name, s.icon, 8 * d, 9 * d, 40 * d)
            val mhz = if (strip.air) strip.spots.getOrNull(strip.find(s))?.mhz ?: 0.0 else 0.0
            write(c, s.name, 56 * d, 29 * d, 13 * d, 0xFF15191C.toInt(), wide = wide - 62 * d)
            write(c, if (mhz > 0) "${Radio.mhz(mhz)} MHz" else s.city.ifEmpty { landOf(s) }.ifEmpty { tr("Internet radio") }, 56 * d, 46 * d, 11 * d, 0xFF1D2225.toInt(), wide = wide - 62 * d)
            if (down) light(c, wide - 17 * d, 9 * d, 14 * d, 0xFFFF4A26.toInt(), .8f)
            p.color = if (down) 0xFFFF6A45.toInt() else 0xFF4A1A12.toInt()
            box.set(wide - 26 * d, 7 * d, wide - 8 * d, 11 * d)
            c.drawRoundRect(box, 2 * d, 2 * d, p)
            if (on) chosen(c, -.5f * d, -.5f * d, wide + .5f * d, 64.5f * d)
            c.restore()
        }
        c.restore()
        return first != goal
    }

    private companion object {
        /** The parts of the panel, from left to right. */
        const val INFO = 0
        const val HEART_KEY = 1
        const val SWITCH = 2
        /** The switch's nut and the ball at the end of its lever, in dp. */
        const val NUT = 11f
        const val BALL = 5.5f
        /** What is cut into the metal. */
        const val ENGRAVED = 0xFF23282C.toInt()
        /** So long a name stands before it runs, in ms. */
        const val PAUSE = 2500L
        /** Half the knob's width, in dp. */
        const val KNOB = 44f
        /** The print on the lit scale. */
        const val INK = 0xFF2A1606.toInt()

        /** The fine lines a brush leaves in aluminium, made once and laid over the metal again and again. */
        val GRAIN: Bitmap by lazy {
            val r = java.util.Random(7)
            Bitmap.createBitmap(512, 256, Bitmap.Config.ARGB_8888).also { b ->
                val c = Canvas(b)
                val p = Paint()
                for (i in 0 until 2200) {
                    val y = r.nextInt(256).toFloat()
                    val x = r.nextFloat() * 512
                    val long = 40 + 260 * r.nextFloat()
                    p.color = Color.argb(((.03f + .09f * r.nextFloat()) * 255).toInt(), if (i % 2 == 0) 255 else 0, if (i % 2 == 0) 255 else 0, if (i % 2 == 0) 255 else 0)
                    // what runs out on the right comes in on the left
                    for (at in floatArrayOf(x, x - 512)) c.drawRect(at, y, at + long, y + 1, p)
                }
            }
        }
    }
}

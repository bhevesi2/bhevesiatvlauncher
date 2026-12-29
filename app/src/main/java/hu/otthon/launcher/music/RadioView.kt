package hu.otthon.launcher.music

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

    protected val serif: Typeface = Typeface.create("serif", Typeface.BOLD)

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
        write(c, Radio.initials(name), x + size / 2, y + size * .64f, size * .4f, CREAM, alpha, serif, Paint.Align.CENTER)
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
        const val CREAM = 0xFFFFE9BC.toInt()
        const val AMBER = 0xFFFFC45E.toInt()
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
 * The radio as an old set: a lit scale runs under a fixed needle, the magic eye closes on a
 * station, and below are keys of ivory for the favourites. Left and right turn to the next
 * station, OK plays it, down leads to the keys.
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
    private var grain: Bitmap? = null
    private var wood: Shader? = null
    private var lamp: Shader? = null
    private var shade: Shader? = null
    private var green: Shader? = null
    private var brass: Shader? = null
    private var ivory: Shader? = null
    private var gold: Shader? = null

    override val station: Station? get() = if (key >= 0) keys.getOrNull(key) else strip.spots.getOrNull(here)?.station

    /** Another scale, or the same with other stations; [to]: the one under the needle, by its key. */
    fun show(new: Strip, to: String?) {
        strip = new
        val was = here
        here = new.spots.indexOfFirst { it.key == to }
        if (here < 0) here = new.spots.size / 2 - (if (new.spots.isEmpty()) 1 else 0)
        goal = new.spots.getOrNull(here)?.x ?: 0f
        at = goal
        if (was < 0 || new.spots.isEmpty()) key = -1
        measureNames()
        invalidate()
    }

    /** The needle runs to a station; false: it is not on this scale. */
    fun tune(url: String): Boolean {
        val i = strip.find(url)
        if (i < 0) return false
        here = i
        goal = strip.spots[i].x
        invalidate()
        return true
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
            Way.LEFT, Way.RIGHT -> if (key < 0) {
                val to = here + way.dx
                if (to !in strip.spots.indices) return true
                here = to
                goal = strip.spots[to].x
            } else {
                key = (key + way.dx).coerceIn(0, keys.size - 1)
                tune(keys[key].url)
            }
            Way.DOWN -> if (key < 0 && keys.isNotEmpty()) {
                val on = strip.spots.getOrNull(here)?.station?.url
                key = keys.indexOfFirst { it.url == on }.coerceAtLeast(0)
                tune(keys[key].url)
            }
            Way.UP -> if (key >= 0) key = -1 else return false
        }
        return true
    }

    override fun ok() = press(does)
    override fun hold() { station?.let(does::menu) }
    override fun back(): Boolean = (key >= 0).also { if (it) { key = -1; invalidate() } }

    // ---------- the places ----------

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) = layOut()

    private fun layOut() {
        if (width == 0) return
        val low = if (keys.isEmpty()) 40 * d else 116 * d
        set.set(44 * d, 76 * d, width - 44 * d, height - low)
        glass.set(set.left + 14 * d, set.top + 14 * d, set.right - 14 * d, set.bottom - 104 * d)
        edge.rewind()
        edge.addRoundRect(glass, 9 * d, 9 * d, android.graphics.Path.Direction.CW)
        high = (glass.height() * .665f - 14 * d) / 3
        logo = minOf(high - 9 * d, 46 * d)
        val r = java.util.Random(7)
        val g = Bitmap.createBitmap(maxOf(1, set.width().toInt()), 1, Bitmap.Config.ARGB_8888)
        var x = 0
        while (x < g.width) {
            val w = ((1 + 4 * r.nextFloat()) * d).toInt().coerceAtLeast(1)
            val dark = r.nextFloat()
            val c = if (dark > .4f) Color.argb((dark * 38).toInt(), 0, 0, 0) else Color.argb((dark * 40).toInt(), 255, 220, 170)
            for (i in x until minOf(x + w, g.width)) g.setPixel(i, 0, c)
            x += w
        }
        grain = g
        fun down(a: Float, b: Float, vararg c: Int) = LinearGradient(0f, a, 0f, b, c, null, Shader.TileMode.CLAMP)
        wood = down(set.top, set.bottom, 0xFF7A4524.toInt(), 0xFF4A2713.toInt())
        lamp = RadialGradient(glass.centerX(), glass.top + glass.height() * .55f, glass.width() * .56f,
            intArrayOf(0x6EFFB04A, 0x42D67826, 0x0D502208), floatArrayOf(0f, .35f, 1f), Shader.TileMode.CLAMP)
        shade = LinearGradient(0f, glass.top, 0f, glass.bottom, intArrayOf(0x80000000.toInt(), 0, 0, 0x73000000), floatArrayOf(0f, .12f, .9f, 1f), Shader.TileMode.CLAMP)
        green = RadialGradient(0f, 0f, 31 * d, intArrayOf(0xFF0C5A35.toInt(), 0xFF25D884.toInt(), 0xFF7DFFC0.toInt()), floatArrayOf(0f, .5f, 1f), Shader.TileMode.CLAMP)
        brass = LinearGradient(-30 * d, -30 * d, 30 * d, 30 * d, 0xFFF3DDB4.toInt(), 0xFFB98A48.toInt(), Shader.TileMode.CLAMP)
        ivory = down(0f, 58 * d, 0xFFFBF3E2.toInt(), 0xFFE2D3B6.toInt())
        gold = down(0f, 58 * d, 0xFFFFD98A.toInt(), 0xFFF0B552.toInt())
        measureNames()
    }

    private fun measureNames() {
        if (width == 0) return
        text.textSize = 15 * d
        text.typeface = serif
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

        // the cabinet
        p.color = 0x66000000
        box.set(set.left + 2 * d, set.top + 6 * d, set.right - 2 * d, set.bottom + 7 * d)
        c.drawRoundRect(box, 18 * d, 18 * d, p)
        p.color = Color.WHITE
        p.shader = wood
        c.drawRoundRect(set, 16 * d, 16 * d, p)
        p.shader = null
        box.set(set.left + 5 * d, set.top + 2 * d, set.right - 5 * d, set.bottom - 2 * d)
        grain?.let { c.drawBitmap(it, null, box, p) }
        glass(c, tuned)
        val focused = isFocused && key < 0
        line.color = if (focused) Color.WHITE else 0xFFC79A52.toInt()
        line.strokeWidth = 3 * d
        c.drawRoundRect(glass, 9 * d, 9 * d, line)

        under(c, tuned)
        if (keys.isNotEmpty()) moves = keysRow(c, h, dt) || moves
        val hint = when {
            strip.spots.isEmpty() && key < 0 -> ""
            else -> listOf(
                if (key < 0) "Left and right: tune" else "Left and right: my stations",
                if (station == null) "" else if (live == station?.url) "OK: stop" else "OK: play",
                if (station == null) "" else "hold OK: more",
                if (key < 0 && keys.isNotEmpty()) "down: my stations" else "",
            ).filter { it.isNotEmpty() }.joinToString("  ·  ") { tr(it) }
        }
        write(c, hint, w / 2, h - 14 * d, 12 * d, 0xB3FFFFFF.toInt(), align = Paint.Align.CENTER)
        return moves
    }

    private fun glass(c: Canvas, tuned: Float) {
        val left = glass.left
        val top = glass.top
        val mid = glass.centerX()
        c.save()
        c.clipPath(edge)
        p.color = 0xFF120B06.toInt()
        c.drawRect(glass, p)
        p.color = Color.WHITE
        p.shader = lamp
        c.drawRect(glass, p)
        p.shader = null
        light(c, mid, top + glass.height() * .5f, 190 * d, 0xFFFFB04A.toInt(), .2f * tuned)
        // the needle, under the writing
        val foot = glass.bottom - 30 * d
        for (i in 3 downTo 1) { p.color = 0x1AFF5A2A; c.drawRect(mid - (1.5f + 3 * i) * d, top + 6 * d, mid + (1.5f + 3 * i) * d, foot, p) }
        p.color = 0xFFFF5A2A.toInt()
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
            p.color = 0xB3FFE9BC.toInt()
            for (s in all) c.drawRect(bx(s.x) - d, glass.bottom - 14 * d, bx(s.x) + d, glass.bottom - 6 * d, p)
            p.color = 0xFFFF5A2A.toInt()
            val b = bx(at)
            c.drawRect(b - 1.5f * d, glass.bottom - 18 * d, b + 1.5f * d, glass.bottom - 3 * d, p)
        }
        p.color = Color.WHITE
        p.shader = shade
        c.drawRect(glass, p)
        p.shader = null
        if (note.isNotEmpty()) write(c, tr(note), mid, glass.centerY(), 17 * d, CREAM, align = Paint.Align.CENTER, wide = glass.width() - 60 * d)
        c.restore()
    }

    private fun near(x: Float) = max(0f, 1 - abs(x - glass.centerX()) / (glass.width() * .5f))

    /** Words of the scale; the needle passes behind them. */
    private fun scale(c: Canvas, s: String, x: Float, y: Float, size: Float, alpha: Float, wide: Float = 0f) {
        text.textSize = size
        text.typeface = serif
        text.textAlign = Paint.Align.CENTER
        val t = if (wide > 0) fit(s, wide) else s
        if (abs(x - glass.centerX()) < text.measureText(t) / 2 + 6 * d) {
            text.style = Paint.Style.STROKE
            text.strokeWidth = 6 * d
            text.color = 0xFF2B1709.toInt()
            c.drawText(t, x, y, text)
        }
        text.style = Paint.Style.FILL
        text.color = alpha(CREAM, alpha)
        c.drawText(t, x, y, text)
    }

    private fun frequencies(c: Canvas, mid: Float, y: Float) {
        line.color = 0xBFFFE9BC.toInt()
        line.strokeWidth = 1.5f * d
        c.drawLine(glass.left, y, glass.right, y, line)
        val half = glass.width() / 2 / d
        val from = max(865, (((at - half) / Strip.MHZ + Strip.LOW) * 10).toInt() - 5)
        val to = minOf(1085, (((at + half) / Strip.MHZ + Strip.LOW) * 10).toInt() + 5)
        for (f in from..to) {
            val x = mid + (Strip.xOf(f / 10.0) - at) * d
            val big = f % 10 == 0
            line.color = alpha(CREAM, if (big) .95f else .5f)
            line.strokeWidth = (if (big) 2.5f else 1.2f) * d
            c.drawLine(x, y, x, y + (if (big) 18 else if (f % 5 == 0) 13 else 8) * d, line)
            if (big) scale(c, "${f / 10}", x, y + 39 * d, 21 * d, .55f + .45f * near(x))
        }
    }

    private fun places(c: Canvas, mid: Float, y: Float) {
        line.color = 0xBFFFE9BC.toInt()
        line.strokeWidth = 1.5f * d
        c.drawLine(glass.left, y, glass.right, y, line)
        val half = glass.width() / 2 / d
        line.color = alpha(CREAM, .3f)
        line.strokeWidth = d
        var k = floor((at - half) / 16).toInt()
        while (k * 16 < at + half) { val x = mid + (k * 16f - at) * d; c.drawLine(x, y, x, y + 5 * d, line); k++ }
        for (g in strip.groups) {
            val a = mid + (strip.spots[g.first].x - at) * d
            val b = mid + (strip.spots[g.last].x - at) * d
            if (b < glass.left - 160 * d || a > glass.right + 160 * d) continue
            val over = if (g.first < g.last) 12 * d else 0f
            val m = mid.coerceIn(a, b)
            line.color = alpha(CREAM, .9f)
            line.strokeWidth = 2.5f * d
            c.drawLine(a - over, y + 11 * d, b + over, y + 11 * d, line)
            c.drawLine(m, y, m, y + 11 * d, line)
            scale(c, strip.spots[g.first].place, m, y + 30 * d, 17 * d, .55f + .45f * near(m), 200 * d)
            val lon = strip.spots[g.first].lon?.roundToInt() ?: continue
            scale(c, if (lon == 0) "0°" else "${abs(lon)}${tr(if (lon < 0) "° W" else "° E")}", m, y + 44 * d, 11 * d, .72f)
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
        val a = if (on) 1f else if (s.station == null) .4f else .62f + .38f * near(x)
        val side = logo * (if (on) 1 + .22f * tuned else 1f)
        val all = if (bare) side else wide[i] - logo + side
        val left = x - all / 2
        val foot = y - 9 * d - high * at3.row[i]
        val top = foot - side
        line.color = if (on) 0xFFFFF3D2.toInt() else alpha(CREAM, a * .55f)
        line.strokeWidth = (if (on) 2.5f else 1.2f) * d
        c.drawLine(x, foot + 2 * d, x, y, line)
        p.color = if (on) 0xFFFFF3D2.toInt() else alpha(CREAM, a)
        c.drawCircle(x, y, (if (on) 5.5f else 3.5f) * d, p)
        if (on) {
            p.color = 0xFF2B1709.toInt()
            box.set(left - 6 * d, top - 5 * d, left + all + 8 * d, foot + 5 * d)
            c.drawRoundRect(box, 9 * d, 9 * d, p)
        }
        plaque(c, s.name, s.icon, left, top, side, a)
        if (!bare) write(c, names[i], left + side + 7 * d, top + side / 2 + 5 * d, 15 * d, if (on) 0xFFFFFAF0.toInt() else CREAM, a, serif)
    }

    /** Below the glass: the magic eye, the station in large letters, the knob. */
    private fun under(c: Canvas, tuned: Float) {
        val cy = (glass.bottom + set.bottom) / 2
        eye(c, set.left + 56 * d, cy, tuned)
        knob(c, set.right - 60 * d, cy)
        val spot = strip.spots.getOrNull(here)
        val s = station
        val name = if (key >= 0) s?.name else spot?.name
        name ?: return
        val x = set.left + 106 * d
        plaque(c, name, if (key >= 0) s?.icon ?: "" else spot?.icon ?: "", x, cy - 38 * d, 76 * d)
        val tx = x + 92 * d
        val room = set.right - 112 * d - tx
        val kept = s != null && s.url in kept
        write(c, name, tx, cy - 10 * d, 27 * d, 0xFFFFF6E3.toInt(), wide = room - 30 * d)
        if (kept) heart(c, tx + minOf(text.measureText(name), room - 30 * d) + 10 * d, cy - 28 * d, 18 * d, AMBER)
        val same = spot != null && spot.key == s?.url
        val place = if (key >= 0 && !same) where(s, 0.0, "") else where(s, spot?.mhz ?: 0.0, spot?.place ?: "")
        write(c, (if (s == null) listOf(place, tr("Its stream on the internet is not known.")) else listOf(place, about(s))).filter { it.isNotEmpty() }.joinToString("  ·  "),
            tx, cy + 12 * d, 14 * d, 0xFFF3DCB8.toInt(), wide = room)
        val now = if (s == null) "" else if (live == s.url) song.ifEmpty { tr("Now playing") } else if (opening == s.url) tr("Opening…") else ""
        write(c, now, tx, cy + 33 * d, 15 * d, 0xFFFFD98A.toInt(), wide = room)
    }

    /** Its shadow closes the better the station is found. */
    private fun eye(c: Canvas, x: Float, y: Float, tuned: Float) {
        val r = 31 * d
        val sound = if (live != null && live == strip.spots.getOrNull(here)?.station?.url && tuned > .9f) 4 * sin(time * 5.9f) * sin(time * 2.4f) else 0f
        val open = ((1 - tuned) * 62 + 7 + sound).coerceIn(0f, 80f)
        p.color = 0xFF4B3012.toInt(); c.drawCircle(x, y, r + 6 * d, p)
        p.color = 0xFFC79A52.toInt(); c.drawCircle(x, y, r + 4 * d, p)
        p.color = 0xFF08120C.toInt(); c.drawCircle(x, y, r, p)
        c.save()
        c.translate(x, y)
        p.shader = green
        box.set(-r * .95f, -r * .95f, r * .95f, r * .95f)
        c.drawArc(box, open, 180 - 2 * open, true, p)
        c.drawArc(box, 180 + open, 180 - 2 * open, true, p)
        p.shader = null
        c.restore()
        p.color = 0xFF06090A.toInt(); c.drawCircle(x, y, r * .33f, p)
    }

    private fun knob(c: Canvas, x: Float, y: Float) {
        val r = 38 * d
        p.color = 0x59000000; c.drawCircle(x, y + 4 * d, r, p)
        p.color = 0xFF2A1810.toInt(); c.drawCircle(x, y, r, p)
        line.color = 0xFF6A4630.toInt()
        line.strokeWidth = 2.4f * d
        for (i in 0 until 30) {
            val a = (i * 12 + turn) * PI.toFloat() / 180
            c.drawLine(x + cos(a) * r * .76f, y + sin(a) * r * .76f, x + cos(a) * r * .94f, y + sin(a) * r * .94f, line)
        }
        c.save()
        c.translate(x, y)
        p.color = Color.WHITE
        p.shader = brass
        c.drawCircle(0f, 0f, r * .7f, p)
        p.shader = null
        c.restore()
        val a = (turn - 90) * PI.toFloat() / 180
        line.color = 0xFF5E3513.toInt()
        line.strokeWidth = 4.5f * d
        c.drawLine(x + cos(a) * r * .34f, y + sin(a) * r * .34f, x + cos(a) * r * .6f, y + sin(a) * r * .6f, line)
    }

    /** The favourites as keys of ivory; the one that plays stays down. */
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
            p.color = 0xFFA28F6C.toInt()
            box.set(0f, 6 * d, wide, if (down) 60 * d else 64 * d)
            c.drawRoundRect(box, 8 * d, 8 * d, p)
            p.color = Color.WHITE
            p.shader = if (down) gold else ivory
            box.set(0f, 0f, wide, 58 * d)
            c.drawRoundRect(box, 7 * d, 7 * d, p)
            p.shader = null
            plaque(c, s.name, s.icon, 8 * d, 9 * d, 40 * d)
            val mhz = if (strip.air) strip.spots.getOrNull(strip.find(s.url))?.mhz ?: 0.0 else 0.0
            write(c, s.name, 56 * d, 27 * d, 13 * d, 0xFF2A1B0E.toInt(), wide = wide - 62 * d)
            write(c, if (mhz > 0) "${Radio.mhz(mhz)} MHz" else s.city.ifEmpty { landOf(s) }.ifEmpty { tr("Internet radio") }, 56 * d, 44 * d, 11 * d, 0xFF5D4A33.toInt(), wide = wide - 62 * d)
            if (on) {
                line.color = Color.WHITE
                line.strokeWidth = 3 * d
                box.set(-1 * d, -1 * d, wide + d, 65 * d)
                c.drawRoundRect(box, 9 * d, 9 * d, line)
            }
            c.restore()
        }
        c.restore()
        return first != goal
    }
}

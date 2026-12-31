package hu.otthon.launcher.music

import hu.otthon.launcher.ui.Edge
import hu.otthon.launcher.ui.C
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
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
 * The radio as a receiver of the late seventies: a front of brushed aluminium in a case of
 * walnut, behind glass a scale lit warmly from below, and under it a tuning meter, a display of
 * amber points, two keys and a toggle switch; below, keys of metal for the favourites. What
 * stands still is drawn once ([RadioBaked]), the moving parts are pictures ([RadioParts]). Left and right turn to the next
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
    private var logo = 1f
    private var high = 1f
    private val meter = RectF()
    private val display = RectF()
    private val badge = RectF()
    private val info = RectF()
    private val like = RectF()
    private val toggle = RectF()
    private val points = Points()
    private var needle: Shader? = null
    private var glow: Shader? = null
    private var slide: Shader? = null
    private var skirt: Shader? = null
    private var hollow: Shader? = null
    private var brim: Shader? = null
    private var frame: Shader? = null
    private var unlit: Shader? = null
    private var lit: Shader? = null

    private var parts: RadioParts? = null
    private var baked: RadioBaked? = null
    private var plan: RadioPlan? = null
    /** Counts what was asked to be drawn: only the last one is wanted. */
    @Volatile private var turnOf = 0
    /** Until the pictures are ready the front is drawn plainly. */
    private var plain = RadioFront(d, null)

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

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (baked == null) bake()
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        turnOf++
        baked = null
        parts = null
        plain = RadioFront(d, null)
    }

    /** The front is drawn off the screen's thread. */
    private fun bake() {
        baked = null
        val at = plan ?: return
        val mine = ++turnOf
        val had = parts
        kotlin.concurrent.thread(name = "radio-front") {
            val all = had ?: RadioParts(context)
            // two at once would need twice the memory
            val done = synchronized(BAKING) { if (mine != turnOf) null else try { RadioBaked(d, all, at) } catch (e: OutOfMemoryError) { null } }
            post {
                if (!isAttachedToWindow) return@post
                if (parts == null) { parts = all; plain = RadioFront(d, all) }
                if (mine == turnOf) baked = done
                invalidate()
            }
        }
    }

    private fun layOut() {
        if (width == 0) return
        val low = if (keys.isEmpty()) 40 * d else 116 * d
        set.set(Edge.SIDE * d, 76 * d, width - Edge.SIDE * d, height - low)
        glass.set(set.left + 14 * d, set.top + 14 * d, set.right - 14 * d, set.bottom - 104 * d)
        val mid = (glass.bottom + set.bottom) / 2
        meter.set(set.left + 18 * d, mid - 38 * d, set.left + 126 * d, mid + 38 * d)
        badge.set(set.left + 140 * d, meter.top, set.left + 216 * d, meter.bottom)
        toggle.set(set.right - 160 * d, meter.top, set.right - 110 * d, meter.bottom)
        val right = if (airs) set.right - 170 * d else set.right - 114 * d
        like.set(right - 44 * d, mid - 17 * d, right, mid + 27 * d)
        info.set(like)
        info.offset(-54 * d, 0f)
        display.set(set.left + 230 * d, meter.top, info.left - 16 * d, meter.bottom)
        high = (glass.height() * .665f - 20 * d) / 3
        logo = minOf(high - 9 * d, 46 * d)
        // these are drawn with their own place moved to the origin
        needle = RadioFront.along(-1.6f * d, 1.6f * d, 0f to 0xFF9E1604, .35f to 0xFFFF6A45, .6f to 0xFFE22D0F, 1f to 0xFF8E1202)
        glow = RadioFront.along(-11 * d, 11 * d, 0f to 0x00FF3A14L, .5f to 0x59FF3A14L, 1f to 0x00FF3A14L)
        slide = RadioFront.down(d, 11 * d, 0f to 0xFFF4F5F5, .5f to 0xFFA2A8AC, 1f to 0xFF70767A)
        skirt = RadioFront.down(50 * d, 64 * d, 0f to 0xFF7C8286, 1f to 0xFF3B4043)
        val q = KNOB * .092f * d
        brim = RadioFront.down(-q, q, 0f to 0xFF6E7478, 1f to 0xFFFFFFFF)
        hollow = RadioFront.down(-q, q, 0f to 0xFF3A3F43, .5f to 0xFF9BA1A5, 1f to 0xFFE6E8E9)
        frame = RadioFront.down(-d, 5 * d, 0f to 0xFF50565A, 1f to 0xFFFFFFFF)
        unlit = RadioFront.down(0f, 4 * d, 0f to 0xFF2A0C07, 1f to 0xFF6B2416)
        lit = RadioFront.down(0f, 4 * d, 0f to 0xFFFFC79A, 1f to 0xFFFF5A30)
        plan = RadioPlan(RectF(set), RectF(glass), RectF(meter), RectF(badge), RectF(display), (set.width() - 30 * d) / 6)
        if (isAttachedToWindow) bake()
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

        val done = baked
        if (done != null) { p.color = Color.WHITE; c.drawBitmap(done.cabinet, done.x, done.y, p) } else plan?.let { plain.cabinet(c, it) }
        glass(c, tuned)
        if (isFocused && key < 0 && part < 0) {
            line.color = INK
            line.strokeWidth = 6 * d
            box.set(glass)
            box.inset(3 * d, 3 * d)
            c.drawRoundRect(box, 4 * d, 4 * d, line)
            line.color = Color.WHITE
            line.strokeWidth = 4 * d
            box.inset(-d, -d)
            c.drawRoundRect(box, 4 * d, 4 * d, line)
        }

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
        c.clipRect(glass)
        light(c, mid, top + glass.height() * .7f, 260 * d, 0xFFFFF8DE.toInt(), .25f + .35f * tuned)
        // the needle, under the writing: it hangs from a slide in the slot, and stands before the sheet, so its shadow lies beside it
        val foot = glass.bottom - 30 * d
        c.save()
        c.translate(mid, top)
        val long = foot - top
        p.color = 0x14000000
        for (i in 0..3) c.drawRect((2.6f + i) * d, 5 * d, (5.2f + i) * d, long + 3 * d, p)
        fun shaded(s: Shader?, l: Float, t: Float, r: Float, b: Float, round: Float = 0f) { p.color = Color.BLACK; p.shader = s; c.drawRoundRect(l, t, r, b, round, round, p); p.shader = null }
        shaded(glow, -11 * d, 5 * d, 11 * d, long)
        shaded(needle, -1.6f * d, 5 * d, 1.6f * d, long)
        p.color = 0x4D000000
        c.drawRoundRect(-12 * d, 2.5f * d, 14 * d, 12.5f * d, 2 * d, 2 * d, p)
        shaded(slide, -13 * d, d, 13 * d, 11 * d, 2 * d)
        for (i in -2..2) {
            p.color = 0x99000000.toInt(); c.drawRect(i * 3.4f * d, 3.5f * d, (i * 3.4f + .8f) * d, 8.5f * d, p)
            p.color = 0x99FFFFFF.toInt(); c.drawRect((i * 3.4f + .8f) * d, 3.5f * d, (i * 3.4f + 1.4f) * d, 8.5f * d, p)
        }
        c.restore()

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
        pane(c, baked?.scale, glass.left, glass.top, glass.width(), glass.height()) { w, h -> plain.pane(c, w, h, .13f, 18f) }
        if (note.isNotEmpty()) write(c, tr(note), mid, glass.centerY(), 17 * d, INK, align = Paint.Align.CENTER, wide = glass.width() - 60 * d)
        c.restore()
    }

    /** The glass over a window; [plainly]: how it is drawn while its picture is not ready. */
    private inline fun pane(c: Canvas, b: Bitmap?, x: Float, y: Float, w: Float, h: Float, plainly: (Float, Float) -> Unit) {
        if (b != null) {
            p.color = Color.WHITE
            box.set(x, y, x + w, y + h)
            c.drawBitmap(b, null, box, p)
            return
        }
        c.save()
        c.translate(x, y)
        plainly(w, h)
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
        // it stands a little before the sheet
        if (!LowRam.lite) for (k in 1..3) {
            p.color = alpha(Color.BLACK, .1f * a)
            box.set(left - k * .5f * d, top + (1 + k * .8f) * d, left + (if (on) all + 8 * d else side) + k * .5f * d, top + (1 + k * 1.1f) * d + side + if (on) 5 * d else 0f)
            c.drawRoundRect(box, side * .17f, side * .17f, p)
        }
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
        knob(c, set.right - 60 * d, meter.centerY())
        val s = station
        var moves = if (airs) switch(c, dt) else false
        val liked = s != null && s.url in kept
        val to = if (liked) 1f else 0f
        lamp += (to - lamp) * ease(dt, 14f)
        if (abs(to - lamp) < .02f) lamp = to else moves = true
        val down = android.os.SystemClock.uptimeMillis() - pressed < 160
        push(c, info, part == INFO, down, s != null, false)
        push(c, like, part == HEART_KEY, down, s != null, liked)
        val spot = strip.spots.getOrNull(here)
        val x = display.left + 14 * d
        val room = display.width() - 28 * d
        points.dark(c, x, display.top + 6 * d, room)
        fun glazed() {
            pane(c, baked?.logo, badge.left + 3 * d, badge.top + 3 * d, badge.width() - 6 * d, badge.height() - 6 * d) { w, h -> plain.pane(c, w, h, .10f, 5f) }
            pane(c, baked?.display, display.left + 3 * d, display.top + 3 * d, display.width() - 6 * d, display.height() - 6 * d) { w, h -> plain.pane(c, w, h, .09f, 8f) }
        }
        val name = (if (key >= 0) s?.name else spot?.name) 
        if (name == null) { glazed(); return moves || down }
        plaque(c, name, if (key >= 0) s?.icon ?: "" else spot?.icon ?: "", badge.left + 3 * d, badge.top + 3 * d, badge.width() - 6 * d)
        val now = if (s == null) "" else if (live == s.url) song.ifEmpty { tr("Now playing") } else if (opening == s.url) tr("Opening…") else ""
        moves = points.lit(c, name, x, display.top + 6 * d, room) || moves
        // without the third line the second stands in the middle of its place
        val y = display.top + if (now.isEmpty()) 7 * d else 0f
        val same = spot != null && spot.key == s?.url
        val place = if (key >= 0 && !same) where(s, 0.0, "") else where(s, spot?.mhz ?: 0.0, spot?.place ?: "")
        write(c, (if (s == null) listOf(place, tr("Its stream on the internet is not known.")) else listOf(place, about(s))).filter { it.isNotEmpty() }.joinToString("  ·  "),
            x, y + 52 * d, 13 * d, 0xFFE6CFA4.toInt(), wide = room)
        write(c, now, x, y + 70 * d, 13.5f * d, 0xFFFFF3DC.toInt(), wide = room)
        glazed()
        return moves || down
    }

    /** A key of metal: the heart has a lamp over it, the other one tells about the station. */
    private fun push(c: Canvas, at: RectF, on: Boolean, pressed: Boolean, works: Boolean, liked: Boolean) {
        val down = on && pressed
        val heart = at === like
        c.save()
        c.translate(at.left, at.top)
        if (heart) lamp(c, 15 * d, -14 * d, 14 * d, lamp)
        if (!RadioFront.piece(c, p, parts?.key, if (down) 1 else 0, 0, 22 * d, 22 * d, 44 * d * 2.9f / 2.1f)) {
            box.set(0f, 0f, 44 * d, 44 * d)
            p.color = 0xFF0A0A0B.toInt(); c.drawRoundRect(box, 5 * d, 5 * d, p)
            box.inset(2 * d, 2 * d)
            p.color = 0xFFC9CDD0.toInt(); c.drawRoundRect(box, 4 * d, 4 * d, p)
        }
        c.translate(22 * d, 22 * d + if (down) .7f * d else 0f)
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

    /** A small lamp behind red glass in a frame of metal; [on]: how bright. */
    private fun lamp(c: Canvas, x: Float, y: Float, w: Float, on: Float) {
        val h = 4 * d
        c.save()
        c.translate(x, y)
        fun bar(out: Float, shader: Shader?, color: Int) {
            p.color = color
            p.shader = shader
            c.drawRoundRect(-out, -out, w + out, h + out, h / 2 + out, h / 2 + out, p)
            p.shader = null
        }
        if (on > 0) for (g in 4 downTo 1) bar(g * 2 * d, null, alpha(0xFFFF4A26.toInt(), .13f * on))
        bar(d, frame, Color.BLACK)
        bar(0f, unlit, Color.BLACK)
        if (on > 0) bar(0f, lit, alpha(Color.BLACK, on))
        p.color = alpha(Color.WHITE, .22f + .28f * on)
        c.drawRoundRect(w * .16f, h * .14f, w * .84f, h * .38f, h * .12f, h * .12f, p)
        c.restore()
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
        write(c, "FM", x, toggle.top + 10 * d, 12 * d, ENGRAVED, if (fm) 1f else .62f, if (fm) strong else print, Paint.Align.CENTER)
        write(c, "Internet", x, toggle.bottom - 2 * d, 12 * d, ENGRAVED, if (fm) .62f else 1f, if (fm) print else strong, Paint.Align.CENTER)
        // at its ends the bat lies, in between it points at whoever looks
        val y = toggle.centerY() - d
        val r = 15 * d
        if (!RadioFront.piece(c, p, parts?.lever, ((lever.coerceIn(-1f, 1f) + 1) * 4).roundToInt(), 0, x, y, r * 2 * 1.5f / .86f)) {
            p.color = 0xFF8B9196.toInt(); c.drawCircle(x, y, r, p)
            p.color = 0xFFF2F3F4.toInt(); c.drawCircle(x, y + lever * r * .8f, r * .4f, p)
        }
        if (part == SWITCH && isFocused) chosen(c, toggle.left - 4 * d, toggle.top - 4 * d, toggle.right + 4 * d, toggle.bottom + 4 * d)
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

    /** Where the cursor is: white, with a dark edge so that it is not lost on the metal. */
    private fun chosen(c: Canvas, l: Float, t: Float, r: Float, b: Float) {
        line.color = 0xFF101214.toInt()
        line.strokeWidth = 6 * d
        box.set(l, t, r, b)
        c.drawRoundRect(box, 7 * d, 7 * d, line)
        line.color = Color.WHITE
        line.strokeWidth = 3 * d
        box.inset(-d, -d)
        c.drawRoundRect(box, 8 * d, 8 * d, line)
    }

    /** Its needle stands in the middle on a station, and leans to the side where the station is; then the lamp is lit too. */
    private fun meter(c: Canvas, tuned: Float) {
        val l = meter.left + 3 * d
        val t = meter.top + 3 * d
        val w = meter.width() - 6 * d
        val h = meter.height() - 6 * d
        val u = meter.height() / 92
        val x = meter.centerX()
        val y = meter.top + meter.height() * 1.08f
        val from = meter.height() * .1f
        val to = meter.height() * .80f + 7 * u
        c.save()
        c.clipRect(l, t, l + w, t + h)
        // while the station is heard the needle trembles a little
        val sound = if (live != null && live == strip.spots.getOrNull(here)?.station?.url && tuned > .9f) .025f * sin(time * 5.9f) * sin(time * 2.4f) else 0f
        val off = (strip.spots.getOrNull(here)?.let { (it.x - at) / 44 } ?: 1f).coerceIn(-1f, 1f) + sound
        val a = (off * 42 - 90) * PI.toFloat() / 180
        fun ray(right: Float, low: Float) = c.drawLine(x + cos(a) * from + right, y + sin(a) * from + low, x + cos(a) * to + right, y + sin(a) * to + low, line)
        line.color = 0x1C000000
        line.strokeWidth = 2 * u
        for (i in 0..2) ray((1.6f + i * .5f) * u, 3 * u)
        line.color = 0xFF14100E.toInt()
        line.strokeWidth = 1.5f * u
        ray(0f, 0f)
        pane(c, baked?.meter, l, t, w, h) { a1, b1 -> plain.meterPane(c, a1, b1) }
        write(c, tr("Tuning"), x, t + h * RadioFront.METER_FOOT + 13.5f * d, 12 * d, CREAM, face = print, align = Paint.Align.CENTER, wide = w - 8 * d)
        if (tuned > .9f) {
            val lx = l + w - 10 * d
            val ly = t + 9 * d
            light(c, lx, ly, 11 * d, 0xFFFF4A26.toInt(), .8f)
            p.color = 0xFFFF5A36.toInt(); c.drawCircle(lx, ly, 3.6f * d, p)
            p.color = 0xFFFFE6D0.toInt(); c.drawCircle(lx - d, ly - 1.2f * d, 1.1f * d, p)
        }
        c.restore()
    }

    /** Turned from solid aluminium: the light on it stands still while its teeth and its mark go by. */
    private fun knob(c: Canvas, x: Float, y: Float) {
        val r = KNOB * d
        // a tooth is four degrees wide, and there is a picture for each of them
        if (!RadioFront.piece(c, p, parts?.knob, Math.floorMod(floor(-turn).toInt(), 4), 0, x, y, r * 2 * 1.45f / 1.085f)) {
            p.color = 0xFF1B1D1F.toInt(); c.drawCircle(x, y, r, p)
            p.color = 0xFFC4C8CB.toInt(); c.drawCircle(x, y, r * .8f, p)
        }
        // a hollow for the finger: its upper edge is dark, its lower one catches the light
        val a = (turn - 90) * PI.toFloat() / 180
        c.save()
        c.translate(x + cos(a) * r * .56f, y + sin(a) * r * .56f)
        p.color = Color.BLACK
        p.shader = brim
        c.drawCircle(0f, 0f, r * .103f, p)
        p.shader = hollow
        c.drawCircle(0f, 0f, r * .092f, p)
        p.shader = null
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
            // the dark slot it moves in, its front side and its top
            p.color = 0xFF040404.toInt()
            c.drawRect(-3 * d, (if (down) -7 else -3) * d, wide + 3 * d, (if (down) 63 else 67) * d, p)
            p.color = Color.BLACK
            p.shader = skirt
            box.set(0f, 6 * d, wide, if (down) 60 * d else 64 * d)
            c.drawRoundRect(box, 5 * d, 5 * d, p)
            p.shader = null
            box.set(0f, 0f, wide, 58 * d)
            baked?.let { p.color = Color.WHITE; c.drawBitmap(it.keys[i % 3], null, box, p) } ?: plain.metal(c, RectF(box), 4 * d, false, i % 3 + 1)
            if (down) { p.color = 0x1A000000; box.set(0f, 0f, wide, 58 * d); c.drawRoundRect(box, 4 * d, 4 * d, p) }
            plaque(c, s.name, s.icon, 8 * d, 9 * d, 40 * d)
            val mhz = if (strip.air) strip.spots.getOrNull(strip.find(s))?.mhz ?: 0.0 else 0.0
            write(c, s.name, 56 * d, 29 * d, 13 * d, 0xFF15191C.toInt(), wide = wide - 62 * d)
            write(c, if (mhz > 0) "${Radio.mhz(mhz)} MHz" else s.city.ifEmpty { landOf(s) }.ifEmpty { tr("Internet radio") }, 56 * d, 46 * d, 11 * d, 0xFF1D2225.toInt(), wide = wide - 62 * d)
            lamp(c, wide - 24 * d, 7 * d, 16 * d, if (down) 1f else 0f)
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
        /** Held while a front is drawn. */
        val BAKING = Any()
        /** What is cut into the metal. */
        const val ENGRAVED = 0xFF23282C.toInt()
        /** So long a name stands before it runs, in ms. */
        const val PAUSE = 2500L
        /** Half the knob's width, in dp. */
        const val KNOB = 40f
        /** The print on the lit scale. */
        const val INK = 0xFF2A1606.toInt()
    }
}

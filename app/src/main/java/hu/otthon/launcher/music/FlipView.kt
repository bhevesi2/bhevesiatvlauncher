package hu.otthon.launcher.music

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Shader
import android.graphics.Typeface
import android.os.SystemClock
import hu.otthon.launcher.base.LowRam
import hu.otthon.launcher.core.Flip
import hu.otthon.launcher.core.MapAlbum
import hu.otthon.launcher.core.Way
import hu.otthon.launcher.ui.C
import hu.otthon.launcher.ui.CachedShader
import hu.otthon.launcher.ui.Edge
import hu.otthon.launcher.ui.mixKey
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlin.math.sin

/**
 * The library as a row of covers on a floor like a mirror: one stands in front, the others are
 * turned away on both sides of it. Left and right leaf through them (held, from letter to letter
 * or from year to year), OK turns the one in front over: on its back are the songs, to play one
 * of them or the whole album. The room takes the cover's colour.
 */
internal class FlipView(ctx: Context, covers: Covers, private val row: Flip) : MapView(ctx, covers) {
    private var front = 0
    /** Which cover is in front; between two of them while they turn. */
    private var at = 0f
    private var arrived = 0L
    /** The cover in front shows its back, or is to; and how far it has turned, 0 to 1. */
    private var over = false
    private var turned = 0f
    /** The line the cursor is on: 0 the whole album, then the songs. And the line at the top of the list. */
    private var line1 = 0
    private var first = 0f
    private var markUntil = 0L

    private var ground = NEUTRAL
    private val room = CachedShader()
    private val fade = CachedShader()
    private val place = Matrix()
    private val values = FloatArray(9)
    private val part = Rect()

    private var size = 1f
    private var cx = 0f
    private var cy = 0f
    private var reach = 6
    /** In pixels: the cover in front, and those beside it, which are seen from the side. */
    private var large = 1
    private var small = 1

    override val album: MapAlbum? get() = row.albums.getOrNull(front)

    override fun goTo(id: Int) {
        val i = row.albums.indexOfFirst { it.id == id }
        if (i < 0) return
        front = i
        at = i.toFloat()
        close()
    }

    override fun tell() {
        val a = album ?: return
        said(a.title, a.line(), if (over) "OK: play · Back: the cover · hold OK: more" else "OK: its songs · hold OK: more")
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        val top = (Edge.TOP + Edge.HEAD + 18) * d
        size = min((h - top) / 1.52f, w * .4f)
        cx = w / 2f
        cy = top + size / 2
        reach = (cx / (size * STEP) + 1).toInt().coerceIn(4, if (LowRam.on) 6 else 9)
        large = min(size.roundToInt(), if (LowRam.on) 420 else 720)
        small = min((size * .6f).roundToInt(), if (LowRam.on) 240 else 400)
    }

    /** The cover turns its face to the front again. */
    private fun close() {
        if (over) { over = false; tell() }
        invalidate()
    }

    private fun open() {
        if (over || album == null) return
        over = true
        line1 = 0
        first = 0f
        tell()
        invalidate()
    }

    override fun back(): Boolean = over.also { close() }

    override fun move(way: Way, fast: Boolean): Boolean {
        if (over && way.dy != 0) {
            line1 = (line1 + way.dy).coerceIn(0, album?.let { covers.songsOf(it, this) }?.size ?: 0)
            return true
        }
        when (way) {
            Way.LEFT, Way.RIGHT -> {
                val to = if (fast) row.jump(front, way.dx) else row.step(front, way.dx)
                if (to == front) return true
                over = false
                turned = 0f
                front = to
                // of a long way only the end is seen
                if (abs(front - at) > FAR) at = front - sign(front - at) * FAR
                arrived = SystemClock.uptimeMillis()
                if (fast) markUntil = arrived + 900
                tell()
            }
            Way.DOWN -> if (!fast) open()
            Way.UP -> return false
        }
        return true
    }

    override fun ok() {
        val a = album ?: return
        if (!over) return open()
        if (line1 == 0) covers.does.play(a)
        else covers.songsOf(a, this)?.getOrNull(line1 - 1)?.let { covers.does.playFrom(a, it, line1 - 1) }
    }

    override fun paint(c: Canvas, w: Float, h: Float, dt: Float): Boolean {
        val a = album ?: return false
        at += (front - at) * ease(dt, 9f)
        var moves = abs(front - at) > .002f
        if (!moves) at = front.toFloat()
        val to = if (over) 1f else 0f
        if (turned != to) {
            turned = if (calm) to else (turned + (if (over) dt else -dt) / TURNING).coerceIn(0f, 1f)
            moves = true
        }
        if (over) moves = scroll(a, dt) || moves

        // the room follows the cover in front, once there is one
        val tone = covers.accent(a)?.let { mix(it, 0xFF0A0A12.toInt(), .72f) } ?: ground
        if (ground != tone) {
            val was = ground
            ground = mix(ground, tone, ease(dt, 5f))
            if (ground == was) ground = tone
            moves = true
        }
        val foot = cy + size / 2
        p.color = -1
        p.shader = room.get(mixKey(mixKey(1L, ground), h)) {
            LinearGradient(0f, 0f, 0f, h, intArrayOf(NIGHT, ground, ground, mix(NIGHT, ground, .4f)), floatArrayOf(0f, cy / h, min(.98f, (foot + size * .3f) / h), 1f), Shader.TileMode.CLAMP)
        }
        c.drawRect(0f, 0f, w, h, p)
        p.shader = null

        // the farthest first; the one in front lies over all
        val middle = at.roundToInt()
        for (k in reach downTo 0) for (i in if (k == 0) intArrayOf(middle) else intArrayOf(middle - k, middle + k)) if (i in row.albums.indices) cover(c, i, !moves)
        // those that come next are fetched when nothing else is wanted
        if (!moves) for (k in 1..4) for (i in intArrayOf(middle - reach - k, middle + reach + k)) row.albums.getOrNull(i)?.let { covers.of(it, small, false, this) }

        val t = SystemClock.uptimeMillis()
        if (t < markUntil) {
            words(c, row.mark(front), cx, cy + 26 * d, 76 * d, 1f, 260 * d)
            postInvalidateDelayed(markUntil - t + 20)
        }
        // the large picture is asked for when the row has come to rest
        if (t - arrived < REST) postInvalidateDelayed(REST - (t - arrived) + 10)
        return moves
    }

    /** One cover where it stands in the room, and what the floor shows of it. */
    private fun cover(c: Canvas, i: Int, still: Boolean) {
        val a = row.albums[i]
        val far = i - at
        val e = far.coerceIn(-1f, 1f)
        // starts and ends softly
        val round = if (i == front) turned * turned * (3 - 2 * turned) else 0f
        // the others step back into the dark while one is read
        val dark = (min(1f, abs(far)) * (.3f + .3f * turned) + max(0f, abs(far) - 1) * .07f).coerceAtMost(.85f)
        val half = size / 2
        val mirror = size * .36f
        val gap = size * .012f
        val rest = still && i == front && SystemClock.uptimeMillis() - arrived >= REST
        val back = round > .5f
        // the back is wider than the cover: a song's name needs the room
        val wide = half * (1 + WIDER * round)
        val b = (if (rest) covers.of(a, large, false, this) else covers.ready(a, large)) ?: covers.of(a, small, false, this)

        c.save()
        c.concat(pose((e * .66f + (far - e) * STEP) * size, -(abs(e) * .5f + abs(far - e) * .045f) * size, -e * TURN + if (back) (round - 1) * PI else round * PI))
        if (!LowRam.lite) {
            c.save()
            c.translate(0f, 2 * half + gap)
            c.scale(1f, -1f)
            box.set(-wide, half - mirror, wide, half)
            p.color = -1
            if (back) { p.color = paper(); c.drawRect(box, p) }
            else if (b != null) { part.set(0, (b.image.height * (1 - mirror / size)).toInt(), b.image.width, b.image.height); c.drawBitmap(b.image, part, box, p) }
            else { p.color = EMPTY; c.drawRect(box, p) }
            c.restore()
            // soon lost in the floor
            p.color = -1
            p.shader = fade.get(mixKey(mixKey(2L, ground), size)) {
                LinearGradient(0f, half + gap, 0f, half + gap + mirror, alpha(ground, .66f), ground, Shader.TileMode.CLAMP)
            }
            c.drawRect(-wide - d, half + gap, wide + d, half + gap + mirror + d, p)
            p.shader = null
        }
        box.set(-wide, -half, wide, half)
        p.color = -1
        if (back) list(c, a, wide, half) else if (b != null) c.drawBitmap(b.image, null, box, p) else { p.color = EMPTY; c.drawRect(box, p) }
        if (dark > .01f) { box.set(-wide, -half, wide, half); p.color = alpha(NIGHT, dark); c.drawRect(box, p) }
        line.strokeJoin = Paint.Join.MITER
        if (a.id == (playing?.albumId ?: 0)) { line.color = GOLD; line.strokeWidth = 3 * d; c.drawRect(-wide + 1.5f * d, -half + 1.5f * d, wide - 1.5f * d, half - 1.5f * d, line) }
        if (i == front && isFocused && !back) { line.color = C.LIGHT; line.strokeWidth = 4 * d; c.drawRect(-wide - 2 * d, -half - 2 * d, wide + 2 * d, half + 2 * d, line) }
        line.strokeJoin = Paint.Join.ROUND
        c.restore()
    }

    // ---------- the back of the cover ----------

    private fun paper() = mix(0xFF14151D.toInt(), ground, .4f)
    /** So many lines are seen at once. */
    private val lines get() = ((size - HEAD * d - 8 * d) / (LINE * d)).toInt().coerceAtLeast(1)

    /** The list follows the cursor; true: it is on its way. */
    private fun scroll(a: MapAlbum, dt: Float): Boolean {
        val all = (covers.songsOf(a, this)?.size ?: 0) + 1
        // a line or two are seen beyond the cursor
        val goal = (line1 - lines / 2).coerceIn(0, max(0, all - lines)).toFloat()
        first += (goal - first) * ease(dt, 12f)
        if (abs(goal - first) < .01f) first = goal
        return first != goal
    }

    private fun list(c: Canvas, a: MapAlbum, wide: Float, half: Float) {
        p.color = paper()
        c.drawRect(box, p)
        val left = -wide + 18 * d
        val right = wide - 18 * d
        word(c, a.title, left, -half + 25 * d, 17 * d, -1, right - left, strong)
        word(c, a.artist, left, -half + 43 * d, 12.5f * d, C.TEXT2, right - left)
        val songs = covers.songsOf(a, this)
        val top = -half + HEAD * d
        val high = LINE * d
        c.save()
        c.clipRect(-wide, top, wide, top + lines * high)
        val here = a.id == (playing?.albumId ?: 0)
        for (i in 0..(songs?.size ?: 0)) {
            val y = top + (i - first) * high
            if (y + high < top || y > top + lines * high) continue
            val on = i == line1 && isFocused
            if (on) { p.color = C.FOCUS_FILL; box.set(-wide + 9 * d, y + d, wide - 9 * d, y + high - d); c.drawRoundRect(box, 7 * d, 7 * d, p) }
            val base = y + high / 2 + 5 * d
            if (i == 0) { word(c, "▶", left, base, 11 * d, if (on) C.DARK else GOLD, 20 * d); word(c, tr("Play the whole album"), left + 26 * d, base, 14 * d, if (on) C.DARK else GOLD, right - left - 26 * d, strong); continue }
            val s = songs!![i - 1]
            val ink = if (on) C.DARK else if (here && s.uri == playing?.uri) GOLD else -1
            word(c, "$i", left, base, 12 * d, alpha(ink, .65f), 24 * d)
            val long = s.data?.optDouble("length", 0.0) ?: 0.0
            val time = if (long >= 1) "%d:%02d".format((long / 60).toInt(), (long % 60).toInt()) else ""
            word(c, time, right, base, 12 * d, alpha(ink, .65f), 60 * d, align = Paint.Align.RIGHT)
            word(c, s.title, left + 26 * d, base, 14 * d, ink, right - left - (if (time.isEmpty()) 26 else 76) * d, strong)
        }
        c.restore()
        if (songs == null || songs.isEmpty()) word(c, tr(if (songs == null) "Loading…" else "No songs found."), left + 26 * d, top + high * 1.5f + 5 * d, 14 * d, C.TEXT2, right - left)
        // more above or below: a thin line shows where this is
        val all = (songs?.size ?: 0) + 1
        if (all > lines) {
            val track = lines * high
            p.color = 0x33FFFFFF
            box.set(wide - 5 * d, top + track * first / all, wide - 2.5f * d, top + track * (first + lines) / all)
            c.drawRoundRect(box, d, d, p)
        }
    }

    private fun word(c: Canvas, s: String, x: Float, y: Float, size: Float, color: Int, wide: Float, face: Typeface = Typeface.DEFAULT, align: Paint.Align = Paint.Align.LEFT) {
        text.style = Paint.Style.FILL
        text.typeface = face
        text.textSize = size
        text.textAlign = align
        text.color = color
        c.drawText(fit(s, wide), x, y, text)
    }

    /** [x] and [z]: the middle of the cover, z grows towards the listener; seen from [EYE] covers in front. */
    private fun pose(x: Float, z: Float, turn: Float): Matrix {
        val eye = size * EYE
        val co = cos(turn)
        val si = sin(turn)
        val q = eye - z
        values[Matrix.MSCALE_X] = (eye * co + cx * si) / q
        values[Matrix.MSKEW_X] = 0f
        values[Matrix.MTRANS_X] = eye * x / q + cx
        values[Matrix.MSKEW_Y] = cy * si / q
        values[Matrix.MSCALE_Y] = eye / q
        values[Matrix.MTRANS_Y] = cy
        values[Matrix.MPERSP_0] = si / q
        values[Matrix.MPERSP_1] = 0f
        values[Matrix.MPERSP_2] = 1f
        place.setValues(values)
        return place
    }

    private companion object {
        const val NIGHT = 0xFF070817.toInt()
        const val NEUTRAL = 0xFF1C1E28.toInt()
        /** A cover that is not here yet. */
        const val EMPTY = 0xFF2A2C36.toInt()
        /** From one of the turned covers to the next, in covers. */
        const val STEP = .27f
        /** How far they are turned away. */
        const val TURN = .98f
        const val EYE = 3.3f
        const val FAR = 16
        const val REST = 260L
        const val PI = kotlin.math.PI.toFloat()
        /** So long the cover turns over, in seconds. */
        const val TURNING = .5f
        /** So much wider is its back. */
        const val WIDER = .42f
        /** On the back, in dp: the album's name, and a line of the list. */
        const val HEAD = 54f
        const val LINE = 26f
    }
}

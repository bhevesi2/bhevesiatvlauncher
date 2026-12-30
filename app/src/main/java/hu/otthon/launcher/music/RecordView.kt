package hu.otthon.launcher.music

import hu.otthon.launcher.ui.Edge
import hu.otthon.launcher.ui.C
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.SweepGradient
import android.os.SystemClock
import hu.otthon.launcher.base.LowRam
import hu.otthon.launcher.core.Discover
import hu.otthon.launcher.core.Magnus
import hu.otthon.launcher.core.MapAlbum
import hu.otthon.launcher.core.Rim
import hu.otthon.launcher.core.Way
import hu.otthon.launcher.ui.CachedShader
import hu.otthon.launcher.ui.mixKey
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sign
import kotlin.math.sin

/**
 * The library as a jukebox: the screen is one great record. The covers stand around its rim, left
 * and right turn it (held, from letter to letter), and OK puts the album in the middle on. Down
 * goes to its songs, a band of the record each; the band that plays opens into its loudness.
 */
internal class RecordView(ctx: Context, covers: Covers, albums: List<MapAlbum>) : MapView(ctx, covers) {
    private val rim = Rim(albums)
    private var at = 0
    /** The song the cursor is at, -1: at the covers. */
    private var song = -1
    private var turn = 0f
    private var spin = 0f
    private var off = 0f
    private var arrived = 0L
    private var letterUntil = 0L

    private var ground = 0xFF24303A.toInt()
    private var accent = GOLD
    private val roomShader = CachedShader()
    private var sheen: Shader? = null
    private val path = Path()
    private val dots = FloatArray(160)

    private var cx = 0f
    private var cy = 0f
    private var big = 1f
    private val gap = .29f

    override val album: MapAlbum? get() = rim.albums.getOrNull(at)

    override fun goTo(id: Int) {
        val i = rim.albums.indexOfFirst { it.id == id }
        if (i < 0) return
        at = i
        turn = i.toFloat()
        song = -1
        invalidate()
    }

    override fun tell() {
        // the label of the record says it
        said("", "", "")
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        cx = w / 2f; cy = h * 1.01f; big = h * .745f
        sheen = SweepGradient(0f, 0f,
            intArrayOf(0x05FFFFFF, 0x05FFFFFF, 0x3DFFFFFF, 0x08FFFFFF, 0x05FFFFFF, 0x30FFFFFF, 0x05FFFFFF, 0x05FFFFFF),
            floatArrayOf(0f, .6f, .67f, .725f, .79f, .845f, .91f, 1f))
    }

    override fun move(way: Way, fast: Boolean): Boolean {
        val a = album ?: return false
        when (way) {
            Way.LEFT, Way.RIGHT -> {
                val to = if (fast) rim.letterFrom(at, way.dx) else rim.step(at, way.dx)
                if (to == at) return true
                at = to
                song = -1
                arrived = SystemClock.uptimeMillis()
                if (fast) letterUntil = arrived + 900
            }
            Way.DOWN -> song = min(song + 1, (covers.songsOf(a, this)?.size ?: 0) - 1)
            Way.UP -> { if (song < 0) return false; song-- }
        }
        return true
    }

    override fun ok() {
        val a = album ?: return
        val s = covers.songsOf(a, this)?.getOrNull(song)
        if (s == null) covers.does.play(a) else covers.does.playFrom(a, s, song)
    }

    override fun back(): Boolean {
        if (song < 0) return false
        song = -1
        invalidate()
        return true
    }

    private fun toward(from: Int, to: Int, k: Float): Int = mix(from, to, k)

    override fun paint(c: Canvas, w: Float, h: Float, dt: Float): Boolean {
        val a = album ?: return false
        val far = rim.apart(at, turn)
        turn += far * ease(dt, 7f)
        var moves = abs(far) > .004f
        if (!moves) turn = at.toFloat()
        val plays = a.id == (playing?.albumId ?: 0)
        val running = playing?.playing == true
        if (running) spin += dt * .5f

        val tone = covers.accent(a) ?: GOLD
        val pace = ease(dt, 5f)
        if (accent != tone) {
            val was = accent
            accent = toward(accent, tone, pace)
            if (accent == was) accent = tone
            moves = true
        }
        ground = mix(accent, 0xFF0A0A10.toInt(), .8f)
        c.drawColor(mix(ground, 0xFF06060A.toInt(), .55f))
        // the room: light rises from behind the record
        p.shader = roomShader.get(mixKey(mixKey(1L, accent), w)) {
            RadialGradient(cx, cy, big * 1.75f, intArrayOf(alpha(accent, .55f), alpha(accent, .55f), alpha(accent, .16f), alpha(accent, 0f)), floatArrayOf(0f, .4f, .67f, 1f), Shader.TileMode.CLAMP)
        }
        c.drawRect(0f, 0f, w, h, p)
        p.shader = null

        c.save()
        c.translate(cx, cy)
        val top = big * .815f
        val low = big * .43f
        p.color = ground
        c.drawCircle(0f, 0f, big * .9f, p)
        line.strokeWidth = d * .8f
        var r = low
        val every = if (LowRam.on) 9 * d else 5 * d
        var g = 0
        while (r < big * .885f) { line.color = if (Discover.noise(g++) > .5f) 0x14FFFFFF else 0x26000000; c.drawCircle(0f, 0f, r, line); r += every }
        p.shader = sheen; p.color = -1
        c.drawCircle(0f, 0f, big * .9f, p)
        p.shader = null
        // the dots on the edge show that it turns
        var n = 0
        for (i in 0 until 150) { val t = i / 150f * 2 * PI.toFloat() + spin; if (sin(t) < .05f && n < dots.size) { dots[n++] = cos(t) * big * .872f; dots[n++] = sin(t) * big * .872f } }
        line.color = accent; line.strokeWidth = big * .0084f + 1.2f * d
        c.drawPoints(dots, 0, n, line)

        // asked for once the record has come to rest: not for every album that flies by
        val still = SystemClock.uptimeMillis() - arrived > 320 && !moves
        val songs = if (still || song >= 0) covers.songsOf(a, this) else null
        if (songs != null) moves = bands(c, w, songs, plays, top, low, dt) || moves
        else if (!still) moves = true
        label(c, a, low, songs)
        covers(c, a)
        c.restore()
        letter(c, a)
        hint(c)
        return moves
    }

    private fun bands(c: Canvas, w: Float, songs: List<Song>, plays: Boolean, top: Float, low: Float, dt: Float): Boolean {
        if (songs.isEmpty()) return false
        val now = if (plays) songs.indexOfFirst { it.uri == playing?.uri } else -1
        val fit = min(songs.size, 6)
        val open = if (now >= 0) 1.5f else 0f
        val unit = min((top - low) / (fit + open), big * .078f)
        val goal = (max(song, if (song < 0 && now >= 0) now else song) - 2).coerceIn(0, max(0, songs.size - fit)).toFloat()
        off += (goal - off) * ease(dt, 9f)
        val moves = abs(goal - off) > .01f
        if (!moves) off = goal
        c.save()
        path.rewind()
        path.addCircle(0f, 0f, top + d, Path.Direction.CW)
        path.addCircle(0f, 0f, low, Path.Direction.CCW)
        path.fillType = Path.FillType.EVEN_ODD
        c.clipPath(path)
        path.fillType = Path.FillType.WINDING
        var r1 = top + off * unit + if (now >= 0 && now < off) min(1f, off - now) * open * unit else 0f
        for ((i, s) in songs.withIndex()) {
            val high = unit * if (i == now) 1 + open else 1f
            val r0 = r1 - high
            if (r0 < top + 2 && r1 > low - 2) {
                line.color = 0x80000000.toInt(); line.strokeWidth = 2 * d
                c.drawCircle(0f, 0f, r1, line)
                val on = i == song && isFocused
                if (i == now) wave(c, w, r0, r1, on, s)
                else {
                    val m = (r0 + r1) / 2
                    if (on) {
                        line.strokeCap = Paint.Cap.BUTT
                        line.color = C.FOCUS_FILL; line.strokeWidth = high - 3 * d
                        c.drawCircle(0f, 0f, m, line)
                        line.strokeCap = Paint.Cap.ROUND
                    }
                    val fade = (min(top - r1 + unit * .5f, r0 - low + unit * .5f) / (unit * .5f)).coerceIn(0f, 1f)
                    if (fade > .05f) arc(c, said(s), m, if (on) C.DARK else -1, .94f * fade, (unit * .5f).coerceIn(12 * d, 16 * d), min(w * .8f, m * 1.8f))
                }
            }
            r1 = r0
        }
        c.restore()
        return moves
    }

    private fun said(s: Song): String {
        val l = s.data?.optDouble("length", 0.0) ?: 0.0
        return s.title + if (l >= 1) "   %d:%02d".format((l / 60).toInt(), (l % 60).toInt()) else ""
    }

    /** Words along a band of the record. */
    private fun arc(c: Canvas, s: String, r: Float, color: Int, alpha: Float, size: Float, wide: Float) {
        text.typeface = strong; text.textSize = size; text.style = Paint.Style.FILL; text.textAlign = Paint.Align.CENTER
        text.color = color; text.alpha = (alpha * 255).toInt()
        path.rewind()
        path.addArc(-r, -r, r, r, 170f, 200f)
        c.drawTextOnPath(fit(s, wide), path, 0f, size * .36f, text)
    }

    /** The band that plays, opened: its loudness, light as far as it has been heard. */
    private fun wave(c: Canvas, w: Float, r0: Float, r1: Float, on: Boolean, s: Song) {
        val m = (r0 + r1) / 2
        line.strokeCap = Paint.Cap.BUTT
        line.color = mix(ground, 0xFF000000.toInt(), .55f); line.strokeWidth = r1 - r0 - 2 * d
        c.drawCircle(0f, 0f, m, line)
        line.strokeCap = Paint.Cap.ROUND
        val size = 15 * d
        // its name above, its loudness below
        arc(c, said(s), r1 - size * .95f, if (on) -1 else accent, 1f, size, m * 1.8f)
        val wr = r0 + (r1 - r0 - size * 1.7f) / 2
        val half = (r1 - r0 - size * 1.7f) / 2 * .92f
        val span = min(1.05f, asin(min(1f, w * .44f / (big * .6f))))
        val many = (wr * span * 2 / (5 * d)).toInt().coerceIn(20, 200)
        val bars = Magnus.bars(playing?.wave ?: FloatArray(0), many)
        val at = part()
        line.strokeWidth = 2.4f * d
        for (i in 0 until many) {
            val u = i / (many - 1f)
            val v = (if (bars.isEmpty()) .16f else bars[i]) * if (playing?.playing == true && !calm) 1 + .2f * max(0f, 1 - abs(u - at) * 26) * sin(time * 9 + i) else 1f
            val t = -PI.toFloat() / 2 - span + u * 2 * span
            val e = max(d, v * half)
            line.color = if (u <= at) accent else 0x6BFFFFFF
            c.drawLine(cos(t) * (wr - e), sin(t) * (wr - e), cos(t) * (wr + e), sin(t) * (wr + e), line)
        }
        if (on) { line.color = -1; line.strokeWidth = 2.5f * d; c.drawCircle(0f, 0f, r1 - 2 * d, line); c.drawCircle(0f, 0f, r0 + 2 * d, line) }
    }

    /** The record's label: the album in the middle. */
    private fun label(c: Canvas, a: MapAlbum, low: Float, songs: List<Song>?) {
        p.color = mix(accent, ground, .14f)
        c.drawCircle(0f, 0f, low, p)
        val dark = Color.luminance(accent) > .3f
        val ink = if (dark) 0xFF121014.toInt() else -1
        line.color = alpha(ink, .35f); line.strokeWidth = 1.3f * d
        c.drawCircle(0f, 0f, low * .95f, line)
        text.style = Paint.Style.FILL; text.textAlign = Paint.Align.CENTER; text.color = ink; text.typeface = strong
        text.textSize = 23 * d
        val lines = twoLines(a.title, low * 1.42f)
        var y = -low * .62f
        for (l in lines) { c.drawText(l, 0f, y, text); y += 27 * d }
        text.typeface = android.graphics.Typeface.DEFAULT
        text.textSize = 16 * d
        c.drawText(fit(a.artist, low * 1.6f), 0f, y, text)
        text.textSize = 13 * d
        text.alpha = 190
        val more = listOf(if (a.year > 0) "${a.year}" else "", a.genre, songs?.let { tr(if (it.size == 1) "1 song" else "${it.size} songs") } ?: "").filter { it.isNotBlank() }.joinToString("  ·  ")
        c.drawText(fit(more, low * 1.7f), 0f, y + 23 * d, text)
        text.alpha = 255
    }

    private fun twoLines(s: String, wide: Float): List<String> {
        if (text.measureText(s) <= wide) return listOf(s)
        var cut = text.breakText(s, true, wide, null)
        s.lastIndexOf(' ', cut).let { if (it > 0) cut = it }
        return listOf(s.substring(0, cut).trim(), fit(s.substring(cut).trim(), wide * 1.1f))
    }

    /** The covers on the rim, the middle one last. */
    private fun covers(c: Canvas, chosen: MapAlbum) {
        val tile = big * .2f
        val px = (tile * 1.42f).toInt()
        val now = playing?.albumId ?: 0
        val middle = Math.round(turn)
        val seen = ArrayList<Pair<Int, Float>>()
        for (k in -6..6) {
            val i = if (rim.ring) Math.floorMod(middle + k, rim.albums.size) else middle + k
            if (i in rim.albums.indices) seen.add(i to rim.apart(i, turn))
        }
        for ((i, t) in seen.distinctBy { it.first }.sortedByDescending { abs(it.second) }) {
            val a = rim.albums[i]
            val near = max(0f, 1 - abs(t))
            val z = tile * (1 + .42f * near) / 2
            c.save()
            c.rotate(Math.toDegrees((t * gap + sign(t) * min(1f, abs(t)) * gap * .16f).toDouble()).toFloat())
            c.translate(0f, -big)
            p.color = 0x57000000
            c.drawRect(-z + z * .08f, -z + z * .12f, z + z * .08f, z + z * .12f, p)
            box.set(-z, -z, z, z)
            val image = covers.of(a, px, false, this)
            p.color = -1
            if (image != null) c.drawBitmap(image.image, null, box, p) else { p.color = 0xFF2A2C36.toInt(); c.drawRect(box, p) }
            p.color = alpha(0xFF08080C.toInt(), .36f * (1 - near))
            c.drawRect(box, p)
            line.strokeJoin = Paint.Join.MITER
            if (a.id == now) { line.color = GOLD; line.strokeWidth = 2.5f * d; c.drawRect(-z - 2 * d, -z - 2 * d, z + 2 * d, z + 2 * d, line) }
            if (a === chosen && song < 0 && isFocused) { line.color = C.LIGHT; line.strokeWidth = 4 * d; c.drawRect(-z - 5 * d, -z - 5 * d, z + 5 * d, z + 5 * d, line) }
            line.strokeJoin = Paint.Join.ROUND
            c.restore()
        }
    }

    /** While the row flies by: the letter it is at. */
    private fun letter(c: Canvas, a: MapAlbum) {
        if (SystemClock.uptimeMillis() > letterUntil) return
        words(c, Discover.letter(a.artist), width * .1f, height * .3f, 64 * d, 1f, 200 * d)
        postInvalidateDelayed(950)
    }

    private fun hint(c: Canvas) {
        text.typeface = android.graphics.Typeface.DEFAULT; text.style = Paint.Style.FILL; text.textAlign = Paint.Align.LEFT
        text.textSize = 12 * d; text.color = 0xFFC9C6BE.toInt()
        val lines = tr(if (song < 0) "OK: play the album\nDown: its songs\nHold OK: more" else "OK: play from here\nBack: to the covers").split("\n")
        lines.forEachIndexed { i, s -> c.drawText(s, Edge.SIDE * d, (92 + i * 17) * d, text) }
    }
}

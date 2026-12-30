package hu.otthon.launcher.music

import hu.otthon.launcher.ui.C
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import hu.otthon.launcher.base.LowRam
import hu.otthon.launcher.core.Discover
import hu.otthon.launcher.core.LibraryMap
import hu.otthon.launcher.core.MapAlbum
import hu.otthon.launcher.core.Sky
import hu.otthon.launcher.core.Way
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/**
 * The library as a sky, as in Magnus Brio: genres are constellations, albums are stars. The remote
 * goes in by three steps: the whole sky, where the arrows choose a genre; among the stars, from
 * album to album; and at one album, whose songs circle it as planets. Back goes the same way out.
 */
internal class SkyView(ctx: Context, covers: Covers, map: LibraryMap) : MapView(ctx, covers) {
    private enum class Level { WHOLE, STARS, SONGS }

    private val sky = Sky(map, tr("Other genres"), tr("Without a genre"))
    private var level = Level.WHOLE
    private var genre = 0
    private var star = 0
    /** The song the cursor is at, -1: the album itself. */
    private var song = -1

    // the camera: the place in the middle, and how large a unit of the sky is, in dp
    private var x = 0f
    private var y = 0f
    private var z = 0f
    private var gx = 0f
    private var gy = 0f
    private var gz = 1f
    /** 0: all albums are points of light, 1: they have their covers. */
    private var faces = 0f

    private val path = Path()
    private val points = FloatArray(sky.albums.size * 2)
    private val taken = ArrayList<FloatArray>()
    private val shown = HashMap<Int, Float>()

    private val whole: Float get() = min(width / d * .95f / (sky.right - sky.left), (height / d - 150) / (sky.bottom - sky.top)).coerceIn(.004f, 1.1f)
    private val close: Float get() = min(width / d / 262, (height / d - 165) / 226).coerceIn(.7f, 4f)
    private val among = .88f

    override val album: MapAlbum? get() = if (level == Level.WHOLE) sky.genres.getOrNull(genre)?.let { sky.albums[if (star in it.from until it.to) star else it.from] } else sky.albums.getOrNull(star)

    override fun goTo(id: Int) {
        val i = sky.indexOf(id)
        if (i < 0) return
        star = i
        genre = sky.genreOf(i)
        aim()
    }

    override fun tell() {
        val a = album ?: return
        when (level) {
            Level.WHOLE -> {
                val g = sky.genres[genre]
                said(g.name, tr(if (g.to - g.from == 1) "1 album" else "${g.to - g.from} albums"), "Arrows: choose a genre · OK: fly there")
            }
            Level.STARS -> said(a.title, a.line(), "OK: fly to the album · Back: the whole sky · hold OK: more")
            Level.SONGS -> {
                val s = covers.songsOf(a, this)?.getOrNull(song)
                if (s == null) said(a.title, a.line(), "Arrows: the songs · OK: play the album · hold OK: more")
                else said(s.title, listOf(s.artist, a.title).filter { it.isNotBlank() }.joinToString("  ·  "), "Arrows: the songs · OK: play from here · Back: among the stars")
            }
        }
    }

    private fun aim() {
        if (width == 0 || sky.albums.isEmpty()) return
        when (level) {
            Level.WHOLE -> { gz = whole; gx = (sky.left + sky.right) / 2; gy = (sky.top + sky.bottom) / 2 }
            Level.STARS -> { gz = max(among, whole); gx = sky.x[star]; gy = sky.y[star] }
            Level.SONGS -> { gz = close; gx = sky.x[star]; gy = sky.y[star] }
        }
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        aim()
        x = gx; y = gy; z = gz * .62f
    }

    override fun move(way: Way, fast: Boolean): Boolean {
        if (sky.albums.isEmpty()) return false
        when (level) {
            Level.WHOLE -> {
                val to = sky.stepGenre(genre, way)
                if (to < 0) return false
                genre = to
            }
            Level.STARS -> {
                val to = sky.step(star, way)
                if (to < 0) return false
                star = to
                genre = sky.genreOf(to)
            }
            Level.SONGS -> {
                val many = covers.songsOf(sky.albums[star], this)?.size ?: 0
                val to = song + if (way == Way.RIGHT || way == Way.DOWN) 1 else -1
                if (to < -1) return way != Way.UP
                song = to.coerceAtMost(many - 1)
            }
        }
        aim()
        tell()
        return true
    }

    override fun ok() {
        val a = album ?: return
        when (level) {
            Level.WHOLE -> { star = sky.indexOf(a.id); level = Level.STARS }
            Level.STARS -> { level = Level.SONGS; song = -1; shown.clear() }
            Level.SONGS -> {
                val s = covers.songsOf(a, this)?.getOrNull(song)
                if (s == null) covers.does.play(a) else covers.does.playFrom(a, s, song)
            }
        }
        aim()
        tell()
    }

    override fun hold() { if (level != Level.WHOLE) super.hold() }

    override fun back(): Boolean {
        if (level == Level.WHOLE) return false
        level = if (level == Level.SONGS) Level.STARS else Level.WHOLE
        aim()
        tell()
        return true
    }

    // ---------- the drawing ----------

    private fun sx(at: Float) = (at - x) * z * d + width / 2f
    private fun sy(at: Float) = (at - y) * z * d + height / 2f - 12 * d
    private fun seen(ax: Float, ay: Float, r: Float): Boolean {
        val px = sx(ax); val py = sy(ay); val m = r * z * d
        return px > -m && px < width + m && py > -m && py < height + m
    }
    private val moving get() = abs(ln(gz / z)) > .002f || hypot(gx - x, gy - y) * z > .3f
    /** 0 far away, 1 among the songs of an album. */
    private val deep get() = ((z / close - .6f) / .35f).coerceIn(0f, 1f)

    override fun paint(c: Canvas, w: Float, h: Float, dt: Float): Boolean {
        c.drawColor(0xFF070817.toInt())
        if (sky.albums.isEmpty() || z <= 0) return false
        if (moving) {
            val k = ease(dt, 3.8f)
            val new = exp(ln(z) + (ln(gz) - ln(z)) * k)
            // while it grows or shrinks one point stands still on the screen: a straight flight, which never swings out
            val part = if (abs(ln(gz / z)) < .03f) k else max(((1 / new - 1 / z) / (1 / gz - 1 / z)).coerceIn(0f, 1f), k * .5f)
            x += (gx - x) * part; y += (gy - y) * part; z = new
        }
        if (!moving) { x = gx; y = gy; z = gz }
        val deep = deep
        val near = Sky.STAR * z >= 11f
        faces = (faces + if (calm) (if (near) 1f else -1f) else if (near) dt * 4 else -dt * 4).coerceIn(0f, 1f)
        val now = playing?.albumId?.takeIf { it > 0 }?.let { sky.indexOf(it) } ?: -1

        // the clouds fade as one flies into them: the whole screen would be one colour
        val into = (ln(z / whole) / ln(max(among / whole, 1.01f))).coerceIn(0f, 1f)
        for (g in sky.genres) if (seen(g.x, g.y, g.r * 1.7f)) light(c, sx(g.x), sy(g.y), g.r * 1.7f * z * d, TONES[g.rank % TONES.size], .62f - into * .38f)
        far(c, w, h)
        links(c, deep)
        heard(c, now, deep)
        stars(c, now)
        // albums with their covers: those on the screen, the chosen one last
        if (faces > 0) for (i in sky.albums.indices) if (i != star && i != now && seen(sky.x[i], sky.y[i], 60f)) album(c, i, false, now, deep)
        for (i in sky.heard) if (i != now && i != star) album(c, i, true, now, deep)
        if (now >= 0 && now != star) album(c, now, true, now, deep)
        if (level != Level.WHOLE || faces > 0) album(c, star, false, now, deep)
        if (deep < .98f) names(c, deep)
        if (deep > .05f) songs(c, deep)
        return moving || (faces > 0 && faces < 1)
    }

    /** Far stars, which move less the farther they are. */
    private fun far(c: Canvas, w: Float, h: Float) {
        p.color = 0xFFE1E8FF.toInt()
        for (i in 0 until if (LowRam.on) 110 else 240) {
            val f = .15f + Discover.noise(i * 3) * .5f
            val grown = (z / whole).pow(f * .6f)
            val s = f * whole * d
            val px = ((Discover.noise(i) * w * 1.6f - x * s) * grown).mod(w * 1.1f)
            val py = ((Discover.noise(i + 700) * h * 1.6f - y * s) * grown).mod(h * 1.1f)
            p.alpha = (255 * (.3f + .5f * Discover.noise(i * 5)) * (.75f + .25f * sin(time * 1.3f + i))).toInt()
            c.drawCircle(px, py, (.8f + Discover.noise(i * 7) * 1.5f) * .6f * d, p)
        }
    }

    private fun links(c: Canvas, deep: Float) {
        val show = (if (sky.albums.size < 300) 1f else ((z - .1f) / .12f).coerceIn(0f, 1f)) * .38f * (1 - deep * .6f)
        if (show < .01f) return
        path.rewind()
        for (i in sky.links.indices) {
            val j = sky.links[i]
            if (j < 0 || !seen(sky.x[i], sky.y[i], 200f)) continue
            path.moveTo(sx(sky.x[i]), sy(sky.y[i])); path.lineTo(sx(sky.x[j]), sy(sky.y[j]))
        }
        line.color = alpha(0xFFBECDFF.toInt(), show)
        line.strokeWidth = 1.2f * d
        c.drawPath(path, line)
    }

    /** What was heard lately: a path of light that ends at the album that plays. */
    private fun heard(c: Canvas, now: Int, deep: Float) {
        val way = sky.heard.filter { it != now } + if (now >= 0) listOf(now) else emptyList()
        for (n in 1 until way.size) {
            val ax = sx(sky.x[way[n - 1]]); val ay = sy(sky.y[way[n - 1]])
            val bx = sx(sky.x[way[n]]); val by = sy(sky.y[way[n]])
            val qx = (ax + bx) / 2 - (by - ay) * .22f; val qy = (ay + by) / 2 + (bx - ax) * .22f
            val part = n / way.size.toFloat()
            path.rewind()
            path.moveTo(ax, ay); path.quadTo(qx, qy, bx, by)
            line.color = alpha(0xFFFFD68C.toInt(), (.2f + .55f * part) * (1 - deep * .75f))
            line.strokeWidth = (1 + 2.2f * part) * d
            c.drawPath(path, line)
            val at = if (way.size > 1) (time * .5f) % (way.size - 1f) else 0f
            if (at.toInt() == n - 1 && time > 0) {
                val f = at - at.toInt(); val e = 1 - f
                light(c, ax * e * e + qx * 2 * f * e + bx * f * f, ay * e * e + qy * 2 * f * e + by * f * f, 14 * d, 0xFFFFF4D6.toInt(), .95f * (1 - deep * .6f))
            }
        }
    }

    /** From afar the albums are points of light, in three kinds, so that a crowd looks like a sky and not like a pattern. */
    private fun stars(c: Canvas, now: Int) {
        if (faces >= 1) return
        for (g in sky.genres) if (seen(g.x, g.y, g.r)) for (kind in 0..2) {
            var n = 0
            for (i in g.from until g.to) {
                val k = Discover.noise(sky.albums[i].id + 900)
                if ((if (k < .55f) 0 else if (k < .86f) 1 else 2) != kind || i == now) continue
                points[n++] = sx(sky.x[i]); points[n++] = sy(sky.y[i])
            }
            if (n == 0) continue
            val r = min(15f, 61f * z).coerceAtLeast(1f) * d * (.62f + .42f * kind)
            val tone = TONES[g.rank % TONES.size]
            line.color = alpha(mix(tone, -1, .35f), (.22f + .1f * kind) * (1 - faces)); line.strokeWidth = r * 1.8f
            c.drawPoints(points, 0, n, line)
            line.color = alpha(mix(tone, -1, .6f + .16f * kind), (.6f + .18f * kind) * (1 - faces)); line.strokeWidth = max((1.1f + .5f * kind) * d, r * .55f)
            c.drawPoints(points, 0, n, line)
        }
    }

    private fun album(c: Canvas, i: Int, special: Boolean, now: Int, deep: Float) {
        val a = sky.albums[i]
        val px = sx(sky.x[i]); val py = sy(sky.y[i])
        val plays = i == now
        val on = i == star && level != Level.WHOLE
        var r = Sky.STAR * z * d * if (on && deep < 1) 1 + .28f * (1 - deep) else 1f
        if (special) r = max(r, 13 * d)
        if (px < -3 * r || py < -3 * r || px > width + 3 * r || py > height + 3 * r) return
        val seen = (if (level == Level.SONGS && !on) 1 - deep * .75f else 1f) * if (special) 1f else faces
        val base = (Sky.STAR * among * 2 * d).toInt()
        val image = (if (on && deep > .3f) covers.of(a, (Sky.STAR * close * 2 * d).toInt(), true, this) else null) ?: covers.of(a, base, true, this)
        val hue = mix(image?.accent ?: GOLD, -1, .25f)
        light(c, px, py, r * (if (plays) 2.6f + (if (playing?.playing == true) .2f * sin(time * 2.6f) else 0f) else if (on) 2.4f else 2f), hue, (if (plays || on) .9f else .5f) * seen)
        box.set(px - r, py - r, px + r, py + r)
        p.color = -1
        p.alpha = (seen * 255).toInt()
        if (image != null) c.drawBitmap(image.image, null, box, p)
        else { p.color = alpha(mix(hue, 0xFF070817.toInt(), .5f), seen); c.drawCircle(px, py, r, p) }
        val focus = on && isFocused && (level == Level.STARS || song < 0)
        line.color = alpha(if (focus) -1 else if (plays) GOLD else -1, (if (focus || plays) 1f else .55f) * seen)
        line.strokeWidth = (if (focus) 4f else if (plays) 3f else 1.3f) * d
        c.drawCircle(px, py, r + (if (focus || plays) 2 * d else 0f), line)
        // the name of the chosen one stands below, large
        val name = ((z - .72f) * 6).coerceIn(0f, 1f) * (1 - deep)
        if (name > .02f && !on) words(c, a.title, px, py + r + 17 * d, 12 * d, name * .9f, 140 * d, inside = false)
    }

    /** The names of the genres; a smaller one gives way to a larger one, and all to the chosen. */
    private fun names(c: Canvas, deep: Float) {
        taken.clear()
        val order = if (level == Level.WHOLE) listOf(sky.genres[genre]) + sky.genres.filterIndexed { i, _ -> i != genre } else sky.genres
        for ((n, g) in order.withIndex()) {
            val on = level == Level.WHOLE && n == 0
            val size = (if (on) 25f else if (g.r * z > 150) 23f else if (g.r * z > 60) 17f else 14f) * d
            text.textSize = size; text.typeface = strong
            val half = min(text.measureText(g.name), width * .5f) / 2
            val px = sx(g.x)
            val py = (if (Sky.STAR * z < 6f && g.r * z > 44) sy(g.y) - g.r * z * d * .72f else sy(g.top) - max(Sky.STAR * z + 10, 18f) * d).let { if (level == Level.WHOLE) it.coerceAtLeast(94 * d) else it }
            if (px + half < 0 || px - half > width || py < 0 || py > height + size) continue
            if (taken.any { px - half < it[2] && px + half > it[0] && py - size < it[3] && py > it[1] }) continue
            taken.add(floatArrayOf(px - half, py - size, px + half, py))
            if (on && isFocused) {
                // the chosen genre: a ring of light around the constellation, and its name on a light plate
                line.color = alpha(-1, .8f * (1 - deep))
                line.strokeWidth = 2.2f * d
                val r = (g.r - 30) * z * d
                c.drawCircle(px, sy(g.y), r, line)
                light(c, px, sy(g.y), r * 1.5f, -1, .16f)
                p.color = C.FOCUS_FILL
                c.drawRoundRect(px - half - 13 * d, py - size * 1.02f, px + half + 13 * d, py + size * .42f, 8 * d, 8 * d, p)
                text.style = Paint.Style.FILL; text.textAlign = Paint.Align.CENTER; text.color = C.DARK
                c.drawText(fit(g.name, width * .5f), px, py, text)
            } else words(c, g.name, px, py, size, .95f * (1 - deep), width * .5f)
        }
    }

    /** The songs around their album. Those on one ring go equally fast, so they never meet. */
    private fun songs(c: Canvas, deep: Float) {
        val a = sky.albums[star]
        val all = covers.songsOf(a, this) ?: return
        if (all.isEmpty()) return
        val cx = sx(sky.x[star]); val cy = sy(sky.y[star]); val u = z * d
        val hue = mix(covers.accent(a) ?: GOLD, -1, .12f)
        val rings = min(all.size, 9)
        val small = if (all.size > 18) .7f else 1f
        val now = playing?.uri?.let { u2 -> all.indexOfFirst { it.uri == u2 } } ?: -1
        fun ring(k: Int) = (if (rings > 1) Sky.INNER + (Sky.OUTER - Sky.INNER) * (k * rings / all.size) / (rings - 1) else (Sky.INNER + Sky.OUTER) / 2) * u
        fun turn(k: Int) = k * Sky.GOLDEN - 1.2f + time * .03f * (1.6f - (k * rings / all.size) / rings.toFloat())
        var last = -1f
        for (k in all.indices) {
            val r = ring(k)
            if (r == last) continue
            last = r
            line.color = alpha(-1, (if (song >= 0 && ring(song) == r) .5f else .2f) * deep)
            line.strokeWidth = 1.1f * d
            c.drawOval(cx - r, cy - r * .8f, cx + r, cy + r * .8f, line)
        }
        if (now >= 0) {
            // how much of it has been heard
            val r = ring(now)
            path.rewind()
            val part = part(); val many = max(2, (part * 120).toInt())
            for (i in 0..many) { val t = turn(now) - Sky.TURN * part * (1 - i / many.toFloat()); val px = cx + cos(t) * r; val py = cy + sin(t) * r * .8f; if (i == 0) path.moveTo(px, py) else path.lineTo(px, py) }
            line.color = alpha(GOLD, deep); line.strokeWidth = 4 * d
            c.drawPath(path, line)
        }
        taken.clear()
        val r0 = Sky.STAR * u * .8f
        taken.add(floatArrayOf(cx - r0, cy - r0, cx + r0, cy + r0))
        val order = all.indices.sortedByDescending { if (it == song) 3f else if (it == now) 2f else shown[it] ?: 0f }
        for (k in order.reversed()) {
            val px = cx + cos(turn(k)) * ring(k); val py = cy + sin(turn(k)) * ring(k) * .8f
            val r = (2.6f + ((all[k].data?.optDouble("length", 200.0) ?: 200.0).toFloat() / 200f).coerceIn(.3f, 5f)) * small * u * if (k == song) 1.35f else 1f
            if (k == song) light(c, px, py, r * 3f, -1, .7f * deep)
            p.color = alpha(if (k == song || k == now) -1 else mix(hue, -1, .5f * Discover.noise(k + a.id)), deep)
            c.drawCircle(px, py, r, p)
            // its night side
            p.color = alpha(0xFF0A0A1E.toInt(), .28f * deep)
            c.drawCircle(px + r * .18f, py + r * .2f, r * .8f, p)
            p.color = alpha(if (k == song || k == now) -1 else mix(hue, -1, .45f), deep)
            c.drawCircle(px - r * .1f, py - r * .12f, r * .74f, p)
            if (k == now || k == song) { line.color = alpha(if (k == song) -1 else GOLD, deep); line.strokeWidth = 2.5f * d; c.drawCircle(px, py, r + 4 * d, line) }
        }
        // a name that would lie on another one waits until there is room
        for (k in order) {
            val px = cx + cos(turn(k)) * ring(k); val py = cy + sin(turn(k)) * ring(k) * .8f
            val first = k == song || k == now
            val size = (if (k == song) 16 else 13) * d
            val name = MOVEMENT.replace(all[k].title, "")
            text.textSize = size; text.typeface = strong
            val half = min(text.measureText(name), 210 * d) / 2
            val below = py + 7 * u * small + 14 * d
            val free = first || taken.none { px - half < it[2] && px + half > it[0] && below - size < it[3] && below > it[1] }
            if (free) taken.add(floatArrayOf(px - half, below - size, px + half, below + 3 * d))
            val s = ((shown[k] ?: 0f) + if (free) .09f else -.14f).coerceIn(0f, 1f)
            shown[k] = s
            if (s > .02f) words(c, name, px, below, size, s * deep, 210 * d)
        }
    }

    private companion object {
        /** "Concerto in G minor: I. Allegro": around its album the movement says enough. */
        val MOVEMENT = Regex("^.*: (?=[IVX]+\\. )")
    }
}

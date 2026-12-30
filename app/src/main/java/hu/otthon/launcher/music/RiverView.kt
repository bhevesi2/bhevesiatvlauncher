package hu.otthon.launcher.music

import hu.otthon.launcher.ui.C
import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import hu.otthon.launcher.base.LowRam
import hu.otthon.launcher.core.Discover
import hu.otthon.launcher.core.LibraryMap
import hu.otthon.launcher.core.MapAlbum
import hu.otthon.launcher.core.River
import hu.otthon.launcher.core.Way
import kotlin.math.abs
import kotlin.math.sin

/**
 * The library as a river of time: every genre is a current, wide where there is much of it, and
 * the albums float in it at the year they were made. Left and right go through time (held, from
 * year to year), up and down from current to current.
 */
internal class RiverView(ctx: Context, covers: Covers, map: LibraryMap) : MapView(ctx, covers) {
    private val river = River(map.albums, tr("Other genres"), tr("Without a genre"))
    private var at = 0
    /** The time in the middle of the screen, in the river's units. */
    private var cam = Float.NaN
    private var goal = 0f

    // the river's size on this screen
    private var unit = 1f
    private var pitch = 1f
    private var r = 1f
    private var mid = 0f
    private var years = 0f

    private val n = river.currents.size
    private val step = 14 * d
    private var cols = 0
    /** The upper edges of the currents in every column of the screen, and last the lower one. */
    private var edge = Array(0) { FloatArray(0) }
    private val some = FloatArray(n + 1)
    private val path = Path()
    private val fills = arrayOfNulls<Shader>(n)
    private var threads = FloatArray(0)
    private val nameX = FloatArray(n) { Float.NaN }
    private val nameShown = FloatArray(n)
    /** The name has a place of its own on the water. */
    private val free = BooleanArray(n)
    private val grown = HashMap<Int, Float>()

    override val album: MapAlbum? get() = river.albums.getOrNull(at)

    override fun goTo(id: Int) {
        val i = river.indexOf(id)
        if (i >= 0) at = i
        aim()
        invalidate()
    }

    override fun tell() {
        val a = album ?: return
        said(a.title, a.line(), "Left and right: through the years · up and down: other genres · OK: open · hold OK: more")
    }

    private fun aim() {
        if (at !in river.albums.indices || width == 0) return
        val half = width / 2f / pitch * .8f
        val x = river.x[at]
        goal = if (river.length <= 2 * half) river.length / 2 else x.coerceIn(half, river.length - half)
    }

    override fun move(way: Way, fast: Boolean): Boolean {
        val to = if (fast && way.dx != 0) river.yearFrom(at, way.dx).takeIf { it != at } ?: -1 else river.step(at, way)
        if (to < 0) return false
        at = to
        aim()
        tell()
        return true
    }

    override fun ok() { album?.let { covers.does.open(it) } }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        val high = h * .565f
        unit = minOf(high / river.width, 96 * d)
        r = minOf(unit * .44f, 39 * d)
        pitch = r * 2.5f
        mid = h * .425f
        years = h * .768f
        cols = (w / step).toInt() + 3
        edge = Array(cols) { FloatArray(n + 1) }
        threads = FloatArray(cols * 4)
        for (k in 0 until n) {
            val c = TONES[river.currents[k].rank % TONES.size]
            fills[k] = LinearGradient(0f, 0f, 0f, 1f, intArrayOf(mix(c, -1, .2f), mix(c, 0xFF0A0A28.toInt(), .12f), mix(c, 0xFF080822.toInt(), .55f)), null, Shader.TileMode.CLAMP)
        }
        aim()
        cam = goal
    }

    private fun sx(x: Float) = (x - cam) * pitch + width / 2f
    /** The river sways a little as it goes, and with time. */
    private fun sway(x: Float) = mid + sin(x * .35f + time * .16f) * 13 * d

    private fun edges(px: Float, out: FloatArray) {
        val x = (px - width / 2f) / pitch + cam
        river.edges(x, out)
        val m = sway(x)
        for (k in out.indices) out[k] = m + out[k] * unit + sin(x * .9f + time * .5f + k * 1.7f) * 2.2f * d
    }

    private val matrix = android.graphics.Matrix()

    override fun paint(c: Canvas, w: Float, h: Float, dt: Float): Boolean {
        if (river.albums.isEmpty()) return false
        cam += (goal - cam) * ease(dt, 5.5f)
        if (abs(goal - cam) * pitch < .4f) cam = goal
        var moves = cam != goal
        c.drawColor(0xFF0A0D1E.toInt())
        years(c, w)
        for (i in 0 until cols) edges((i - 1) * step, edge[i])
        currents(c)
        moves = names(c, w, dt) || moves
        // the albums, the chosen one last (but its cover is asked for first)
        covers.of(river.albums[at], (r * 3).toInt(), true, this)
        val now = playing?.albumId ?: 0
        val from = cam - w / 2 / pitch - 1f
        val to = cam + w / 2 / pitch + 1f
        for (i in river.albums.indices) if (i != at && river.x[i] in from..to) moves = disc(c, i, now, dt) || moves
        pinned(c)
        return disc(c, at, now, dt) || moves
    }

    private fun years(c: Canvas, w: Float) {
        text.typeface = strong
        text.textAlign = Paint.Align.CENTER
        text.style = Paint.Style.FILL
        val here = river.albums[at].year
        var free = -1e9f
        val mine = river.years.firstOrNull { it.year == here }
        val mineX = mine?.let { sx(((it.from + it.to) / 2).coerceIn(river.x[at] - 3.5f, river.x[at] + 3.5f)) } ?: 0f
        for (y in river.years) {
            // a long year keeps its number on the screen
            val x = if (y === mine) mineX else sx((y.from + y.to) / 2)
            if (x < -80 * d || x > w + 80 * d) continue
            line.color = if (y === mine) 0x59FFFFFF else 0x1FFFFFFF
            line.strokeWidth = d
            c.drawLine(x, 74 * d, x, years - 20 * d, line)
            if (y !== mine && (x - free < 58 * d || abs(x - mineX) < 62 * d)) continue
            text.textSize = (if (y === mine) 23 else 15) * d
            text.color = if (y === mine) GOLD else 0xBFFFFFFF.toInt()
            c.drawText(if (y.year > 0) "${y.year}" else tr("No year"), x, years, text)
            free = x
        }
    }

    private fun currents(c: Canvas) {
        val left = -step
        for (k in 0 until n) {
            path.rewind()
            path.moveTo(left, edge[0][k])
            for (i in 1 until cols) path.lineTo(left + i * step, edge[i][k])
            for (i in cols - 1 downTo 0) path.lineTo(left + i * step, edge[i][k + 1] + 1)
            path.close()
            val middle = edge[cols / 2]
            matrix.setScale(1f, (middle[k + 1] - middle[k] + 40 * d).coerceAtLeast(1f))
            matrix.postTranslate(0f, middle[k] - 20 * d)
            p.shader = fills[k]!!.also { it.setLocalMatrix(matrix) }
            p.alpha = 242
            c.drawPath(path, p)
            p.shader = null
        }
        // threads of light that run with the water, and the light upper edge of each current
        val tone = 0xFFFFFFFF.toInt()
        val many = if (LowRam.lite) 1 else if (LowRam.on) 2 else 4
        for (k in 0 until n) {
            val color = mix(TONES[river.currents[k].rank % TONES.size], tone, .55f)
            for (l in 0 until many) {
                val f = (l + .5f) / many
                val s = .5f + .4f * Discover.noise(l + k * 9)
                line.color = alpha(color, .16f + .14f * Discover.noise(l * 3 + k))
                line.strokeWidth = (.8f + 1.6f * Discover.noise(l + k * 5)) * d
                thread(c) { i ->
                    val x = (left + i * step - width / 2f) / pitch + cam - time * s
                    val e = edge[i]
                    e[k] + (e[k + 1] - e[k]) * (f + .09f * sin(x * 1.1f + l * 2) + .04f * sin(x * 2.7f + l))
                }
            }
            line.color = alpha(mix(color, tone, .3f), .7f)
            line.strokeWidth = 1.2f * d
            thread(c) { i -> edge[i][k] }
        }
        // glints on the water
        if (LowRam.lite) return
        p.color = -1
        for (l in 0 until 40) {
            val k = l % n
            val x = Math.floorMod(((Discover.noise(l + 31) * (width + 200 * d)) + time * (26 + 30 * Discover.noise(l * 7)) * d - cam * pitch).toInt(), (width + 200 * d).toInt()) - 100 * d
            val i = ((x - left) / step).toInt().coerceIn(0, cols - 1)
            val y = edge[i][k] + (edge[i][k + 1] - edge[i][k]) * (.12f + .76f * Discover.noise(l * 3 + 17))
            p.alpha = (255 * (.2f + .45f * abs(sin(time * 1.5f + l)))).toInt()
            c.drawOval(x - 4 * d, y - .8f * d, x + 4 * d, y + .8f * d, p)
        }
        p.alpha = 255
    }

    private inline fun thread(c: Canvas, y: (Int) -> Float) {
        var m = 0
        var was = y(0)
        for (i in 1 until cols) {
            val to = y(i)
            threads[m++] = (i - 2) * step; threads[m++] = was
            threads[m++] = (i - 1) * step; threads[m++] = to
            was = to
        }
        // no round ends: the pieces would show where they meet
        line.strokeCap = Paint.Cap.BUTT
        c.drawLines(threads, 0, m, line)
        line.strokeCap = Paint.Cap.ROUND
    }

    /** The genres' names, each where its current is wide on the screen and no album covers it. */
    private fun names(c: Canvas, w: Float, dt: Float): Boolean {
        var moves = false
        val seen = river.albums.indices.filter { abs(sx(river.x[it]) - w / 2) < w / 2 + r }
        for (k in 0 until n) {
            var best = Float.NEGATIVE_INFINITY
            var bx = 0f
            for (i in 0 until cols step 2) {
                val x = (i - 1) * step
                if (x < 80 * d || x > w - 80 * d) continue
                val y = (edge[i][k] + edge[i][k + 1]) / 2
                val hit = seen.any { abs(sx(river.x[it]) - x) < r + 46 * d && abs(sway(river.x[it]) + river.y[it] * unit - y) < r + 9 * d }
                val s = edge[i][k + 1] - edge[i][k] - (if (hit) 400 * d else 0f) - abs(x - (if (nameX[k].isNaN()) w / 2 else sx(nameX[k]))) * .08f
                if (s > best) { best = s; bx = x }
            }
            val there = (bx - w / 2) / pitch + cam
            val old = nameX[k]
            // a name moves by fading out here and in there, it does not run over the water
            val stay = !old.isNaN() && abs(sx(old) - bx) < 30 * d
            val good = best > 13 * d
            val show = good && (stay || nameShown[k] < .05f)
            if (show && !stay) nameX[k] = there
            val want = if (show) 1f else 0f
            if (abs(want - nameShown[k]) > .02f) { nameShown[k] += (want - nameShown[k]) * ease(dt, 7f); moves = true } else nameShown[k] = want
            free[k] = show
            if (nameShown[k] < .04f || nameX[k].isNaN()) continue
            val x = sx(nameX[k])
            edges(x, some)
            val size = ((some[k + 1] - some[k]) * .4f).coerceIn(12 * d, 21 * d)
            words(c, river.currents[k].name, x, (some[k] + some[k + 1]) / 2 + size * .36f, size, nameShown[k], 230 * d, mix(TONES[river.currents[k].rank % TONES.size], 0xFF060614.toInt(), .75f))
        }
        return moves
    }

    /** Where albums cover the whole current its name stands at the left edge, over them. */
    private fun pinned(c: Canvas) {
        for (k in 0 until n) if (!free[k] && nameShown[k] < .3f) {
            val e = edge[(60 * d / step).toInt()]
            if (e[k + 1] - e[k] < 9 * d) continue
            text.textSize = 14 * d
            text.typeface = strong
            val half = minOf(text.measureText(river.currents[k].name), 200 * d) / 2
            words(c, river.currents[k].name, 14 * d + half, (e[k] + e[k + 1]) / 2 + 5 * d, 14 * d, 1f, 200 * d, mix(TONES[river.currents[k].rank % TONES.size], 0xFF060614.toInt(), .8f))
        }
    }

    private fun disc(c: Canvas, i: Int, now: Int, dt: Float): Boolean {
        val a = river.albums[i]
        val on = i == at
        val plays = a.id == now
        val want = if (on) 1.5f else if (plays) 1.15f else 1f
        val was = grown[i] ?: 1f
        var size = was + (want - was) * ease(dt, 10f)
        val moves = abs(size - want) > .01f
        if (!moves) size = want
        if (size == 1f) grown.remove(i) else grown[i] = size
        val x = sx(river.x[i]) + sin(time * .6f + i) * 1.6f * d
        // the chosen one stays clear of the words above and below it
        val y = sway(river.x[i]) + river.y[i] * unit + sin(time * .9f + i * 2) * 2 * d
        val s = r * size
        if (plays && playing?.playing == true && !calm) for (l in 0 until 3) {
            val f = (time * .4f + l / 3f) % 1f
            line.color = alpha(-1, (1 - f) * .6f)
            line.strokeWidth = 1.6f * d
            c.drawCircle(x, y, s * (1.05f + f * .8f), line)
        }
        light(c, x, y + s * .2f, s * 1.75f, 0xFF04050F.toInt(), .8f)
        val image = covers.of(a, (if (on) r * 3 else r * 2).toInt(), true, this) ?: if (on) covers.of(a, (r * 2).toInt(), true, this) else null
        box.set(x - s, y - s, x + s, y + s)
        p.color = -1
        if (image != null) c.drawBitmap(image.image, null, box, p)
        else { p.color = mix(TONES[river.currents[river.current[i]].rank % TONES.size], 0xFF0A0A20.toInt(), .5f); c.drawCircle(x, y, s, p) }
        val focus = on && isFocused
        line.color = if (focus) C.LIGHT else if (plays) GOLD else 0xCCFFFFFF.toInt()
        line.strokeWidth = (if (focus) 4f else if (plays) 3f else 1.4f) * d
        c.drawCircle(x, y, s + (if (focus) 2 * d else 0f), line)
        if (plays) {
            line.color = GOLD
            line.strokeWidth = 3.5f * d
            val o = s + 7 * d
            c.drawArc(x - o, y - o, x + o, y + o, -90f, 360 * part(), false, line)
        }
        return moves
    }
}

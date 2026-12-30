package hu.otthon.launcher.music

import hu.otthon.launcher.ui.Edge
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import hu.otthon.launcher.core.Station
import hu.otthon.launcher.core.Way
import hu.otthon.launcher.ui.C
import kotlin.math.abs

/** The same stations as a list, in two columns. */
internal class StationList(ctx: Context, logos: Logos, private val does: Does) : StationsView(ctx, logos) {
    /** [mhz] 0: a station of the internet. */
    class Row(val station: Station?, val name: String, val icon: String, val mhz: Double, val place: String)

    private var rows: List<Row> = emptyList()
    private var cursor = 0
    /** The uppermost line on the screen, and where the list is on its way there. */
    private var start = 0
    private var top = 0f

    override val station: Station? get() = rows.getOrNull(cursor)?.station

    /** [fresh]: another list, from its beginning. */
    fun show(new: List<Row>, fresh: Boolean) {
        rows = new
        if (fresh) { cursor = 0; start = 0; top = 0f }
        cursor = cursor.coerceIn(0, maxOf(0, new.size - 1))
        invalidate()
    }

    fun goTo(url: String) {
        val i = rows.indexOfFirst { it.station?.url == url }
        if (i >= 0) cursor = i
        invalidate()
    }

    override fun move(way: Way, fast: Boolean): Boolean {
        val to = cursor + way.dx + 2 * when (way) { Way.UP -> -1; Way.DOWN -> 1; else -> 0 }
        when {
            way == Way.LEFT && cursor % 2 == 0 || way == Way.RIGHT && cursor % 2 == 1 -> return true
            to < 0 -> return false
            // the last line may hold one station only
            to >= rows.size -> if (way == Way.DOWN && rows.size - 1 > cursor && (rows.size - 1) / 2 > cursor / 2) cursor = rows.size - 1
            else -> cursor = to
        }
        if (cursor >= rows.size - 10) does.more()
        return true
    }

    override fun ok() = press(does)
    override fun hold() { station?.let(does::menu) }

    override fun paint(c: Canvas, w: Float, h: Float, dt: Float): Boolean {
        val head = 80 * d
        val high = 62 * d
        val foot = 34 * d
        val fits = ((h - head - foot) / high).toInt().coerceAtLeast(1)
        val at = cursor / 2
        // a line stays in sight above and below the cursor
        if (at < start + 1) start = at - 1
        if (at > start + fits - 2) start = at - fits + 2
        start = start.coerceIn(0, maxOf(0, (rows.size + 1) / 2 - fits))
        top += (start - top) * ease(dt, 14f)
        if (abs(start - top) < .01f) top = start.toFloat()
        val gap = 10 * d
        val wide = (w - 2 * Edge.SIDE * d - gap) / 2
        c.save()
        c.clipRect(0f, head - 4 * d, w, h - foot + 2 * d)
        val a = (top.toInt() * 2).coerceAtLeast(0)
        for (i in a until minOf(rows.size, a + (fits + 2) * 2)) {
            val r = rows[i]
            val x = Edge.SIDE * d + (i % 2) * (wide + gap)
            val y = head + (i / 2 - top) * high
            val on = isFocused && i == cursor
            val plays = r.station != null && live == r.station.url
            box.set(x, y, x + wide, y + high - 6 * d)
            p.color = if (on) C.FOCUS_FILL else 0x1FFFFFFF
            c.drawRoundRect(box, 9 * d, 9 * d, p)
            plaque(c, r.name, r.icon, x + 8 * d, y + 7 * d, 42 * d, if (r.station == null) .5f else 1f)
            val liked = r.station != null && r.station.url in kept
            val tx = x + 62 * d
            val room = wide - 74 * d - if (liked) 24 * d else 0f
            write(c, r.name, tx, y + 25 * d, 15 * d, if (on) C.DARK else if (plays) AMBER else if (r.station == null) C.TEXT3 else C.TEXT, wide = room)
            val under = when {
                plays -> song.ifEmpty { tr("Now playing") }
                r.station != null && opening == r.station.url -> tr("Opening…")
                else -> listOf(where(r.station, r.mhz, if (r.mhz > 0) "" else r.place), if (r.station == null) tr("Its stream on the internet is not known.") else about(r.station)).filter { it.isNotEmpty() }.joinToString("  ·  ")
            }
            write(c, under, tx, y + 43 * d, 12 * d, if (on) C.DARK2 else if (plays) AMBER else C.TEXT2, wide = room)
            if (liked) heart(c, x + wide - 26 * d, y + 21 * d, 15 * d, if (on) 0xFFB9741A.toInt() else AMBER)
        }
        c.restore()
        if (note.isNotEmpty()) write(c, tr(note), w / 2, h / 2, 17 * d, C.TEXT2, align = Paint.Align.CENTER, wide = w - 2 * Edge.SIDE * d)
        val hint = if (station == null) "" else listOf(if (live == station?.url) "OK: stop" else "OK: play", "hold OK: more").joinToString("  ·  ") { tr(it) }
        write(c, hint, w / 2, h - 14 * d, 12 * d, 0xB3FFFFFF.toInt(), align = Paint.Align.CENTER)
        return top != start.toFloat()
    }
}

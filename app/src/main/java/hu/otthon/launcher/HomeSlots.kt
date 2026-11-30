package hu.otthon.launcher

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.View
import org.json.JSONArray
import org.json.JSONObject
import java.time.ZonedDateTime
import kotlin.math.cos
import kotlin.math.sin

/**
 * The launcher's own buttons on the home screen and where they sit: up to five in the bottom left
 * corner, up to four in the top right one. The status capsule goes at the top only. The quick
 * settings are always somewhere, they are the way into the settings.
 *
 * In config.json: `home_bottom` and `home_top`, lists of the ids below, in order.
 */
object HomeSlots {
    const val BOTTOM_MAX = 5
    const val TOP_MAX = 4

    const val APPS = "apps"
    const val LIBRARY = "library"
    const val GAMES = "games"
    const val CAMERAS = "cameras"
    const val MUSIC = "music"
    const val DASHBOARD = "dashboard"
    const val TODAY = "today"
    const val QUICK = "quick"
    const val STATUS = "status"

    val ALL = listOf(APPS, LIBRARY, GAMES, CAMERAS, MUSIC, DASHBOARD, TODAY, QUICK, STATUS)
    val TOP_ONLY = setOf(STATUS)
    /** Can't be taken off the screen. */
    val ALWAYS = setOf(QUICK)

    val DEFAULT_BOTTOM = listOf(APPS, LIBRARY, GAMES, CAMERAS, MUSIC)
    val DEFAULT_TOP = listOf(STATUS, TODAY, QUICK)

    data class Layout(val bottom: List<String>, val top: List<String>, val custom: Boolean) {
        fun placed(id: String) = id in bottom || id in top
        fun unplaced() = ALL.filter { !placed(it) }
        fun write(r: JSONObject) {
            r.put("home_bottom", JSONArray(bottom))
            r.put("home_top", JSONArray(top))
        }
    }

    val DEFAULT = Layout(DEFAULT_BOTTOM, DEFAULT_TOP, false)

    private fun list(a: JSONArray?): List<String>? = a?.let { arr -> (0 until arr.length()).map { arr.optString(it, "") } }

    fun from(json: JSONObject): Layout {
        val b = list(json.optJSONArray("home_bottom"))
        val t = list(json.optJSONArray("home_top"))
        if (b == null && t == null) return DEFAULT
        return normalize(b ?: DEFAULT_BOTTOM, t ?: DEFAULT_TOP)
    }

    /** Known ids only, each once, the top's first; within the limits; the quick settings kept. */
    fun normalize(bottom: List<String>, top: List<String>): Layout {
        val seen = HashSet<String>()
        val t = top.filter { it in ALL && seen.add(it) }.take(TOP_MAX).toMutableList()
        val b = bottom.filter { it in ALL && it !in TOP_ONLY && seen.add(it) }.take(BOTTOM_MAX).toMutableList()
        for (must in ALWAYS) {
            if (must in t || must in b) continue
            when {
                t.size < TOP_MAX -> t.add(must)
                b.size < BOTTOM_MAX -> b.add(must)
                else -> t[t.size - 1] = must
            }
        }
        return Layout(b, t, true)
    }

    /** [id] added at the end of the bottom or top corner; null when it has no room or can't go there. */
    fun add(l: Layout, id: String, top: Boolean): Layout? {
        if (id !in ALL) return null
        if (!top && id in TOP_ONLY) return null
        val b = l.bottom.filter { it != id }
        val t = l.top.filter { it != id }
        if (top && t.size >= TOP_MAX) return null
        if (!top && b.size >= BOTTOM_MAX) return null
        return normalize(if (top) b else b + id, if (top) t + id else t)
    }

    /** [id] off the screen; null for the quick settings, which stay. */
    fun remove(l: Layout, id: String): Layout? =
        if (id in ALWAYS) null else normalize(l.bottom - id, l.top - id)

    /** [id] one place earlier (-1) or later (+1) in its corner. */
    fun shift(l: Layout, id: String, by: Int): Layout {
        fun move(list: List<String>): List<String> {
            val i = list.indexOf(id)
            val j = i + by
            if (i < 0 || j < 0 || j >= list.size) return list
            return list.toMutableList().apply { removeAt(i); add(j, id) }
        }
        return normalize(move(l.bottom), move(l.top))
    }

    /** The short name under a button on the home screen. */
    fun short(id: String): String = when (id) {
        APPS -> "Apps"
        DASHBOARD -> "Dashboard"
        QUICK -> "Quick menu"
        else -> name(id)
    }

    /** The name shown in the settings (and on the button). */
    fun name(id: String): String = when (id) {
        APPS -> "All apps"
        LIBRARY -> "Library"
        GAMES -> "Games"
        CAMERAS -> "Cameras"
        MUSIC -> "Music"
        DASHBOARD -> "Home Assistant dashboard"
        TODAY -> "Today"
        QUICK -> "Quick settings"
        else -> "Status bar"
    }
}

/**
 * The home screen's analog clock: a thin ring, the hour marks and two hands, in the same light
 * weight as the digital one. Drawn once a minute.
 */
class AnalogClock(ctx: Context) : View(ctx) {
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = 0x59FFFFFF }
    private val mark = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND; color = 0xB3FFFFFF.toInt() }
    private val hand = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND; color = C.TEXT }
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = C.TEXT }
    private var hour = 10
    private var minute = 10

    fun set(now: ZonedDateTime) {
        if (now.hour == hour && now.minute == minute) return
        hour = now.hour
        minute = now.minute
        contentDescription = "%d:%02d".format(hour, minute)
        invalidate()
    }

    override fun onDraw(c: Canvas) {
        val r = minOf(width, height) / 2f
        val cx = width / 2f
        val cy = height / 2f
        val shadow = 0x66000000
        ring.strokeWidth = r * 0.035f
        ring.setShadowLayer(r * 0.06f, 0f, r * 0.02f, shadow)
        c.drawCircle(cx, cy, r * 0.94f, ring)
        for (i in 0 until 12) {
            val a = Math.toRadians(i * 30.0)
            val big = i % 3 == 0
            mark.strokeWidth = r * (if (big) 0.07f else 0.04f)
            val r1 = r * (if (big) 0.68f else 0.74f)
            val r2 = r * 0.82f
            c.drawLine(cx + (sin(a) * r1).toFloat(), cy - (cos(a) * r1).toFloat(), cx + (sin(a) * r2).toFloat(), cy - (cos(a) * r2).toFloat(), mark)
        }
        hand.setShadowLayer(r * 0.06f, 0f, r * 0.03f, shadow)
        fun hand(turns: Double, len: Float, w: Float) {
            val a = turns * 2 * Math.PI
            hand.strokeWidth = r * w
            c.drawLine(cx - (sin(a) * r * 0.1f).toFloat(), cy + (cos(a) * r * 0.1f).toFloat(), cx + (sin(a) * r * len).toFloat(), cy - (cos(a) * r * len).toFloat(), hand)
        }
        hand(((hour % 12) + minute / 60.0) / 12.0, 0.48f, 0.085f)
        hand(minute / 60.0, 0.7f, 0.055f)
        c.drawCircle(cx, cy, r * 0.065f, dot)
    }
}

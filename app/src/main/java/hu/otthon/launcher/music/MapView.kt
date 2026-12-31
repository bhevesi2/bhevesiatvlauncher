package hu.otthon.launcher.music

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.SystemClock
import android.text.TextPaint
import android.view.KeyEvent
import android.view.View
import hu.otthon.launcher.base.LowRam
import hu.otthon.launcher.base.Motion
import hu.otthon.launcher.core.MapAlbum
import hu.otthon.launcher.core.Way
import hu.otthon.launcher.media.NameCover

/** The covers and songs the pictures of the library show, only so many at a time. */
internal class Covers(private val ctx: Context, val does: DiscoverPage.Does) {
    class Cover(val image: Bitmap, val accent: Int)

    /** More than ever are on the screen at once (about 70): fewer would be fetched again and again. */
    private val most = if (LowRam.on) 110 else 200
    /** And no more than this in bytes: the covers of the row are large. */
    private val room = if (LowRam.on) 24L shl 20 else 56L shl 20
    private var used = 0L
    private val kept = LinkedHashMap<Long, Cover>(64, 0.75f, true)

    private fun keep(key: Long, c: Cover) {
        kept.put(key, c)?.let { used -= it.image.byteCount }
        used += c.image.byteCount
        val i = kept.entries.iterator()
        while ((kept.size > most || used > room) && i.hasNext()) { used -= i.next().value.image.byteCount; i.remove() }
    }

    /** A cover that is here already, in this size; null: it is not. */
    fun ready(a: MapAlbum, size: Int): Cover? = kept[key(a, size, false)]

    private fun key(a: MapAlbum, size: Int, round: Boolean) = a.id.toLong() shl 13 or (size.toLong().coerceAtMost(4095) shl 1) or (if (round) 1L else 0L)
    private val asked = HashSet<Long>()
    private val songs = HashMap<Int, List<Song>>()
    private val songsAsked = HashSet<Int>()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private var turn = 0

    /** The cover, cut to a circle when [round], [size] pixels wide; null: not here yet, [v] is drawn again when it comes. */
    fun of(a: MapAlbum, size: Int, round: Boolean, v: View): Cover? {
        val key = key(a, size, round)
        kept[key]?.let { return it }
        // a few at a time: those that flew by are not worth asking for
        if (asked.size >= 10 || !asked.add(key)) return null
        val mine = turn
        does.picture(a, size) { b ->
            if (mine != turn) return@picture
            asked.remove(key)
            keep(key, Cover(cut(b, a, size, round), if (b != null) accentOf(b) else 0xFFE8D9B8.toInt()))
            v.invalidate()
        }
        return null
    }

    /** Any size of the cover that is here already. */
    fun accent(a: MapAlbum): Int? = kept.entries.firstOrNull { (it.key shr 13).toInt() == a.id }?.value?.accent

    private fun cut(b: Bitmap?, a: MapAlbum, size: Int, round: Boolean): Bitmap {
        val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        val from = b ?: Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888).also { NameCover(a.title, false, ctx.resources.displayMetrics.density).apply { setBounds(0, 0, size, size) }.draw(Canvas(it)) }
        val s = size / minOf(from.width, from.height).toFloat()
        paint.shader = BitmapShader(from, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
            setLocalMatrix(Matrix().apply { setScale(s, s); postTranslate((size - from.width * s) / 2, (size - from.height * s) / 2) })
        }
        if (round) c.drawCircle(size / 2f, size / 2f, size / 2f - .5f, paint) else c.drawRect(0f, 0f, size.toFloat(), size.toFloat(), paint)
        paint.shader = null
        return out
    }

    fun songsOf(a: MapAlbum, v: View): List<Song>? {
        songs[a.id]?.let { return it }
        if (!songsAsked.add(a.id)) return null
        does.songs(a) { s ->
            if (s != null) { songs[a.id] = s; v.invalidate() }
            // no answer: asked again a little later
            else v.postDelayed({ songsAsked.remove(a.id); v.invalidate() }, 4000)
        }
        return null
    }

    fun clear() {
        turn++
        kept.clear(); used = 0; asked.clear(); songs.clear(); songsAsked.clear()
    }
}

/** A picture of the whole library that the remote moves about in. */
internal abstract class MapView(ctx: Context, protected val covers: Covers) : RemoteView(ctx) {
    /** The album the cursor is at. */
    abstract val album: MapAlbum?
    abstract fun goTo(id: Int)
    override fun hold() { album?.let { covers.does.menu(it) } }
}

/**
 * A picture that the remote moves about in. It draws itself: at the display's full pace while
 * something moves, slowly while only the water runs or the stars twinkle, and on a slow TV or
 * with animations off only when there is something new.
 */
internal abstract class RemoteView(ctx: Context) : View(ctx) {
    protected val d = resources.displayMetrics.density
    protected var time = 0f
        private set
    private var last = 0L
    private var touched = SystemClock.uptimeMillis()
    /** Still water and still stars. */
    protected val calm: Boolean get() = Motion.level == Motion.OFF
    private val lively: Boolean get() = Motion.level == Motion.FULL && !LowRam.lite

    protected val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    protected val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    protected val text = TextPaint(Paint.ANTI_ALIAS_FLAG)
    protected val strong: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    protected val box = RectF()

    /** Name, line under it, and what the buttons do here. */
    var said: (String, String, String) -> Unit = { _, _, _ -> }
    protected var playing: NowPlaying? = null

    abstract fun tell()
    /** False: there is nothing on that side. [fast]: the button is held for long. */
    protected abstract fun move(way: Way, fast: Boolean): Boolean
    protected abstract fun ok()
    protected open fun hold() {}
    open fun back(): Boolean = false
    /** Draws; true: something still moves. [dt]: seconds since the last picture. */
    protected abstract fun paint(c: Canvas, w: Float, h: Float, dt: Float): Boolean

    init {
        isFocusable = true
        isFocusableInTouchMode = true
        defaultFocusHighlightEnabled = false
    }

    fun now(n: NowPlaying?) {
        playing = n
        invalidate()
    }

    /** How much of the song has been heard. */
    protected fun part(): Float = playing?.let { if (it.duration > 0) (it.position() / it.duration).toFloat().coerceIn(0f, 1f) else 0f } ?: 0f

    // ---------- the remote ----------

    private var down = false
    private var held = false
    private var moved = 0L

    fun key(e: KeyEvent, up: () -> Unit): Boolean {
        val way = when (e.keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> Way.LEFT
            KeyEvent.KEYCODE_DPAD_RIGHT -> Way.RIGHT
            KeyEvent.KEYCODE_DPAD_UP -> Way.UP
            KeyEvent.KEYCODE_DPAD_DOWN -> Way.DOWN
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_BUTTON_A -> null
            else -> return false
        }
        touched = SystemClock.uptimeMillis()
        if (way == null) {
            if (e.action == KeyEvent.ACTION_DOWN) {
                if (e.repeatCount == 0) { down = true; held = false }
                else if (down && !held && e.eventTime - e.downTime > 550) { held = true; down = false; hold() }
            } else if (e.action == KeyEvent.ACTION_UP) {
                if (down && !held) ok()
                down = false
            }
        } else if (e.action == KeyEvent.ACTION_DOWN) {
            // a held button goes no faster than the eye, and does not pile up on a slow TV
            if (e.repeatCount > 0 && touched - moved < 70) return true
            moved = touched
            // only a new press leaves the picture, not a held one
            if (!move(way, e.repeatCount > 14) && way == Way.UP && e.repeatCount == 0) up()
        }
        invalidate()
        return true
    }

    override fun onFocusChanged(gain: Boolean, direction: Int, from: android.graphics.Rect?) {
        super.onFocusChanged(gain, direction, from)
        down = false
        invalidate()
    }

    // ---------- the drawing ----------

    private val again = Runnable { invalidate() }

    override fun onWindowFocusChanged(has: Boolean) {
        super.onWindowFocusChanged(has)
        if (has) invalidate()
    }

    override fun onDraw(c: Canvas) {
        val t = SystemClock.uptimeMillis()
        val dt = if (last == 0L) .016f else ((t - last) / 1000f).coerceIn(0f, .1f)
        last = t
        if (lively) time += dt
        val more = paint(c, width.toFloat(), height.toFloat(), dt)
        // one next picture only, however many others were drawn in between
        removeCallbacks(again)
        if (more && !calm) postInvalidateOnAnimation()
        // nobody at the remote for long: the picture rests
        else if (lively && hasWindowFocus() && t - touched < 10 * 60_000) postDelayed(again, if (LowRam.on) 66 else 33)
        else if (playing?.playing == true && hasWindowFocus()) postDelayed(again, 1000)
        if (!more) last = if (lively) t else 0L
    }

    /** The share of the way to go in this picture, for a motion that settles softly. */
    protected fun ease(dt: Float, pace: Float): Float = if (calm) 1f else 1f - Math.exp(-(dt * pace).toDouble()).toFloat()

    /** As much of [s] as [width] has room for, in the size and face just set. */
    protected fun fit(s: String, width: Float): String =
        if (text.measureText(s) <= width) s else s.take(text.breakText(s, true, maxOf(0f, width - text.measureText("…")), null)).trimEnd() + "…"

    /** Words in the middle over a place, with a dark edge so that they read on anything. */
    protected fun words(c: Canvas, s: String, x: Float, y: Float, size: Float, alpha: Float, wide: Float, edge: Int = 0xFF070817.toInt(), inside: Boolean = true): Float {
        text.textSize = size
        text.typeface = strong
        text.textAlign = Paint.Align.CENTER
        val t = fit(s, wide)
        val half = text.measureText(t) / 2
        val at = if (!inside) x else x.coerceIn(minOf(half + 8 * d, width / 2f), maxOf(width - half - 8 * d, width / 2f))
        text.style = Paint.Style.STROKE
        text.strokeWidth = 3.5f * d
        text.strokeJoin = Paint.Join.ROUND
        text.color = edge
        text.alpha = (alpha * 205).toInt()
        c.drawText(t, at, y, text)
        text.style = Paint.Style.FILL
        text.color = Color.WHITE
        text.alpha = (alpha * 255).toInt()
        c.drawText(t, at, y, text)
        return half
    }

    /** A soft light of any size and colour. */
    protected fun light(c: Canvas, x: Float, y: Float, r: Float, color: Int, alpha: Float) {
        if (alpha <= .01f || r < 1f) return
        p.color = color
        p.alpha = (alpha.coerceAtMost(1f) * 255).toInt()
        box.set(x - r, y - r, x + r, y + r)
        c.drawBitmap(GLOW, null, box, p)
    }

    protected companion object {
        /** Drawn once and then stretched and coloured: far cheaper than a gradient for every light. */
        val GLOW: Bitmap by lazy {
            Bitmap.createBitmap(128, 128, Bitmap.Config.ALPHA_8).also {
                Canvas(it).drawCircle(64f, 64f, 64f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    shader = RadialGradient(64f, 64f, 64f, intArrayOf(-1, 0xCCFFFFFF.toInt(), 0x38FFFFFF, 0x00FFFFFF), floatArrayOf(0f, .3f, .62f, 1f), Shader.TileMode.CLAMP)
                })
            }
        }

        /** The genres' colours, the largest genre first. */
        val TONES = intArrayOf(0xFF5C54E2.toInt(), 0xFFE24A6E.toInt(), 0xFF1CA0B2.toInt(), 0xFFEE8A34.toInt(), 0xFF9852D6.toInt(), 0xFF3686EC.toInt(), 0xFF3EAC70.toInt(), 0xFFD650B0.toInt())
        const val GOLD = 0xFFFFE2A0.toInt()

        fun mix(a: Int, b: Int, t: Float): Int {
            fun ch(s: Int) = Math.round((a shr s and 255) + ((b shr s and 255) - (a shr s and 255)) * t)
            return 0xFF shl 24 or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
        }
        fun alpha(c: Int, a: Float): Int = c and 0xFFFFFF or ((a.coerceIn(0f, 1f) * 255).toInt() shl 24)
    }
}

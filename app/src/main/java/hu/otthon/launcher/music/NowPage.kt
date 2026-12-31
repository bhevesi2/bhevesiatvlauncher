package hu.otthon.launcher.music

import hu.otthon.launcher.ui.Edge
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import hu.otthon.launcher.R
import hu.otthon.launcher.base.Motion
import hu.otthon.launcher.core.Magnus
import hu.otthon.launcher.core.Origin
import hu.otthon.launcher.media.Bars
import hu.otthon.launcher.media.NameCover
import hu.otthon.launcher.media.blur
import hu.otthon.launcher.media.volumeIcon
import hu.otthon.launcher.ui.C
import hu.otthon.launcher.ui.FocusGlide
import hu.otthon.launcher.ui.Look
import hu.otthon.launcher.ui.dp
import hu.otthon.launcher.ui.label
import hu.otthon.launcher.ui.pill
import hu.otthon.launcher.ui.rounded
import java.text.DateFormat
import java.util.Date

/**
 * Now playing, for a television: read from the sofa. The artist's wide photo fills the screen (or
 * the cover, blurred), the cover stands large at the bottom left, beside it the song in large
 * letters, how it sounds and where it is, drawn on the track's own peaks when they are known. The
 * controls are there while somebody holds the remote; a few seconds later only the music is left.
 * Everything moves a few steps aside each minute, so that nothing burns into the screen, and the
 * TV does not fall asleep while music plays.
 */
class NowPage(ctx: Context, private val clock: DateFormat, private val drift: Boolean, private val does: Does) : FrameLayout(ctx) {
    interface Does {
        fun command(command: MusicCommand)
        /** To this second of the song. */
        fun seek(second: Double)
        fun favourite()
        fun album()
        fun queue()
        fun players()
    }

    private companion object {
        /** The controls go away so long after the last button. */
        const val QUIET_MS = 8000L
    }

    // the picture: two views, one fading in over the other
    private val back = picture()
    private val backNext = picture()
    private var backKey: String? = null
    private var photoKey: String? = null

    private val content = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; clipChildren = false }
    private val bars = Bars(ctx)
    private val place = ctx.label("", 13f, C.TEXT2, bold = true)
    private val time = ctx.label("", 22f, C.TEXT, light = true)
    private val cover = ImageView(ctx)
    private val title = ctx.label("", 36f, C.TEXT, bold = true)
    private val artist = ctx.label("", 21f, C.TEXT2)
    private val album = ctx.label("", 15f, C.TEXT3)
    private val origin = chip()
    private val quality = chip()
    private val way = chip()
    private val line = PeakLine(ctx)
    private val elapsed = ctx.label("", 12f, C.TEXT3)
    private val total = ctx.label("", 12f, C.TEXT3)
    private val times = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
    private val controls = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; clipChildren = false }
    private val next = ctx.label("", 14f, C.TEXT3)
    private val down = round(null, "Volume down") { does.command(MusicCommand.VOLUME_DOWN) }.apply { setImageDrawable(volumeIcon(false)) }
    private val up = round(null, "Volume up") { does.command(MusicCommand.VOLUME_UP) }.apply { setImageDrawable(volumeIcon(true)) }
    private val heart = round(R.drawable.ic_heart, "Favourite") { does.favourite() }
    private val toAlbum = ctx.pill("Album", null) { does.album() }
    private val toQueue = ctx.pill("Queue", null) { does.queue() }
    private val toPlayer = ctx.pill("Choose a player", R.drawable.ic_speaker) { does.players() }

    /** The control to start from. */
    val play: ImageView = round(R.drawable.ic_play, "Play / pause") { does.command(MusicCommand.TOGGLE) }

    private var now: NowPlaying? = null
    private var accent = C.TEXT
    private var coverOf: Bitmap? = null
    private val quiet = Runnable { hush() }

    /** The controls are out of sight: only the music is on the screen. */
    var hushed = false
        private set

    init {
        // what is under the page must not take the focus
        isClickable = true
        setBackgroundColor(0xFF08090D.toInt())
        addView(back, LayoutParams(-1, -1))
        addView(backNext, LayoutParams(-1, -1))
        // dark towards the bottom, where the words are; the picture stays clear above
        addView(View(ctx).apply {
            background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(0x8C08090D.toInt(), 0x3308090D, 0xB808090D.toInt(), 0xF508090D.toInt()))
        }, LayoutParams(-1, -1))
        addView(View(ctx).apply {
            background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(0x9908090D.toInt(), 0x3D08090D, 0x0008090D))
        }, LayoutParams(-1, -1))

        content.setPadding(ctx.dp(Edge.SIDE), ctx.dp(Edge.TOP), ctx.dp(Edge.SIDE), ctx.dp(Edge.BOTTOM))
        addView(content, LayoutParams(-1, -1))
        clipChildren = false

        val head = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        head.addView(bars, LinearLayout.LayoutParams(ctx.dp(15f), ctx.dp(14f)).apply { rightMargin = ctx.dp(11f) })
        place.maxLines = 1
        place.ellipsize = TextUtils.TruncateAt.END
        head.addView(place, LinearLayout.LayoutParams(0, -2, 1f))
        head.addView(time)
        content.addView(head, LinearLayout.LayoutParams(-1, -2))
        content.addView(View(ctx), LinearLayout.LayoutParams(1, 0, 1f))

        val low = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.BOTTOM; clipChildren = false }
        cover.apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            clipToOutline = true
            outlineProvider = ViewOutlineProvider.BACKGROUND
            background = rounded(0xFF22242E.toInt(), ctx.dp(Look.R_TILE).toFloat())
            elevation = ctx.dp(22f).toFloat()
        }
        low.addView(cover, LinearLayout.LayoutParams(ctx.dp(300f), ctx.dp(300f)))
        val words = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; clipChildren = false }
        title.apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END; setLineSpacing(0f, 0.95f) }
        words.addView(title)
        artist.apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
        words.addView(artist, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ctx.dp(5f) })
        album.apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
        words.addView(album, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ctx.dp(3f) })
        val chips = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        origin.compoundDrawablePadding = ctx.dp(6f)
        chips.addView(origin)
        chips.addView(quality, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = ctx.dp(8f) })
        chips.addView(way, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = ctx.dp(8f) })
        words.addView(chips, LinearLayout.LayoutParams(-2, -2).apply { topMargin = ctx.dp(10f) })
        words.addView(line, LinearLayout.LayoutParams(-1, ctx.dp(38f)).apply { topMargin = ctx.dp(10f) })
        times.addView(elapsed, LinearLayout.LayoutParams(0, -2, 1f))
        times.addView(total)
        words.addView(times, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ctx.dp(4f) })

        // the controls and "up next" share one place: the one is there when the other is not
        val foot = FrameLayout(ctx).apply { clipChildren = false }
        fun put(v: View, size: Float, gap: Float = 10f) = controls.addView(v, LinearLayout.LayoutParams(ctx.dp(size), ctx.dp(size)).apply { if (controls.childCount > 0) leftMargin = ctx.dp(gap) })
        put(round(R.drawable.ic_prev, "Previous") { does.command(MusicCommand.PREVIOUS) }, 40f)
        put(play, 52f)
        put(round(R.drawable.ic_next, "Next") { does.command(MusicCommand.NEXT) }, 40f)
        put(heart, 36f, 16f)
        put(down, 36f)
        put(up, 36f)
        for ((i, p) in listOf(toPlayer, toQueue, toAlbum).withIndex()) {
            p.maxLines = 1
            p.ellipsize = TextUtils.TruncateAt.END
            p.maxWidth = ctx.dp(if (i == 0) 118f else 110f)
            controls.addView(p, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = ctx.dp(if (i == 0) 16f else 8f) })
        }
        toPlayer.contentDescription = "Play on"
        foot.addView(controls, LayoutParams(-2, -2, Gravity.CENTER_VERTICAL or Gravity.START))
        next.apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END; alpha = 0f }
        foot.addView(next, LayoutParams(-1, -2, Gravity.CENTER_VERTICAL))
        words.addView(foot, LinearLayout.LayoutParams(-1, ctx.dp(54f)).apply { topMargin = ctx.dp(8f) })
        low.addView(words, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = ctx.dp(36f) })
        content.addView(low, LinearLayout.LayoutParams(-1, -2))
        FocusGlide.install(content)
    }

    private fun picture() = ImageView(context).apply { scaleType = ImageView.ScaleType.CENTER_CROP; alpha = 0f }

    private fun chip(): TextView = context.label("", 11f, C.TEXT, bold = true).apply {
        background = rounded(0x2BFFFFFF, context.dp(Look.R_SMALL).toFloat())
        setPadding(context.dp(9f), context.dp(4f), context.dp(9f), context.dp(4f))
        maxLines = 1
        letterSpacing = 0.04f
        visibility = View.GONE
    }

    private fun round(icon: Int?, name: String, onClick: () -> Unit) = roundButton(context, icon, name, onClick)

    // ---------- what is shown ----------

    /** [cover]: its picture, when it has come; [player]: where it plays; [queue]: there is one to look at. */
    fun show(now: NowPlaying?, cover: Bitmap?, player: String, queue: Boolean, favourite: Boolean? = null) {
        val was = this.now
        this.now = now
        toPlayer.text = player.ifBlank { "Choose a player" }
        toQueue.visibility = if (queue && now?.next?.isNotBlank() == true) View.VISIBLE else View.GONE
        toAlbum.visibility = if (now?.albumItem != null) View.VISIBLE else View.GONE
        val loud = if (now == null || now.volume) View.VISIBLE else View.GONE
        // a control about to go must not take the focus with it
        heart.setImageResource(if (favourite == true) R.drawable.ic_heart_on else R.drawable.ic_heart)
        if (heart.isFocused && favourite == null) play.requestFocus()
        heart.visibility = if (favourite != null && now != null) View.VISIBLE else View.GONE
        for (v in listOf(down, up, toQueue, toAlbum)) if (v.isFocused && (if (v === down || v === up) loud else v.visibility) != View.VISIBLE) play.requestFocus()
        down.visibility = loud
        up.visibility = loud
        bars.moving = now?.playing == true
        bars.visibility = if (now != null) View.VISIBLE else View.GONE
        keepScreenOn = now?.playing == true
        place.text = if (now?.playing == false && now.trouble.isNotBlank()) now.trouble else if (player.isBlank()) "" else if (now?.playing == true) "Now playing · $player" else player
        play.setImageResource(if (now?.playing == true) R.drawable.ic_pause else R.drawable.ic_play)
        if (now == null) {
            title.text = "Nothing playing"
            artist.text = "Choose something in the library, or another player."
            artist.maxLines = 2
            for (v in listOf(album, origin, quality, way, line, times)) v.visibility = View.GONE
            next.text = ""
            coverOf = null
            this.cover.setImageDrawable(NameCover("♪", false, resources.displayMetrics.density))
            photoKey = null
            background(null, null)
            wake()
            return
        }
        artist.maxLines = 1
        if (was?.uri != now.uri) seekTo = -1.0
        if (line.isFocused && now.duration <= 0) play.requestFocus()
        if (was != null && was.title != now.title && Motion.level != Motion.OFF) for ((i, v) in listOf(title, artist, album).withIndex()) {
            v.alpha = 0f
            v.animate().alpha(1f).setStartDelay(i * 60L).setDuration(420).start()
        }
        title.text = now.title
        put(artist, now.artist)
        put(album, now.album.takeIf { it != now.title } ?: "")
        from(now.origin)
        put(quality, now.quality)
        put(way, now.way)
        next.text = if (now.next.isBlank()) "" else "Up next   ${now.next}"
        val length = if (now.duration > 0) View.VISIBLE else View.GONE
        line.visibility = length
        times.visibility = length
        line.set(now.wave)
        if (cover == null) {
            coverOf = null
            this.cover.setImageDrawable(NameCover(now.album.ifBlank { now.title }, false, resources.displayMetrics.density))
            tint(C.TEXT)
        } else if (cover !== coverOf) {
            coverOf = cover
            this.cover.setImageBitmap(cover)
            tint(accentOf(cover))
        }
        // the photo of another artist goes; until the new one comes, the cover fills the screen
        if (photoKey != null && was?.artist != now.artist) photoKey = null
        if (photoKey == null && cover != null) background("cover " + System.identityHashCode(cover), cover, soft = true)
        if (now.playing && was?.playing != true) wake()
        if (!now.playing) wake()
        tick()
    }

    /** The wide photo of [artist], if it is still the one that plays. */
    fun photo(artist: String, key: String, b: Bitmap) {
        if (now?.artist != artist || photoKey == key) return
        photoKey = key
        background(key, b)
    }

    private fun put(v: TextView, s: String) {
        v.text = s
        v.visibility = if (s.isBlank()) View.GONE else View.VISIBLE
    }

    private fun from(o: Origin?) {
        put(origin, o?.name ?: "")
        val icon = when (o?.kind) {
            null -> return
            Origin.Kind.OWN -> R.drawable.ic_disc
            Origin.Kind.SERVICE -> R.drawable.ic_cloud
            Origin.Kind.RADIO, Origin.Kind.PODCAST -> R.drawable.ic_wifi
        }
        if (origin.tag == icon) return
        origin.tag = icon
        val d = context.getDrawable(icon)!!.mutate()
        d.setTint(C.TEXT)
        d.setBounds(0, 0, context.dp(14f), context.dp(14f))
        origin.setCompoundDrawables(d, null, null, null)
    }

    private fun tint(c: Int) {
        accent = c
        line.color = c
        bars.color = c
    }

    private fun background(key: String?, b: Bitmap?, soft: Boolean = false) {
        if (key == backKey) return
        backKey = key
        backNext.animate().cancel()
        if (b == null) {
            back.animate().cancel()
            back.animate().alpha(0f).setDuration(500).start()
            backNext.alpha = 0f
            return
        }
        val shown = if (soft) blur(b) else b
        backNext.setImageBitmap(shown)
        backNext.scaleX = 1f
        backNext.scaleY = 1f
        backNext.alpha = 0f
        backNext.animate().alpha(1f).setDuration(if (Motion.level == Motion.OFF) 0 else 900).withEndAction {
            back.animate().cancel()
            back.setImageBitmap(shown)
            back.alpha = 1f
            back.scaleX = 1f
            back.scaleY = 1f
            backNext.alpha = 0f
            // a slow drift into the photo
            if (drift && !soft) back.animate().scaleX(1.08f).scaleY(1.08f).setDuration(40_000).setInterpolator(null).start()
        }.start()
    }

    /** Once a second: the clock, the place in the song. */
    fun tick() {
        time.text = clock.format(Date())
        // a few steps in every direction, another one each minute
        val step = (System.currentTimeMillis() / 60_000L).toInt()
        content.translationX = context.dp((step % 5) * 3f - 6f).toFloat()
        content.translationY = context.dp((step / 5 % 3) * 3f - 3f).toFloat()
        val n = now ?: return
        if (n.duration <= 0) return
        // moved by hand and not yet heard there: the place chosen
        val at = if (seekTo >= 0) seekTo else n.position()
        elapsed.text = clock(at)
        total.text = clock(n.duration)
        line.at = (at / n.duration).toFloat()
    }

    private fun clock(s: Double): String {
        val t = s.toInt()
        return if (t >= 3600) "${t / 3600}:${(t / 60 % 60).toString().padStart(2, '0')}:${(t % 60).toString().padStart(2, '0')}"
        else "${t / 60}:${(t % 60).toString().padStart(2, '0')}"
    }

    // ---------- to another place in the song ----------

    /** Where ◀ ▶ on the line have got to (seconds); the song jumps there when they stop. -1: nowhere. */
    private var seekTo = -1.0
    private val seekNow = Runnable {
        if (seekTo >= 0) does.seek(seekTo)
        // the player tells the new place in a moment
        removeCallbacks(seekDone)
        postDelayed(seekDone, 1500)
    }
    private val seekDone = Runnable { seekTo = -1.0 }

    private fun seek(e: KeyEvent): Boolean {
        val n = now ?: return false
        val forward = when (e.keyCode) { KeyEvent.KEYCODE_DPAD_RIGHT -> true; KeyEvent.KEYCODE_DPAD_LEFT -> false; else -> return false }
        if (!line.isFocused || n.duration <= 0) return false
        if (e.action == KeyEvent.ACTION_DOWN) {
            removeCallbacks(seekDone)
            val step = if (e.repeatCount > 8) 30.0 else 10.0
            seekTo = ((if (seekTo >= 0) seekTo else n.position()) + (if (forward) step else -step)).coerceIn(0.0, maxOf(0.0, n.duration - 2))
            tick()
        }
        removeCallbacks(seekNow)
        postDelayed(seekNow, 600)
        return true
    }

    // ---------- the controls come and go ----------

    private fun wake() {
        removeCallbacks(quiet)
        if (now?.playing == true) postDelayed(quiet, QUIET_MS)
        if (!hushed) return
        hushed = false
        fade(controls, 1f)
        fade(next, 0f)
    }

    private fun hush() {
        if (hushed || now?.playing != true || !hasWindowFocus() || !isShown) {
            if (!hushed && now?.playing == true) postDelayed(quiet, QUIET_MS)
            return
        }
        hushed = true
        // the next OK is for the music, whatever was chosen last
        play.requestFocus()
        fade(controls, 0f)
        fade(next, 1f)
    }

    private fun fade(v: View, to: Float) = v.animate().alpha(to).setDuration(if (Motion.level == Motion.OFF) 0 else 350).start()

    /**
     * A button of the remote while this page is on top. True: it only brought the controls back.
     * OK stops and starts the music at once, also from the quiet screen; Back leaves the page.
     */
    fun key(e: KeyEvent): Boolean {
        val arrow = e.keyCode in intArrayOf(KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT)
        val hidden = hushed
        if (e.action == KeyEvent.ACTION_DOWN && e.keyCode != KeyEvent.KEYCODE_BACK) wake()
        if (hidden && arrow) return true
        return seek(e)
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        removeCallbacks(quiet)
        removeCallbacks(seekNow)
        removeCallbacks(seekDone)
    }
}

/** The cover's own colour, light enough for a dark screen: what most of its colourful parts have. */
internal fun accentOf(b: Bitmap): Int {
    val s = Bitmap.createScaledBitmap(b, 24, 24, true)
    val weight = FloatArray(12)
    val hue = FloatArray(12)
    val sat = FloatArray(12)
    val hsv = FloatArray(3)
    for (y in 0 until s.height) for (x in 0 until s.width) {
        Color.colorToHSV(s.getPixel(x, y), hsv)
        val w = hsv[1] * hsv[2]
        if (hsv[1] < 0.2f || hsv[2] < 0.15f) continue
        val k = (hsv[0] / 30f).toInt().coerceIn(0, 11)
        weight[k] += w
        hue[k] += w * hsv[0]
        sat[k] += w * hsv[1]
    }
    val k = weight.indices.maxByOrNull { weight[it] } ?: return C.TEXT
    // a black and white cover has none
    if (weight[k] < 6f) return C.TEXT
    return Color.HSVToColor(floatArrayOf(hue[k] / weight[k], (sat[k] / weight[k]).coerceIn(0.25f, 0.55f), 0.97f))
}

/** The place in the song: on the track's peaks when they are known, else a plain line. */
private class PeakLine(ctx: Context) : View(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private var wave = FloatArray(0)
    private var bars = FloatArray(0)
    private val step = ctx.dp(4f).toFloat()
    private val thick = ctx.dp(2.4f).toFloat()

    var color = C.TEXT
        set(v) { field = v; invalidate() }
    var at = 0f
        set(v) {
            // drawn again only when a pixel changes
            if (Math.abs(v - field) * width < 0.5f) return
            field = v.coerceIn(0f, 1f)
            invalidate()
        }

    init {
        // ◀ ▶ on it move about in the song
        isFocusable = true
        contentDescription = "Place in the song"
        setOnFocusChangeListener { _, _ -> invalidate() }
    }

    /** With the cursor on it, a knob stands at the place. */
    private fun knob(c: Canvas, x: Float) {
        if (!isFocused) return
        p.color = C.LIGHT
        c.drawRoundRect(x - thick, 0f, x + thick, height.toFloat(), thick, thick, p)
    }

    fun set(w: FloatArray) {
        if (w === wave) return
        wave = w
        lay()
    }

    private fun lay() {
        bars = Magnus.bars(wave, (width / step).toInt())
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) = lay()

    override fun onDraw(c: Canvas) {
        val x = width * at
        val mid = height / 2f
        if (bars.isEmpty()) {
            p.color = 0x47FFFFFF
            c.drawRoundRect(0f, mid - thick, width.toFloat(), mid + thick, thick, thick, p)
            p.color = color
            c.drawRoundRect(0f, mid - thick, maxOf(x, 2 * thick), mid + thick, thick, thick, p)
            knob(c, x)
            return
        }
        for (i in bars.indices) {
            val left = i * step
            val h = maxOf(thick, height * bars[i]) / 2f
            p.color = if (left < x) color else 0x4DFFFFFF
            c.drawRoundRect(left, mid - h, left + thick, mid + h, thick / 2, thick / 2, p)
        }
        knob(c, x)
    }
}

/** A round control with a picture, lit by the cursor. */
internal fun roundButton(ctx: Context, icon: Int?, name: String, onClick: () -> Unit): ImageView = ImageView(ctx).apply {
    if (icon != null) setImageResource(icon)
    val pad = ctx.dp(10f)
    setPadding(pad, pad, pad, pad)
    isFocusable = true
    isClickable = true
    contentDescription = name
    val normal = Look.surface(ctx, Look.pillRadius(ctx))
    background = normal
    setColorFilter(C.TEXT)
    FocusGlide.shape(this, Look.pillRadius(ctx))
    setOnFocusChangeListener { v, f ->
        background = if (f) FocusGlide.fill(this, Look.pillRadius(ctx)) else normal
        setColorFilter(if (f) C.DARK else C.TEXT)
        Look.grow(v, f)
    }
    setOnClickListener { onClick() }
}

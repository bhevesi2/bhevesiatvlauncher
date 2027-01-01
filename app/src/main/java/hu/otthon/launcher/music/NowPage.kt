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
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import hu.otthon.launcher.R
import hu.otthon.launcher.base.Motion
import hu.otthon.launcher.base.Prefs
import hu.otthon.launcher.core.Lang
import hu.otthon.launcher.core.Levels
import hu.otthon.launcher.core.Magnus
import hu.otthon.launcher.core.Origin
import hu.otthon.launcher.media.Bars
import hu.otthon.launcher.media.NameCover
import hu.otthon.launcher.media.blur
import hu.otthon.launcher.media.volumeIcon
import hu.otthon.launcher.ui.C
import hu.otthon.launcher.ui.FocusGlide
import hu.otthon.launcher.ui.Look
import hu.otthon.launcher.ui.OpenButton
import hu.otthon.launcher.ui.dp
import hu.otthon.launcher.ui.label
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
 *
 * A button beside the clock makes another page of it: the cover in the middle, a level meter for
 * the left channel on its left and one for the right on its right ([MeterView]), the song below. The TV
 * remembers that. The room dims a little around them when the controls go: they are bright, and
 * unlike a cover they do not change with the song.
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
        /** What happens to the sound on its way. */
        fun path()
        fun dj()
        /** How loud the song is along its time, as the server measured it ("": it has not yet; null: no answer). */
        fun levels(uri: String, done: (String?) -> Unit)
    }

    private companion object {
        /** The controls go away so long after the last button. */
        const val QUIET_MS = 8000L
        const val PREF_METERS = "now_meters"
        const val DIMMED = 0.7f
        /** How large the cover is, alone and between the meters. */
        const val COVER = 300f
        const val COVER_MIDDLE = 216f
        const val METER = 256f
        const val GAP = 24f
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
    private val meters = listOf(MeterView(ctx, 0), MeterView(ctx, 1))
    /** The meters with the cover between them. */
    private val rack = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER; clipChildren = false }
    private val low = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.BOTTOM; clipChildren = false }
    private val chips = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
    private val words = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; clipChildren = false }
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
    private val toAlbum = open(R.drawable.ic_disc, "Album") { does.album() }
    private val toQueue = open(R.drawable.sign_queue, "Queue") { does.queue() }
    // as in the Magnus apps: the same three, with the same signs
    private val toPath = open(R.drawable.sign_path, "Signal path") { does.path() }
    private val toDj = open(R.drawable.sign_dj, "AI DJ") { does.dj() }
    private val toPlayer = open(R.drawable.ic_speaker, "Playback device") { does.players() }
    private val toMeters = open(R.drawable.sign_meter, "VU meters") { change() }
    /** Beside the clock: the cover or the meters, the album and what comes next. */
    private val corner = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; clipChildren = false }
    private val tools = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; clipChildren = false }

    /** The artist's photo or the cover, for a glass panel over this page. */
    val picture: View get() = back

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
        for (b in listOf(toMeters, toAlbum, toQueue)) corner.addView(b, LinearLayout.LayoutParams(-2, ctx.dp(Edge.HEAD)).apply { rightMargin = ctx.dp(8f) })
        head.addView(corner)
        head.addView(time, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = ctx.dp(8f) })
        head.clipChildren = false
        content.addView(head, LinearLayout.LayoutParams(-1, ctx.dp(Edge.HEAD)))
        for ((side, m) in meters.withIndex()) {
            m.contentDescription = Lang.tr("VU meters")
            // dark behind a meter when it is dimmed
            val frame = FrameLayout(ctx)
            raised(frame, 0xFF000000.toInt())
            frame.addView(m, LayoutParams(-1, -1))
            rack.addView(frame, LinearLayout.LayoutParams(ctx.dp(METER), ctx.dp(METER * MeterView.HIGH)).apply { if (side == 0) rightMargin = ctx.dp(GAP) else leftMargin = ctx.dp(GAP) })
        }
        rack.visibility = View.GONE
        content.addView(rack, LinearLayout.LayoutParams(-1, ctx.dp(COVER_MIDDLE)).apply { topMargin = ctx.dp(14f) })
        content.addView(View(ctx), LinearLayout.LayoutParams(1, 0, 1f))

        cover.scaleType = ImageView.ScaleType.CENTER_CROP
        raised(cover, 0xFF22242E.toInt())
        low.addView(cover, LinearLayout.LayoutParams(ctx.dp(COVER), ctx.dp(COVER)))
        title.apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END; setLineSpacing(0f, 0.95f) }
        words.addView(title)
        artist.apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
        words.addView(artist, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ctx.dp(5f) })
        album.apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
        words.addView(album, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ctx.dp(3f) })
        chips.addView(origin)
        chips.addView(quality, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = ctx.dp(8f) })
        chips.addView(way, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = ctx.dp(8f) })
        words.addView(chips, chipsBelow())
        words.addView(line, LinearLayout.LayoutParams(-1, ctx.dp(38f)).apply { topMargin = ctx.dp(10f) })
        times.addView(elapsed, LinearLayout.LayoutParams(0, -2, 1f))
        total.gravity = Gravity.END
        times.addView(total, LinearLayout.LayoutParams(0, -2, 1f))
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
        for (b in listOf(toPath, toDj, toPlayer)) tools.addView(b, LinearLayout.LayoutParams(-2, ctx.dp(Edge.HEAD)).apply { if (tools.childCount > 0) leftMargin = ctx.dp(8f) })
        foot.addView(tools, LayoutParams(-2, -2, Gravity.CENTER_VERTICAL or Gravity.END))
        foot.addView(controls, LayoutParams(-2, -2, Gravity.CENTER_VERTICAL or Gravity.START))
        next.apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END; alpha = 0f }
        foot.addView(next, LayoutParams(-1, -2, Gravity.CENTER_VERTICAL))
        words.addView(foot, LinearLayout.LayoutParams(-1, ctx.dp(54f)).apply { topMargin = ctx.dp(8f) })
        low.addView(words, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = ctx.dp(36f) })
        content.addView(low, LinearLayout.LayoutParams(-1, -2))
        FocusGlide.install(content)
    }

    private fun raised(v: View, color: Int) = v.apply {
        clipToOutline = true
        outlineProvider = ViewOutlineProvider.BACKGROUND
        background = rounded(color, context.dp(Look.R_TILE).toFloat())
        elevation = context.dp(22f).toFloat()
    }

    private fun chipsBelow() = LinearLayout.LayoutParams(-2, -2).apply { topMargin = context.dp(10f) }

    private fun picture() = ImageView(context).apply { scaleType = ImageView.ScaleType.CENTER_CROP; alpha = 0f }

    private fun chip(): TextView = context.label("", 11f, C.TEXT, bold = true).apply {
        background = rounded(0x2BFFFFFF, context.dp(Look.R_SMALL).toFloat())
        setPadding(context.dp(9f), context.dp(4f), context.dp(9f), context.dp(4f))
        maxLines = 1
        letterSpacing = 0.04f
        visibility = View.GONE
    }

    private fun open(icon: Int, name: String, onClick: () -> Unit) = OpenButton(context, icon, name).apply { setOnClickListener { onClick() } }

    private fun round(icon: Int?, name: String, onClick: () -> Unit) = roundButton(context, icon, name, onClick)

    // ---------- what is shown ----------

    /** [cover]: its picture, when it has come; [player]: where it plays; [queue]: there is one to look at; [levels]: the system can tell how loud a song is. */
    fun show(now: NowPlaying?, cover: Bitmap?, player: String, queue: Boolean, favourite: Boolean? = null, sign: Int = R.drawable.ic_speaker, dj: Dj? = null, levels: Boolean = false) {
        val was = this.now
        this.now = now
        toPlayer.state(player.ifBlank { "Choose a player" })
        toPlayer.icon(context.getDrawable(sign)!!)
        val path = now?.path
        if (path != null) toPath.state(path.verdict, if (path.exact) C.ON else C.ACCENT)
        gone(toPath, path == null)
        if (dj != null) toDj.state(if (dj.busy) "Choosing music…" else if (dj.paused) "Paused" else if (dj.on) "On" else "Off", if (dj.on) C.ACCENT else null)
        gone(toDj, dj == null)
        gone(toQueue, !(queue && now?.next?.isNotBlank() == true))
        gone(toAlbum, now?.albumItem == null)
        canMeasure = levels && now != null
        gone(toMeters, !canMeasure)
        dress()
        val loud = if (now == null || now.volume) View.VISIBLE else View.GONE
        // a control about to go must not take the focus with it
        heart.setImageResource(if (favourite == true) R.drawable.ic_heart_on else R.drawable.ic_heart)
        if (heart.isFocused && favourite == null) play.requestFocus()
        heart.visibility = if (favourite != null && now != null) View.VISIBLE else View.GONE
        if ((down.isFocused || up.isFocused) && loud != View.VISIBLE) play.requestFocus()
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
        putAlbum()
        from(now.origin)
        put(quality, now.quality)
        put(way, now.way)
        mark(way, if (now.path == null) null else R.drawable.sign_path, if (now.path?.exact == true) C.ON else C.TEXT)
        next.text = if (now.next.isBlank()) "" else "Up next   ${now.next}"
        line.visibility = if (now.duration > 0) View.VISIBLE else View.GONE
        putTimes()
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

    // ---------- the cover alone, or the page of the level meters ----------

    private var wanted = Prefs.of(ctx).getBoolean(PREF_METERS, false)
    /** The system tells how loud the song is. */
    private var canMeasure = false
    private var course: Levels? = null
    /** The song [course] belongs to. */
    private var courseOf: String? = null
    private var asked = false

    private fun change() {
        wanted = !wanted
        Prefs.of(context).edit().putBoolean(PREF_METERS, wanted).apply()
        dress()
    }

    private fun dress() {
        val on = wanted && canMeasure
        if (on != wide) {
            wide = on
            toMeters.name(if (on) "Cover" else "VU meters")
            toMeters.icon(context.getDrawable(if (on) R.drawable.sign_cover else R.drawable.sign_meter)!!)
            lay()
        }
        val n = now
        if (!on || n == null) {
            for (m in meters) m.set(null, null)
            return
        }
        val uri = n.uri.orEmpty()
        // a station has no uri of a song, and no length
        val song = uri.takeIf { it.isNotEmpty() && n.duration > 0 }
        if (courseOf != uri) {
            courseOf = uri
            course = null
            asked = song == null
            if (song != null) does.levels(song) { got ->
                if (courseOf != song) return@levels
                asked = true
                course = Levels.of(got.orEmpty())
                dress()
            }
        }
        // until the server has measured it, by the song's peaks
        if (course == null && asked && song != null) course = Levels.of(n.wave, n.duration)
        for (m in meters) m.set(course, if (n.playing) ({ (now ?: n).position() }) else null)
        putAlbum()
    }

    /** The page of the meters is on. */
    private var wide = false

    private fun lay() {
        rack.visibility = if (wide) View.VISIBLE else View.GONE
        for (m in meters) {
            m.animate().cancel()
            m.alpha = 1f
        }
        val size = context.dp(if (wide) COVER_MIDDLE else COVER)
        (cover.parent as ViewGroup).removeView(cover)
        if (wide) rack.addView(cover, 1, LinearLayout.LayoutParams(size, size)) else low.addView(cover, 0, LinearLayout.LayoutParams(size, size))
        words.layoutParams = (words.layoutParams as LinearLayout.LayoutParams).apply { leftMargin = if (wide) 0 else context.dp(36f) }
        for (v in listOf(title, artist, album, next)) v.gravity = if (wide) Gravity.CENTER_HORIZONTAL else Gravity.START
        title.maxLines = if (wide) 1 else 2
        title.textSize = if (wide) 28f else 36f
        // what it sounds like stands between the two times, where there is no room above the line
        (chips.parent as ViewGroup).removeView(chips)
        if (wide) times.addView(chips, 1, LinearLayout.LayoutParams(-2, -2))
        else words.addView(chips, words.indexOfChild(album) + 1, chipsBelow())
        line.layoutParams = line.layoutParams.apply { height = context.dp(if (wide) 30f else 38f) }
        putAlbum()
        putTimes()
        for (v in listOf(rack, low)) {
            v.animate().cancel()
            v.alpha = 1f
            if (Motion.level == Motion.OFF || !isShown) continue
            v.alpha = 0f
            v.animate().alpha(1f).setDuration(350).start()
        }
    }

    /** A station has no times; on the page of the meters their line stays all the same, for what stands between them. */
    private fun putTimes() {
        val n = now ?: return
        times.visibility = if (wide || n.duration > 0) View.VISIBLE else View.GONE
        for (v in listOf(elapsed, total)) v.visibility = if (n.duration > 0) View.VISIBLE else View.INVISIBLE
    }

    /** Between the meters the cover says it; its place tells then why they rest. */
    private fun putAlbum() = put(album, if (wide) (if (asked && course == null) "The level of this music is not known." else "") else now?.takeIf { it.album != it.title }?.album ?: "")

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
        mark(origin, icon, C.TEXT)
    }

    /** A small sign before the words of a chip. */
    private fun mark(chip: TextView, icon: Int?, color: Int) {
        chip.setTextColor(color)
        val made = icon to color
        if (chip.tag == made) return
        chip.tag = made
        val d = icon?.let { context.getDrawable(it)!!.mutate() }
        d?.setTint(color)
        d?.setBounds(0, 0, context.dp(14f), context.dp(14f))
        chip.compoundDrawablePadding = context.dp(6f)
        chip.setCompoundDrawables(d, null, null, null)
    }

    /** A control that may go: not with the cursor on it. */
    private fun gone(v: View, away: Boolean) {
        if (away && v.isFocused) play.requestFocus()
        v.visibility = if (away) View.GONE else View.VISIBLE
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
        for (v in listOf(controls, tools, corner)) fade(v, 1f)
        for (m in meters) fade(m, 1f)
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
        for (v in listOf(controls, tools, corner)) fade(v, 0f)
        for (m in meters) fade(m, DIMMED)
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

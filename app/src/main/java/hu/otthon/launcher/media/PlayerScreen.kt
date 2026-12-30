package hu.otthon.launcher.media

import hu.otthon.launcher.ui.Edge
import android.app.Activity
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import hu.otthon.launcher.base.Bg
import hu.otthon.launcher.base.Motion
import hu.otthon.launcher.core.Chapter
import hu.otthon.launcher.core.Chapters
import hu.otthon.launcher.base.Config
import hu.otthon.launcher.core.Lang
import hu.otthon.launcher.core.Previews
import hu.otthon.launcher.ui.C
import hu.otthon.launcher.ui.dp
import hu.otthon.launcher.ui.label
import hu.otthon.launcher.ui.rounded
import java.text.SimpleDateFormat
import java.util.Date

/**
 * What both players show over the film: the line with the title and the time, the small picture
 * of the place skipped to, the ring while it loads, the page of a paused film, and the next
 * episode's card at the credits. Only drawing: the players tell it what is so, and it holds
 * neither engine.
 */
class PlayerScreen(private val act: Activity, private val root: FrameLayout, private val playing: () -> Boolean) {
    private val main = Handler(Looper.getMainLooper())
    private val clock = SimpleDateFormat(if (Config.load(act).clock24) "HH:mm" else "h:mm a", Lang.locale)
    private fun dp(v: Float) = act.dp(v)
    private fun fade(ms: Long) = if (Motion.level == Motion.OFF) 0L else ms

    // ---------- the views, from the bottom up ----------

    private val pauseTitle = act.label("", 34f, C.TEXT, bold = true).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END }
    private val pauseLogo = ImageView(act).apply { scaleType = ImageView.ScaleType.FIT_START; adjustViewBounds = true; visibility = View.GONE }
    private val pauseMeta = act.label("", 14f, C.TEXT2)
    private val pauseEpisode = act.label("", 17f, C.TEXT, bold = true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
    private val pauseStory = act.label("", 14f, 0xFFD9D7D2.toInt()).apply { maxLines = 6; ellipsize = TextUtils.TruncateAt.END; setLineSpacing(0f, 1.15f) }
    private val pauseCast = act.label("", 13f, C.TEXT2).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END }
    private val pauseClock = act.label("", 30f, C.TEXT, light = true)
    private val pauseLeft = act.label("", 13f, C.TEXT2)
    private val pauseWords = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
    private val pauseSide = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.END }
    private val pause = FrameLayout(act).apply { setBackgroundColor(0xDB07080B.toInt()); alpha = 0f; visibility = View.INVISIBLE }

    private val titleText = act.label("", 18f, C.TEXT, bold = true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
    private val timeText = act.label("", 13f, C.TEXT2)
    private val endsText = act.label("", 13f, C.TEXT2)
    private val line = ProgressLine(act)
    private val badgesText = act.label("", 12f, 0xFFFAC775.toInt(), bold = true)
    private val detailsText = act.label("", 12f, C.TEXT2)
    private val noPictures = act.label("", 12f, C.TEXT2).apply { visibility = View.GONE }
    private val details = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
    private val bar = LinearLayout(act).apply {
        orientation = LinearLayout.VERTICAL
        clipChildren = false
        setPadding(dp(Edge.SIDE), dp(40f), dp(Edge.SIDE), dp(Edge.BOTTOM))
        background = GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP, intArrayOf(0xE6000000.toInt(), 0x00000000))
    }

    private val shot = ImageView(act).apply {
        scaleType = ImageView.ScaleType.CENTER_CROP
        background = rounded(0xFF15171E.toInt(), dp(8f).toFloat(), dp(1.5f), 0xCCE9E7E2.toInt())
        clipToOutline = true
        outlineProvider = ViewOutlineProvider.BACKGROUND
        val edge = dp(1.5f)
        setPadding(edge, edge, edge, edge)
    }
    private val shotText = act.label("", 13f, C.TEXT, bold = true).apply { gravity = Gravity.CENTER; maxLines = 1; ellipsize = TextUtils.TruncateAt.END; setShadowLayer(6f, 0f, 1f, 0xFF000000.toInt()) }
    private val bubble = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; visibility = View.INVISIBLE }

    private val loadingBox = LinearLayout(act).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        setPadding(dp(22f), dp(18f), dp(22f), dp(16f))
        background = rounded(0x99000000.toInt(), dp(16f).toFloat())
        visibility = View.INVISIBLE
    }
    private val loadingWords = act.label("", 12f, C.TEXT).apply { gravity = Gravity.CENTER }

    private val nextPicture = ImageView(act).apply {
        scaleType = ImageView.ScaleType.CENTER_CROP
        background = rounded(0xFF22242E.toInt(), dp(8f).toFloat())
        clipToOutline = true
        outlineProvider = ViewOutlineProvider.BACKGROUND
    }
    private val nextName = act.label("", 15f, C.TEXT, bold = true).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END }
    private val nextCard = LinearLayout(act).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(12f), dp(12f), dp(18f), dp(12f))
        background = rounded(0xF0181A22.toInt(), dp(14f).toFloat(), dp(3f), C.LIGHT)
        visibility = View.INVISIBLE
        alpha = 0f
    }

    init {
        pauseWords.addView(pauseLogo, LinearLayout.LayoutParams(dp(340f), dp(110f)).apply { bottomMargin = dp(10f) })
        pauseWords.addView(pauseTitle)
        for ((v, gap) in listOf(pauseMeta to 10f, pauseEpisode to 18f, pauseStory to 10f, pauseCast to 16f))
            pauseWords.addView(v, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(gap) })
        pause.addView(pauseWords, FrameLayout.LayoutParams(dp(560f), -2, Gravity.CENTER_VERTICAL or Gravity.START).apply { leftMargin = dp(Edge.SIDE) })
        pauseSide.addView(pauseClock)
        pauseSide.addView(pauseLeft, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(4f) })
        pause.addView(pauseSide, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END).apply { topMargin = dp(Edge.TOP); rightMargin = dp(Edge.SIDE) })
        root.addView(pause, FrameLayout.LayoutParams(-1, -1))

        bar.addView(titleText)
        bar.addView(line, LinearLayout.LayoutParams(-1, dp(6f)).apply { topMargin = dp(12f) })
        val times = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL }
        times.addView(timeText, LinearLayout.LayoutParams(0, -2, 1f))
        times.addView(endsText)
        bar.addView(times, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(9f) })
        details.addView(badgesText)
        details.addView(detailsText, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(4f) })
        details.addView(noPictures, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(4f) })
        details.addView(act.label("OK pause · ◀ ▶ skip · ▲ settings · ▼ details · Back leave", 12f, C.TEXT2), LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(4f) })
        bar.addView(details, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10f) })
        root.addView(bar, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))

        bubble.addView(shot, LinearLayout.LayoutParams(dp(208f), dp(117f)))
        bubble.addView(shotText, LinearLayout.LayoutParams(dp(208f), -2).apply { topMargin = dp(5f) })
        root.addView(bubble, FrameLayout.LayoutParams(dp(208f), -2, Gravity.BOTTOM or Gravity.START))

        loadingBox.addView(Spinner(act), LinearLayout.LayoutParams(dp(44f), dp(44f)))
        loadingBox.addView(loadingWords, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(10f) })
        root.addView(loadingBox, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))

        nextCard.addView(nextPicture, LinearLayout.LayoutParams(dp(144f), dp(81f)))
        val words = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
        words.addView(act.label("Next episode", 12f, 0xFFFAC775.toInt(), bold = true))
        words.addView(nextName, LinearLayout.LayoutParams(dp(210f), -2).apply { topMargin = dp(4f) })
        words.addView(act.label("OK play · Back hide", 12f, C.TEXT2), LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(6f) })
        nextCard.addView(words, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(14f) })
        root.addView(nextCard, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.END).apply { rightMargin = dp(Edge.SIDE); bottomMargin = dp(Edge.BOTTOM) })
    }

    // ---------- the film ----------

    private var duration = 0L
    private var chapters: List<Chapter> = emptyList()
    private var pictures: Previews? = null
    private var pictureShown = -1

    var title: String
        get() = titleText.text.toString()
        set(v) { titleText.text = v }

    /** The picture's and the sound's kind, in the details. */
    var badges: String
        get() = badgesText.text.toString()
        set(v) { badgesText.text = v }

    /** How the reading goes, in the details. */
    fun reading(text: String) { detailsText.text = text; detailsText.visibility = if (text.isBlank()) View.GONE else View.VISIBLE }

    /** Another film: nothing of the one before stays. */
    fun clear() {
        duration = 0L
        chapters = emptyList()
        pictures = null
        pictureShown = -1
        noPictures(null)
        line.marks = emptyList()
        line.set(0f, 0f)
        timeText.text = ""
        endsText.text = ""
        page = null
        hidePause()
        next(null)
        dismissed = false
    }

    fun chapters(list: List<Chapter>) { chapters = list; marks() }
    fun previews(p: Previews?) { pictures = p; pictureShown = -1; hint() }
    /** In the details: why no small pictures come while skipping. */
    private fun hint() { noPictures.visibility = if (pictures == null && noPictures.text.isNotEmpty()) View.VISIBLE else View.GONE }
    fun noPictures(why: String?) { noPictures.text = why?.let { Lang.tr(it) }.orEmpty(); hint() }
    private fun marks() { line.marks = if (duration > 0 && chapters.size > 1) chapters.map { it.at.toFloat() / duration } else emptyList() }

    /** Where it is; [target]: where the presses of ◀ ▶ have got to (-1: none). */
    fun time(position: Long, duration: Long, loaded: Long, target: Long) {
        if (duration <= 0) return
        if (duration != this.duration) { this.duration = duration; marks() }
        val p = if (target >= 0) target else position
        line.set(p.toFloat() / duration, loaded.toFloat() / duration)
        val by = target - position
        timeText.text = if (target >= 0) "→ ${time(p)} / ${time(duration)}   ·   " + (if (by >= 0) "+" else "−") + time(Math.abs(by)) else "${time(p)} / ${time(duration)}"
        endsText.text = Lang.tr("ends at ${clock.format(Date(System.currentTimeMillis() + (duration - p)))}")
        pauseClock.text = clock.format(Date())
        pauseLeft.text = Lang.tr("${time(duration - p)} left")
        skipping(target)
        drift()
    }

    /** The small picture above the line, at the place skipped to; the chapter's name under it. */
    private fun skipping(target: Long) {
        val name = if (target >= 0) chapters.getOrNull(Chapters.index(chapters, target))?.name.orEmpty() else ""
        val at = if (target >= 0) pictures?.near(target) else null
        if (target < 0 || (at == null && name.isBlank())) { bubble.visibility = View.INVISIBLE; return }
        if (at == null) { shot.visibility = View.GONE; pictureShown = -1 }
        else if (at != pictureShown) {
            val b = pictures!!.picture(at)!!
            val shown = try { BitmapFactory.decodeByteArray(b, 0, b.size) } catch (e: Exception) { null }
            pictureShown = at
            shot.setImageBitmap(shown)
            shot.visibility = if (shown != null) View.VISIBLE else View.GONE
        }
        shotText.text = name
        shotText.visibility = if (name.isBlank()) View.GONE else View.VISIBLE
        val w = dp(208f)
        val x = line.left + line.width * (target.toFloat() / duration.coerceAtLeast(1L))
        bubble.translationX = (x - w / 2f).coerceIn(dp(24f).toFloat(), maxOf(dp(24f), root.width - w - dp(24f)).toFloat())
        bubble.translationY = -(bar.height - line.top + dp(12f)).toFloat()
        bubble.visibility = View.VISIBLE
    }

    fun time(ms: Long): String {
        val s = (ms / 1000).coerceAtLeast(0)
        return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
    }

    // ---------- the line comes and goes ----------

    val shown get() = bar.visibility == View.VISIBLE && bar.alpha > 0.5f
    val detailed get() = details.visibility == View.VISIBLE

    fun show() {
        bar.animate().cancel()
        bar.visibility = View.VISIBLE
        bar.animate().alpha(1f).setDuration(fade(180)).start()
        hideSoon()
    }

    private val hide = Runnable {
        if (playing()) bar.animate().alpha(0f).setDuration(fade(400)).withEndAction { bar.visibility = View.INVISIBLE; details(false) }.start()
    }

    fun hideSoon() { main.removeCallbacks(hide); main.postDelayed(hide, if (detailed) 12_000L else 4_000L) }

    fun details(on: Boolean) { details.visibility = if (on) View.VISIBLE else View.GONE }

    /** ▼: the line; once more: its details, and away again. */
    fun down() {
        if (shown) details(!detailed)
        show()
    }

    // ---------- loading ----------

    val loading get() = loadingBox.visibility == View.VISIBLE
    fun loading(on: Boolean) { loadingBox.visibility = if (on) View.VISIBLE else View.INVISIBLE }
    fun loadingText(text: String) { loadingWords.text = text }

    // ---------- a paused film ----------

    /** What is told of the film while it is paused. */
    class Page(val title: String, val logo: String?, val meta: String, val episode: String, val story: String, val cast: String)

    private var page: Page? = null
    private val pauseSoon = Runnable { showPause() }

    fun page(p: Page?) { page = p }

    /** Paused or stopped waiting: the film's page comes after some seconds; playing, it goes. */
    fun paused(on: Boolean) {
        main.removeCallbacks(pauseSoon)
        if (on) main.postDelayed(pauseSoon, PAUSE_MS) else hidePause()
    }

    /** A button was pressed while it is paused: the picture is seen again, the page comes back later. */
    fun touched() {
        if (playing()) return
        hidePause()
        if (!playing()) paused(true)
    }

    val pausePage get() = pause.visibility == View.VISIBLE

    internal fun showPause() {
        val p = page ?: return
        if (playing() || loading || act.isFinishing) return
        fun put(v: TextView, s: String) { v.text = s; v.visibility = if (s.isBlank()) View.GONE else View.VISIBLE }
        put(pauseTitle, p.title)
        put(pauseMeta, p.meta)
        put(pauseEpisode, p.episode)
        put(pauseStory, p.story)
        put(pauseCast, if (p.cast.isBlank()) "" else Lang.tr("Cast: ") + p.cast)
        pauseLogo.visibility = View.GONE
        if (p.logo != null) MediaLib.load(act.applicationContext, p.logo, "w500", dp(340f)) { b ->
            if (b != null && page === p && !act.isFinishing) { pauseLogo.setImageBitmap(b); pauseLogo.visibility = View.VISIBLE; pauseTitle.visibility = View.GONE }
        }
        pause.visibility = View.VISIBLE
        pauseWords.alpha = 1f
        pauseSide.alpha = 1f
        pausedAt = System.currentTimeMillis()
        pause.animate().alpha(1f).setDuration(fade(900)).start()
        bar.animate().cancel()
        bar.animate().alpha(0f).setDuration(fade(500)).withEndAction { bar.visibility = View.INVISIBLE; details(false) }.start()
    }

    private var pausedAt = 0L

    private fun hidePause() {
        main.removeCallbacks(pauseSoon)
        if (pause.visibility != View.VISIBLE) return
        pause.animate().cancel()
        pause.animate().alpha(0f).setDuration(fade(200)).withEndAction { pause.visibility = View.INVISIBLE }.start()
    }

    /** Nothing burns into the screen: the words move a little each minute, and after five they are dimmer. */
    private fun drift() {
        if (pause.visibility != View.VISIBLE) return
        val now = System.currentTimeMillis()
        val step = (now / 60_000L).toInt()
        for (v in listOf(pauseWords, pauseSide)) {
            v.translationX = dp((step % 5) * 5f - 10f).toFloat()
            v.translationY = dp((step / 5 % 3) * 6f - 6f).toFloat()
        }
        if (now - pausedAt > 5 * 60_000L) { pauseWords.alpha = 0.45f; pauseSide.alpha = 0.45f }
    }

    // ---------- the next episode ----------

    class Next(val name: String, val picture: String?)

    private var coming: Next? = null
    private var dismissed = false

    /** The episode after this one; null: none. */
    fun next(n: Next?) { coming = n; if (n == null) card(false) }

    val nextShown get() = nextCard.visibility == View.VISIBLE && nextCard.alpha > 0f

    /** At the credits the card comes, once; back before them, it is gone and may come again. */
    fun atCredits(on: Boolean) {
        if (!on) { dismissed = false; if (nextShown) card(false); return }
        val n = coming ?: return
        if (dismissed || nextShown || pausePage) return
        nextName.text = n.name
        nextPicture.setImageDrawable(null)
        nextPicture.visibility = if (n.picture == null) View.GONE else View.VISIBLE
        n.picture?.let { p -> MediaLib.load(act.applicationContext, p, "w300", dp(144f)) { b: Bitmap? -> if (b != null && coming === n && !act.isFinishing) nextPicture.setImageBitmap(b) } }
        card(true)
    }

    /** Back on the card: it does not come again for this episode. */
    fun dismissNext() { dismissed = true; card(false) }

    private fun card(on: Boolean) {
        nextCard.animate().cancel()
        if (on) {
            nextCard.visibility = View.VISIBLE
            nextCard.alpha = 0.01f
            nextCard.translationX = if (Motion.level == Motion.OFF) 0f else dp(40f).toFloat()
            nextCard.animate().alpha(1f).translationX(0f).setDuration(fade(300)).start()
        } else {
            nextCard.alpha = 0f
            nextCard.visibility = View.INVISIBLE
        }
    }

    fun close() = main.removeCallbacksAndMessages(null)

    companion object {
        const val PAUSE_MS = 5_000L

        /** What the database and the files beside the film know of it, read in the background: the page, the chapters, the pictures, the next episode. */
        fun fill(act: Activity, screen: PlayerScreen, queue: LongArray, index: Int, still: () -> Boolean, chapters: (List<Chapter>) -> Unit) {
            val app = act.applicationContext
            val id = queue.getOrNull(index) ?: return
            Bg.run({
                val t = MediaLib.titleOf(app, id) ?: return@run null
                val items = if (t.series) MediaLib.items(app, t) else emptyList()
                val e = items.firstOrNull { it.id == id }
                val n = if (t.series) queue.getOrNull(index + 1)?.let { x -> items.firstOrNull { it.id == x } } else null
                Page(t.title, t.logo, meta(t), if (e != null) name(e) else "", e?.overview?.ifBlank { null } ?: t.overview, t.cast.split(", ").take(6).joinToString(", ")) to
                    n?.let { Next(name(it), it.still ?: t.backdrop) }
            }) { r -> if (still() && r != null) { screen.page(r.first); screen.next(r.second) } }
            Bg.slow({
                val it = MediaLib.item(app, id) ?: return@slow null
                val src = MediaLib.sources(app).firstOrNull { s -> s.id == it.source } ?: return@slow null
                // the film's own start comes first on the network
                Thread.sleep(1_500)
                FilmFiles.chapters(app, src, it.path) to FilmPreviews.load(app, src, it.path)
            }) { r -> if (still() && r != null) { screen.chapters(r.first); chapters(r.first); screen.previews(r.second)
                screen.noPictures(if (r.second == null && FilmPreviews.on(app)) "No preview pictures of this film yet" else null) } }
        }

        fun name(e: MediaLib.Item): String = (if (e.season != null) "S${e.season}E${e.episode}" else "") + (e.name?.ifBlank { null }?.let { " · $it" } ?: "")

        private fun meta(t: MediaLib.Title): String = listOfNotNull(t.year?.toString(), if (t.rating > 0) "★ " + String.format("%.1f", t.rating) else null,
            t.genreList.take(3).joinToString(", ").ifBlank { null }).joinToString("  ·  ")
    }
}

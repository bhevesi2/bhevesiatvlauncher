package hu.otthon.launcher.music

import hu.otthon.launcher.ui.Edge
import android.app.Activity
import android.graphics.Bitmap
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import hu.otthon.launcher.base.Prefs
import hu.otthon.launcher.core.Discover
import hu.otthon.launcher.core.Flip
import hu.otthon.launcher.core.Lang
import hu.otthon.launcher.core.LibraryMap
import hu.otthon.launcher.core.MapAlbum
import hu.otthon.launcher.ui.C
import hu.otthon.launcher.ui.FocusGlide
import hu.otthon.launcher.ui.Look
import hu.otthon.launcher.ui.Popup
import hu.otthon.launcher.ui.dp
import hu.otthon.launcher.ui.label
import hu.otthon.launcher.ui.pill
import hu.otthon.launcher.ui.rounded

/**
 * Discover: the whole library in one picture, in four ways. The river ([RiverView]) shows the
 * years and the genres, the star map ([SkyView]) the genres as constellations, the jukebox
 * ([RecordView]) is one great record with the covers around its rim, the cover flow ([FlipView])
 * a row of covers to leaf through. The arrows move about in the
 * picture; from its upper edge one more press up leads to the buttons that change the view.
 */
class DiscoverPage(private val screen: Activity, corner: View, private val does: Does) : FrameLayout(screen) {
    /** What the pictures need from the music screen. The answers come back on the main thread. */
    interface Does {
        fun picture(album: MapAlbum, width: Int, done: (Bitmap?) -> Unit)
        fun songs(album: MapAlbum, done: (List<Song>?) -> Unit)
        fun open(album: MapAlbum)
        fun menu(album: MapAlbum)
        fun play(album: MapAlbum)
        fun playFrom(album: MapAlbum, song: Song, index: Int)
    }

    private val ctx: Activity get() = screen

    private companion object {
        const val PREF = "music_discover"
        const val ORDER = "music_flip"
        val NAMES = listOf("Music river", "Star map", "Jukebox", "Cover flow")
    }

    private val covers = Covers(ctx, does)
    private val stage = FrameLayout(ctx)
    private val pills = ArrayList<TextView>()
    private val filter = ctx.pill("All genres", null) { if (view is FlipView) chooseOrder() else chooseGenre() }.apply { visibility = GONE }
    private val message = ctx.label("Loading the library…", 15f, C.TEXT2)
    private val title = ctx.label("", 25f, C.TEXT, bold = true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
    private val under = ctx.label("", 15f, C.TEXT2).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
    private val hint = ctx.label("", 12f, C.TEXT3).apply { gravity = Gravity.END }
    private val shade = View(ctx).apply { background = GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP, intArrayOf(0xF2070817.toInt(), 0xBF070817.toInt(), 0x00070817)) }
    private val low = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.BOTTOM }

    private var library: LibraryMap? = null
    private var now: NowPlaying? = null
    private var chosen = Prefs.of(ctx).getInt(PREF, 0).coerceIn(0, NAMES.size - 1)
    private var genre: String? = null
    private var order = Flip.Order.entries.getOrElse(Prefs.of(ctx).getInt(ORDER, 0)) { Flip.Order.RANDOM }
    /** The random order stays the same while the page is open. */
    private val seed = System.nanoTime().toInt()
    private val views = arrayOfNulls<MapView>(NAMES.size)
    private val view: MapView? get() = views[chosen]

    init {
        // what is under the page must not take the focus
        isClickable = true
        setBackgroundColor(0xFF070817.toInt())
        addView(stage, LayoutParams(-1, -1))
        // the words above and below stay readable over whatever moves there
        addView(View(ctx).apply { background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0xD9070817.toInt(), 0x00070817)) }, LayoutParams(-1, ctx.dp(84f)))
        addView(shade, LayoutParams(-1, ctx.dp(120f), Gravity.BOTTOM))
        val head = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; clipChildren = false; setPadding(ctx.dp(Edge.SIDE), ctx.dp(Edge.TOP), ctx.dp(Edge.SIDE), 0) }
        NAMES.forEachIndexed { i, n ->
            val p = ctx.pill(n, null) { choose(i); view?.requestFocus() }
            val painted = p.onFocusChangeListener
            p.setOnFocusChangeListener { v, f -> painted?.onFocusChange(v, f); if (!f) paint() }
            pills.add(p)
            head.addView(p, LinearLayout.LayoutParams(-2, ctx.dp(Edge.HEAD)).apply { if (i > 0) leftMargin = ctx.dp(6f) })
        }
        head.addView(filter, LinearLayout.LayoutParams(-2, ctx.dp(Edge.HEAD)).apply { leftMargin = ctx.dp(18f) })
        head.addView(View(ctx), LinearLayout.LayoutParams(0, 1, 1f))
        head.addView(corner)
        clipChildren = false
        addView(head, LayoutParams(-1, ctx.dp(Edge.TOP + Edge.HEAD)))
        // the page hides the screen's own cursor: the buttons have one here
        FocusGlide.install(head)
        addView(message, LayoutParams(-2, -2, Gravity.CENTER))
        val words = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        words.addView(title)
        words.addView(under, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ctx.dp(5f) })
        low.addView(words, LinearLayout.LayoutParams(0, -2, 1f))
        low.addView(hint, LinearLayout.LayoutParams(ctx.dp(330f), -2).apply { leftMargin = ctx.dp(24f) })
        addView(low, LayoutParams(-1, -2, Gravity.BOTTOM).apply { setMargins(ctx.dp(Edge.SIDE), 0, ctx.dp(Edge.SIDE), ctx.dp(Edge.BOTTOM)) })
        paint()
    }

    /** Where the focus belongs when the page opens. */
    val start: View get() = view ?: pills[chosen]

    private fun paint() = pills.forEachIndexed { i, p ->
        // the open view keeps a light edge, as the tabs do
        if (!p.isFocused) p.background = Look.choice(context, i == chosen)
    }

    fun say(text: String) {
        message.text = text
        message.visibility = VISIBLE
    }

    fun show(map: LibraryMap) {
        library = map
        if (map.albums.isEmpty()) return say("There are no albums here yet.")
        message.visibility = GONE
        val focused = hasFocus() || findFocus() == null
        choose(chosen)
        if (focused) view?.requestFocus()
    }

    private fun choose(i: Int) {
        val map = library
        if (i != chosen) Prefs.of(context).edit().putInt(PREF, i).apply()
        // the same album stays in view when the picture changes
        val at = view?.album
        chosen = i
        paint()
        if (map == null || map.albums.isEmpty()) return
        val v = views[i] ?: make(i, map).also { views[i] = it }
        stage.removeAllViews()
        stage.addView(v, LayoutParams(-1, -1))
        v.said = { t, u, h -> title.text = t; under.text = u; hint.text = h }
        v.now(now)
        val to = at ?: now?.albumId?.let { id -> map.albums.firstOrNull { it.id == id } } ?: map.heard.firstNotNullOfOrNull { id -> map.albums.firstOrNull { it.id == id } }
        to?.let { v.goTo(it.id) }
        v.tell()
        low.visibility = if (v is RecordView) GONE else VISIBLE
        shade.visibility = low.visibility
        filter.text = if (v is FlipView) order.title else genre ?: "All genres"
        filter.visibility = if (v is FlipView || v is RecordView && map.albums.any { it.genre.isNotEmpty() }) VISIBLE else GONE
    }

    private fun make(i: Int, map: LibraryMap): MapView = when (i) {
        0 -> RiverView(context, covers, map)
        1 -> SkyView(context, covers, map)
        2 -> RecordView(context, covers, Discover.byArtist(map.albums))
        else -> FlipView(context, covers, Flip(map.albums, order, seed))
    }

    /** The order of the row of covers; the one in front stays there. */
    private fun chooseOrder() {
        val all = Flip.Order.entries
        Popup.menu(screen, "Order", all.map { it.title }, order.ordinal) { w ->
            order = all[w]
            Prefs.of(context).edit().putInt(ORDER, w).apply()
            val front = view?.album
            views[3] = null
            choose(3)
            front?.let { view?.goTo(it.id); view?.tell() }
            view?.requestFocus()
        }
    }

    /** The jukebox with one genre only. */
    private fun chooseGenre() {
        val map = library ?: return
        val all = Discover.genres(map.albums.filter { it.genre.isNotEmpty() }, 200, "Other genres", "")
        Popup.menu(screen, "Genre", listOf("All genres") + all.map { "${it.first}  ·  ${it.second.size}" }, all.indexOfFirst { it.first == genre } + 1) { w ->
            genre = all.getOrNull(w - 1)?.first
            views[2] = RecordView(context, covers, Discover.byArtist(if (genre == null) map.albums else all[w - 1].second))
            choose(2)
            view?.requestFocus()
        }
    }

    fun now(n: NowPlaying?) {
        now = n
        view?.now(n)
    }

    /** True: the press was for the picture. */
    fun key(e: KeyEvent): Boolean {
        val v = view ?: return false
        if (!v.isFocused) {
            // the picture lies behind the buttons, not under them: the way down is shown here
            if (e.keyCode != KeyEvent.KEYCODE_DPAD_DOWN || !hasFocus()) return false
            if (e.action == KeyEvent.ACTION_DOWN) v.requestFocus()
            return true
        }
        return v.key(e) { pills[chosen].requestFocus() }
    }

    /** One step back within the picture; false: there is none, the page closes. */
    fun back(): Boolean = view?.takeIf { it.isFocused }?.back() == true

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        covers.clear()
    }
}

/** The album that plays, as a number of the server's; 0: none. */
internal val NowPlaying.albumId: Int get() = albumItem?.data?.optInt("album") ?: 0

/** "Miles Davis · 1959 · Jazz" */
internal fun MapAlbum.line(): String = listOf(artist, if (year > 0) "$year" else "", genre).filter { it.isNotBlank() }.joinToString("  ·  ")

internal fun tr(text: String) = Lang.tr(text)

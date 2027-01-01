package hu.otthon.launcher

import hu.otthon.launcher.ui.HasPicture
import hu.otthon.launcher.ui.Edge
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import java.util.concurrent.Executors
import hu.otthon.launcher.scenery.Backdrop
import hu.otthon.launcher.scenery.Backgrounds
import hu.otthon.launcher.media.Bars
import hu.otthon.launcher.ui.C
import hu.otthon.launcher.ui.ColScroller
import hu.otthon.launcher.base.Config
import hu.otthon.launcher.ui.FocusGlide
import hu.otthon.launcher.base.Bg
import hu.otthon.launcher.core.Lang
import hu.otthon.launcher.core.LibraryMap
import hu.otthon.launcher.core.MapAlbum
import hu.otthon.launcher.core.Station
import hu.otthon.launcher.ui.Look
import hu.otthon.launcher.ui.HeadButton
import hu.otthon.launcher.ui.PageHead
import hu.otthon.launcher.base.LowRam
import hu.otthon.launcher.base.Motion
import hu.otthon.launcher.media.MusicInfo
import hu.otthon.launcher.media.NameCover
import hu.otthon.launcher.music.DiscoverPage
import hu.otthon.launcher.music.RadioDesk
import hu.otthon.launcher.music.RadioPage
import hu.otthon.launcher.music.MusicCommand
import hu.otthon.launcher.music.MusicItem
import hu.otthon.launcher.music.MusicPlayer
import hu.otthon.launcher.music.MusicSection
import hu.otthon.launcher.music.MusicSource
import hu.otthon.launcher.music.MusicSystem
import hu.otthon.launcher.music.MusicTrouble
import hu.otthon.launcher.music.NowPage
import hu.otthon.launcher.music.NowPlaying
import hu.otthon.launcher.music.Song
import hu.otthon.launcher.music.roundButton
import hu.otthon.launcher.music.Dj
import hu.otthon.launcher.music.Signs
import hu.otthon.launcher.core.SignalPath
import hu.otthon.launcher.ui.SidePanel
import hu.otthon.launcher.ui.PanelActivity
import hu.otthon.launcher.ui.Popup
import hu.otthon.launcher.base.Prefs
import hu.otthon.launcher.ui.RowScroller
import hu.otthon.launcher.media.blur
import hu.otthon.launcher.ui.chip
import hu.otthon.launcher.ui.dp
import hu.otthon.launcher.ui.label
import hu.otthon.launcher.ui.pill
import hu.otthon.launcher.ui.rounded
import hu.otthon.launcher.ui.rowsAtTop

/**
 * The house's music on the TV, as pages, the way the streaming apps do it. Where it comes from is a
 * [MusicSource]: Music Assistant or Magnus, chosen in Settings › Music or in the list of players.
 *  - Library, the full width, in the film library's look: the chosen album's or artist's picture
 *    fills the screen behind its name and story (from TheAudioDB and Wikipedia, see [MusicInfo]),
 *    the covers below in rows that turn in space where there is memory for it (Settings ›
 *    Library › 3D effects). The common header has the tabs, a Now
 *    playing chip, search, and behind the three dots the player it plays on.
 *  - An album or playlist opens on its own page over its picture: the cover, the name, its year
 *    and genre and story, Play / Shuffle / Radio, and the songs. OK on a song plays the album from
 *    that song; holding OK gives more choices.
 *  - An artist opens on a page with the photo, the biography and the artist's albums.
 *  - Discover (with Magnus) shows the whole library in one picture: see [DiscoverPage].
 *  - Radio is with Magnus a page of its own, an old set with a scale to tune: see [RadioPage].
 *  - Now playing is a page of its own, made to be read from the sofa: see [NowPage].
 * Back goes back a page; from the library it closes the screen.
 */
class MaActivity : PanelActivity(), HasPicture {

    /** A page under the one on top, and the control to give focus back to. */
    private class Under(val page: View, val focus: View?)

    private lateinit var cfg: Config
    private var source: MusicSource? = null
    private val exec = Executors.newFixedThreadPool(4)
    private val main = Handler(Looper.getMainLooper())
    private var gen = 0

    private lateinit var backdrop: Backdrop
    private lateinit var pages: FrameLayout
    /** The chosen item's picture over the whole screen, and the next one fading in over it. */
    private lateinit var art: ImageView
    private lateinit var artNext: ImageView
    private var artKey: String? = null
    private val arts = object : LinkedHashMap<String, Bitmap>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Bitmap>?) = size > (if (LowRam.on) 3 else 5)
    }
    /** Stories are fetched one at a time (TheAudioDB answers 30 questions a minute). */
    private val infoExec = Executors.newSingleThreadExecutor()
    private var deep = false

    // the library's chosen item, big
    private lateinit var heroTitle: TextView
    private lateinit var heroMeta: TextView
    private lateinit var heroText: TextView
    private var heroItem: MusicItem? = null
    private val under = ArrayList<Under>()

    // library
    private lateinit var library: View
    private lateinit var body: LinearLayout
    private lateinit var scroll: ColScroller
    private lateinit var message: TextView
    private lateinit var libraryHead: PageHead
    private var tab = 0
    /** The chosen item's name and story; the albums do without: two whole lines of covers instead. */
    private lateinit var heroBox: View
    /** Over the albums: their genres and their order. */
    private lateinit var genreBar: LinearLayout
    private lateinit var genreLine: LinearLayout
    private lateinit var orderPill: TextView
    private var genre = ""
    private var order = ""
    private var pageWidth = 0

    // the chips in the corner of every page, kept up to date together
    private val nowChips = ArrayList<NowChip>()
    private val playerPills = ArrayList<TextView>()
    /** Song rows on open album pages: the song's uri and its "playing" mark. */
    private val songRows = ArrayList<Pair<String, TextView>>()

    private var nowPage: NowPage? = null
    private var discover: DiscoverPage? = null
    private var radio: RadioPage? = null
    /** The whole library, read once while the screen is open. */
    private var libraryMap: LibraryMap? = null

    // what plays, as last read
    private var now: NowPlaying? = null
    private var npBitmap: Bitmap? = null
    private var npPicture: String? = null

    /** The system was found: its library can be asked. */
    private var ready = false
    private var target: String? = null
    private var targetName = ""
    private var targetSign = R.drawable.ic_speaker
    /** Kept by what they take, not by how many they are. */
    private val covers by lazy { object : android.util.LruCache<String, Bitmap>((when (LowRam.tier) { LowRam.HIGH -> 40; LowRam.MEDIUM -> 28; else -> 16 }) * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount
    } }

    /** The tabs and what each one lists; the favourites only where the system has them. */
    private val tabs by lazy {
        listOfNotNull("Home" to "", if (source?.hasMarks == true) "Favourites" to MARKED else null, "Albums" to "album", "Artists" to "artist", "Lists" to "playlist", "Radio" to "radio")
    }
    private val MARKED = "marked"
    private val ALBUMS by lazy { tabs.indexOfFirst { it.second == "album" } }
    private val SIDE = Edge.SIDE
    /** Lines of covers kept above and below the cursor in a long grid. */
    private val FAR = 9

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        cfg = Config.load(this)
        // the home screen's card asks for the system that plays, whichever is chosen
        val asked = intent.getStringExtra("system")
        val system = MusicSystem.available(this, cfg).firstOrNull { it.key == asked } ?: MusicSystem.current(this, cfg)
        source = system?.source(this, cfg)
        buildUi()
        val from = source
        if (from == null) {
            showMessage("Set up Music Assistant or connect a Magnus server in Settings › Music.")
            return
        }
        val wantNow = intent.getBooleanExtra("now", false)
        exec.execute {
            var why: Exception? = null
            val first = try { from.connect() } catch (e: Exception) { why = e; null }
            main.post {
                if (isFinishing) return@post
                if (why != null) {
                    showMessage(from.sorry(why))
                    return@post
                }
                ready = true
                first?.let { setTarget(it) }
                showTab(0)
                refreshNow()
                if (wantNow) openNow()
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        val wanted = intent.getStringExtra("system")
        if (wanted != null && wanted != source?.system?.key) {
            setIntent(intent)
            recreate()
        } else if (intent.getBooleanExtra("now", false) && ready) openNow()
    }

    // ---------- pages ----------

    private fun buildUi() {
        val root = FrameLayout(this)
        deep = !LowRam.on && MediaActivity.threeD(this)
        backdrop = Backdrop(this)
        root.addView(backdrop, FrameLayout.LayoutParams(-1, -1))
        root.addView(View(this).apply {
            background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0xD9070810.toInt(), 0xC7070810.toInt(), 0xE6070810.toInt()))
        }, FrameLayout.LayoutParams(-1, -1))
        // the chosen item's picture, faded into the dark to the left and to the bottom (as in the film library)
        art = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP; alpha = 0f }
        artNext = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP; alpha = 0f }
        root.addView(art, FrameLayout.LayoutParams(-1, -1))
        root.addView(artNext, FrameLayout.LayoutParams(-1, -1))
        root.addView(View(this).apply {
            background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(0xF20B0C10.toInt(), 0xB30B0C10.toInt(), 0x330B0C10))
        }, FrameLayout.LayoutParams(-1, -1))
        root.addView(View(this).apply {
            background = GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP, intArrayOf(0xFF0B0C10.toInt(), 0xE60B0C10.toInt(), 0x000B0C10))
        }, FrameLayout.LayoutParams(-1, dp(380f), Gravity.BOTTOM))
        pages = FrameLayout(this).apply { clipChildren = false }
        root.addView(pages, FrameLayout.LayoutParams(-1, -1))
        FocusGlide.install(pages)
        setContentView(root)
        pageWidth = resources.displayMetrics.widthPixels - 2 * dp(SIDE)
        library = buildLibrary()
        pages.addView(library, FrameLayout.LayoutParams(-1, -1))
        backdrop.setDim(maxOf(cfg.dim, 0.75f))
        backdrop.show(cfg.background, Backgrounds.phase(this, cfg), false)
        (libraryHead.openTab ?: firstFocusable(libraryHead))?.requestFocus()
    }

    /** Puts [page] on top; Back brings back the one under it, with focus where it was. */
    private fun push(page: View, focus: View?) {
        val top = pages.getChildAt(pages.childCount - 1)
        under.add(Under(top, currentFocus))
        top.visibility = View.GONE
        pages.addView(page, FrameLayout.LayoutParams(-1, -1))
        if (Motion.level != Motion.OFF) {
            page.alpha = 0f
            page.translationX = if (Motion.level == Motion.FULL) dp(28f).toFloat() else 0f
            page.animate().alpha(1f).translationX(0f).setDuration(200).start()
        }
        page.post { (focus ?: firstFocusable(page))?.requestFocus() }
    }

    private fun pop(): Boolean {
        if (under.isEmpty()) return false
        val top = pages.getChildAt(pages.childCount - 1)
        pages.removeView(top)
        val u = under.removeAt(under.size - 1)
        u.page.visibility = View.VISIBLE
        u.focus?.requestFocus() ?: firstFocusable(u.page)?.requestFocus()
        // the corner chips and song rows of a page that is gone are not updated any more
        nowChips.removeAll { !isIn(it, pages) }
        playerPills.removeAll { !isIn(it, pages) }
        songRows.removeAll { !isIn(it.second, pages) }
        return true
    }

    private fun isIn(v: View, parent: View): Boolean {
        var p = v.parent
        while (p != null) {
            if (p === parent) return true
            p = p.parent
        }
        return false
    }

    /** A page: a column with the side margins under its header. */
    private fun column(head: PageHead): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        clipChildren = false
        clipToPadding = false
        setPadding(dp(SIDE), dp(Edge.TOP), dp(SIDE), 0)
        addView(head, head.place(0f, 0f))
    }

    /** A page of one album, playlist or artist: what it is on the left, the corner on the right. */
    private fun page(title: String): LinearLayout = column(PageHead(this, title, time = false).apply { add(corner(true)) })

    /** The top right corner of a page: what plays (opens Now playing) and the player. */
    private fun corner(withChip: Boolean): LinearLayout {
        val box = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; clipChildren = false }
        if (withChip) box.addView(nowChip(190f), LinearLayout.LayoutParams(-2, dp(Edge.HEAD)).apply { rightMargin = dp(8f) })
        box.addView(playerPill(), LinearLayout.LayoutParams(-2, dp(Edge.HEAD)))
        return box
    }

    private fun nowChip(widest: Float): NowChip = NowChip(widest).also { nowChips.add(it); it.update() }

    private fun playerPill(): TextView = pill(targetName.ifBlank { "Choose a player" }, R.drawable.ic_speaker) { choosePlayer(null) }.apply {
        maxWidth = dp(200f)
        ellipsize = TextUtils.TruncateAt.END
        contentDescription = "Play on"
        playerPills.add(this)
    }

    /** "Now playing" in a page's corner: a small cover and the song; OK opens the Now playing page. */
    private inner class NowChip(widest: Float) : LinearLayout(this@MaActivity) {
        val cover = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = rounded(0xFF2A2C36.toInt(), dp(14f).toFloat())
            clipToOutline = true
            outlineProvider = android.view.ViewOutlineProvider.BACKGROUND
        }
        val bars = Bars(context)
        val text = label("Now playing", 12f, C.TEXT, bold = true).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            maxWidth = dp(widest)
        }

        init {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isFocusable = true
            isClickable = true
            contentDescription = "Now playing"
            setPadding(dp(6f), 0, dp(14f), 0)
            addView(cover, LayoutParams(dp(28f), dp(28f)))
            addView(bars, LayoutParams(dp(12f), dp(12f)).apply { leftMargin = dp(9f) })
            addView(text, LayoutParams(-2, -2).apply { leftMargin = dp(7f) })
            FocusGlide.shape(this, Look.pillRadius(this@MaActivity))
            paint(false)
            setOnFocusChangeListener { _, f -> paint(f) }
            setOnClickListener { openNow() }
        }

        private fun paint(f: Boolean) {
            background = if (f) FocusGlide.fill(this, Look.pillRadius(this@MaActivity)) else Look.surface(context, Look.pillRadius(this@MaActivity))
            text.setTextColor(if (f) C.DARK else C.TEXT)
            bars.color = if (f) C.DARK else C.ACCENT
        }

        fun update() {
            val n = now
            text.text = n?.title ?: "Now playing"
            bars.visibility = if (n != null) View.VISIBLE else View.GONE
            bars.moving = n?.playing == true
            val b = npBitmap
            if (n != null && b != null) cover.setImageBitmap(b)
            else cover.setImageDrawable(NameCover("♪", true, resources.displayMetrics.density))
        }
    }

    // ---------- the library ----------

    private fun buildLibrary(): View {
        val head = PageHead(this, "Music", time = false)
        libraryHead = head
        tabs.forEachIndexed { i, (t, type) ->
            // the radio with a scale is a page of its own
            head.tab(t) { if (type == "radio" && source?.radio != null) openRadio() else showTab(i) }
        }
        // not a tab: it opens a page of its own
        if (source?.hasMap == true) head.tab("Discover") { openDiscover() }
        head.add(nowChip(110f))
        head.search { search() }
        head.more {
            listOfNotNull(
                Lang.tr("Play on") + ": " + targetName.ifBlank { "–" } to { choosePlayer(null) },
                if (source?.hasWish == true) "Wish" to { wish() } else null)
        }
        // whose favourites and history these are
        if (source?.hasMarks == true) hu.otthon.launcher.kids.MagnusPeople.current(this, cfg.kids)?.let { who ->
            head.addView(ImageView(this).apply {
                setImageDrawable(hu.otthon.launcher.kids.MagnusPeople.avatar(context, who, cfg.kids))
                contentDescription = who.name
            }, LinearLayout.LayoutParams(dp(28f), dp(28f)).apply { leftMargin = dp(12f) })
        }
        val col = column(head)
        // the chosen album, artist or playlist, big: its name, what it is, its story
        val hero = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        heroTitle = label("", 26f, C.TEXT, bold = true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
        heroMeta = label("", 12f, C.TEXT2).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
        heroText = label("", 12f, 0xFFD9D7D2.toInt()).apply { maxLines = 3; ellipsize = TextUtils.TruncateAt.END }
        hero.addView(heroTitle)
        hero.addView(heroMeta, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4f) })
        hero.addView(heroText, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8f) })
        col.addView(hero, LinearLayout.LayoutParams(dp(600f), dp(132f)).apply { topMargin = dp(14f) })
        heroBox = hero
        buildGenreBar()
        col.addView(genreBar, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12f) })
        scroll = ColScroller(this).apply {
            clipToPadding = false
            clipChildren = false
            isVerticalScrollBarEnabled = false
            // no padding at the top: the fade starts at the very edge (the room for the grown cover is in the rows)
            setPadding(0, 0, 0, dp(30f))
        }
        body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; clipChildren = false; setPadding(0, dp(12f), 0, 0) }
        scroll.addView(body, FrameLayout.LayoutParams(-1, -2))
        // the rows (and the grids' lines) stop whole at the top, the one above fades out
        scroll.rowsAtTop(body, dp(20f), dp(16f))
        // scrolled up, the covers pass under the story, not over it
        val clip = FrameLayout(this).apply { clipChildren = true }
        clip.addView(scroll, FrameLayout.LayoutParams(-1, -1))
        col.addView(clip, LinearLayout.LayoutParams(-1, 0, 1f))
        message = label("", 14f, C.TEXT2).apply { visibility = View.GONE }
        col.addView(message, LinearLayout.LayoutParams(-2, -2).apply { bottomMargin = dp(40f) })
        return col
    }

    private fun showMessage(text: String) {
        body.removeAllViews()
        message.text = text
        message.visibility = View.VISIBLE
    }

    /** The genres' chips (filled once they are known) and the order at the end of the line. */
    private fun buildGenreBar() {
        genreBar = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; visibility = View.GONE }
        genreLine = LinearLayout(this).apply { clipChildren = false }
        val chips = RowScroller(this).apply { addView(genreLine) }
        genreBar.addView(chips, LinearLayout.LayoutParams(0, -2, 1f))
        orderPill = pill("", null) { askOrder() }
        genreBar.addView(orderPill, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(12f) })
    }

    private fun fillGenreBar(genres: List<String>) {
        val orders = source?.albumOrders ?: emptyList()
        orderPill.visibility = if (orders.isEmpty()) View.GONE else View.VISIBLE
        orderPill.text = Lang.tr("Order") + ": " + Lang.tr(orders.firstOrNull { it.first == order }?.second ?: orders.firstOrNull()?.second ?: "")
        if (genreLine.childCount == 0 && genres.isNotEmpty()) for ((k, g) in (listOf("") + genres.take(24)).withIndex()) {
            val chip = GenreChip(g)
            genreLine.addView(chip, LinearLayout.LayoutParams(-2, -2).apply { if (k > 0) leftMargin = dp(4f) })
        }
        for (k in 0 until genreLine.childCount) (genreLine.getChildAt(k) as GenreChip).paint()
        genreBar.visibility = if (tab == ALBUMS && (genreLine.childCount > 0 || orders.isNotEmpty())) View.VISIBLE else View.GONE
    }

    /** One genre over the albums, the chosen one in a frame of the cursor's light; "": all of them. */
    private inner class GenreChip(val name: String) : TextView(this@MaActivity) {
        private val radius = Look.pillRadius(this@MaActivity)

        init {
            text = name.ifEmpty { Lang.tr("All") }
            textSize = 13f
            includeFontPadding = false
            maxLines = 1
            isFocusable = true
            isClickable = true
            setPadding(dp(12f), dp(8f), dp(12f), dp(8f))
            FocusGlide.shape(this, radius)
            setOnFocusChangeListener { _, _ -> paint() }
            setOnClickListener { genre = name; showTab(ALBUMS) }
            paint()
        }

        fun paint() {
            background = if (isFocused) FocusGlide.fill(this, radius) else if (name == genre) Look.frame(this@MaActivity, radius) else null
            setTextColor(if (isFocused) C.DARK else if (name == genre) C.TEXT else C.TEXT2)
        }
    }

    private fun askOrder() {
        val orders = source?.albumOrders ?: return
        Popup.menu(this, Lang.tr("Order"), orders.map { Lang.tr(it.second) }, orders.indexOfFirst { it.first == order }) { i ->
            order = orders[i].first
            Prefs.of(this).edit().putString("music_order", order).apply()
            showTab(ALBUMS)
        }
    }

    /** The part of the page over the covers, as the open tab has it. */
    private fun dress(albums: Boolean) {
        heroBox.visibility = if (albums) View.GONE else View.VISIBLE
        if (!albums) { genreBar.visibility = View.GONE; return }
        // nothing of the item chosen on another tab stays behind the covers
        main.removeCallbacks(heroLater)
        heroItem = null
        artKey = null
        artNext.animate().cancel()
        artNext.alpha = 0f
        art.animate().cancel()
        art.animate().alpha(0f).setDuration(250).start()
        fillGenreBar(emptyList())
    }

    private fun showTab(i: Int) {
        val from = source ?: return
        if (!ready) return
        tab = i
        libraryHead.mark(i)
        val g = ++gen
        val albums = i == ALBUMS
        val type = tabs[i].second
        // rows of covers, not one long grid
        val rows = i == 0 || type == MARKED
        if (order.isEmpty()) order = Prefs.of(this).getString("music_order", null) ?: from.albumOrders.firstOrNull()?.first ?: ""
        val (what, how) = genre to order
        val knowGenres = genreLine.childCount > 0
        dress(albums)
        message.visibility = View.GONE
        body.removeAllViews()
        body.addView(label("Loading…", 13f, C.TEXT3), LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(20f) })
        exec.execute {
            var why: Exception? = null
            val sections = try {
                (if (i == 0) from.home() else if (rows) from.marked() else listOf(if (albums) from.albumList(what, how, 0) else from.list(type, 0))).filter { it.items.isNotEmpty() }
            } catch (e: Exception) {
                why = e
                null
            }
            // without its genres the page still works
            val genres = if (!albums || knowGenres) emptyList() else try { from.albumGenres() } catch (e: Exception) { emptyList() }
            main.post {
                if (g != gen || isFinishing) return@post
                if (albums) fillGenreBar(genres)
                when {
                    sections == null -> showMessage(from.sorry(why))
                    sections.isEmpty() -> showMessage("Nothing here yet.")
                    albums -> showGrid(body, sections[0].items, pageWidth, 7, dp(12f), more = if (sections[0].more) ({ at -> from.albumList(what, how, at) }) else null)
                    rows -> showRows(body, sections)
                    else -> showGrid(body, sections[0].items, pageWidth, 6, more = if (sections[0].more) ({ at -> from.list(type, at) }) else null)
                }
                // the hearts of the menus, read anew with their page
                if (from.hasMarks && (favourites == null || type == MARKED)) away({ from.favourites() }) { got -> if (got != null && from === source) favourites = got }
                heroItem = null
                if (albums) { scroll.scrollTo(0, 0); return@post }
                val first = sections?.firstOrNull()?.items?.firstOrNull()
                if (first != null) hero(first) else {
                    // an empty tab keeps nothing of the one before it
                    main.removeCallbacks(heroLater)
                    for (v in listOf(heroTitle, heroMeta, heroText)) v.text = ""
                }
                scroll.scrollTo(0, 0)
            }
        }
    }

    /** Rows of covers, one per section. */
    private fun showRows(into: LinearLayout, sections: List<MusicSection>) {
        into.removeAllViews()
        for (s in sections) {
            into.addView(label(s.title, 14f, C.TEXT, bold = true), LinearLayout.LayoutParams(-2, -2).apply {
                topMargin = if (into.childCount > 0) dp(14f) else dp(6f)
            })
            val rowScroll = RowScroller(this)
            rowScroll.setPadding(0, dp(12f), dp(20f), dp(6f))
            val line = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; clipChildren = false; clipToPadding = false }
            s.items.forEachIndexed { i, item ->
                // the covers a screen holds now, the rest as the cursor comes along
                line.addView(card(item, dp(124f), lazy = i >= 9) {
                    for (k in maxOf(0, i - 2)..minOf(line.childCount - 1, i + 9)) loadLater(line.getChildAt(k))
                }, LinearLayout.LayoutParams(-2, -2).apply { if (i > 0) leftMargin = dp(16f) })
            }
            rowScroll.addView(line)
            into.addView(rowScroll, LinearLayout.LayoutParams(-1, -2))
        }
    }

    /**
     * A grid of covers, [perLine] to a line across [width]. With [more] the library goes on: the
     * next part (from the so manyth item) is fetched as the cursor nears the end.
     */
    private fun showGrid(into: LinearLayout, items: List<MusicItem>, width: Int, perLine: Int, gap: Int = dp(18f), more: ((Int) -> MusicSection)? = null) {
        into.removeAllViews()
        val w = (width - (perLine - 1) * gap) / perLine
        val g = gen
        var count = 0
        var fetching = false
        var further = more
        // set below: a card asks for the next part, whose cards ask for the one after it
        var add: (List<MusicItem>) -> Unit = {}
        fun near(i: Int) {
            coversNear(into, i, perLine)
            val next = further ?: return
            if (fetching || i < count - 5 * perLine) return
            fetching = true
            val at = count
            exec.execute {
                val part = try { next(at) } catch (e: Exception) { null }
                main.post {
                    fetching = false
                    if (g != gen || isFinishing || part == null) return@post
                    if (!part.more) further = null
                    add(part.items)
                }
            }
        }
        add = { new ->
            for (item in new) {
                val i = count++
                if (i % perLine == 0) {
                    into.addView(LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; clipChildren = false },
                        LinearLayout.LayoutParams(-1, -2).apply { topMargin = if (i == 0) dp(10f) else dp(14f) })
                }
                val line = into.getChildAt(into.childCount - 1) as LinearLayout
                line.addView(card(item, w, lazy = i >= perLine * 3) { near(i) }, LinearLayout.LayoutParams(w, -2).apply { if (i % perLine > 0) leftMargin = gap })
            }
        }
        add(items)
    }

    /**
     * The covers of the lines around card [at] of a grid: a tab of several hundred albums loads
     * only what is on the screen and just below it, not every cover at once.
     */
    private fun coversNear(grid: LinearLayout, at: Int, perLine: Int) {
        val line = at / perLine
        for (l in maxOf(0, line - 2)..minOf(grid.childCount - 1, line + 4)) {
            val row = grid.getChildAt(l) as? ViewGroup ?: continue
            for (k in 0 until row.childCount) loadLater(row.getChildAt(k))
        }
        // a library of thousands: the covers far from the cursor are let go, and come back with it
        for (l in listOf(line - FAR, line - FAR - 1, line + FAR, line + FAR + 1)) {
            val row = grid.getChildAt(l) as? ViewGroup ?: continue
            for (k in 0 until row.childCount) letGo(row.getChildAt(k))
        }
    }

    /** A card's cover that waits for its turn ([coverView] with load = false). */
    private fun loadLater(card: View?) {
        val cover = (card as? ViewGroup)?.getChildAt(0) ?: return
        (cover.tag as? Runnable)?.let { cover.tag = null; it.run() }
    }

    private fun letGo(card: View?) {
        val cover = (card as? ViewGroup)?.getChildAt(0) as? CoverView ?: return
        if (cover.tag == null) cover.later()
    }

    /** A cover that can be put off or let go: its name stands in its place until it is loaded. */
    private inner class CoverView(private val item: MusicItem, private val size: Int, private val round: Boolean) : ImageView(this@MaActivity) {
        private var turn = 0

        /** Without its picture now; [getTag] is the way to get it. */
        fun later() {
            val mine = ++turn
            setImageDrawable(NameCover(item.name, round, resources.displayMetrics.density))
            val url = item.image ?: return
            tag = Runnable { picture(url, size) { b -> if (b != null && mine == turn) setImageBitmap(b) } }
        }

        private val ink = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        override fun onDraw(c: android.graphics.Canvas) {
            super.onDraw(c)
            if (item.sign != 0) hu.otthon.launcher.music.Signs.badge(c, this, item.sign, ink)
        }
    }

    private fun coverView(item: MusicItem, size: Int, round: Boolean, radius: Float, load: Boolean = true): ImageView = CoverView(item, size, round).apply {
        scaleType = ImageView.ScaleType.CENTER_CROP
        background = rounded(0xFF262833.toInt(), if (round) size / 2f else radius)
        clipToOutline = true
        outlineProvider = android.view.ViewOutlineProvider.BACKGROUND
        later()
        if (load) (tag as? Runnable)?.let { tag = null; it.run() }
    }

    /** A square cover (round for artists) with the name and the artist under it. */
    private fun card(item: MusicItem, size: Int, lazy: Boolean = false, onFocus: (() -> Unit)? = null): LinearLayout {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; clipChildren = false }
        val round = item.type == "artist"
        val radius = if (round) size / 2f else dp(Look.R_TILE).toFloat()
        val cover = coverView(item, size, round, radius, load = !lazy).apply {
            isFocusable = true
            isClickable = true
            isLongClickable = true
            contentDescription = item.name
        }
        FocusGlide.shape(cover, radius)
        FocusGlide.glow(cover)
        val name = label(clean(item.name), 12.5f, C.TEXT2, bold = true).apply {
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setPadding(dp(2f), dp(8f), dp(2f), 0)
            if (round) gravity = Gravity.CENTER
        }
        val sub = label(item.under, 12f, C.TEXT3).apply {
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setPadding(dp(2f), dp(2f), dp(2f), 0)
            if (round) gravity = Gravity.CENTER
            visibility = if (item.under.isBlank() || round) View.GONE else View.VISIBLE
        }
        cover.setOnFocusChangeListener { v, f ->
            Look.grow(v, f, if (deep) 1.1f else 1.06f)
            name.setTextColor(if (f) C.TEXT else C.TEXT2)
            name.animate().translationY(if (f) dp(6f).toFloat() else 0f).setDuration(200).start()
            sub.animate().translationY(if (f) dp(6f).toFloat() else 0f).setDuration(200).start()
            val line = box.parent as? LinearLayout
            if (f) onFocus?.invoke()
            if (f) {
                if (heroBox.visibility == View.VISIBLE && isIn(box, library)) hero(item)
                if (deep && line != null) { lean(line, box); light(line) }
            } else if (deep && line != null) {
                line.post { if (line.findFocus() == null) flatten(line) }
            }
        }
        cover.setOnClickListener { open(item) }
        cover.setOnLongClickListener { menu(item); true }
        box.addView(cover, LinearLayout.LayoutParams(size, size))
        box.addView(name, LinearLayout.LayoutParams(size, -2))
        box.addView(sub, LinearLayout.LayoutParams(size, -2))
        return box
    }

    private fun clean(name: String) = name.replace('_', ' ').replace(Regex("\\s+"), " ").trim()

    // ---------- 3D, as in the film library ----------

    /** The focused cover faces you, the ones beside it turn in towards it and sink back. */
    private fun lean(line: LinearLayout, focused: View) {
        val at = line.indexOfChild(focused)
        val camera = 9f * resources.displayMetrics.densityDpi
        for (i in 0 until line.childCount) {
            val c = line.getChildAt(i)
            val d = i - at
            val n = Math.abs(d)
            c.cameraDistance = camera
            c.pivotY = c.height * 0.4f
            val turn = if (n == 0) 0f else (24f + (n - 1) * 5f).coerceAtMost(38f) * (if (d < 0) 1f else -1f)
            val a = c.animate().rotationY(turn).alpha(if (n == 0) 1f else (1f - n * 0.1f).coerceAtLeast(0.55f))
            a.scaleX(if (n == 0) 1f else 0.93f).scaleY(if (n == 0) 1f else 0.93f)
            a.setDuration(320).setInterpolator(android.view.animation.DecelerateInterpolator(2.2f)).start()
        }
    }

    private fun flatten(line: LinearLayout) {
        for (i in 0 until line.childCount) line.getChildAt(i).animate().rotationY(0f).alpha(1f).scaleX(1f).scaleY(1f)
            .setDuration(300).setInterpolator(android.view.animation.DecelerateInterpolator(2f)).start()
    }

    /** The row with the cursor is lit, the other rows of the page step back (rows only, not the long grids). */
    private fun light(line: LinearLayout) {
        val row = line.parent as? RowScroller ?: return
        val holder = row.parent as? ViewGroup ?: return
        for (i in 0 until holder.childCount) {
            val r = holder.getChildAt(i)
            if (r !is RowScroller) continue
            val to = if (r === row) 1f else 0.6f
            if (r.alpha == to) continue
            r.setLayerType(View.LAYER_TYPE_HARDWARE, null)
            r.animate().alpha(to).setDuration(260).withEndAction { if (r.alpha == 1f) r.setLayerType(View.LAYER_TYPE_NONE, null) }.start()
        }
    }

    // ---------- the chosen item, big ----------

    private val heroLater = Runnable { heroItem?.let { heroDetails(it) } }

    private fun kindName(type: String) = when (type) {
        "album" -> "Album"; "artist" -> "Artist"; "playlist" -> "Playlist"; "radio" -> "Radio"; "track" -> "Song"; else -> ""
    }

    private fun hero(item: MusicItem) {
        if (heroItem?.uri == item.uri) return
        heroItem = item
        heroTitle.text = clean(item.name)
        val known = infoOf(item, cachedOnly = true)
        heroMeta.text = metaOf(item, known)
        heroText.text = known?.text ?: ""
        if (deep) for ((k, v) in listOf(heroTitle, heroMeta, heroText).withIndex()) {
            v.animate().cancel()
            v.alpha = 0f
            v.translationX = dp(16f).toFloat()
            v.animate().alpha(1f).translationX(0f).setStartDelay(k * 40L).setDuration(280)
                .setInterpolator(android.view.animation.DecelerateInterpolator(2f)).start()
        }
        // the story and the picture when the cursor rests a moment (fast moves stay calm)
        main.removeCallbacks(heroLater)
        main.postDelayed(heroLater, 380)
    }

    private fun metaOf(item: MusicItem, info: MusicInfo.Info?): String =
        // the names as they are; only the words of the launcher are translated
        (listOf(Lang.tr(kindName(item.type)), if (item.type == "artist") "" else item.under) +
            (info?.meta?.split(" · ")?.map { if (it.startsWith("since ")) Lang.tr(it) else it } ?: emptyList()))
            .filter { it.isNotBlank() }.joinToString("  ·  ")

    /** What the internet says about [item] (null for playlists and radio). Background thread unless [cachedOnly]. */
    private fun infoOf(item: MusicItem, cachedOnly: Boolean = false): MusicInfo.Info? {
        val artist = item.sub.substringBefore(",").trim()
        return when (item.type) {
            "artist" -> if (cachedOnly) MusicInfo.cached(MusicInfo.artistKey(item.name)) else MusicInfo.now { MusicInfo.artist(applicationContext, item.name) }
            "album" -> {
                // a real compilation has no artist to look its story up by
                if (artist.isBlank() || MusicInfo.isVarious(artist)) null
                else if (cachedOnly) MusicInfo.cached(MusicInfo.albumKey(artist, item.name)) else MusicInfo.now { MusicInfo.album(applicationContext, artist, item.name) }
            }
            else -> null
        }
    }

    private fun heroDetails(item: MusicItem) {
        try {
            infoExec.execute {
                // the cursor has moved on while this waited its turn: not asked for any more
                if (heroItem !== item) return@execute
                val info = try { infoOf(item) } catch (e: Exception) { null }
                main.post {
                    if (isFinishing || heroItem !== item) return@post
                    heroMeta.text = metaOf(item, info)
                    if (info != null && heroText.text.isEmpty()) {
                        heroText.alpha = 0f
                        heroText.animate().alpha(1f).setDuration(300).start()
                    }
                    heroText.text = info?.text ?: ""
                    showArtOf(item, info)
                }
            }
        } catch (e: Exception) { }
    }

    /** The big picture for [item]: the artist's wide photo, else its cover, blurred. */
    private fun showArtOf(item: MusicItem, info: MusicInfo.Info?) {
        val wide = info?.backdrop
        if (wide != null) {
            artPicture(wide) { b -> if (b != null) showArt(wide, b) else coverArt(item) }
        } else coverArt(item)
    }

    private fun coverArt(item: MusicItem) {
        val url = item.image ?: return
        val key = "blur|$url"
        arts[key]?.let { showArt(key, it); return }
        picture(url, 256) { b ->
            if (b == null) return@picture
            val blurred = blur(b)
            arts[key] = blurred
            showArt(key, blurred)
        }
    }

    private fun artPicture(url: String, done: (Bitmap?) -> Unit) {
        arts[url]?.let { done(it); return }
        val from = source ?: return done(null)
        val width = if (LowRam.on) 960 else 1600
        try {
            exec.execute {
                val b = try { from.bitmap(url, width) } catch (e: Throwable) { null }
                main.post {
                    if (b != null) arts[url] = b
                    if (!isFinishing) done(b)
                }
            }
        } catch (e: Exception) { }
    }

    private fun showArt(key: String, b: Bitmap) {
        if (artKey == key) return
        artKey = key
        artNext.animate().cancel()
        artNext.setImageBitmap(b)
        artNext.alpha = 0f
        artNext.animate().alpha(1f).setDuration(450).withEndAction {
            art.setImageBitmap(b)
            art.alpha = 1f
            art.scaleX = 1f; art.scaleY = 1f
            artNext.alpha = 0f
            // a slow drift into the picture
            if (deep) art.animate().scaleX(1.07f).scaleY(1.07f).setDuration(22_000).setInterpolator(null).start()
        }.start()
    }

    /** OK on a cover: albums, playlists and artists open; radio stations and songs play. */
    private fun open(item: MusicItem) {
        when (item.type) {
            "album", "playlist" -> openCollection(item)
            "artist" -> openArtist(item)
            else -> play(item, "replace", false)
        }
    }

    private fun menu(item: MusicItem) {
        val from = source
        // a heart for what can have one: an album of the library, a song
        val marked = favourites?.takeIf { from?.hasMarks == true && (item.type == "track" || item.type == "album" && item.data?.has("album") == true) }?.let { item.uri in it }
        val options = listOf("Play now", "Play next", "Add to the queue", "Radio: more like this", "Play on another player…") +
            listOfNotNull(marked?.let { if (it) "Remove from the favourites" else "Add to the favourites" })
        Popup.menu(this, clean(item.name), options) { which ->
            when (which) {
                5 -> mark(item, marked != true)
                0 -> play(item, "replace", false)
                1 -> play(item, "next", false)
                2 -> play(item, "add", false)
                3 -> play(item, "replace", true)
                else -> choosePlayer { play(item, "replace", false) }
            }
        }
    }

    /** The heart of an album or a song, for the Magnus apps as well; the open page of favourites follows. */
    private fun mark(item: MusicItem, on: Boolean) {
        val from = source ?: return
        away({ try { from.favourite(item.uri, on); "" } catch (e: Exception) { from.sorry(e) } }) { why ->
            if (why != "") { toast(why ?: "This did not work."); return@away }
            favourites = favourites?.let { if (on) it + item.uri else it - item.uri }
            toast(if (on) "Added to the favourites." else "Removed from the favourites.")
            if (tab >= 0 && tabs[tab].second == MARKED && under.isEmpty()) { (libraryHead.openTab)?.requestFocus(); showTab(tab) }
        }
    }

    private fun search() {
        val from = source ?: return
        if (!ready) return
        Popup.text(this, "Search music", "", "An artist, album, song or radio station") { q ->
            if (q.isBlank()) return@text
            while (under.isNotEmpty()) pop()
            val g = ++gen
            tab = -1
            libraryHead.mark(-1)
            dress(albums = false)
            message.visibility = View.GONE
            body.removeAllViews()
            body.addView(label("Searching “$q”…", 13f, C.TEXT3), LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(20f) })
            exec.execute {
                var why: Exception? = null
                val sections = try { from.search(q).filter { it.items.isNotEmpty() } } catch (e: Exception) { why = e; null }
                main.post {
                    if (g != gen || isFinishing) return@post
                    when {
                        sections == null -> showMessage(from.sorry(why))
                        sections.isEmpty() -> showMessage("Nothing found for “$q”.")
                        else -> {
                            showRows(body, sections)
                            scroll.scrollTo(0, 0)
                            (body.getChildAt(1) as? ViewGroup)?.let { firstFocusable(it)?.requestFocus() }
                        }
                    }
                }
            }
        }
    }

    private fun firstFocusable(v: View): View? {
        if (v.isFocusable && v.visibility == View.VISIBLE && v !is ViewGroup) return v
        if (v.isFocusable && v.visibility == View.VISIBLE && v is ViewGroup && v.descendantFocusability == ViewGroup.FOCUS_BLOCK_DESCENDANTS) return v
        if (v is ViewGroup && v.visibility == View.VISIBLE) {
            // the corner is the last place to start from
            for (i in 0 until v.childCount) {
                val c = v.getChildAt(i)
                if (c is NowChip || c is HeadButton) continue
                firstFocusable(c)?.let { if (it !in playerPills) return it }
            }
        }
        return null
    }

    // ---------- an album or a playlist ----------

    /** Music Assistant's own source name from an uri ("ytmusic--x://album/1" → YouTube Music). */
    private fun serviceName(uri: String): String {
        val p = uri.substringBefore("://").substringBefore("--")
        return when (p) {
            "ytmusic" -> "YouTube Music"; "spotify" -> "Spotify"; "qobuz" -> "Qobuz"; "tidal" -> "Tidal"; "deezer" -> "Deezer"
            "apple_music" -> "Apple Music"; "soundcloud" -> "SoundCloud"; "jellyfin" -> "Jellyfin"; "plex" -> "Plex"
            else -> p.replace('_', ' ').replaceFirstChar { it.uppercase() }
        }
    }

    private fun openCollection(item: MusicItem) {
        val from = source ?: return
        val player = target
        if (player == null) {
            choosePlayer { openCollection(item) }
            return
        }
        val col = page(if (item.type == "playlist") "Playlist" else "Album")
        val split = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; clipChildren = false }
        col.addView(split, LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = dp(14f) })

        // left: the cover beside the names, the story, the buttons (over the album's picture)
        val leftW = dp(330f)
        val left = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; clipChildren = false }
        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.BOTTOM; clipChildren = false }
        val coverSize = dp(150f)
        val cover = coverView(item, coverSize, false, dp(Look.R_TILE).toFloat()).apply { elevation = dp(12f).toFloat() }
        top.addView(cover, LinearLayout.LayoutParams(coverSize, coverSize))
        val names = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        names.addView(label(clean(item.name), 19f, C.TEXT, bold = true).apply {
            maxLines = 3
            ellipsize = TextUtils.TruncateAt.END
        })
        val byLabel = label(item.sub, 13f, C.TEXT2).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            visibility = if (item.sub.isBlank()) View.GONE else View.VISIBLE
        }
        names.addView(byLabel, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4f) })
        val facts = label("", 11f, C.TEXT3).apply { maxLines = 2 }
        names.addView(facts, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4f) })
        val count = label("", 11f, C.TEXT3)
        names.addView(count, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(2f) })
        top.addView(names, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(16f) })
        left.addView(top, LinearLayout.LayoutParams(-1, -2))
        val story = label("", 11f, 0xFFD9D7D2.toInt()).apply { maxLines = 9; ellipsize = TextUtils.TruncateAt.END; visibility = View.GONE }
        left.addView(story, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14f) })
        val buttons = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; clipChildren = false }
        // what the buttons play: the album, or the same album in a music service when the library has none of its songs
        var playAs = item
        val playBtn = pill("Play", R.drawable.ic_play) { play(playAs, "replace", false, shuffle = false) }
        buttons.addView(playBtn)
        buttons.addView(pill("Shuffle", null) { play(playAs, "replace", false, shuffle = true) }, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(8f) })
        buttons.addView(pill("Radio", null) { play(playAs, "replace", true) }, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(8f) })
        left.addView(buttons, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(14f) })
        left.addView(label("Hold OK on a song for more", 10f, C.TEXT3), LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(10f) })
        split.addView(left, LinearLayout.LayoutParams(leftW, -1))
        fillStory(item, story, facts)

        // right: the songs
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; clipChildren = false }
        val songs = ColScroller(this).apply {
            clipToPadding = false
            clipChildren = false
            setPadding(dp(6f), dp(2f), dp(6f), dp(30f))
            addView(list, FrameLayout.LayoutParams(-1, -2))
        }
        list.addView(label("Loading the songs…", 13f, C.TEXT3), LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(10f) })
        split.addView(songs, LinearLayout.LayoutParams(0, -1, 1f).apply { leftMargin = dp(40f) })
        push(col, playBtn)

        exec.execute {
            var why: Exception? = null
            val got = try { from.songs(item, player) } catch (e: Exception) { why = e; null }
            main.post {
                if (isFinishing) return@post
                list.removeAllViews()
                if (got == null || got.songs.isEmpty()) {
                    list.addView(label(if (got == null) from.sorry(why) else if (from.system == MusicSystem.ASSISTANT) "No songs found, not even in the music services." else "No songs found.", 13f, C.TEXT3),
                        LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(10f) })
                    return@post
                }
                val all = got.songs
                val thumb = got.thumb
                got.elsewhere?.let { playAs = it }
                if (item.image == null && thumb != null) picture(thumb, coverSize) { b -> if (b != null) cover.setImageBitmap(b) }
                count.text = (if (all.size == 1) "1 song" else "${all.size} songs") +
                    (got.elsewhere?.let { "  ·  " + Lang.tr("from ${serviceName(it.uri)}") } ?: if (item.from.isBlank()) "" else "  ·  " + Lang.tr("from ${item.from}"))
                // "Various Artists" on an album of one artist's songs: shown (and kept) as theirs
                var mainArtist = item.sub.substringBefore(",").trim()
                if (item.type == "album" && MusicInfo.isVarious(mainArtist)) {
                    val real = MusicInfo.mainArtist(all.map { it.artist })
                    if (got.elsewhere == null) MusicInfo.setAlbumArtist(this, item.uri, real ?: "")
                    if (real != null) {
                        mainArtist = real
                        byLabel.text = real
                        byLabel.visibility = View.VISIBLE
                    }
                }
                all.forEachIndexed { i, s ->
                    list.addView(songRow(playAs, s, i, s.artist.isNotBlank() && !s.artist.equals(mainArtist, true)),
                        LinearLayout.LayoutParams(-1, -2).apply { if (i > 0) topMargin = dp(2f) })
                }
            }
        }
    }

    private fun songRow(from: MusicItem, song: Song, at: Int, showArtist: Boolean): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isFocusable = true
            isClickable = true
            isLongClickable = true
            setPadding(dp(12f), dp(8f), dp(14f), dp(8f))
            minimumHeight = dp(44f)
        }
        val num = label("${at + 1}", 12f, C.TEXT3).apply { gravity = Gravity.END }
        val mark = label("♪", 13f, C.ACCENT, bold = true).apply { gravity = Gravity.END; visibility = View.GONE }
        val numBox = FrameLayout(this)
        numBox.addView(num, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER_VERTICAL))
        numBox.addView(mark, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER_VERTICAL))
        row.addView(numBox, LinearLayout.LayoutParams(dp(26f), -2).apply { rightMargin = dp(16f) })
        val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val title = label(song.title, 14f, C.TEXT).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
        texts.addView(title)
        val artist = label(song.artist, 11f, C.TEXT3).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
        if (showArtist) texts.addView(artist, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(3f) })
        row.addView(texts, LinearLayout.LayoutParams(0, -2, 1f))
        FocusGlide.shape(row, dp(Look.R_SMALL).toFloat())
        val normal = rounded(0x0DFFFFFF, dp(Look.R_SMALL).toFloat())
        row.background = normal
        row.setOnFocusChangeListener { _, f ->
            row.background = if (f) FocusGlide.fill(row, dp(Look.R_SMALL).toFloat()) else normal
            title.setTextColor(if (f) C.DARK else C.TEXT)
            artist.setTextColor(if (f) C.DARK2 else C.TEXT3)
            num.setTextColor(if (f) C.DARK2 else C.TEXT3)
            mark.setTextColor(if (f) C.DARK else C.ACCENT)
        }
        row.setOnClickListener { playFrom(from, song, at) }
        row.setOnLongClickListener {
            val one = MusicItem(song.uri, "track", song.title, song.artist, null, song.data)
            Popup.menu(this, song.title, listOf("Play from here", "Play only this song", "Play next", "Add to the queue", "Radio: more like this", "Play on another player…")) { w ->
                when (w) {
                    0 -> playFrom(from, song, at)
                    1 -> play(one, "replace", false)
                    2 -> play(one, "next", false)
                    3 -> play(one, "add", false)
                    4 -> play(one, "replace", true)
                    else -> choosePlayer { playFrom(from, song, at) }
                }
            }
            true
        }
        songRows.add(song.uri to mark)
        mark.tag = num
        markSong(song.uri, mark)
        return row
    }

    private fun markSong(uri: String, mark: TextView) {
        val on = now?.uri == uri
        mark.visibility = if (on) View.VISIBLE else View.GONE
        (mark.tag as? View)?.visibility = if (on) View.INVISIBLE else View.VISIBLE
    }

    /**
     * An album's or artist's page: its story under the names, its year, genre or country beside
     * them, its picture behind the page; for an artist without a picture in the library, the photo.
     */
    private fun fillStory(item: MusicItem, story: TextView, meta: TextView, photo: ImageView? = null) {
        fun put(info: MusicInfo.Info?) {
            if (info != null && info.text.isNotBlank()) {
                story.text = info.text
                if (story.visibility != View.VISIBLE) {
                    story.visibility = View.VISIBLE
                    story.alpha = 0f
                    story.animate().alpha(1f).setDuration(300).start()
                }
            }
            meta.text = info?.meta?.split(" · ")?.joinToString("  ·  ") { if (it.startsWith("since ")) Lang.tr(it) else it } ?: ""
            if (photo != null && (item.image == null || item.standIn)) info?.picture?.let { url -> artPicture(url) { b -> if (b != null) photo.setImageBitmap(b) } }
            showArtOf(item, info)
        }
        val known = infoOf(item, cachedOnly = true)
        if (known != null || item.type !in listOf("album", "artist")) { put(known); return }
        coverArt(item)
        try {
            infoExec.execute {
                val info = try { infoOf(item) } catch (e: Exception) { null }
                main.post { if (!isFinishing && isIn(story, pages)) put(info) }
            }
        } catch (e: Exception) { }
    }

    // ---------- an artist ----------

    private fun openArtist(item: MusicItem) {
        val from = source ?: return
        val player = target
        if (player == null) {
            choosePlayer { openArtist(item) }
            return
        }
        val col = page("Artist")
        val split = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; clipChildren = false }
        col.addView(split, LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = dp(14f) })
        val leftW = dp(330f)
        val left = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; clipChildren = false }
        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; clipChildren = false }
        val size = dp(130f)
        val photo = coverView(item, size, true, 0f).apply { elevation = dp(12f).toFloat() }
        top.addView(photo, LinearLayout.LayoutParams(size, size))
        val names = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        names.addView(label(clean(item.name), 21f, C.TEXT, bold = true).apply {
            maxLines = 3
            ellipsize = TextUtils.TruncateAt.END
        })
        val meta = label("", 11f, C.TEXT3).apply { maxLines = 2 }
        names.addView(meta, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4f) })
        top.addView(names, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(16f) })
        left.addView(top, LinearLayout.LayoutParams(-1, -2))
        val story = label("", 11f, 0xFFD9D7D2.toInt()).apply { maxLines = 11; ellipsize = TextUtils.TruncateAt.END; visibility = View.GONE }
        left.addView(story, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14f) })
        val buttons = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; clipChildren = false }
        val playBtn = pill("Play", R.drawable.ic_play) { play(item, "replace", false) }
        buttons.addView(playBtn)
        buttons.addView(pill("Shuffle", null) { play(item, "replace", false, shuffle = true) }, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(8f) })
        buttons.addView(pill("Radio", null) { play(item, "replace", true) }, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(8f) })
        left.addView(buttons, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(14f) })
        split.addView(left, LinearLayout.LayoutParams(leftW, -1))
        fillStory(item, story, meta, photo)

        val grid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; clipChildren = false }
        val sc = ColScroller(this).apply {
            clipToPadding = false
            clipChildren = false
            setPadding(0, dp(2f), 0, dp(30f))
            addView(grid, FrameLayout.LayoutParams(-1, -2))
        }
        grid.addView(label("Loading the albums…", 13f, C.TEXT3))
        split.addView(sc, LinearLayout.LayoutParams(0, -1, 1f).apply { leftMargin = dp(40f) })
        push(col, playBtn)
        val gridWidth = pageWidth - dp(330f) - dp(40f)
        exec.execute {
            var why: Exception? = null
            val albums = try { from.albums(item, player) } catch (e: Exception) { why = e; null }
            main.post {
                if (isFinishing) return@post
                when {
                    albums == null -> { grid.removeAllViews(); grid.addView(label(from.sorry(why), 13f, C.TEXT3)) }
                    albums.isEmpty() -> { grid.removeAllViews(); grid.addView(label("No albums in the library.", 13f, C.TEXT3)) }
                    else -> {
                        grid.addView(label("Albums", 14f, C.TEXT, bold = true), 0)
                        grid.removeViewAt(1)
                        val g = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; clipChildren = false }
                        showGrid(g, albums, gridWidth, 3)
                        grid.addView(g)
                    }
                }
            }
        }
    }

    // ---------- the whole library as a picture ----------

    private fun openDiscover() {
        val from = source ?: return
        if (!ready) return
        val page = DiscoverPage(this, corner(true), object : DiscoverPage.Does {
            override fun picture(album: MapAlbum, width: Int, done: (Bitmap?) -> Unit) {
                val url = from.itemOf(album).image ?: return done(null)
                // not kept here: the page keeps them, cut to its own size
                away({ from.bitmap(url, width) }, done)
            }
            override fun songs(album: MapAlbum, done: (List<Song>?) -> Unit) = away({ from.songs(from.itemOf(album), target ?: "").songs }, done)
            override fun open(album: MapAlbum) = openCollection(from.itemOf(album))
            override fun menu(album: MapAlbum) = this@MaActivity.menu(from.itemOf(album))
            override fun play(album: MapAlbum) = play(from.itemOf(album), "replace", false, shuffle = false)
            override fun playFrom(album: MapAlbum, song: Song, index: Int) = this@MaActivity.playFrom(from.itemOf(album), song, index)
        })
        discover = page
        page.now(now)
        val known = libraryMap
        if (known != null) page.show(known)
        push(page, page.start)
        if (known != null) return
        exec.execute {
            var why: Exception? = null
            val map = try { from.map() } catch (e: Exception) { why = e; null }
            main.post {
                if (isFinishing) return@post
                if (map != null) { libraryMap = map; page.show(map) } else page.say(from.sorry(why))
            }
        }
    }

    // ---------- the radio ----------

    private fun openRadio() {
        val from = source ?: return
        val desk = from.radio ?: return
        if (!ready) return
        val page = RadioPage(this, corner(false), object : RadioPage.Does {
            override fun logo(icon: String, width: Int, done: (Bitmap?) -> Unit) = away({ from.bitmap("/api/picture/$icon", width) }, done)
            override fun <T> ask(work: (RadioDesk) -> T, done: (T?, String) -> Unit) {
                exec.execute {
                    var why: Exception? = null
                    val r = try { work(desk) } catch (e: Exception) { why = e; null }
                    main.post { if (!isFinishing) done(r, if (why != null) from.sorry(why) else "") }
                }
            }
            override fun play(station: Station) = play(desk.item(station), "replace", false)
            override fun elsewhere(station: Station) = choosePlayer { play(desk.item(station), "replace", false) }
            override fun stop() { val t = target ?: return; act { desk.stop(t) } }
        })
        radio = page
        page.now(now)
        push(page, page.start)
        page.load()
    }

    /** Asks on another thread and answers here; null: it did not work out. */
    private fun <T> away(work: () -> T?, done: (T?) -> Unit) {
        try {
            exec.execute {
                val r = try { work() } catch (e: Throwable) { null }
                main.post { if (!isFinishing) done(r) }
            }
        } catch (e: Exception) { }
    }

    // ---------- Now playing ----------

    private fun openNow() {
        val existing = nowPage
        if (existing != null && existing.parent != null) {
            // already open under other pages: go back down to it
            while (pages.getChildAt(pages.childCount - 1) !== existing && under.isNotEmpty()) pop()
            return
        }
        val p = NowPage(this, java.text.SimpleDateFormat(if (cfg.clock24) "HH:mm" else "h:mm a", Lang.locale), deep, object : NowPage.Does {
            override fun command(command: MusicCommand) = send(command)
            override fun seek(second: Double) { val t = target ?: return; val from = source ?: return; act { from.seek(t, second) } }
            override fun favourite() = toggleFavourite()
            override fun album() { now?.albumItem?.let { openCollection(it) } }
            override fun queue() = showQueue()
            override fun players() = choosePlayer(null)
            override fun path() = showPath()
            override fun dj() = showDj()
            override fun levels(uri: String, done: (String?) -> Unit) { val from = source ?: return; away({ from.levels(uri) }, done) }
        })
        nowPage = p
        push(p, p.play)
        showNow()
        refreshNow()
    }

    /** The favourite songs' addresses; null: not read yet. */
    private var favourites: Set<String>? = null
    private var askingFavourites = false

    private fun toggleFavourite() {
        val from = source ?: return
        val uri = now?.uri ?: return
        val on = uri !in (favourites ?: return)
        favourites = favourites!!.let { if (on) it + uri else it - uri }
        showNow()
        act {
            try { from.favourite(uri, on) } catch (e: Exception) {
                main.post { favourites = favourites?.let { if (on) it - uri else it + uri }; showNow() }
                throw e
            }
        }
    }

    // ---------- a wish ----------

    /** Music in one's own words: the system chooses, the first of the list starts all of it. */
    private fun wish() {
        val from = source ?: return
        if (!ready) return
        Popup.text(this, "What would you like to hear?", "", "For example: quiet piano for the evening") { text ->
            if (text.isBlank()) return@text
            while (under.isNotEmpty()) pop()
            val g = ++gen
            tab = -1
            libraryHead.mark(-1)
            dress(albums = false)
            showMessage("Choosing music… This may take a minute.")
            // on a thread of its own: the looks at the player go on meanwhile
            Bg.slow({
                try { from.wish(text, if (Lang.hu) "hu" else "en") to null } catch (e: Exception) { null to from.sorry(e) }
            }) { r ->
                if (g != gen || isFinishing) return@slow
                val got = r?.first
                if (got == null || got.items.isEmpty()) { showMessage(r?.second ?: "Nothing found for this wish."); return@slow }
                message.visibility = View.GONE
                showRows(body, listOf(got))
                val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
                val all = pill("Play all", R.drawable.ic_play) { target?.let { t -> start(got.title, "Playing") { from.playSongs(t, got.items, 0) } } }
                head.addView(all)
                head.addView(label("“$text”", 13f, C.TEXT2), LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(14f) })
                body.addView(head, 0, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(10f); bottomMargin = dp(8f) })
                scroll.scrollTo(0, 0)
                all.requestFocus()
            }
        }
    }

    /** Fills the Now playing page from what was read last. */
    private fun showNow() {
        val p = nowPage ?: return
        if (p.parent == null) return
        val n = now
        val from = source
        // a song of the own library, once the favourites are known
        val liked = n?.uri?.takeIf { from?.hasFavourites == true && n.albumItem != null }?.let { uri -> favourites?.let { uri in it } }
        p.show(n, npBitmap, targetName, from?.hasQueue == true, liked, targetSign, dj, from?.hasLevels == true)
        fillPath()
        if (from?.hasFavourites == true && favourites == null && !askingFavourites) {
            askingFavourites = true
            away({ from.favourites() }) { got -> if (from === source) { favourites = got ?: emptySet(); showNow() } }
        }
        // the artist's wide photo behind it, from the same place as the library's stories
        val who = n?.artist?.substringBefore(",")?.trim().orEmpty()
        if (n == null || who.isEmpty() || n.albumItem == null && n.duration <= 0 || MusicInfo.isVarious(who)) return
        val known = MusicInfo.cached(MusicInfo.artistKey(who))
        if (known != null) { photo(n.artist, known); return }
        if (askedFor == who) return
        askedFor = who
        try {
            infoExec.execute {
                val info = try { MusicInfo.now { MusicInfo.artist(applicationContext, who) } } catch (e: Exception) { null }
                main.post { if (!isFinishing && info != null) photo(n.artist, info) }
            }
        } catch (e: Exception) { }
    }

    /** The artist last asked about for the Now playing page: once, not at every look at the player. */
    private var askedFor = ""

    private fun photo(artist: String, info: MusicInfo.Info) {
        val url = info.backdrop ?: return
        artPicture(url) { b -> if (b != null) nowPage?.photo(artist, url, b) }
    }

    // ---------- the way of the sound, and the AI DJ: panels of glass, as in the Magnus apps ----------

    private var pathPanel: SidePanel? = null
    private var pathShown: SignalPath? = null

    /** What lies behind a panel: the picture of the Now playing page, or the screen's background. */
    private fun behind(): View = nowPage?.takeIf { it.parent != null }?.picture ?: backdrop
    override val picture get() = behind()

    private fun showPath() {
        if (now?.path == null) return
        pathPanel = SidePanel(this, behind()).apply { onClose = { pathPanel = null; pathShown = null } }
        fillPath()
        pathPanel?.show()
    }

    /** The open panel follows what plays. */
    private fun fillPath() {
        val panel = pathPanel ?: return
        val p = now?.path ?: return panel.close()
        if (p == pathShown) return
        pathShown = p
        panel.head(R.drawable.sign_path, p.verdict, "Signal path")
        panel.clear()
        panel.note(p.about)
        panel.steps(p.steps.map { SidePanel.Step(Signs.step(it.sign, targetSign), it.title, it.text) }, if (p.exact) C.ON else C.ACCENT)
        for (t in p.troubles) panel.note(t, 0xFFFFB4A0.toInt())
    }

    private var dj: Dj? = null

    private fun showDj() {
        val from = source ?: return
        val player = target ?: return
        val d = dj ?: return
        if (d.busy) return toast("AI DJ is still busy with what was said before.")
        val panel = SidePanel(this, behind())
        fun say(text: String) = djAct("AI DJ is choosing music…") { from.djSay(player, text, if (Lang.hu) "hu" else "en") }
        fun ask() = Popup.text(this, "What should come?", "", "For example: quiet piano for the evening") { if (it.isNotBlank()) say(it) }
        panel.head(R.drawable.sign_dj, "AI DJ", if (d.on) d.title else "")
        panel.note(d.said.ifBlank { "Tell it the occasion or the style, and one fitting track follows the other." })
        if (d.paused) panel.choice(R.drawable.ic_play, "Back to AI DJ", "") { djAct("") { from.djBack(player) } }
        val ideas = if (d.on) listOf("Calmer", "More lively", "Something else", "Not this one")
            else listOf("Quiet dinner with friends", "A party, everybody dances", "A rainy afternoon with a book", "Hungarian hits from the eighties")
        if (!d.paused) for (x in ideas) panel.choice(R.drawable.sign_dj, x, "") { say(Lang.tr(x)) }
        panel.choice(R.drawable.ic_search, "In your own words…", "") { ask() }
        if (d.on) panel.choice(R.drawable.ic_exit, "Stop AI DJ", "") { djAct("") { from.djEnd(player) } }
        panel.show()
    }

    private fun djAct(done: String, work: () -> Unit) {
        exec.execute {
            val said = try { work(); done } catch (e: MusicTrouble) { e.message!! } catch (e: Exception) { "This did not work." }
            main.post {
                if (isFinishing) return@post
                if (said.isNotEmpty()) toast(said)
                refreshNow()
            }
        }
    }

    /** What comes next; OK on a song goes on from there. */
    private fun showQueue() {
        val from = source ?: return
        val player = target ?: return
        exec.execute {
            val list = try { from.queue(player) } catch (e: Exception) { emptyList() }
            main.post {
                if (isFinishing) return@post
                if (list.isEmpty()) { toast("Nothing comes after this song"); return@post }
                Popup.menu(this, "Up next", list.map { listOf(it.title, it.artist).filter { s -> s.isNotBlank() }.joinToString("  ·  ") }) { i ->
                    act { from.jump(player, list[i]) }
                }
            }
        }
    }

    // ---------- controls and icons ----------

    private fun roundButton(icon: Int?, name: String, onClick: () -> Unit): ImageView = roundButton(this, icon, name, onClick)

    // ---------- playing ----------

    private fun play(item: MusicItem, enqueue: String, radio: Boolean, shuffle: Boolean? = null) {
        val t = target
        val from = source
        if (t == null || from == null) {
            choosePlayer { play(item, enqueue, radio, shuffle) }
            return
        }
        val name = clean(item.name)
        start(name, when (enqueue) {
            "next" -> "$name plays next"
            "add" -> "$name added to the queue"
            else -> "$name ▶ $targetName"
        }) { from.play(t, item, enqueue, radio, shuffle) }
    }

    /** OK on a song: the whole album or playlist plays, starting from that song (its [at]th). */
    private fun playFrom(from: MusicItem, song: Song, at: Int) {
        val t = target
        val by = source
        if (t == null || by == null) {
            choosePlayer { playFrom(from, song, at) }
            return
        }
        start(song.title, "${song.title} ▶ $targetName") { by.playFrom(t, from, song, at) }
    }

    /** Starts some music and says how it went. */
    private fun start(name: String, done: String, work: () -> Unit) {
        exec.execute {
            val said = try { work(); done } catch (e: MusicTrouble) { e.message!! } catch (e: Exception) { "Couldn't play $name" }
            main.post {
                toast(said)
                main.postDelayed({ refreshNow() }, 1200)
            }
        }
    }

    private fun send(command: MusicCommand) {
        val t = target ?: return
        val from = source ?: return
        val playing = now?.playing == true
        act { from.command(t, command, playing) }
    }

    /** A button's work; what the system has to say against it is shown. */
    private fun act(work: () -> Unit) {
        exec.execute {
            val said = try { work(); null } catch (e: MusicTrouble) { e.message } catch (e: Exception) { null }
            main.post {
                if (isFinishing) return@post
                if (said != null) toast(said)
                main.postDelayed({ refreshNow() }, 600)
            }
        }
    }

    /**
     * Picks the player. The choice is kept on this TV (the home screen card follows it too).
     * When music plays on the old one, it can move along to the new one.
     */
    private fun choosePlayer(then: (() -> Unit)?) {
        val from = source ?: return
        exec.execute {
            var why: Exception? = null
            val list = try { from.players() } catch (e: Exception) { why = e; emptyList() }
            main.post {
                if (isFinishing) return@post
                // the other music system, when there is one, is the last line of the same list
                val other = MusicSystem.available(this, cfg).firstOrNull { it != from.system }
                if (list.isEmpty() && other == null) {
                    toast(if (why != null) from.sorry(why) else "No ${from.system.title} player is on")
                    return@post
                }
                val sel = list.indexOfFirst { it.id == target }
                val panel = SidePanel(this, behind())
                panel.head(R.drawable.ic_speaker.let { if (sel >= 0) list[sel].sign else it }, "Playback device", if (other == null) "" else from.system.title)
                fun picked(i: Int) {
                    if (i == list.size) {
                        switchTo(other!!)
                        return
                    }
                    val old = target
                    val chosen = list[i]
                    val moveable = then == null && old != null && old != chosen.id && now != null && chosen.state != "playing"
                    setTarget(chosen)
                    if (moveable) {
                        Popup.menu(this, chosen.name.substringBefore(" · "), listOf("Move the music here", "Just switch to this player")) { w ->
                            if (w == 0) transfer(old!!, chosen.id) else refreshNow()
                        }
                    } else {
                        refreshNow()
                    }
                    then?.invoke()
                }
                list.forEachIndexed { i, p ->
                    val here = i == sel
                    panel.choice(p.sign, p.name, if (here) "Music plays here" else if (p.state == "playing") "Something else plays there" else "", here) { picked(i) }
                }
                other?.let { panel.choice(R.drawable.ic_music, "Switch to ${it.title}", "") { picked(list.size) } }
                panel.show()
            }
        }
    }

    /** The same screen from the start, on the other music system. What plays goes on. */
    private fun switchTo(system: MusicSystem) {
        MusicSystem.choose(this, system)
        intent.removeExtra("now")
        intent.removeExtra("system")
        recreate()
    }

    private fun transfer(from: String, to: String) {
        val by = source ?: return
        exec.execute {
            val said = try { by.transfer(from, to); "The music moved to $targetName" } catch (e: MusicTrouble) { e.message!! } catch (e: Exception) { "Couldn't move the music" }
            main.post {
                toast(said)
                main.postDelayed({ refreshNow() }, 1500)
            }
        }
    }

    private fun setTarget(p: MusicPlayer) {
        if (target != p.id) {
            // what the old one plays is not this one's
            now = null
            npBitmap = null
            npPicture = null
        }
        target = p.id
        targetName = p.name.substringBefore(" · ").trim()
        targetSign = p.sign
        if (dj != null) dj = null
        playerPills.forEach { it.text = targetName }
        source?.choose(p)
    }

    /** What plays: the song, the quality and what comes next. */
    private fun refreshNow() {
        // asked for a moment ago, and the page was left meanwhile
        if (exec.isShutdown) return
        val t = target ?: return
        val from = source ?: return
        // the DJ only shows on the Now playing page
        val open = nowPage?.parent != null
        exec.execute {
            var lost = false
            val n = try { from.now(t) } catch (e: Exception) { lost = true; null }
            val d = if (!open || lost) null else try { from.dj(t) } catch (e: Exception) { null }
            main.post {
                if (isFinishing || t != target) return@post
                if (open && !lost) dj = d
                // one answer lost is no news: the screen stays as it is until several are
                if (lost && ++silent < 4) return@post
                if (!lost) silent = 0
                now = n
                val pic = n?.picture
                if (pic != npPicture) {
                    npPicture = pic
                    npBitmap = null
                    if (pic != null) picture(pic, dp(300f)) { b ->
                        if (npPicture == pic) {
                            npBitmap = b
                            afterRefresh()
                        }
                    }
                }
                afterRefresh()
            }
        }
    }

    /** Looks at the player in a row that got no answer. */
    private var silent = 0

    private fun afterRefresh() {
        nowChips.forEach { it.update() }
        songRows.forEach { (uri, mark) -> markSong(uri, mark) }
        discover?.takeIf { it.parent != null }?.now(now)
        radio?.takeIf { it.parent != null }?.now(now)
        showNow()
    }

    private val nowLoop = object : Runnable {
        override fun run() {
            refreshNow()
            main.postDelayed(this, 4000)
        }
    }
    private val progressLoop = object : Runnable {
        override fun run() {
            nowPage?.takeIf { it.parent != null }?.let {
                it.tick()
                // the song is over: the next one is shown (and moves the meters) at once, not seconds later
                val n = now
                if (n != null && n.playing && n.duration > 0 && n.position() >= n.duration) refreshNow()
            }
            main.postDelayed(this, 1000)
        }
    }

    /** A cover, from memory or from the music system. */
    private fun picture(url: String, width: Int, done: (Bitmap?) -> Unit) {
        val key = "$width|$url"
        covers[key]?.let {
            done(it)
            return
        }
        val from = source ?: return
        try {
            exec.execute {
                val b = try { from.bitmap(url, width) } catch (e: Throwable) { null }
                main.post {
                    if (b != null) covers.put(key, b)
                    if (!isFinishing) done(b)
                }
            }
        } catch (e: Exception) { }
    }

    // ---------- lifecycle and keys ----------

    override fun onResume() {
        super.onResume()
        main.postDelayed(nowLoop, 4000)
        main.post(progressLoop)
    }

    override fun onPause() {
        super.onPause()
        main.removeCallbacks(nowLoop)
        main.removeCallbacks(progressLoop)
    }

    override fun onDestroy() {
        super.onDestroy()
        exec.shutdownNow()
        // its thread would otherwise stay for the life of the launcher, one more each time the screen is opened
        infoExec.shutdownNow()
        main.removeCallbacks(heroLater)
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= TRIM_MEMORY_COMPLETE || level == TRIM_MEMORY_RUNNING_CRITICAL || (LowRam.lite && level >= TRIM_MEMORY_UI_HIDDEN)) covers.evictAll()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val top = pages.getChildAt(pages.childCount - 1)
        if (top is NowPage && top.key(event)) return true
        if (top is DiscoverPage && top.key(event)) return true
        if (top is RadioPage && top.key(event)) return true
        if (event.action == KeyEvent.ACTION_DOWN) {
            when (event.keyCode) {
                KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE -> { send(MusicCommand.TOGGLE); return true }
                KeyEvent.KEYCODE_MEDIA_NEXT -> { send(MusicCommand.NEXT); return true }
                KeyEvent.KEYCODE_MEDIA_PREVIOUS -> { send(MusicCommand.PREVIOUS); return true }
            }
        }
        if (event.keyCode == KeyEvent.KEYCODE_BACK) {
            if (event.action == KeyEvent.ACTION_UP) {
                if (!(top is DiscoverPage && top.back()) && !(top is RadioPage && top.back()) && !pop()) {
                    finish()
                    overridePendingTransition(0, 0)
                }
            }
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    private fun toast(msg: String) = Toast.makeText(this, Lang.tr(msg), Toast.LENGTH_SHORT).show()
}

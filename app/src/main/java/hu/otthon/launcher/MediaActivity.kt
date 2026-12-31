package hu.otthon.launcher

import hu.otthon.launcher.ui.Edge
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import hu.otthon.launcher.base.Bg
import hu.otthon.launcher.ui.C
import hu.otthon.launcher.ui.ColScroller
import hu.otthon.launcher.base.CrashLog
import hu.otthon.launcher.core.Lang
import hu.otthon.launcher.core.Film
import hu.otthon.launcher.core.FilmFilter
import hu.otthon.launcher.core.FilmList
import hu.otthon.launcher.core.FilmSort
import hu.otthon.launcher.media.Curtain
import hu.otthon.launcher.media.FilmMenu
import hu.otthon.launcher.media.WatchShare
import hu.otthon.launcher.music.FilmMusic
import hu.otthon.launcher.music.MagnusServer
import hu.otthon.launcher.music.MusicTrouble
import hu.otthon.launcher.ui.HeadButton
import hu.otthon.launcher.ui.FocusGlide
import hu.otthon.launcher.ui.Look
import hu.otthon.launcher.ui.PageHead
import hu.otthon.launcher.ui.pill
import hu.otthon.launcher.base.LowRam
import hu.otthon.launcher.media.MediaLib
import hu.otthon.launcher.kids.Profile
import hu.otthon.launcher.base.Config
import hu.otthon.launcher.storage.Storage
import hu.otthon.launcher.ui.Popup
import hu.otthon.launcher.media.PosterCard
import hu.otthon.launcher.base.Prefs
import hu.otthon.launcher.ui.RowScroller
import hu.otthon.launcher.ui.dp
import hu.otthon.launcher.ui.label
import hu.otthon.launcher.ui.pill
import hu.otthon.launcher.ui.rounded
import hu.otthon.launcher.ui.rowsAtTop

/**
 * The film and series library ("Filmtár"). It opens with one title offered large (the one begun
 * last, else the newest not seen), its scene filling the screen; below, rows: Continue watching,
 * Recently added and the larger genres. The films, the series and the collections have tabs of
 * their own, each a grid. Among the posters the
 * chosen title's scene, name, data and story are shown above them. OK on a poster opens it: play,
 * mark as watched, its cast and titles like it; a series shows its seasons and episodes. At the
 * top: a filter with the order, what to watch tonight, and Search; Back leaves these first.
 *
 * On the TVs with memory to spare the posters turn in space (the focused one comes forward, its
 * neighbours lean towards it) and the backdrop drifts slowly; on the others the same, flat.
 */
class MediaActivity : Activity() {
    private lateinit var root: FrameLayout
    /** Everything under an open details panel: closed to the cursor while the panel is open. */
    private lateinit var page: LinearLayout
    private lateinit var backdrop: ImageView
    private lateinit var backdropNext: ImageView
    private lateinit var heroTitle: TextView
    private lateinit var heroMeta: TextView
    private lateinit var heroBadges: TextView
    private lateinit var heroText: TextView
    private lateinit var rows: LinearLayout
    private lateinit var scroll: ColScroller
    private lateinit var status: TextView
    private lateinit var head: PageHead
    /** What is offered with a few rows; the films; the series; the collections. */
    private val tabs = ArrayList<View>()
    private var tab = 0
    private lateinit var search: HeadButton
    private lateinit var filterButton: HeadButton
    private lateinit var goOn: TextView
    /** The offer's part of the page: high while the cursor is on its buttons, low among the posters. */
    private lateinit var hero: LinearLayout
    private lateinit var heroLogo: ImageView
    private lateinit var offerButtons: LinearLayout
    private var offered: MediaLib.Title? = null
    private var filter = FilmFilter()
    /** The collection on the screen, by name. */
    private var collectionName = ""
    /** "What to watch tonight": the time there is (null: any), and the draw. */
    private var tonight: Pair<Int?, Long>? = null
    private var details: View? = null
    /** The curtain, while it is in front. */
    private var curtain: Curtain? = null
    private var detailsTitle: MediaLib.Title? = null
    private var titles: List<MediaLib.Title> = emptyList()
    private var query = ""
    private var heroKey: String? = null
    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    /**
     * The kids profile: only the films of the folders a grown-up chose for it, and nothing that
     * leads elsewhere (no file manager, no settings, nothing to change). null: the grown-ups' library.
     */
    private var only: Set<String>? = null
    private val kids get() = only != null
    private var deep = false      // 3D and drifting backdrop: where there is memory for it and it is on (Settings › Library)
    private val posterSize get() = if (LowRam.lite) "w185" else "w342"
    private val backdropSize get() = if (LowRam.on) "w780" else "w1280"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        CrashLog.install(this)
        // opened straight after the launcher was restarted, the memory tier may not be known yet
        LowRam.init(this)
        val cfg = Config.load(this)
        only = if (Profile.kids(this, cfg)) cfg.kids.library.toSet() else null
        // the kids profile with no folders for it: nothing to show
        if (only?.isEmpty() == true) { finish(); return }
        root = FrameLayout(this).apply { setBackgroundColor(0xFF0B0C10.toInt()) }
        deep = !LowRam.on && threeD(this)
        backdrop = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        backdropNext = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP; alpha = 0f }
        root.addView(backdrop, FrameLayout.LayoutParams(-1, -1))
        root.addView(backdropNext, FrameLayout.LayoutParams(-1, -1))
        // the backdrop fades into the dark to the left and to the bottom, where the text is
        root.addView(View(this).apply {
            background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(0xF20B0C10.toInt(), 0xB30B0C10.toInt(), 0x000B0C10))
        }, FrameLayout.LayoutParams(-1, -1))
        root.addView(View(this).apply {
            background = GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP, intArrayOf(0xFF0B0C10.toInt(), 0xCC0B0C10.toInt(), 0x000B0C10))
        }, FrameLayout.LayoutParams(-1, dp(420f), Gravity.BOTTOM))

        // the rows are drawn only in their own area: scrolled up, they pass under the title and the story, not over them
        page = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; clipChildren = true }
        // the cursor glides between the buttons; the pictures have a frame of their own
        FocusGlide.install(page)
        head = PageHead(this, "Library", time = false)
        for ((i, name) in listOf("Offer", "Films", "Series", "Collections").withIndex()) tabs.add(head.tab(name) { openTab(i) }.apply { visibility = View.GONE })
        status = head.status
        // the music that a film stopped: on again with one button
        goOn = head.add(pill("Resume the music").apply { visibility = View.GONE })
        goOn.setOnClickListener { resumeMusic() }
        search = head.search { askSearch() }
        filterButton = head.filter { askFilter() }
        if (!kids) head.more {
            listOfNotNull(
                // its own button is in the offer; without one it is here
                if (offered == null && titles.isNotEmpty()) "What to watch?" to { askTonight() } else null,
                // new films without going to the settings
                "Library Update" to { maybeScan(force = true) },
                // the file manager, at the library's folder (with one folder, straight inside it)
                "Files" to {
                    val places = Storage.all(this).filter { it.use == Storage.Use.LIBRARY }
                    FilesActivity.open(this, places.singleOrNull()?.key)
                })
        }
        page.addView(head, head.place())

        hero = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.BOTTOM }
        heroLogo = ImageView(this).apply { scaleType = ImageView.ScaleType.FIT_START; visibility = View.GONE }
        heroTitle = label("", 28f, C.TEXT, bold = true).apply { maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END }
        heroMeta = label("", 13f, C.TEXT2)
        heroBadges = label("", 13f, 0xFFFAC775.toInt(), bold = true)
        heroText = label("", 13f, 0xFFD9D7D2.toInt()).apply { maxLines = 3; ellipsize = android.text.TextUtils.TruncateAt.END }
        hero.addView(heroLogo, LinearLayout.LayoutParams(dp(300f), dp(80f)).apply { bottomMargin = dp(4f) })
        hero.addView(heroTitle)
        val facts = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        facts.addView(heroMeta)
        facts.addView(heroBadges, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(12f) })
        hero.addView(facts, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(6f) })
        hero.addView(heroText, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8f) })
        offerButtons = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; visibility = View.GONE }
        hero.addView(offerButtons, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(16f) })
        page.addView(hero, LinearLayout.LayoutParams(dp(580f), dp(LOW)).apply { leftMargin = dp(Edge.SIDE); topMargin = dp(10f) })

        scroll = ColScroller(this).apply { isVerticalScrollBarEnabled = false; clipChildren = false; clipToPadding = false }
        rows = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; clipChildren = false; setPadding(0, dp(6f), 0, dp(40f)) }
        scroll.addView(rows)
        // the rows stop whole at the top, the one above fades out
        scroll.rowsAtTop(rows, dp(22f), dp(18f))
        page.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(page, FrameLayout.LayoutParams(-1, -1))
        // entered from the home screen: the curtain parts; straight to a title, or built anew, it does not
        if (savedInstanceState == null && intent?.hasExtra("title") != true)
            curtain = Curtain.ifMoving(this)?.also { root.addView(it, FrameLayout.LayoutParams(-1, -1)) }
        setContentView(root)
        reload()
        maybeScan()
    }

    override fun onResume() {
        super.onResume()
        CrashLog.entered(this)
        // the profile changed meanwhile (the TV slept, someone switched): the library as that profile sees it
        val cfg = Config.load(this)
        val nowOnly = if (Profile.kids(this, cfg)) cfg.kids.library.toSet() else null
        if (nowOnly != only) { if (nowOnly?.isEmpty() == true) finish() else recreate(); return }
        // back from the player: where it got to may have changed (an open title shows its next episode)
        if (titles.isNotEmpty()) { reload(keepFocus = true); maybeScan() }
        val app = applicationContext
        // where the films were left: to the other TVs, and from them
        Bg.slow({ WatchShare.push(app); val new = WatchShare.pull(app); hu.otthon.launcher.media.Frames.look(app) || new }) { changed -> if (changed == true && !isFinishing) reload(keepFocus = true) }
        goOn.visibility = View.GONE
        if (!kids && FilmMusic.waiting(this)) Bg.run({ FilmMusic.check(app) }) { on -> goOn.visibility = if (on == true) View.VISIBLE else View.GONE }
    }

    override fun onPause() {
        super.onPause()
        CrashLog.left(this)
    }

    override fun onDestroy() {
        main.removeCallbacksAndMessages(null)
        MediaLib.shrink()
        super.onDestroy()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= TRIM_MEMORY_UI_HIDDEN) MediaLib.trim()
    }

    private fun resumeMusic() {
        val app = applicationContext
        goOn.visibility = View.GONE
        search.requestFocus()
        Bg.run({ try { FilmMusic.goOn(app); null } catch (e: MusicTrouble) { e.message } catch (e: java.io.IOException) { "The Magnus server does not answer." } }) { said ->
            if (said != null && !isFinishing) FilmMenu.toast(this, said)
        }
    }

    private fun pill(text: String) = pill(text, null) { }

    // ---------- reading ----------

    private fun maybeScan(force: Boolean = false) {
        if (MediaLib.sources(this).isEmpty() || MediaLib.scanning) return
        val last = Prefs.of(this).getLong("media_scanned_at", 0L)
        // looked through again when it has been ten minutes: new films come, deleted ones go
        if (!force && System.currentTimeMillis() - last < 10 * 60_000L) return
        status.text = Lang.tr("Looking for new films…")
        val app = applicationContext
        Bg.slow({ MediaLib.scan(app) }) { result ->
            status.text = ""
            if (result != null) android.util.Log.i("OtthonMedia", "scan: $result")
            reload(keepFocus = true)
        }
    }

    private fun reload(keepFocus: Boolean = false) {
        val app = applicationContext
        val card = if (keepFocus) currentFocus as? PosterCard else null
        val focusKey = card?.title?.key
        // the cursor on a button above the rows stays there
        val stays = keepFocus && card == null && currentFocus != null && details == null && currentFocus !== root
        val folders = only
        Bg.run({ MediaLib.titles(app, only = folders) }) { list ->
            titles = list ?: emptyList()
            build(focusKey, stays)
            // the rows laid out first, then the curtain has the picture to itself
            curtain?.let { it.post { it.ready() } }
            // opened from the home screen's "New in the library" row: straight to that title
            intent?.getStringExtra("title")?.let { k ->
                intent?.removeExtra("title")
                titles.firstOrNull { it.key == k }?.let { openDetails(it) }
            }
            val open = detailsTitle
            if (details != null && open != null) openDetails(titles.firstOrNull { it.key == open.key } ?: open)
        }
    }

    // ---------- the rows ----------

    private fun build(focusKey: String?, stays: Boolean = false) {
        val button = if (stays) currentFocus else null
        rows.removeAllViews()
        filterButton.on = filter != base()
        // what was asked for with the filter, the search or for tonight belongs to no tab
        head.mark(if (query.isNotBlank() || tonight != null || (filter != base() && filter.collection == null && tab != 1 && tab != 2)) -1 else tab)
        val has = listOf(titles.isNotEmpty(), titles.any { !it.series }, titles.any { it.series }, titles.any { it.collection != 0L })
        tabs.forEachIndexed { i, t -> t.visibility = if (has[i]) View.VISIBLE else View.GONE }
        search.on = query.isNotBlank()
        if (MediaLib.sources(this).isEmpty()) {
            if (kids) return
            empty("No films yet", "Add where they are: Settings › Storage", "Open the settings") {
                startActivity(Intent(this, SettingsActivity::class.java).putExtra("page", "media"))
            }
            offer(null)
            return
        }
        if (titles.isEmpty()) {
            empty("No films found yet", if (MediaLib.scanning) "Looking through the folders…" else "Look through the folders again", "Look now") { maybeScan(force = true) }
            offer(null)
            return
        }
        val q = query.trim().lowercase()
        if (q.isNotEmpty()) {
            val hits = titles.filter { t -> listOf(t.title, t.original, t.cast, t.genres).any { it.lowercase().contains(q) } }
            addRow(Lang.tr("Results for “$query”") + " · ${hits.size}", hits)
        }
        val films = titles.map { it.film() }
        val byKey = titles.associateBy { it.key }
        fun of(list: List<Film>) = list.mapNotNull { byKey[it.key] }
        tonight?.let { (minutes, seed) ->
            val picks = of(FilmList.tonight(films, minutes, seed))
            addRow(Lang.tr("For tonight") + (if (minutes != null) " · " + Lang.tr("up to $minutes min") else ""), picks)
            if (picks.isEmpty()) rows.addView(label("Nothing unseen fits in this time.", 14f, C.TEXT2), LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(Edge.SIDE); topMargin = dp(16f) })
        }
        if (tab == 3 && !special()) {
            // the films that belong together, a card for each group
            val groups = collections(films, byKey)
            groups.chunked(GRID).forEach { addRow("", it, grid = true) }
            offer(null)
            groups.firstOrNull()?.let { if (focusKey == null) hero(it) }
        } else if (filter.on || filter.sort != FilmSort.ADDED) {
            val some = of(FilmList.apply(films, filter))
            // one grid, line by line; the lines go as the rows do
            val name = if (filter == base()) "" else (if (filter.collection != null) collectionName else describe(filter)) + " · ${some.size}"
            some.chunked(GRID).forEachIndexed { i, line -> addRow(if (i == 0) name else "", line, grid = true) }
            if (focusKey == null) some.firstOrNull()?.let { hero(it) }
            if (some.isEmpty()) rows.addView(label("Nothing in the library fits this filter.", 14f, C.TEXT2), LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(Edge.SIDE); topMargin = dp(16f) })
            offer(null)
        } else {
            val going = titles.filter { it.going }.sortedByDescending { it.played }
            addRow(Lang.tr("Continue watching"), going, wide = true)
            addRow(Lang.tr("Recently added"), titles.take(20))
            for (g in FilmList.genres(films).take(6)) addRow(g, titles.filter { g in it.genreList })
            offer(if (q.isEmpty() && tonight == null) going.firstOrNull() ?: titles.firstOrNull { !it.watched } ?: titles.first() else null)
        }
        // the credits under the rows, where TMDB's data is used (without a key: nothing). Solid grey
        // and not too small: tiny see-through text over the drifting backdrop shimmered on the TV
        if (MediaLib.tmdbKey(this).isNotBlank()) {
            rows.addView(label("Film data and pictures: TMDB. This product uses the TMDB API but is not endorsed or certified by TMDB. " +
                "Where TMDB has nothing: series from TVmaze, films from Wikipedia (CC BY-SA).", 11f, 0xFF8C8C8C.toInt()),
                LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(Edge.SIDE); topMargin = dp(18f) })
        }
        if (details != null) return
        val all = allCards()
        val at = focusKey?.let { k -> all.firstOrNull { it.title.key == k } }
        when {
            at != null -> at.requestFocus()
            button != null && button.isShown && button.isAttachedToWindow -> button.requestFocus()
            offered != null -> offerButtons.getChildAt(0).requestFocus()
            else -> (all.firstOrNull() ?: search).requestFocus()
        }
    }

    // ---------- the offer at the top ----------

    /** One title offered large above the rows, with buttons to play it and to look at it; null: none. */
    private fun offer(t: MediaLib.Title?) {
        offered = t
        val had = offerButtons.hasFocus()
        val at = offerButtons.indexOfChild(offerButtons.focusedChild)
        offerButtons.removeAllViews()
        if (t == null) { high(false); offerButtons.visibility = View.GONE; return }
        val play = pill(if (t.going) Lang.tr("Continue") + (if (t.left > 0) " · " + Lang.tr("${t.left} min left") else "") else Lang.tr("Play"))
        play.setOnClickListener { playOn(this, t, only) }
        val what = pill("What to watch?")
        what.setOnClickListener { askTonight() }
        val more = pill("About it")
        more.setOnClickListener { openDetails(t) }
        for ((i, p) in listOf(play, what, more).withIndex()) {
            val paint = p.onFocusChangeListener
            p.setOnFocusChangeListener { v, f -> paint.onFocusChange(v, f); if (f) { high(true); hero(t); scroll.reset() } }
            offerButtons.addView(p, LinearLayout.LayoutParams(-2, -2).apply { if (i > 0) leftMargin = dp(12f) })
        }
        offerButtons.visibility = View.VISIBLE
        if (had) offerButtons.getChildAt(at.coerceIn(0, 2)).requestFocus()
    }

    /** The offer takes most of the screen while its buttons have the cursor. Set at once: hundreds of posters move with it. */
    private fun high(on: Boolean) {
        // among the posters the buttons are not seen, but the cursor still finds them with ▲
        offerButtons.visibility = if (offered != null) View.VISIBLE else View.GONE
        offerButtons.alpha = if (on) 1f else 0f
        val h = dp(if (on) HIGH else LOW)
        if (hero.layoutParams.height == h) return
        hero.layoutParams = hero.layoutParams.apply { height = h }
        heroText.maxLines = 3
        offerButtons.layoutParams = (offerButtons.layoutParams as LinearLayout.LayoutParams).apply { height = if (on) -2 else 1; topMargin = if (on) dp(16f) else 0 }
    }

    // ---------- the filter, tonight, the collections ----------

    private fun describe(f: FilmFilter): String {
        val out = ArrayList<String>()
        if (f.series != null) out.add(Lang.tr(if (f.series!!) "Series" else "Films"))
        if (f.unwatched) out.add(Lang.tr("Not seen yet"))
        f.genre?.let { out.add(it) }
        f.decade?.let { out.add(Lang.tr("${it}s")) }
        f.longest?.let { out.add(Lang.tr("up to $it min")) }
        if (f.uhd) out.add("4K")
        if (f.hdr) out.add("HDR")
        out.add(Lang.tr(SORTS.first { it.first == f.sort }.second))
        return out.joinToString("  ·  ")
    }

    /** The open tab's own filter: nothing more was asked for. */
    private fun base(at: Int = tab) = when (at) {
        1 -> FilmFilter(series = false, sort = FilmSort.TITLE)
        2 -> FilmFilter(series = true, sort = FilmSort.TITLE)
        else -> FilmFilter()
    }

    /** Something was asked for beyond the open tab: a filter, a search, what to watch tonight. */
    private fun special() = filter != base() || query.isNotBlank() || tonight != null

    /** The cursor stays on the tab. */
    private fun openTab(i: Int) {
        tab = i
        filter = base()
        query = ""
        tonight = null
        build(null, stays = true)
        scroll.reset()
    }

    private fun setFilter(f: FilmFilter, again: Boolean = true) {
        // the other kind chosen in the filter: no longer this tab
        if (f.series != base().series) tab = 0
        filter = f
        query = ""
        tonight = null
        build(null)
        scroll.reset()
        if (again) askFilter()
    }

    /** The filter's list stays open over the results until Back. */
    private fun askFilter() {
        val f = filter
        val films = titles.map { it.film() }
        val any = Lang.tr("Any")
        fun <T> pick(title: String, values: List<T>, now: T, name: (T) -> String, then: (T) -> FilmFilter) =
            Popup.menu(this, Lang.tr(title), values.map(name), values.indexOf(now)) { i -> setFilter(then(values[i])) }
        fun yes(b: Boolean) = Lang.tr(if (b) "Yes" else "Any")
        val items = ArrayList<Pair<String, () -> Unit>>()
        if (filter != base()) {
            items.add(Lang.tr("Show the results") to { allCards().firstOrNull()?.requestFocus(); Unit })
            items.add(Lang.tr("Clear the filter") to { setFilter(base(), again = false) })
        }
        items.add(Lang.tr("Order") + ": " + Lang.tr(SORTS.first { it.first == f.sort }.second) to { pick("Order", SORTS.map { it.first }, f.sort, { k -> Lang.tr(SORTS.first { it.first == k }.second) }) { f.copy(sort = it, collection = null) } })
        items.add(Lang.tr("Kind") + ": " + (f.series?.let { Lang.tr(if (it) "Series" else "Films") } ?: any) to { pick("Kind", listOf(null, false, true), f.series, { b -> b?.let { Lang.tr(if (it) "Series" else "Films") } ?: any }) { f.copy(series = it, collection = null) } })
        items.add(Lang.tr("Genre") + ": " + (f.genre ?: any) to { pick("Genre", listOf<String?>(null) + FilmList.genres(films), f.genre, { it ?: any }) { f.copy(genre = it, collection = null) } })
        items.add(Lang.tr("Years") + ": " + (f.decade?.let { Lang.tr("${it}s") } ?: any) to { pick("Years", listOf<Int?>(null) + FilmList.decades(films), f.decade, { d -> d?.let { Lang.tr("${it}s") } ?: any }) { f.copy(decade = it, collection = null) } })
        items.add(Lang.tr("Length") + ": " + (f.longest?.let { Lang.tr("up to $it min") } ?: any) to { pick("Length", listOf(null, 60, 90, 120, 150), f.longest, { m -> m?.let { Lang.tr("up to $it min") } ?: any }) { f.copy(longest = it, collection = null) } })
        items.add(Lang.tr("Not seen yet") + ": " + yes(f.unwatched) to { setFilter(f.copy(unwatched = !f.unwatched, collection = null)) })
        items.add("4K: " + yes(f.uhd) to { setFilter(f.copy(uhd = !f.uhd, collection = null)) })
        items.add("HDR: " + yes(f.hdr) to { setFilter(f.copy(hdr = !f.hdr, collection = null)) })
        Popup.menu(this, Lang.tr("Filter and order"), items.map { it.first }) { i -> items[i].second() }
    }

    /** How much time there is; the same again draws other titles. */
    private fun askTonight() {
        val times = listOf(null, 45, 90, 120, 150, 180)
        Popup.menu(this, Lang.tr("How much time do you have?"), times.map { m -> if (m == null) Lang.tr("Any length") else Lang.tr("up to $m min") }) { i ->
            tonight = times[i] to System.nanoTime()
            tab = 0
            filter = FilmFilter()
            query = ""
            build(null)
            scroll.reset()
        }
    }

    /** The films that belong together, one card each: its films in the order they came out. */
    private fun collections(films: List<Film>, byKey: Map<String, MediaLib.Title>): List<MediaLib.Title> =
        FilmList.collections(films).mapNotNull { (id, list) ->
            val first = list.minByOrNull { it.year ?: 9999 }?.let { byKey[it.key] } ?: return@mapNotNull null
            // "Mad Max Collection", "Mad Max filmek": as TMDB calls it
            first.copy(key = "c:$id", title = first.collectionName.ifBlank { first.title }, original = "", overview = list.sortedBy { it.year ?: 9999 }.joinToString("  ·  ") { it.title + (it.year?.let { y -> " ($y)" } ?: "") },
                logo = null, runtime = 0, duration = 0, position = 0, watched = list.all { it.watched }, year = null, rating = 0.0, files = list.size)
        }.sortedBy { it.title.lowercase() }

    private fun openCollection(t: MediaLib.Title) {
        collectionName = t.title
        setFilter(FilmFilter(collection = t.key.removePrefix("c:").toLong()), again = false)
    }

    /** Back: the filter, the search or tonight's choice goes first. True: there was one. */
    private fun plain(): Boolean {
        if (!special()) return false
        setFilter(base(), again = false)
        return true
    }

    private fun empty(title: String, text: String, button: String, action: () -> Unit) {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        box.addView(label(title, 16f, C.TEXT, bold = true))
        box.addView(label(text, 12f, C.TEXT2), LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(6f) })
        val b = pill(button)
        b.setOnClickListener { action() }
        box.addView(b, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(14f) })
        rows.addView(box, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(Edge.SIDE); topMargin = dp(20f) })
        b.requestFocus()
        heroTitle.text = ""
        heroMeta.text = ""
        heroText.text = ""
    }

    private fun addRow(name: String, list: List<MediaLib.Title>, wide: Boolean = false, grid: Boolean = false) = addRow(rows, name, list, wide, grid)

    /** [into]: the page's rows, or a title's own page (then without the big title above changing with it). */
    private fun addRow(into: LinearLayout, name: String, list: List<MediaLib.Title>, wide: Boolean = false, grid: Boolean = false) {
        if (list.isEmpty()) return
        val own = into !== rows
        val side = if (own) 0 else dp(Edge.SIDE)
        if (name.isNotEmpty()) into.addView(label(name, 15f, C.TEXT, bold = true), LinearLayout.LayoutParams(-2, -2).apply { leftMargin = side; topMargin = dp(10f) })
        val rs = RowScroller(this)
        rs.setPadding(side, dp(if (!grid) 12f else if (name.isNotEmpty()) 16f else 8f), dp(Edge.SIDE), dp(if (grid) 6f else 16f))
        val line = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; clipChildren = false; clipToPadding = false }
        val w = if (wide) 224f else 112f
        val h = if (wide) 126f else 168f
        rs.addView(line, FrameLayout.LayoutParams(-2, dp(h)))
        for ((i, t) in list.withIndex()) {
            val card = PosterCard(this, t, wide)
            card.setOnClickListener { if (t.key.startsWith("c:")) openCollection(t) else openDetails(t) }
            card.setOnFocusChangeListener { v, f ->
                Look.grow(v, f, if (wide) 1.06f else if (deep) 1.14f else 1.1f)
                card.focused(f)
                if (f) {
                    postersNear(line, line.indexOfChild(v))
                    if (!own) {
                        high(false)
                        hero(t)
                        // a grid's next lines
                        if (grid) for (k in 1..2) ((rows.getChildAt(rows.indexOfChild(rs) + k) as? RowScroller)?.getChildAt(0) as? LinearLayout)?.let { postersNear(it, 0) }
                    }
                    if (deep && !wide) lean(line, v)
                    if (deep && !own) light(rs)
                }
                // the cursor left the row: it lies flat again
                else if (deep && !wide) line.post { if (line.findFocus() == null && (own || details == null)) flatten(line) }
            }
            line.addView(card, LinearLayout.LayoutParams(dp(w), dp(h)).apply { if (i > 0) leftMargin = dp(if (grid) 13f else 14f) })
        }
        // the posters a screen holds; the rest come as the cursor moves along the row
        if (!grid || into.childCount < 7) postersNear(line, 0)
        into.addView(rs, LinearLayout.LayoutParams(-1, -2))
    }

    private fun allCards(): List<PosterCard> {
        val out = ArrayList<PosterCard>()
        fun walk(v: View) {
            if (v is PosterCard) out.add(v) else if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
        }
        walk(rows)
        return out
    }

    /**
     * 3D: the focused poster comes forward and faces you, the ones beside it turn in towards it,
     * more the further they are, and sink back a little. The camera is close enough for the
     * perspective to show (at the default distance a turn of 20° looks like a narrower poster).
     */
    private fun lean(line: LinearLayout, focused: View) {
        val at = line.indexOfChild(focused)
        val camera = 9f * resources.displayMetrics.densityDpi
        for (i in 0 until line.childCount) {
            val c = line.getChildAt(i)
            val d = i - at
            c.cameraDistance = camera
            val n = Math.abs(d)
            val turn = if (n == 0) 0f else (26f + (n - 1) * 5f).coerceAtMost(40f) * (if (d < 0) 1f else -1f)
            val a = c.animate().rotationY(turn).translationZ(if (n == 0) dp(14f).toFloat() else 0f)
                .alpha(if (n == 0) 1f else (1f - n * 0.1f).coerceAtLeast(0.55f))
            if (n != 0) a.scaleX(0.92f).scaleY(0.92f)
            a.setDuration(320).setInterpolator(DecelerateInterpolator(2.2f)).start()
        }
    }

    private fun flatten(line: LinearLayout) {
        for (i in 0 until line.childCount) {
            line.getChildAt(i).animate().rotationY(0f).translationZ(0f).alpha(1f).scaleX(1f).scaleY(1f)
                .setDuration(300).setInterpolator(DecelerateInterpolator(2f)).start()
        }
    }

    /** The row with the cursor is lit, the others step back into the dark. */
    private fun light(focusedRow: View) {
        for (i in 0 until rows.childCount) {
            val r = rows.getChildAt(i)
            if (r !is RowScroller) continue
            val to = if (r === focusedRow) 1f else 0.6f
            if (r.alpha == to) continue
            // a dimmed row is kept as one picture on the GPU, not drawn see-through card by card
            r.setLayerType(View.LAYER_TYPE_HARDWARE, null)
            r.animate().alpha(to).setDuration(260).withEndAction { if (r.alpha == 1f) r.setLayerType(View.LAYER_TYPE_NONE, null) }.start()
        }
    }

    /**
     * The posters around [at] in a row (two before, ten after). A library of hundreds of titles
     * in eight rows would otherwise load every poster at once: minutes of network, and memory a
     * smaller TV does not have.
     */
    private fun postersNear(line: LinearLayout, at: Int) {
        for (i in maxOf(0, at - 2)..minOf(line.childCount - 1, at + 10)) (line.getChildAt(i) as? PosterCard)?.let { loadPoster(it) }
    }

    private fun loadPoster(card: PosterCard) {
        if (card.asked) return
        card.asked = true
        val p = card.picture ?: return
        if (card.wide) { MediaLib.load(this, p, "w300", dp(224f)) { b -> if (b != null && !isFinishing) card.setPicture(b, true) }; return }
        // made as wide as the card shows it (a w342 poster is half again as wide as the card)
        val w = dp(112f * 1.15f)
        MediaLib.cached(p, posterSize, w)?.let { card.setPicture(it, false); return }
        MediaLib.load(this, p, posterSize, w) { b -> if (b != null && !isFinishing) card.setPicture(b, true) }
    }

    // ---------- the chosen title, big ----------

    private var pendingHero: MediaLib.Title? = null

    private fun hero(t: MediaLib.Title) {
        if (heroKey == t.key) return
        heroKey = t.key
        heroTitle.text = t.title
        logo(t, heroLogo, heroTitle) { heroKey == t.key }
        heroMeta.text = metaOf(t)
        val badges = ArrayList<String>()
        if (t.uhd) badges.add("4K")
        if (t.dv) badges.add("Dolby Vision") else if (t.hdr) badges.add("HDR")
        if (t.left > 0) badges.add(Lang.tr("${t.left} min left"))
        if (t.watched) badges.add(Lang.tr("Watched"))
        heroBadges.text = badges.joinToString("  ·  ")
        heroText.text = t.overview
        if (deep) for ((k, v) in listOf(if (heroLogo.visibility == View.VISIBLE) heroLogo else heroTitle, heroMeta, heroBadges, heroText).withIndex()) {
            v.animate().cancel()
            v.alpha = 0f
            v.translationX = dp(18f).toFloat()
            v.animate().alpha(1f).translationX(0f).setStartDelay(k * 40L).setDuration(300).setInterpolator(DecelerateInterpolator(2f)).start()
        }
        // the backdrop changes only when the focus rests for a moment (fast scrolling stays calm)
        pendingHero = t
        main.removeCallbacks(backdropLater)
        main.postDelayed(backdropLater, 260)
    }

    private fun metaOf(t: MediaLib.Title): String {
        val meta = ArrayList<String>()
        t.year?.let { meta.add(it.toString()) }
        if (t.rating > 0) meta.add("★ " + String.format(java.util.Locale.US, "%.1f", t.rating).let { if (Lang.hu) it.replace('.', ',') else it })
        if (t.genres.isNotBlank()) meta.add(t.genreList.take(3).joinToString(", "))
        if (t.key.startsWith("c:")) meta.add(Lang.tr("${t.files} films"))
        else if (t.series) meta.add(Lang.tr("${t.files} episodes")) else if (t.runtime > 0) meta.add(Lang.tr("${t.runtime / 60}h ${t.runtime % 60}m"))
        return meta.joinToString("  ·  ")
    }

    /** The title as it is drawn for the film, in place of the plain words once it has come. */
    private fun logo(t: MediaLib.Title, image: ImageView, words: TextView, still: () -> Boolean) {
        image.visibility = View.GONE
        image.setImageDrawable(null)
        words.visibility = View.VISIBLE
        val p = t.logo ?: return
        MediaLib.load(this, p, "w500", dp(300f)) { b ->
            if (b == null || isFinishing || !still()) return@load
            image.setImageBitmap(b)
            image.alpha = 1f
            image.translationX = 0f
            image.visibility = View.VISIBLE
            words.visibility = View.GONE
        }
    }

    private val backdropLater = Runnable {
        val t = pendingHero ?: return@Runnable
        val path = t.backdrop ?: return@Runnable
        val app = applicationContext
        MediaLib.load(app, path, backdropSize) { b -> if (b != null && pendingHero === t && !isFinishing) showBackdrop(b) }
    }

    private fun showBackdrop(b: Bitmap) {
        backdropNext.setImageBitmap(b)
        backdropNext.alpha = 0f
        backdropNext.scaleX = 1f
        backdropNext.scaleY = 1f
        backdropNext.animate().alpha(1f).setDuration(450).withEndAction {
            backdrop.setImageBitmap(b)
            backdrop.scaleX = 1f; backdrop.scaleY = 1f
            backdropNext.alpha = 0f
            // a slow drift into the picture
            if (deep) backdrop.animate().scaleX(1.07f).scaleY(1.07f).setDuration(22_000).setInterpolator(null).start()
        }.start()
    }

    // ---------- search ----------

    private fun askSearch() {
        Popup.text(this, "Search", query, "Title, actor or genre") { v ->
            query = v
            tab = 0
            filter = FilmFilter()
            tonight = null
            build(null)
            scroll.scrollTo(0, 0)
        }
    }

    // ---------- details ----------

    /** What the cursor was on when a title's page was opened from the library: it goes back there. */
    private var openedFrom: View? = null

    private fun openDetails(t: MediaLib.Title) {
        if (details == null) openedFrom = currentFocus
        val app = applicationContext
        val folders = only
        Bg.run({ MediaLib.items(app, t, folders) }) { items -> if (items != null && items.isNotEmpty()) showDetails(t, items) }
    }

    private fun showDetails(t: MediaLib.Title, items: List<MediaLib.Item>) {
        val again = detailsTitle?.key == t.key
        closeDetails(focus = false)
        val panel = ColScroller(this).apply {
            setPadding(dp(Edge.SIDE), 0, 0, 0)
            background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(0xF70B0C10.toInt(), 0xE60B0C10.toInt(), 0x990B0C10.toInt()))
            isClickable = true
        }
        FocusGlide.install(panel)
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; clipChildren = false; setPadding(0, dp(Edge.TOP), 0, dp(Edge.BOTTOM)) }
        panel.addView(col, FrameLayout.LayoutParams(-1, -2))
        val logo = ImageView(this).apply { scaleType = ImageView.ScaleType.FIT_START }
        val name = label(t.title, 28f, C.TEXT, bold = true)
        col.addView(logo, LinearLayout.LayoutParams(dp(300f), dp(100f)))
        col.addView(name)
        logo(t, logo, name) { detailsTitle?.key == t.key }
        if (t.original.isNotBlank() && t.original != t.title) col.addView(label(t.original, 13f, C.TEXT2), LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(4f) })
        col.addView(label(metaOf(t), 13f, C.TEXT2), LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(6f) })
        if (t.overview.isNotBlank()) col.addView(label(t.overview, 14f, 0xFFD9D7D2.toInt()).apply { maxLines = 6; ellipsize = android.text.TextUtils.TruncateAt.END; setLineSpacing(0f, 1.1f) },
            LinearLayout.LayoutParams(dp(660f), -2).apply { topMargin = dp(10f) })

        val ids = items.map { it.id }.toLongArray()
        val buttons = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val next = MediaLib.next(items)
        val nextItem = items[next]
        val play = pill(when {
            nextItem.position > 0 && !nextItem.watched -> Lang.tr("Continue") + " · " + clock(nextItem.position)
            t.series -> Lang.tr("Play") + " · S${nextItem.season}E${nextItem.episode}"
            else -> Lang.tr("Play")
        })
        play.setOnClickListener { PlayerActivity.play(this, ids, next) }
        buttons.addView(play)
        fun button(text: String, act: () -> Unit) = pill(text).also {
            it.setOnClickListener { act() }
            buttons.addView(it, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(12f) })
        }
        if (nextItem.position > 0) button("From the start") { PlayerActivity.play(this, ids, next, 0L) }
        val all = items.all { it.watched }
        if (!kids) {
            button(if (all) "Mark as not watched" else "Mark as watched") {
                MediaLib.setWatched(this, items, !all)
                val app = applicationContext
                Bg.slow({ WatchShare.push(app) }) { }
                closeDetails()
                reload(keepFocus = true)
            }
            if (MagnusServer.paired(this)) button("Soundtrack") { soundtrack(t) }
        }
        col.addView(buttons, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(18f) })

        if (t.series) {
            val seasons = items.mapNotNull { it.season }.distinct().sorted()
            val tabs = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            val tabIds = seasons.associateWith { View.generateViewId() }
            var shown: Int? = null
            fun showSeason(s: Int) {
                if (shown == s && list.childCount > 0) return
                shown = s
                list.removeAllViews()
                items.withIndex().filter { it.value.season == s }.forEach { (i, e) ->
                    // up from the first episode: back to this season's tab, not whichever tab is nearest
                    list.addView(episodeRow(e) { PlayerActivity.play(this, ids, i) }.apply { nextFocusUpId = if (list.childCount == 0) tabIds.getValue(s) else View.NO_ID })
                }
            }
            for (s in seasons) {
                val tab = pill(Lang.tr("Season $s")).apply { id = tabIds.getValue(s) }
                tab.setOnClickListener { showSeason(s) }
                val paint = tab.onFocusChangeListener
                tab.setOnFocusChangeListener { v, f ->
                    paint.onFocusChange(v, f)
                    if (f) showSeason(s)
                }
                tabs.addView(tab, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(10f) })
            }
            val tabRow = RowScroller(this).apply { addView(tabs) }
            col.addView(tabRow, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(18f) })
            col.addView(list, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10f); rightMargin = dp(Edge.SIDE) })
            showSeason(nextItem.season ?: seasons.firstOrNull() ?: 1)
        }
        addCast(col, t)
        val byKey = titles.associateBy { it.key }
        addRow(col, Lang.tr("Like this in the library"), FilmList.similar(t.film(), titles.map { it.film() }).mapNotNull { byKey[it.key] })

        root.addView(panel, FrameLayout.LayoutParams(-1, -1))
        details = panel
        detailsTitle = t
        // the scene behind it is this title's (it may have been opened from another one's page)
        if (heroKey != t.key) hero(t)
        // the cursor stays in the panel: the posters behind it cannot be reached
        page.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        // nor seen: only the scene stays behind the title's page
        page.alpha = 0f
        if (!again) {
            panel.alpha = 0f
            panel.translationX = -dp(30f).toFloat()
            panel.animate().alpha(1f).translationX(0f).setDuration(260).setInterpolator(DecelerateInterpolator(2f)).start()
        }
        play.requestFocus()
    }

    /** Who plays in it, with their faces; OK on one shows what else there is with them. */
    private fun addCast(col: LinearLayout, t: MediaLib.Title) {
        if (t.people.isEmpty()) {
            if (t.cast.isNotBlank()) col.addView(label(Lang.tr("Cast: ") + t.cast, 13f, C.TEXT2).apply { maxLines = 2 }, LinearLayout.LayoutParams(dp(660f), -2).apply { topMargin = dp(16f) })
            return
        }
        col.addView(label("Cast", 15f, C.TEXT, bold = true), LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(22f) })
        val line = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; clipChildren = false }
        for (p in t.people) {
            val one = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                isFocusable = true
                isClickable = true
                setPadding(dp(6f), dp(8f), dp(6f), dp(8f))
                setOnFocusChangeListener { v, f -> v.background = if (f) Look.frame(this@MediaActivity, dp(12f).toFloat()) else null }
                setOnClickListener { closeDetails(); lookFor(p.name) }
            }
            val face = ImageView(this).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                background = rounded(0xFF2A2D38.toInt(), dp(38f).toFloat())
                clipToOutline = true
                if (p.photo == null) { setImageResource(R.drawable.ic_person); setColorFilter(0x66FFFFFF); val pad = dp(20f); setPadding(pad, pad, pad, pad) }
            }
            p.photo?.let { path -> MediaLib.load(this, path, "w185", dp(76f)) { b -> if (b != null && !isFinishing) face.setImageBitmap(b) } }
            one.addView(face, LinearLayout.LayoutParams(dp(76f), dp(76f)))
            fun words(s: String, size: Float, color: Int, bold: Boolean) = label(s, size, color, bold = bold).apply { gravity = Gravity.CENTER; maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END }
            one.addView(words(p.name, 12f, C.TEXT, true), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(7f) })
            if (p.part.isNotBlank()) one.addView(words(p.part, 11f, C.TEXT2, false), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(2f) })
            line.addView(one, LinearLayout.LayoutParams(dp(104f), -2).apply { rightMargin = dp(6f) })
        }
        col.addView(RowScroller(this).apply { setPadding(0, dp(6f), dp(Edge.SIDE), dp(6f)); addView(line) }, LinearLayout.LayoutParams(-1, -2))
    }

    private fun lookFor(text: String) {
        query = text
        tab = 0
        filter = FilmFilter()
        tonight = null
        build(null)
        scroll.reset()
    }

    /** The film's music: its title goes to a Magnus app of the owner's choice, which opens its search with it. */
    private fun soundtrack(t: MediaLib.Title) {
        val app = applicationContext
        fun <T> ask(work: () -> T, then: (T) -> Unit) = Bg.slow({
            try { work() to null } catch (e: MusicTrouble) { null to e.message } catch (e: java.io.IOException) { null to "The Magnus server does not answer." }
        }) { r ->
            if (isFinishing) return@slow
            val got = r?.first
            if (got != null) then(got) else FilmMenu.toast(this, r?.second ?: "The Magnus server does not answer.")
        }
        ask({ FilmMusic.devices(app) }) { list ->
            if (list.isEmpty()) { FilmMenu.toast(this, "Open the newest Magnus app once on your phone or computer, then it can be chosen here."); return@ask }
            val last = FilmMusic.device(this)
            // the one used last comes first
            val sorted = list.sortedByDescending { it.id == last }
            Popup.menu(this, Lang.tr("Look for the soundtrack on"), sorted.map { it.name + (if (it.online) "" else " · " + Lang.tr("not open now")) }) { i ->
                val d = sorted[i]
                FilmMusic.setDevice(this, d.id)
                ask({ FilmMusic.show(app, d.id, FilmMusic.words(t.title, t.original)) }) { shown ->
                    FilmMenu.toast(this, if (shown) Lang.tr("The search is open on: ") + d.name else Lang.tr("It will be there when Magnus is opened on: ") + d.name)
                }
            }
        }
    }

    private fun episodeRow(e: MediaLib.Item, onPlay: () -> Unit): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10f), dp(8f), dp(10f), dp(8f))
            isFocusable = true
            isClickable = true
            background = rounded(0x00000000, dp(10f).toFloat())
            setOnFocusChangeListener { v, f -> v.background = if (f) Look.frame(this@MediaActivity, dp(10f).toFloat()) else null }
            setOnClickListener { onPlay() }
        }
        val still = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP; background = rounded(0x22FFFFFF, dp(6f).toFloat()); clipToOutline = true }
        row.addView(still, LinearLayout.LayoutParams(dp(128f), dp(72f)))
        e.still?.let { p ->
            val app = applicationContext
            MediaLib.load(app, p, "w300", dp(128f)) { b -> if (b != null) still.setImageBitmap(b) }
        }
        val text = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        text.addView(label("${e.episode}. " + (e.name ?: Lang.tr("Episode ${e.episode}")), 14f, C.TEXT, bold = true).apply { maxLines = 1 })
        val state = when {
            e.watched -> Lang.tr("Watched")
            e.position > 0 && e.duration > 0 -> Lang.tr("${e.position * 100 / e.duration}% watched")
            else -> ""
        }
        text.addView(label(listOf(state, e.overview ?: "").filter { it.isNotBlank() }.joinToString(" · "), 12f, C.TEXT2).apply { maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(3f) })
        row.addView(text, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(14f) })
        return row
    }

    private fun closeDetails(focus: Boolean = true): Boolean {
        val d = details ?: return false
        details = null
        detailsTitle = null
        root.removeView(d)
        page.descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
        page.alpha = 1f
        if (focus) {
            val from = openedFrom
            (from?.takeIf { it.isAttachedToWindow && it.isShown } ?: allCards().firstOrNull { it.title.key == (from as? PosterCard)?.title?.key }
                ?: allCards().firstOrNull { it.title.key == heroKey } ?: offerButtons.getChildAt(0)?.takeIf { it.isShown } ?: search).requestFocus()
        }
        return true
    }

    private fun clock(ms: Long): String {
        val s = ms / 1000
        return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
    }

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        // the release of the OK that opened the library is not a button of its own
        if (e.action == KeyEvent.ACTION_DOWN) curtain?.let { c ->
            curtain = null
            // the first button only draws it aside at once; Back leaves the library as always
            if (c.skip() && e.keyCode != KeyEvent.KEYCODE_BACK) return true
        }
        if (e.keyCode == KeyEvent.KEYCODE_BACK && details != null) {
            if (e.action == KeyEvent.ACTION_UP) closeDetails()
            return true
        }
        if (e.keyCode == KeyEvent.KEYCODE_BACK && e.action == KeyEvent.ACTION_UP && !e.isCanceled && plain()) return true
        if (e.keyCode == KeyEvent.KEYCODE_SEARCH && e.action == KeyEvent.ACTION_UP) { askSearch(); return true }
        return super.dispatchKeyEvent(e)
    }

    companion object {
        /** The offer's height with the cursor on its buttons, and among the posters. */
        private const val HIGH = 232f
        private const val LOW = 172f
        /** Posters in a line of the filter's results. */
        private const val GRID = 7
        private val SORTS = listOf(FilmSort.ADDED to "Newest here first", FilmSort.TITLE to "By title", FilmSort.RATING to "Best rated first", FilmSort.YEAR to "Newest film first", FilmSort.LENGTH to "Shortest first")

        /** Plays [t] from where it was left; [folders] as in [MediaLib.titles]. */
        fun playOn(act: Activity, t: MediaLib.Title, folders: Set<String>? = null) {
            val app = act.applicationContext
            Bg.run({ MediaLib.items(app, t, folders) }) { items ->
                if (!items.isNullOrEmpty() && !act.isFinishing) PlayerActivity.play(act, items.map { it.id }.toLongArray(), MediaLib.next(items))
            }
        }

        fun open(ctx: Context) = ctx.startActivity(Intent(ctx, MediaActivity::class.java))

        /** The 3D effects switch (Settings › Library); on unless turned off. */
        fun threeD(ctx: Context) = Prefs.of(ctx).getBoolean("media_3d", true)
    }
}

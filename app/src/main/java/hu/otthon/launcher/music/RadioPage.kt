package hu.otthon.launcher.music

import hu.otthon.launcher.R
import hu.otthon.launcher.ui.HeadButton
import hu.otthon.launcher.ui.Edge
import android.app.Activity
import android.graphics.Bitmap
import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import hu.otthon.launcher.base.Prefs
import hu.otthon.launcher.core.Lang
import hu.otthon.launcher.core.Radio
import hu.otthon.launcher.core.Station
import hu.otthon.launcher.core.Strip
import hu.otthon.launcher.core.Tower
import hu.otthon.launcher.ui.C
import hu.otthon.launcher.ui.FocusGlide
import hu.otthon.launcher.ui.Look
import hu.otthon.launcher.ui.Popup
import hu.otthon.launcher.ui.dp
import hu.otthon.launcher.ui.pill
import hu.otthon.launcher.ui.rounded

/**
 * The radio: what is on the air in a town by its frequency, and the stations of the internet by
 * their place on the earth, on the scale of a receiver ([RadioView]) or as a list ([StationList]).
 * Only the listener's choices (scale or list, which band) are kept on the TV; the stations, their
 * logos and the favourites come from the server every time.
 */
class RadioPage(private val screen: Activity, corner: View, private val does: Does) : FrameLayout(screen) {
    /** What the page needs from the music screen. The answers come back on the main thread. */
    interface Does {
        fun logo(icon: String, width: Int, done: (Bitmap?) -> Unit)
        /** Null: it did not work out, for this reason. */
        fun <T> ask(work: (RadioDesk) -> T, done: (T?, String) -> Unit)
        fun play(station: Station)
        fun elsewhere(station: Station)
        fun stop()
    }

    private companion object {
        const val BAND = "radio_band"
        const val LAND = "radio_land"
        const val LIST = "radio_list"
        const val AIR = "air"
        const val HOME = "HU"
        const val WORLD = "world"
        /** The scale shows the most heard ones: hundreds of stations are a long way to turn. */
        const val MOST = 60
    }

    private val prefs = Prefs.of(screen)
    /** "air", "world" or a country's code. */
    private var band = prefs.getString(BAND, AIR) ?: AIR
    /** The band of the internet that the switch goes back to. */
    private var net = if (band == AIR) HOME else band
    private var land = prefs.getString(LAND, "").orEmpty()
    private var asList = prefs.getBoolean(LIST, false)
    private var kind = ""
    private var search = ""

    private var tower: Tower? = null
    private var kept: List<Station> = emptyList()
    /** The answers so far, by what was asked. */
    private val found = HashMap<String, RadioDesk.Found>()
    private val asking = HashSet<String>()
    private var trouble = ""
    private var airAsked = false
    /** The station the needle was at, by band. */
    private val places = HashMap<String, String>()
    private var chosen: Station? = null
    /** The needle is to go to this station as soon as it is on the scale. */
    private var aim: Station? = null
    private var now: NowPlaying? = null

    private val logos = Logos(screen, does)
    private val actions: StationsView.Does = object : StationsView.Does {
        override fun play(station: Station) {
            reach(station)
            does.play(station)
            postDelayed({ if (views().any { it.opening == station.url }) { views().forEach { it.opening = null; it.invalidate() } } }, 12_000)
        }
        override fun stop() = does.stop()
        override fun menu(station: Station) = this@RadioPage.menu(station)
        override fun more() = readMore()
        override fun about(station: Station) = this@RadioPage.about(station)
        override fun keep(station: Station) = this@RadioPage.keep(station)
        override fun flip() = this@RadioPage.flip()
    }
    private val dial: RadioView = RadioView(screen, logos, actions)
    private val list: StationList = StationList(screen, logos, actions)
    private fun views(): List<StationsView> = listOf(dial, list)
    private val view: StationsView get() = if (asList) list else dial

    private val stage = FrameLayout(screen)
    private val air: TextView = band("FM") { go(AIR) }
    private val home: TextView = band(landOf(HOME)) { go(HOME) }
    private val world: TextView = band("The whole world") { go(WORLD) }
    private val other: TextView = band("Another country…") { chooseLand() }
    private val narrow: TextView = screen.pill("All kinds", null) { if (band == AIR) chooseTown() else chooseKind() }
    private val clear = screen.pill("", null) { look("") }.apply { visibility = GONE; maxWidth = screen.dp(130f); ellipsize = TextUtils.TruncateAt.END }
    private val change = screen.pill("List", null) { swap() }

    private fun band(text: String, act: () -> Unit): TextView = screen.pill(text, null) { act() }.apply {
        val painted = onFocusChangeListener
        setOnFocusChangeListener { v, f -> painted?.onFocusChange(v, f); if (!f) paint() }
    }

    init {
        // what is under the page must not take the focus
        isClickable = true
        setBackgroundColor(0xFF1A1B1E.toInt())
        addView(stage, LayoutParams(-1, -1))
        val head = LinearLayout(screen).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; clipChildren = false; setPadding(screen.dp(Edge.SIDE), screen.dp(Edge.TOP), screen.dp(Edge.SIDE), 0) }
        fun put(v: View, left: Float) = head.addView(v, LinearLayout.LayoutParams(-2, screen.dp(Edge.HEAD)).apply { leftMargin = screen.dp(left) })
        put(air, 0f); put(home, 6f); put(world, 6f); put(other, 6f)
        put(narrow, 16f)
        head.addView(HeadButton(screen, R.drawable.ic_search, "Search").apply { setOnClickListener { typed() } }, LinearLayout.LayoutParams(-2, screen.dp(Edge.HEAD)).apply { leftMargin = screen.dp(6f) })
        put(clear, 6f); put(change, 6f)
        head.addView(View(screen), LinearLayout.LayoutParams(0, 1, 1f))
        head.addView(corner)
        clipChildren = false
        addView(head, LayoutParams(-1, screen.dp(Edge.TOP + Edge.HEAD)))
        // the page hides the screen's own cursor: the buttons have one here
        FocusGlide.install(head)
        place()
        refresh(true)
    }

    val start: View get() = view

    // ---------- reading ----------

    fun load() {
        does.ask({ it.kept() }) { r, _ -> if (r != null) { kept = r; refresh(false) } }
        readAir("")
    }

    private fun readAir(town: String) {
        does.ask({ it.air(town) }) { r, why ->
            if (r != null && r.waves.isNotEmpty()) tower = r
            else if (town.isNotEmpty()) toast(why)
            airAsked = true
            // a server that knows no frequencies (before 1.18): the country's stations instead
            if (tower == null && band == AIR) band = HOME
            refresh(true)
            aim?.let(::reach)
        }
    }

    private val key: String get() = "$band $kind $search"

    private fun read(from: Int) {
        val k = key
        if (band == AIR || !asking.add("$k $from")) return
        val country = if (band == WORLD) "" else band
        val text = search
        val tag = kind
        does.ask({ it.search(text, country, tag, from) }) { r, why ->
            asking.remove("$k $from")
            val had = found[k]
            if (r != null) found[k] = if (from == 0 || had == null) r else RadioDesk.Found((had.stations + r.stations).distinctBy { it.url }, r.next, r.more)
            // no use asking for the next part again and again
            else if (had != null) found[k] = RadioDesk.Found(had.stations, had.next, false)
            if (k != key) return@ask
            trouble = if (had == null) why else ""
            // a name that this country does not have is looked for in the whole world
            if (r != null && r.stations.isEmpty() && from == 0 && text.isNotEmpty() && band != WORLD && mine().isEmpty()) go(WORLD, false)
            else refresh(had == null)
        }
    }

    private fun readMore() { found[key]?.takeIf { it.more }?.let { read(it.next) } }

    /** The favourites that belong to what is shown, whether many others hear them or not. */
    private fun mine(): List<Station> = if (kind.isNotEmpty()) emptyList() else kept.filter { belongs(it) && Radio.named(it.name, search) }

    private fun belongs(s: Station) = band == WORLD || s.code == band || s.code.isEmpty() && s.country == (if (band == HOME) "Hungary" else landOf(band))

    /** Shows what is known; [fresh]: it is something else than before. */
    private fun refresh(fresh: Boolean) {
        paint()
        val got = found[key]
        val waves = tower?.waves?.filter { Radio.named(it.name, search) }
        val strip: Strip
        val rows: List<StationList.Row>
        if (band == AIR) {
            strip = if (waves == null) Strip.EMPTY else Strip.of(Tower(tower!!.place, tower!!.places, waves))
            rows = strip.spots.map { StationList.Row(it.station, it.name, it.icon, it.mhz, it.place) }
        } else {
            if (got == null && trouble.isEmpty()) read(0)
            val all = got?.stations.orEmpty()
            val here = chosen?.takeIf { c -> aim != null || belongs(c) && kind.isEmpty() && search.isEmpty() || all.any { it.url == c.url } }
            val name = landOf(band)
            strip = if (got == null) Strip.EMPTY else Strip.of(mine() + all.take(MOST) + listOfNotNull(here), tr("Place not known")) { landOf(it).ifEmpty { if (band == WORLD) "" else name } }
            rows = if (got == null) emptyList() else (mine() + all).distinctBy { it.url }.map { StationList.Row(it, it.name, it.icon, 0.0, "") }
        }
        val note = when {
            strip.spots.isNotEmpty() -> ""
            band == AIR -> if (airAsked) "No station was found." else "Loading…"
            got == null -> trouble.ifEmpty { "Loading…" }
            else -> "No station was found."
        }
        val live = live(now)
        val to = if (fresh) live?.takeIf { strip.find(it) >= 0 } ?: places[band] ?: chosen?.url else dial.under
        dial.show(strip, to)
        if (aim?.let(dial::tune) == true) aim = null
        dial.keys(kept)
        dial.switch(band == AIR, tower != null)
        list.show(rows, fresh)
        if (fresh && live != null) list.goTo(live)
        views().forEach { it.note = note; it.kept = kept.mapTo(HashSet()) { s -> s.url } }
    }

    // ---------- choosing ----------

    /**
     * The needle goes to a station that was started, wherever that was. One that is not on the
     * scale shown brings its own: over the air, its country's, or the whole world's.
     */
    private fun reach(s: Station) {
        chosen = s
        aim = null
        if (asList || dial.tune(s)) return
        aim = s
        // over the air comes first, and it is not known yet
        if (!airAsked) return
        search = ""
        kind = ""
        go(when {
            tower?.let { Strip.of(it).find(s) >= 0 } == true -> AIR
            s.code == HOME -> HOME
            land.isNotEmpty() && s.code == land -> land
            band != AIR && belongs(s) -> band
            else -> WORLD
        }, false)
    }

    /** [keep]: the listener chose it, and it is the one next time too. */
    private fun go(to: String, keep: Boolean = true) {
        if (keep) { aim = null; dial.leaveKeys() }
        dial.under?.let { places[band] = it }
        band = to
        if (to != AIR) net = to
        trouble = ""
        if (keep) prefs.edit().putString(BAND, to).apply()
        refresh(true)
    }

    /** The switch on the front: the cursor stays on it. */
    private fun flip() {
        dial.staying { go(if (band == AIR) net else AIR) }
    }

    private fun look(text: String) {
        search = text
        trouble = ""
        aim = null
        dial.leaveKeys()
        // over the air there are few: the directory of the country knows more
        if (text.isNotEmpty() && band == AIR && tower?.waves?.none { Radio.named(it.name, text) } != false) go(HOME, false) else refresh(true)
        if (text.isEmpty()) {
            val was = prefs.getString(BAND, AIR) ?: AIR
            if (was != band && (was != AIR || tower != null)) go(was, false)
        }
        view.requestFocus()
    }

    private fun typed() = Popup.text(screen, "Search radio stations", search, "Name of a station") { look(it) }

    private fun chooseTown() {
        val t = tower ?: return
        Popup.menu(screen, "Town", t.places, t.places.indexOf(t.place)) { readAir(t.places[it]); view.requestFocus() }
    }

    private fun chooseKind() {
        Popup.menu(screen, "Genre", Radio.KINDS.map { it.second }, Radio.KINDS.indexOfFirst { it.first == kind }) {
            kind = Radio.KINDS[it].first
            trouble = ""
            refresh(true)
            view.requestFocus()
        }
    }

    private fun chooseLand() {
        does.ask({ it.countries() }) { r, why ->
            if (r == null) return@ask toast(why)
            Popup.menu(screen, "Country", r.map { landOf(it) }, r.indexOf(land)) {
                land = r[it]
                prefs.edit().putString(LAND, land).apply()
                go(land)
                view.requestFocus()
            }
        }
    }

    private fun swap() {
        asList = !asList
        prefs.edit().putBoolean(LIST, asList).apply()
        val at = if (asList) dial.station else list.station
        place()
        if (at != null) if (asList) list.goTo(at.url) else reach(at)
        view.requestFocus()
    }

    private fun place() {
        stage.removeAllViews()
        stage.addView(view, LayoutParams(-1, -1))
        change.text = if (asList) "Dial" else "List"
    }

    private fun paint() {
        air.visibility = if (tower == null && airAsked) GONE else VISIBLE
        // the first of the line starts at the edge, whichever it is
        home.layoutParams = (home.layoutParams as? LinearLayout.LayoutParams)?.apply { leftMargin = if (air.visibility == GONE) 0 else context.dp(6f) }
        air.text = tower?.let { "FM · ${it.place}" } ?: "FM"
        other.text = if (land.isNotEmpty() && band == land && band != HOME) landOf(land) else "Another country…"
        narrow.text = if (band == AIR) "Town" else Radio.KINDS.first { it.first == kind }.second
        clear.text = "✕  $search"
        clear.visibility = if (search.isEmpty()) GONE else VISIBLE
        val on = when (band) { AIR -> air; HOME -> home; WORLD -> world; else -> other }
        for (p in listOf(air, home, world, other)) if (!p.isFocused)
            // the open band keeps a light edge, as the tabs do
            p.background = Look.choice(context, p === on)
    }

    private fun menu(s: Station) {
        val liked = kept.any { it.url == s.url }
        Popup.menu(screen, s.name, listOf("Play now", if (liked) "Remove from favourites" else "Add to favourites", "About this station", "Play on another player…")) { which ->
            when (which) {
                0 -> actions.play(s)
                1 -> keep(s)
                2 -> about(s)
                else -> does.elsewhere(s)
            }
        }
    }

    private fun keep(s: Station) {
        val liked = kept.any { it.url == s.url }
        does.ask({ it.keep(s, !liked) }) { r, why -> if (r != null) { kept = r; refresh(false) } else toast(why) }
    }

    private fun about(s: Station) = does.ask({ it.about(s, Lang.locale.language) }) { r, _ ->
        val air = s.fm.sortedBy { it.second }.take(16).joinToString(", ") { (f, town) -> "$town ${Radio.mhz(f)}" }
        val words = listOf(
            listOf(landOf(s), if (s.guess) "" else s.city, tr(Radio.kind(s.genre)), s.detail).filter { it.isNotEmpty() }.joinToString("  ·  "),
            if (r.isNullOrBlank()) tr("Nothing more is known about this station.") else Radio.shorten(r, 700) + "\n" + tr("Wikipedia, CC BY-SA"),
            if (air.isEmpty()) "" else tr("On the air") + ": " + air,
        )
        Popup.read(screen, s.name, words.filter { it.isNotEmpty() }.joinToString("\n\n"))
    }

    private fun toast(why: String) { if (why.isNotEmpty()) android.widget.Toast.makeText(screen, tr(why), android.widget.Toast.LENGTH_SHORT).show() }

    // ---------- what plays, and the remote ----------

    private fun live(n: NowPlaying?): String? = n?.takeIf { it.active }?.uri?.removePrefix("magnus:track/")?.takeIf { it.startsWith("radio:") }?.removePrefix("radio:")

    fun now(n: NowPlaying?) {
        val was = live(now)
        now = n
        val live = live(n)
        for (v in views()) {
            v.now(n)
            v.live = live
            if (v.opening == live) v.opening = null
            // the station's name stands in the artist's place when it says what it plays
            v.song = if (live != null && !n!!.artist.isBlank()) n.title else ""
        }
        // what plays is under the needle, also when somebody else chose it; a hand on the dial goes first
        if (live != null && live != was && android.os.SystemClock.uptimeMillis() - touched > 6000 && chosen?.url != live) {
            dial.leaveKeys()
            reach(kept.firstOrNull { it.url == live } ?: Station(live, n!!.artist.ifBlank { n.title }, n.picture?.substringAfterLast('/')?.substringBefore('?').orEmpty()))
        }
    }

    private var touched = 0L

    /** True: the press was for the picture. */
    fun key(e: KeyEvent): Boolean {
        touched = android.os.SystemClock.uptimeMillis()
        val v = view
        if (!v.isFocused) {
            // the picture lies behind the buttons, not under them: the way down is shown here
            if (e.keyCode != KeyEvent.KEYCODE_DPAD_DOWN || !hasFocus()) return false
            if (e.action == KeyEvent.ACTION_DOWN) v.requestFocus()
            return true
        }
        return v.key(e) { (when (band) { AIR -> air; HOME -> home; WORLD -> world; else -> other }).requestFocus() }
    }

    /** One step back within the picture; false: there is none, the page closes. */
    fun back(): Boolean {
        if (view.isFocused && view.back()) return true
        if (search.isEmpty()) return false
        look("")
        return true
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        logos.clear()
    }
}

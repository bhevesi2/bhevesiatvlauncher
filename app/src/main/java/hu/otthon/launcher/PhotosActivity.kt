package hu.otthon.launcher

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
import hu.otthon.launcher.base.Config
import hu.otthon.launcher.base.ConfigStore
import hu.otthon.launcher.base.CrashLog
import hu.otthon.launcher.base.LowRam
import hu.otthon.launcher.core.Immich
import hu.otthon.launcher.core.Lang
import hu.otthon.launcher.core.Schema
import hu.otthon.launcher.kids.Profile
import hu.otthon.launcher.photos.PhotoCard
import hu.otthon.launcher.photos.Photos
import hu.otthon.launcher.ui.C
import hu.otthon.launcher.ui.ColScroller
import hu.otthon.launcher.ui.Look
import hu.otthon.launcher.ui.Popup
import hu.otthon.launcher.ui.RowScroller
import hu.otthon.launcher.ui.dp
import hu.otthon.launcher.ui.label
import hu.otthon.launcher.ui.rounded
import hu.otthon.launcher.ui.rowsAtTop
import java.time.LocalDate

/**
 * The photos on the home server (Immich). The chosen photo fills the screen behind its date and
 * place; below, rows: On this day (one row for each year it happened), the albums, the people,
 * then the months, newest first, more of them as the cursor goes down.
 *
 * Whose photos: everyone's, the TV's own account's, or a partner's: the pill at the top, kept
 * for next time. An album or a person opens the same screen with only theirs. OK on a photo
 * opens it full screen (◀ ▶ through its month); Hold OK starts a slideshow from it.
 *
 * In the kids profile: only the albums a grown-up chose, nothing to change.
 */
class PhotosActivity : Activity() {
    private lateinit var root: FrameLayout
    private lateinit var page: LinearLayout
    private lateinit var backdrop: ImageView
    private lateinit var backdropNext: ImageView
    private lateinit var heroTitle: TextView
    private lateinit var heroMeta: TextView
    private lateinit var rows: LinearLayout
    private lateinit var scroll: ColScroller
    private lateinit var status: TextView
    private var whosePill: TextView? = null
    private val main = android.os.Handler(android.os.Looper.getMainLooper())

    private var albumId: String? = null
    private var personId: String? = null
    /** The kids profile: the albums it may see; null: the grown-ups' photos. */
    private var kidsAlbums: Set<String>? = null
    private val kids get() = kidsAlbums != null
    private var whose = Immich.Whose.ALL
    private var names: Map<String, String> = emptyMap()

    /** The months not shown yet, and the month rows waiting for their photos. */
    private val months = ArrayList<Immich.Bucket>()
    private var monthsShown = 0
    private var heroKey: String? = null
    private var pendingBackdrop: String? = null
    /** Nothing to put the cursor on yet: the first month that comes takes it. */
    private var focusPending = false
    /** The rows stop whole at the top once there are rows (an empty page has nothing to stop). */
    private var rowsStop = false
    /** Why there is nothing to show, in place of the rows. */
    private var emptyBox: View? = null
    /** The page says the server is not connected: back from the settings, it looks again. */
    private var notSetUp = false

    // search and filters: words (smart search: what is in the photo) and/or the filters
    private var query = ""
    private var filters = Immich.Filters()
    private var searchPill: TextView? = null
    private var filterPill: TextView? = null
    /** What the last search found (the slideshow shows these while searching). */
    private var results: List<Immich.Asset> = emptyList()
    /** The years and the people the filters offer, from what was read last. */
    private var knownYears: List<Int> = emptyList()
    private var knownPeople: List<Immich.Person> = emptyList()
    private val searching get() = query.isNotBlank() || !filters.isEmpty
    private val bigWidth get() = if (LowRam.on) 1280 else 1920
    private val cardH get() = dp(124f)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        CrashLog.install(this)
        LowRam.init(this)
        val cfg = Config.load(this)
        val json = ConfigStore.read(this)
        kidsAlbums = if (Profile.kids(this, cfg)) Schema.photosKidsAlbums.get(json).toSet() else null
        if (kidsAlbums?.isEmpty() == true) { finish(); return }
        albumId = intent.getStringExtra("album")
        personId = intent.getStringExtra("person")
        if (kids && albumId != null && albumId !in kidsAlbums!!) { finish(); return }
        whose = Photos.whose(this)
        names = Photos.names(this)

        root = FrameLayout(this).apply { setBackgroundColor(0xFF0B0C10.toInt()) }
        backdrop = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        backdropNext = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP; alpha = 0f }
        root.addView(backdrop, FrameLayout.LayoutParams(-1, -1))
        root.addView(backdropNext, FrameLayout.LayoutParams(-1, -1))
        root.addView(View(this).apply {
            background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(0xE60B0C10.toInt(), 0x990B0C10.toInt(), 0x000B0C10))
        }, FrameLayout.LayoutParams(-1, -1))
        root.addView(View(this).apply {
            background = GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP, intArrayOf(0xFF0B0C10.toInt(), 0xE60B0C10.toInt(), 0x000B0C10))
        }, FrameLayout.LayoutParams(-1, dp(440f), Gravity.BOTTOM))

        page = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; clipChildren = true }
        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        top.addView(ImageView(this).apply { setImageResource(R.drawable.ic_picture); setColorFilter(0xFFFAC775.toInt()) },
            LinearLayout.LayoutParams(dp(20f), dp(20f)).apply { rightMargin = dp(8f) })
        val title = intent.getStringExtra("name") ?: Lang.tr("Photos")
        top.addView(label(title, 14f, C.TEXT, bold = true).apply { maxLines = 1 })
        top.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        status = label("", 10f, C.TEXT2)
        top.addView(status, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(14f) })
        // search by words and narrow by filters (not in the kids profile)
        if (!kids) {
            val sp = pill("Search")
            sp.setOnClickListener { askSearch() }
            searchPill = sp
            top.addView(sp, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(12f) })
            val fp = pill("Filter")
            fp.setOnClickListener { chooseFilter() }
            filterPill = fp
            top.addView(fp, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(12f) })
        }
        // whose photos: only where there is more than one person and nothing narrows it already
        if (!kids && albumId == null && personId == null && Photos.partners(this).isNotEmpty()) {
            val p = pill(Lang.tr(Immich.whoseName(whose, Photos.partners(this))) + "  ▾")
            p.setOnClickListener { chooseWhose() }
            whosePill = p
            top.addView(p, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(12f) })
        }
        if (!kids || albumId != null) {
            val play = pill("Slideshow")
            play.setOnClickListener { slideshow() }
            top.addView(play)
        }
        page.addView(top, LinearLayout.LayoutParams(-1, -2).apply { leftMargin = dp(48f); rightMargin = dp(48f); topMargin = dp(24f) })

        val hero = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        heroTitle = label("", 28f, C.TEXT, bold = true).apply { maxLines = 2 }
        heroMeta = label("", 12f, C.TEXT2).apply { maxLines = 2 }
        hero.addView(heroTitle)
        hero.addView(heroMeta, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(6f) })
        page.addView(hero, LinearLayout.LayoutParams(dp(620f), dp(110f)).apply { leftMargin = dp(48f); topMargin = dp(14f) })

        scroll = ColScroller(this).apply { isVerticalScrollBarEnabled = false; clipChildren = false; clipToPadding = false }
        rows = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; clipChildren = false; setPadding(0, dp(6f), 0, dp(60f)) }
        scroll.addView(rows)
        page.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(page, FrameLayout.LayoutParams(-1, -1))
        setContentView(root)
        Photos.refreshSoon(this)
        load()
    }

    override fun onResume() {
        super.onResume()
        CrashLog.entered(this)
        // connected meanwhile in the settings: the photos, not the "not set up" page
        // (made again whole: the pill for whose photos needs the partners just read)
        if (notSetUp && Photos.ready(this)) { notSetUp = false; recreate() }
    }

    override fun onPause() {
        super.onPause()
        CrashLog.left(this)
    }

    override fun onDestroy() {
        main.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= TRIM_MEMORY_UI_HIDDEN) Photos.trim()
    }

    private fun pill(text: String) = label(text, 12f, C.TEXT).apply {
        setPadding(dp(16f), dp(8f), dp(16f), dp(8f))
        background = rounded(C.GLASS, dp(18f).toFloat())
        isFocusable = true
        isClickable = true
        setOnFocusChangeListener { v, f -> v.background = rounded(if (f) 0xFFE9E7E2.toInt() else C.GLASS, dp(18f).toFloat()); (v as TextView).setTextColor(if (f) 0xFF111111.toInt() else C.TEXT) }
    }

    // ---------- reading ----------

    private class Start(
        val months: List<Immich.Bucket>,
        val today: Map<Int, List<Immich.Asset>>,
        val albums: List<Immich.Album>,
        val people: List<Immich.Person>
    )

    private fun load() {
        clearEmpty()
        rows.removeAllViews()
        months.clear()
        monthsShown = 0
        focusPending = false
        notSetUp = !Photos.ready(this)
        if (notSetUp) {
            if (kids) { finish(); return }
            empty("Photos are not set up yet", "Connect the photo server (Immich) in Settings › Media › Photos.", "Open the settings") {
                startActivity(Intent(this, SettingsActivity::class.java).putExtra("sub", "photos"))
            }
            return
        }
        if (searching) { runSearch(); return }
        status.text = Lang.tr("Loading…")
        val app = applicationContext
        val w = whose
        val album = albumId
        val person = personId
        val onlyAlbums = kidsAlbums
        Bg.slow({
            when {
                onlyAlbums != null && album == null ->
                    Start(emptyList(), emptyMap(), Photos.albums(app).filter { it.id in onlyAlbums }, emptyList())
                album != null || person != null ->
                    Start(Photos.buckets(app, w, album, person), emptyMap(), emptyList(), emptyList())
                else -> {
                    val all = Photos.buckets(app, w)
                    val today = try { onThisDay(app, all, w) } catch (e: Exception) { emptyMap() }
                    val albums = try { Photos.albums(app) } catch (e: Exception) { emptyList() }
                    // the faces are the TV's own account's: not shown when only a partner's photos are
                    val people = if (w == Immich.Whose.ALL || w == Immich.Whose.MINE) {
                        try { Photos.people(app) } catch (e: Exception) { emptyList() }
                    } else emptyList()
                    Start(all, today, albums, people)
                }
            }
        }) { s ->
            if (isFinishing) return@slow
            status.text = ""
            if (s == null) {
                empty("The photo server can't be reached", "It may be restarting, or this TV is not on the home network. Try again in a minute.", "Try again") { load() }
                return@slow
            }
            build(s)
        }
    }

    private fun onThisDay(app: Context, all: List<Immich.Bucket>, w: String): Map<Int, List<Immich.Asset>> {
        val today = LocalDate.now()
        val out = sortedMapOf<Int, List<Immich.Asset>>()
        for (b in Immich.onThisDayBuckets(all, today).take(25)) {
            for ((ago, list) in Immich.onThisDay(Photos.month(app, b, w), today)) out[ago] = (out[ago] ?: emptyList()) + list
        }
        return out
    }

    private fun build(s: Start) {
        clearEmpty()
        rows.removeAllViews()
        if (s.months.isNotEmpty()) knownYears = s.months.map { it.year }.distinct().sortedDescending()
        if (s.people.isNotEmpty()) knownPeople = s.people
        if (!rowsStop) { rowsStop = true; scroll.rowsAtTop(rows, dp(22f), dp(18f)) }
        for ((ago, list) in s.today) {
            val day = list.firstOrNull()?.taken?.let { Lang.dtf("MMMM d, yyyy").format(it) } ?: ""
            addPhotoRow(Lang.tr("On this day") + " · " + Lang.tr(Immich.yearsAgo(ago)) + (if (day.isNotEmpty()) "  ·  $day" else ""), list)
        }
        if (s.albums.isNotEmpty()) addAlbumRow(s.albums)
        if (s.people.isNotEmpty()) addPeopleRow(s.people)
        months.addAll(s.months)
        addMonths(if (rows.childCount == 0) 4 else 3)
        if (rows.childCount == 0) {
            empty(if (kids) "No albums for the kids yet" else "No photos here yet",
                if (kids) "A grown-up can choose them in Settings › Media › Photos." else "The phones' backups and the imported photos show here as they arrive.",
                "Try again") { load() }
            return
        }
        val first = firstCard()
        if (first != null) rows.post { first.requestFocus() } else focusPending = true
    }

    private fun empty(title: String, text: String, button: String, action: () -> Unit) {
        clearEmpty()
        rows.removeAllViews()
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        box.addView(label(title, 16f, C.TEXT, bold = true))
        box.addView(label(text, 12f, C.TEXT2).apply { maxWidth = dp(640f) }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(6f) })
        val b = pill(button)
        b.setOnClickListener { action() }
        box.addView(b, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(14f) })
        // in place of the rows, not among them
        scroll.visibility = View.GONE
        page.addView(box, page.indexOfChild(scroll), LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(48f); topMargin = dp(20f) })
        emptyBox = box
        b.requestFocus()
        heroTitle.text = ""
        heroMeta.text = ""
    }

    private fun clearEmpty() {
        emptyBox?.let { page.removeView(it) }
        emptyBox = null
        scroll.visibility = View.VISIBLE
    }

    // ---------- the rows ----------

    private fun header(name: String) {
        rows.addView(label(name, 13f, C.TEXT, bold = true), LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(48f); topMargin = dp(10f) })
    }

    private fun newLine(): Pair<RowScroller, LinearLayout> {
        val rs = RowScroller(this)
        rs.setPadding(dp(48f), dp(12f), dp(48f), dp(16f))
        val line = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; clipChildren = false; clipToPadding = false }
        rs.addView(line, FrameLayout.LayoutParams(-2, cardH))
        rows.addView(rs, LinearLayout.LayoutParams(-1, -2))
        return rs to line
    }

    /** Wide photos wide, tall ones narrow, within reason. */
    private fun widthOf(a: Immich.Asset) = (cardH * a.ratio.coerceIn(0.7f, 1.78f)).toInt()

    /** The most cards a row is made with; the rest are reached in the viewer (◀ ▶). */
    private val perRow get() = if (LowRam.on) 50 else 90

    private fun addPhotoRow(name: String, list: List<Immich.Asset>): LinearLayout? {
        if (list.isEmpty()) return null
        header(name)
        val line = newLine().second
        fillPhotos(line, list)
        return line
    }

    private fun fillPhotos(line: LinearLayout, list: List<Immich.Asset>) {
        line.removeAllViews()
        for ((i, a) in list.take(perRow).withIndex()) {
            val card = PhotoCard(this, a.id, badge = if (a.video) ("▶ " + (a.length ?: "")).trim() else null)
            card.setOnClickListener { PhotoViewerActivity.open(this, list, i, slideshow = false) }
            card.setOnLongClickListener { photoMenu(list, i); true }
            card.setOnFocusChangeListener { v, f ->
                Look.grow(v, f, 1.08f)
                card.focused(f)
                if (f) { near(line, line.indexOfChild(v)); heroPhoto(a); moreMonthsIfNear(line) }
            }
            line.addView(card, LinearLayout.LayoutParams(widthOf(a), cardH).apply { if (i > 0) leftMargin = dp(10f) })
        }
        if (list.size > perRow) {
            val rest = list.size - perRow
            val more = PhotoCard(this, "more", name = Lang.tr("$rest more"))
            more.setOnClickListener { PhotoViewerActivity.open(this, list, perRow, slideshow = false) }
            more.setOnFocusChangeListener { v, f -> Look.grow(v, f, 1.08f); more.focused(f) }
            line.addView(more, LinearLayout.LayoutParams(cardH, cardH).apply { leftMargin = dp(10f) })
        }
        near(line, 0)
    }

    private fun addAlbumRow(albums: List<Immich.Album>) {
        header(Lang.tr("Albums"))
        val line = newLine().second
        for ((i, al) in albums.withIndex()) {
            val card = PhotoCard(this, al.cover ?: "", name = al.name)
            card.setOnClickListener { openAlbum(al) }
            card.setOnFocusChangeListener { v, f ->
                Look.grow(v, f, 1.08f)
                card.focused(f)
                if (f) {
                    near(line, line.indexOfChild(v))
                    heroTitle.text = al.name
                    heroMeta.text = listOfNotNull(Lang.tr("${al.count} photos"), span(al), names[al.owner]?.takeIf { names.size > 1 && al.shared })
                        .joinToString("  ·  ")
                    heroKey = "album:" + al.id
                    al.cover?.let { backdropFor(it) }
                }
            }
            line.addView(card, LinearLayout.LayoutParams((cardH * 1.4f).toInt(), cardH).apply { if (i > 0) leftMargin = dp(12f) })
        }
        near(line, 0)
    }

    private fun span(al: Immich.Album): String? {
        val s = al.start ?: return null
        val e = al.end ?: s
        return if (s.year == e.year) "${s.year}" else "${s.year}–${e.year}"
    }

    private fun addPeopleRow(people: List<Immich.Person>) {
        header(Lang.tr("People"))
        val line = newLine().second
        for ((i, p) in people.withIndex()) {
            val card = PhotoCard(this, "face_" + p.id, round = true, name = p.name)
            card.setOnClickListener { openPerson(p) }
            card.setOnFocusChangeListener { v, f ->
                Look.grow(v, f, 1.08f)
                card.focused(f)
                if (f) {
                    near(line, line.indexOfChild(v))
                    heroTitle.text = p.name
                    heroMeta.text = ""
                    heroKey = "person:" + p.id
                }
            }
            line.addView(card, LinearLayout.LayoutParams(cardH, cardH).apply { if (i > 0) leftMargin = dp(14f) })
        }
        near(line, 0)
    }

    /** The next [n] months, each a row of its own; their photos come in the background. */
    private fun addMonths(n: Int) {
        val until = minOf(months.size, monthsShown + n)
        while (monthsShown < until) {
            val b = months[monthsShown++]
            header(Immich.monthName(b) + "  ·  " + Lang.tr("${b.count} photos"))
            val line = newLine().second
            line.tag = "month"
            // a stand-in while the month is read, so the cursor has somewhere to go
            line.addView(PhotoCard(this, "").apply { isFocusable = false }, LinearLayout.LayoutParams((cardH * 1.4f).toInt(), cardH))
            val app = applicationContext
            val w = whose
            val album = albumId
            val person = personId
            Bg.slow({ Photos.month(app, b, w, album, person) }) { list ->
                if (isFinishing) return@slow
                if (list.isNullOrEmpty()) { line.removeAllViews(); line.addView(label("Could not be loaded", 11f, C.TEXT2)); return@slow }
                val hadFocus = line.findFocus() != null
                fillPhotos(line, list)
                if (hadFocus || focusPending) { focusPending = false; line.getChildAt(0)?.requestFocus() }
            }
        }
    }

    /** The cursor reached one of the last month rows: the next months are added below. */
    private fun moreMonthsIfNear(line: LinearLayout) {
        if (line.tag != "month" || monthsShown >= months.size) return
        val monthLines = ArrayList<View>()
        for (i in 0 until rows.childCount) {
            val c = rows.getChildAt(i)
            if (c is RowScroller && (c.getChildAt(0) as? LinearLayout)?.tag == "month") monthLines.add(c.getChildAt(0))
        }
        if (monthLines.indexOf(line) >= monthLines.size - 2) addMonths(3)
    }

    private fun firstCard(): View? {
        fun walk(v: View): View? {
            if (v is PhotoCard && v.isFocusable) return v
            if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))?.let { return it }
            return null
        }
        return walk(rows)
    }

    /** The pictures of the cards around [at]: two before, twelve after. */
    private fun near(line: LinearLayout, at: Int) {
        for (i in maxOf(0, at - 2)..minOf(line.childCount - 1, at + 12)) {
            val c = line.getChildAt(i) as? PhotoCard ?: continue
            if (c.asked || c.key.isEmpty() || c.key == "more") continue
            c.asked = true
            if (c.key.startsWith("face_")) {
                val id = c.key.removePrefix("face_")
                Photos.loadFace(this, id, cardH) { b -> if (!isFinishing) c.setPicture(b, true) }
            } else {
                val w = (c.layoutParams?.width ?: cardH).coerceAtLeast(cardH)
                val kept = Photos.cached(c.key, Immich.SMALL, w)
                if (kept != null) c.setPicture(kept, false)
                else Photos.load(this, c.key, Immich.SMALL, w) { b -> if (!isFinishing) c.setPicture(b, true) }
            }
        }
    }

    // ---------- the chosen photo, big ----------

    private fun heroPhoto(a: Immich.Asset) {
        if (heroKey == a.id) return
        heroKey = a.id
        heroTitle.text = a.taken?.let { Lang.dtf("MMMM d, yyyy").format(it) } ?: ""
        val meta = ArrayList<String>()
        a.taken?.let { meta.add(Lang.dtf("EEEE").format(it).replaceFirstChar { c -> c.uppercase(Lang.locale) } + " " + "%02d:%02d".format(it.hour, it.minute)) }
        a.place?.let { meta.add(it) }
        if (names.size > 1) names[a.owner]?.let { meta.add(it) }
        if (a.video) meta.add(Lang.tr("Video") + (a.length?.let { " · $it" } ?: ""))
        heroMeta.text = meta.joinToString("  ·  ")
        backdropFor(a.id)
    }

    /** The backdrop changes only when the cursor rests for a moment: fast scrolling stays calm. */
    private fun backdropFor(id: String) {
        pendingBackdrop = id
        main.removeCallbacks(backdropLater)
        main.postDelayed(backdropLater, 320)
    }

    private val backdropLater = Runnable {
        val id = pendingBackdrop ?: return@Runnable
        Photos.load(this, id, Immich.BIG, bigWidth) { b -> if (pendingBackdrop == id && !isFinishing) showBackdrop(b) }
    }

    private fun showBackdrop(b: Bitmap) {
        backdropNext.setImageBitmap(b)
        backdropNext.alpha = 0f
        backdropNext.animate().alpha(1f).setDuration(450).withEndAction {
            backdrop.setImageBitmap(b)
            backdropNext.alpha = 0f
            backdropNext.setImageDrawable(null)
        }.start()
    }

    // ---------- actions ----------

    private fun openAlbum(al: Immich.Album) {
        startActivity(Intent(this, PhotosActivity::class.java).putExtra("album", al.id).putExtra("name", al.name))
    }

    private fun openPerson(p: Immich.Person) {
        startActivity(Intent(this, PhotosActivity::class.java).putExtra("person", p.id).putExtra("name", p.name))
    }

    private fun photoMenu(list: List<Immich.Asset>, i: Int) {
        val acts = ArrayList<Pair<String, () -> Unit>>()
        acts.add("Slideshow from here" to { PhotoViewerActivity.open(this, list, i, slideshow = true) })
        acts.add("Open" to { PhotoViewerActivity.open(this, list, i, slideshow = false) })
        Popup.menu(this, heroTitle.text.toString().ifBlank { Lang.tr("Photos") }, acts.map { Lang.tr(it.first) }) { k -> acts[k].second() }
    }

    private fun chooseWhose() {
        val partners = Photos.partners(this)
        val me = Photos.me(this)
        val ids = listOf(Immich.Whose.ALL, Immich.Whose.MINE) + partners.map { it.id }
        val shown = listOf(Lang.tr("Everyone"), Lang.tr("Mine") + (me?.name?.let { " ($it)" } ?: "")) + partners.map { it.name }
        Popup.menu(this, Lang.tr("Whose photos"), shown, ids.indexOf(whose)) { k ->
            if (ids[k] == whose) return@menu
            whose = ids[k]
            Photos.setWhose(this, whose)
            whosePill?.text = Lang.tr(Immich.whoseName(whose, partners)) + "  ▾"
            heroKey = null
            load()
        }
    }

    /** A slideshow of what this screen shows: the album, the person, or a mix of everything. */
    private fun slideshow() {
        val json = ConfigStore.read(this)
        val order = Schema.photosOrder.get(json)
        val videos = Schema.photosVideos.get(json)
        // while searching: what was found
        if (searching) {
            val list = Immich.slideshow(results, order, videos, System.currentTimeMillis())
            if (list.isEmpty()) android.widget.Toast.makeText(this, Lang.tr("No photos for a slideshow"), android.widget.Toast.LENGTH_SHORT).show()
            else PhotoViewerActivity.open(this, list, 0, slideshow = true)
            return
        }
        val app = applicationContext
        val w = whose
        val album = albumId
        val person = personId
        status.text = Lang.tr("Loading…")
        Bg.slow({
            val list = if (album != null || person != null) {
                // the whole album or person, up to a few thousand photos
                val out = ArrayList<Immich.Asset>()
                for (b in Photos.buckets(app, w, album, person)) {
                    out.addAll(Photos.month(app, b, w, album, person))
                    if (out.size > 3000) break
                }
                out
            } else Photos.mix(app, w, 400, videos)
            Immich.slideshow(list, order, videos, System.currentTimeMillis())
        }) { list ->
            status.text = ""
            if (list.isNullOrEmpty()) { android.widget.Toast.makeText(this, Lang.tr("No photos for a slideshow"), android.widget.Toast.LENGTH_SHORT).show(); return@slow }
            PhotoViewerActivity.open(this, list, 0, slideshow = true)
        }
    }

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        // Back while searching: the photos again, not out of the screen
        if (e.keyCode == KeyEvent.KEYCODE_BACK && searching) {
            if (e.action == KeyEvent.ACTION_UP) clearSearch()
            return true
        }
        if (e.keyCode == KeyEvent.KEYCODE_SEARCH && !kids) {
            if (e.action == KeyEvent.ACTION_UP) askSearch()
            return true
        }
        // ▶❚❚ on the remote: a slideshow straight away
        if ((e.keyCode == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE || e.keyCode == KeyEvent.KEYCODE_MEDIA_PLAY) && e.action == KeyEvent.ACTION_UP) {
            slideshow(); return true
        }
        return super.dispatchKeyEvent(e)
    }

    // ---------- search and filters ----------

    private fun askSearch() {
        Popup.text(this, "Search", query, "What is in the photo: dog in the snow, birthday cake, beach; or a place") { v ->
            query = v.trim()
            pills()
            load()
        }
    }

    private fun clearSearch() {
        query = ""
        filters = Immich.Filters()
        pills()
        heroKey = null
        load()
    }

    private fun pills() {
        searchPill?.text = if (query.isBlank()) Lang.tr("Search") else "“$query”"
        filterPill?.text = if (filters.isEmpty) Lang.tr("Filter") else Lang.tr("Filter") + " · " + filters.count
    }

    private fun setFilters(f: Immich.Filters) {
        filters = f
        pills()
        heroKey = null
        load()
    }

    /** The filters, each with what it is set to now; picking one shows its choices. */
    private fun chooseFilter() {
        val f = filters
        val acts = ArrayList<Pair<String, () -> Unit>>()
        val typeNames = listOf("all" to "Photos and videos", "photos" to "Photos only", "videos" to "Videos only")
        acts.add(Lang.tr("Photos and videos") + ":  " + Lang.tr(typeNames.first { it.first == f.type }.second) to {
            Popup.menu(this, Lang.tr("Photos and videos"), typeNames.map { Lang.tr(it.second) }, typeNames.indexOfFirst { it.first == f.type }) { k ->
                setFilters(f.copy(type = typeNames[k].first))
            }
        })
        if (knownYears.isNotEmpty() || f.year != null) acts.add(Lang.tr("Year") + ":  " + (f.year?.toString() ?: Lang.tr("Any")) to {
            val years = knownYears.ifEmpty { listOfNotNull(f.year) }
            Popup.menu(this, Lang.tr("Year"), listOf(Lang.tr("Any")) + years.map { it.toString() }, if (f.year == null) 0 else years.indexOf(f.year) + 1) { k ->
                setFilters(f.copy(year = if (k == 0) null else years[k - 1]))
            }
        })
        acts.add(Lang.tr("Place") + ":  " + (f.city ?: Lang.tr("Any")) to {
            val app = applicationContext
            Bg.slow({ Photos.places(app) }) { places ->
                if (places.isNullOrEmpty()) { android.widget.Toast.makeText(this, Lang.tr("No places known yet"), android.widget.Toast.LENGTH_SHORT).show(); return@slow }
                Popup.menu(this, Lang.tr("Place"), listOf(Lang.tr("Any")) + places, if (f.city == null) 0 else places.indexOf(f.city) + 1) { k ->
                    setFilters(f.copy(city = if (k == 0) null else places[k - 1]))
                }
            }
        })
        if (personId == null && (knownPeople.isNotEmpty() || f.personId != null)) acts.add(Lang.tr("Person") + ":  " + (f.personName ?: Lang.tr("Anyone")) to {
            val people = knownPeople
            Popup.menu(this, Lang.tr("Person"), listOf(Lang.tr("Anyone")) + people.map { it.name }, if (f.personId == null) 0 else people.indexOfFirst { it.id == f.personId } + 1) { k ->
                setFilters(if (k == 0) f.copy(personId = null, personName = null) else f.copy(personId = people[k - 1].id, personName = people[k - 1].name))
            }
        })
        acts.add(Lang.tr("Favourites only") + ":  " + Lang.tr(if (f.favorites) "On" else "Off") to { setFilters(f.copy(favorites = !f.favorites)) })
        if (!f.isEmpty) acts.add(Lang.tr("Clear the filters") to { setFilters(Immich.Filters()) })
        Popup.menu(this, Lang.tr("Filter"), acts.map { it.first }) { k -> acts[k].second() }
    }

    private fun runSearch() {
        status.text = Lang.tr("Searching…")
        val app = applicationContext
        val q = query
        val f = filters
        val w = whose
        val album = albumId
        val person = personId
        Bg.slow({ Photos.search(app, q, f, w, album, person) }) { found ->
            if (isFinishing) return@slow
            status.text = ""
            if (found == null) {
                empty("The photo server could not search",
                    if (q.isNotBlank()) "Searching by words needs Immich's smart search (its machine learning) to be running. The filters alone work without it." else "Try again in a minute.",
                    "Clear the search") { clearSearch() }
                return@slow
            }
            showResults(found)
        }
    }

    /** What was found, in rows of eight; the first row is the way back to all the photos. */
    private fun showResults(found: Photos.Found) {
        clearEmpty()
        rows.removeAllViews()
        if (!rowsStop) { rowsStop = true; scroll.rowsAtTop(rows, dp(22f), dp(18f)) }
        results = found.assets
        val what = listOfNotNull(query.takeIf { it.isNotBlank() && found.place == null }?.let { "“$it”" }, filters.copy(city = filters.city ?: found.place).describe().ifBlank { null })
            .joinToString("  ·  ")
        val bar = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        bar.addView(label(what, 13f, C.TEXT, bold = true).apply { maxLines = 1 })
        bar.addView(label("  ·  " + Lang.tr("${found.assets.size} found") + if (found.more) "+" else "", 12f, C.TEXT2))
        val clear = pill("Clear the search")
        clear.setOnClickListener { clearSearch() }
        bar.addView(clear, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(16f) })
        rows.addView(bar, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(48f); topMargin = dp(6f) })
        if (found.assets.isEmpty()) {
            rows.addView(label("Nothing found. Other words, or fewer filters?", 12f, C.TEXT2), LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(48f); topMargin = dp(14f) })
            heroTitle.text = ""
            heroMeta.text = ""
            clear.requestFocus()
            return
        }
        val list = found.assets
        var from = 0
        while (from < list.size) {
            val until = minOf(list.size, from + 8)
            val line = newLine().second
            for (i in from until until) {
                val a = list[i]
                val card = PhotoCard(this, a.id, badge = if (a.video) ("▶ " + (a.length ?: "")).trim() else null)
                card.setOnClickListener { PhotoViewerActivity.open(this, list, i, slideshow = false) }
                card.setOnLongClickListener { photoMenu(list, i); true }
                card.setOnFocusChangeListener { v, f ->
                    Look.grow(v, f, 1.08f)
                    card.focused(f)
                    if (f) { near(line, line.indexOfChild(v)); heroPhoto(a); nearBelow(line) }
                }
                line.addView(card, LinearLayout.LayoutParams(widthOf(a), cardH).apply { if (i > from) leftMargin = dp(10f) })
            }
            // the first two rows' pictures straight away, the others as the cursor comes near
            if (from < 16) near(line, 0)
            from = until
        }
        rows.post { firstCard()?.requestFocus() }
    }

    /** The pictures of the next two rows below [line], before the cursor gets there. */
    private fun nearBelow(line: LinearLayout) {
        val at = (0 until rows.childCount).indexOfFirst { (rows.getChildAt(it) as? RowScroller)?.getChildAt(0) === line }
        if (at < 0) return
        var found = 0
        for (i in at + 1 until rows.childCount) {
            val next = (rows.getChildAt(i) as? RowScroller)?.getChildAt(0) as? LinearLayout ?: continue
            near(next, 0)
            if (++found == 2) break
        }
    }

    companion object {
        fun open(ctx: Context) = ctx.startActivity(Intent(ctx, PhotosActivity::class.java).apply { if (ctx !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) })
    }
}

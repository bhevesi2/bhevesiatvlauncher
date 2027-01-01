package hu.otthon.launcher

import hu.otthon.launcher.ui.Edge
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import hu.otthon.launcher.settings.AboutSettings
import hu.otthon.launcher.scenery.Backdrop
import hu.otthon.launcher.scenery.Backgrounds
import hu.otthon.launcher.base.Bg
import hu.otthon.launcher.ui.C
import hu.otthon.launcher.ui.ColScroller
import hu.otthon.launcher.base.Config
import hu.otthon.launcher.base.ConfigStore
import hu.otthon.launcher.base.Fmt
import hu.otthon.launcher.ui.FocusGlide
import hu.otthon.launcher.base.HaItem
import hu.otthon.launcher.settings.HomeSettings
import hu.otthon.launcher.settings.KidsSettings
import hu.otthon.launcher.core.Lang
import hu.otthon.launcher.ui.Look
import hu.otthon.launcher.settings.LookSettings
import hu.otthon.launcher.base.LowRam
import hu.otthon.launcher.settings.MediaSettings
import hu.otthon.launcher.settings.MusicSettings
import hu.otthon.launcher.settings.PhotosPart
import hu.otthon.launcher.settings.GamesSettings
import hu.otthon.launcher.ui.PageHead
import hu.otthon.launcher.ui.PanelActivity
import hu.otthon.launcher.ui.PanelFrame
import hu.otthon.launcher.ui.SegmentRow
import hu.otthon.launcher.ui.SliderRow
import hu.otthon.launcher.ui.Popup
import hu.otthon.launcher.settings.RemoteSettings
import hu.otthon.launcher.ui.RowView
import hu.otthon.launcher.settings.SettingsPart
import hu.otthon.launcher.settings.SmartSettings
import hu.otthon.launcher.settings.StorageSettings
import hu.otthon.launcher.settings.SystemSettings
import hu.otthon.launcher.ui.dp
import hu.otthon.launcher.ui.label
import hu.otthon.launcher.ui.rounded

/**
 * Launcher settings: a page over the live background, so background changes are previewed as
 * they are made. The menu on the left is in four groups; what is seldom needed is one level down. Everything is edited here and saved to config.json.
 */
class SettingsActivity : PanelActivity() {

    internal class Page(val title: String, val build: () -> Unit) {
        var focus = 0
    }

    internal lateinit var cfg: Config
    internal lateinit var backdrop: Backdrop
    private lateinit var head: PageHead
    private lateinit var veil: View
    /** The glass under the menu and the page. */
    internal var sheets: hu.otthon.launcher.ui.Sheets? = null
    private val unpeek = Runnable { veil.animate().alpha(1f).setDuration(400).start() }

    /** Lifts the dark over the background for a moment, so a change of the background can be seen. */
    internal fun peek() {
        veil.animate().alpha(0.55f).setDuration(150).start()
        veil.removeCallbacks(unpeek)
        veil.postDelayed(unpeek, 2500)
    }
    internal lateinit var pane: LinearLayout
    internal lateinit var scroll: ScrollView
    internal lateinit var crumb: TextView
    internal val navViews = ArrayList<TextView>()
    internal var navIndex = 0
    internal val stack = ArrayList<Page>()
    internal var onPicked: ((String, String) -> Unit)? = null
    internal var pendingFocus = 0

    /** The row that is currently open in place, and every such row on the page by its key. */
    internal var openKey: String? = null
    internal val headers = HashMap<String, RowView>()
    internal var indent = 0

    /**
     * True while the page is being rebuilt. Removing the focused row makes Android hand focus
     * to the first focusable view, which is the first menu entry; without this flag that entry
     * would take it as "the user moved here" and switch the page back to it.
     */
    internal var rendering = false
    internal var navPending = -1
    internal val navShow = Runnable {
        val i = navPending
        navPending = -1
        if (i >= 0 && i != navIndex && !isFinishing) showRoot(i, false)
    }

    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
        // the key that put a carried item down: its release must not press the row under it
        if (event.action == android.view.KeyEvent.ACTION_UP && event.keyCode == swallowUp) {
            swallowUp = -1
            return true
        }
        if (moveKey(event)) return true
        if (event.action == android.view.KeyEvent.ACTION_DOWN && edgeKey(event.keyCode)) return true
        // stepping right into the page before it was built: build it now
        if (navPending >= 0 && event.action == android.view.KeyEvent.ACTION_DOWN &&
            event.keyCode == android.view.KeyEvent.KEYCODE_DPAD_RIGHT) {
            Bg.main.removeCallbacks(navShow)
            navShow.run()
        }
        return super.dispatchKeyEvent(event)
    }

    internal val roots = listOf("Home screen and look", "Films", "Music", "Photos", "Games", "Smart home", "Kids profile", "Remote", "Storage", "System and about")
    private val icons = listOf(R.drawable.ic_home, R.drawable.ic_film, R.drawable.ic_music, R.drawable.ic_picture, R.drawable.ic_gamepad,
        R.drawable.ic_bulb, R.drawable.ic_person, R.drawable.ic_tv_gear, R.drawable.ic_folder, R.drawable.ic_gear)
    /** The menu's headings, each over the entry it stands above. */
    private val groups = mapOf(0 to "Screen", 1 to "Content", 5 to "At home", 7 to "This TV")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        cfg = Config.load(this)

        val frame = PanelFrame(this, "Settings", sheets = true)
        head = frame.head
        head.brand()
        backdrop = frame.backdrop
        frame.veil.setBackgroundColor(PanelFrame.AROUND)
        veil = frame.veil
        frame.useLeft(true, 276f)
        val nav = frame.left
        nav.setPadding(dp(10f), dp(6f), dp(10f), dp(6f))
        for (v in listOf(nav, frame.panel)) (v.layoutParams as LinearLayout.LayoutParams).bottomMargin = dp(Edge.TOP)
        (frame.panel.layoutParams as LinearLayout.LayoutParams).rightMargin = dp(Edge.SIDE)
        roots.forEachIndexed { i, s ->
            groups[i]?.let { g ->
                // a heading is not an entry: small and grey, with a line beside it
                val line = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = android.view.Gravity.CENTER_VERTICAL }
                line.addView(label(g, 12f, C.TEXT3).apply { includeFontPadding = false })
                line.addView(View(this).apply { setBackgroundColor(0x2EFFFFFF) }, LinearLayout.LayoutParams(0, dp(1f), 1f).apply { leftMargin = dp(10f) })
                nav.addView(line, LinearLayout.LayoutParams(-1, -2).apply {
                    leftMargin = dp(10f); topMargin = dp(if (i == 0) 6f else 13f); bottomMargin = dp(4f)
                })
            }
            val v = label(s, 14f, C.TEXT).apply {
                setCompoundDrawables(getDrawable(icons[i])!!.mutate().apply { setBounds(0, 0, dp(17f), dp(17f)) }, null, null, null)
                compoundDrawablePadding = dp(11f)
                id = View.generateViewId()
                isFocusable = true
                isClickable = true
                maxLines = 1
                setPadding(dp(10f), dp(7f), dp(10f), dp(7f))
                FocusGlide.shape(this, dp(Look.R_SMALL).toFloat())
                setOnFocusChangeListener { _, f ->
                    if (f && i != navIndex && !rendering) {
                        // the page is built once the cursor stops: walking down the list on a slow
                        // TV must not build every page it passes
                        navPending = i
                        Bg.main.removeCallbacks(navShow)
                        // after the cursor's 260 ms glide, so building the page does not stop it halfway
                        Bg.main.postDelayed(navShow, if (LowRam.on) 300L else 120L)
                    } else if (f && i == navIndex && navPending >= 0) {
                        // back on the page already shown before the other one was built
                        navPending = -1
                        Bg.main.removeCallbacks(navShow)
                    }
                    paintNav()
                }
                setOnClickListener { showRoot(i, true) }
            }
            navViews.add(v)
            nav.addView(v, LinearLayout.LayoutParams(-1, -2))
        }

        val right = frame.panel
        right.setPadding(dp(14f), dp(8f), dp(14f), 0)
        crumb = label("", 16f, C.TEXT, bold = true).apply { setPadding(dp(2f), dp(8f), 0, dp(4f)) }
        right.addView(crumb)
        scroll = ColScroller(this).apply {
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            clipToPadding = false
            setPadding(0, dp(4f), 0, dp(12f))
        }
        pane = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(pane)
        right.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        descView = label("", 12f, C.TEXT2).apply {
            setLineSpacing(dp(2f).toFloat(), 1f)
            setPadding(dp(13f), dp(8f), dp(13f), 0)
            maxLines = 3
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        right.addView(descView, LinearLayout.LayoutParams(-1, dp(66f)))

        val root = frame.root
        setContentView(root)
        root.viewTreeObserver.addOnGlobalFocusChangeListener { _, now -> showDesc(now) }
        animateIn(frame.page)
        sheets = frame.sheets
        afterEnter { sheets?.again() }

        stack.add(rootPage(0))
        render(-1)
        navViews[0].requestFocus()
        // opened for one thing (the library, a button on the home screen): straight to its page
        val sub = intent.getStringExtra("sub")
        val page = intent.getStringExtra("page") ?: sub?.let { rootOf(it) }
        val i = parts.indexOfFirst { it.first == (moved[page] ?: page) }
        if (i >= 0) {
            showRoot(i, true)
            sub?.let { subPage(it) }?.let { open(it) }
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        val key = openKey
        if (key != null) {
            // Back closes the open row first
            openKey = null
            render(-1)
            focusRow(headers[key]?.let { paneRows().indexOf(it) } ?: 0)
        } else if (stack.size > 1) {
            stack.removeAt(stack.size - 1)
            render(stack.last().focus)
        } else {
            finish()
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val cb = onPicked
        onPicked = null
        if (requestCode == 7 && resultCode == RESULT_OK && data != null && cb != null) {
            val entity = data.getStringExtra("entity") ?: return
            cb(entity, data.getStringExtra("name") ?: "")
        }
    }

    // ---------- navigation ----------

    /** The parts of the settings. Look and about have no entry: their rows are on the home screen's and the system's page. */
    internal val home = HomeSettings(this)
    internal val look = LookSettings(this)
    internal val kids = KidsSettings(this)
    internal val smart = SmartSettings(this)
    internal val media = MediaSettings(this)
    internal val music = MusicSettings(this)
    internal val photos = PhotosPart(this)
    internal val games = GamesSettings(this)
    internal val storage = StorageSettings(this)
    internal val remote = RemoteSettings(this)
    internal val system = SystemSettings(this)
    internal val about = AboutSettings(this)
    private val parts: List<Pair<String, SettingsPart>> = listOf("home" to home, "media" to media, "music" to music, "photos" to photos,
        "games" to games, "smart" to smart, "kids" to kids, "remote" to remote, "storage" to storage, "system" to system)
    /** Pages that were entries of their own once: old links still find them. */
    private val moved = mapOf("look" to "home", "about" to "system")

    private fun rootPage(i: Int): Page {
        val at = i.coerceIn(0, parts.size - 1)
        val part = parts[at].second
        return Page(roots[at]) { if (!part.build { part.root() }) brokenPage() }
    }

    /** The pages one level down, by key (also reached straight from the home screen: "Settings for this"). */
    private fun subPage(key: String): Page? {
        for ((_, part) in parts) {
            val (title, build) = part.sub(key) ?: continue
            return Page(title) { if (!part.build(build)) brokenPage() }
        }
        return null
    }

    /** In place of a page that could not be built: the other pages still work. */
    private fun brokenPage() {
        note("This page could not be shown. The error is in System and about › Error log.")
    }

    /** Which menu entry a page one level down belongs to: the part that has it. */
    private fun rootOf(sub: String): String = parts.firstOrNull { it.second.sub(sub) != null }?.first ?: "smart"

    internal fun showRoot(i: Int, focusPane: Boolean) {
        navIndex = i
        openKey = null
        moving = null
        stack.clear()
        stack.add(rootPage(i))
        scroll.scrollTo(0, 0)
        render(if (focusPane) 0 else -1)
    }

    internal fun open(page: Page, focus: Int = 0) {
        stack.last().focus = focusedRow() ?: 0
        openKey = null
        moving = null
        stack.add(page)
        scroll.scrollTo(0, 0)
        render(focus)
    }

    /** The page on the screen has this title: something that came in late still belongs here. */
    internal fun showing(title: String) = stack.lastOrNull()?.title == title

    internal fun paneRows(): List<View> {
        val out = ArrayList<View>()
        for (k in 0 until pane.childCount) {
            val c = pane.getChildAt(k)
            if (c.isFocusable) out.add(c)
        }
        return out
    }

    internal fun focusedRow(): Int? {
        val f = currentFocus ?: return null
        val i = paneRows().indexOf(f)
        return if (i >= 0) i else null
    }

    /**
     * Rebuilds the page with the cursor where it is. Often called when something finished in the
     * background: a cursor that has gone to the menu on the left meanwhile stays there. [or] is
     * the row to focus when the cursor is nowhere.
     */
    internal fun refresh(or: Int = pendingFocus) =
        render(focusedRow() ?: if (navViews.any { it.isFocused }) -1 else or)

    /** Rebuilds the current page. [focus] is the row to focus, or -1 to leave focus alone. */
    internal fun render(focus: Int) {
        cfg = Config.load(this)
        head.clock24(cfg.clock24)
        backdrop.setDim(cfg.dim)
        backdrop.show(cfg.background, Backgrounds.phase(this, cfg), true)

        // Remember whether a row had focus: it is about to be removed, and focus must come back
        // to the pane afterwards even if the caller does not ask for a particular row.
        val hadRowFocus = focusedRow()
        rendering = true
        try {
            pane.removeAllViews()
            headers.clear()
            descs.clear()
            indent = 0
            val page = stack.last()
            // a first page is named by the marked entry of the menu beside it
            crumb.text = "‹  " + Lang.tr(page.title)
            crumb.visibility = if (stack.size > 1) View.VISIBLE else View.GONE
            page.build()
        } finally {
            rendering = false
        }
        paintNav()
        val rows = paneRows()
        val navId = navViews[navIndex].id
        rows.forEach { it.nextFocusLeftId = navId }
        val target = if (focus >= 0) focus else hadRowFocus ?: -1
        if (target >= 0 && rows.isNotEmpty()) rows[target.coerceIn(0, rows.size - 1)].requestFocus()
        showDesc(window.decorView.findFocus())
    }

    internal fun focusRow(i: Int) {
        val rows = paneRows()
        if (rows.isNotEmpty()) rows[i.coerceIn(0, rows.size - 1)].requestFocus()
    }

    internal fun paintNav() {
        // the page about to be shown is already the chosen one: its mark must not stay behind
        val chosen = if (navPending >= 0) navPending else navIndex
        navViews.forEachIndexed { i, v ->
            val f = v.isFocused
            v.background = when {
                f -> FocusGlide.fill(v, dp(Look.R_SMALL).toFloat())
                i == chosen -> rounded(0x1FFFFFFF, dp(Look.R_SMALL).toFloat())
                else -> null
            }
            v.setTextColor(if (f) C.DARK else C.TEXT)
            v.compoundDrawables[0]?.setTint(if (f) C.DARK else if (i == chosen) C.TEXT else C.TEXT2)
        }
    }

    // ---------- building blocks ----------

    /** What the row under the cursor is for, at the bottom of the panel (instead of text under every row). */
    internal lateinit var descView: TextView
    internal val descs = HashMap<View, String>()

    internal fun showDesc(v: View?) {
        var p: View? = v
        while (p != null) {
            descs[p]?.let { descView.text = it; return }
            p = p.parent as? View
        }
        descView.text = ""
    }

    /**
     * An explanation. Right after a row it belongs to that row and shows at the bottom while the
     * cursor is on it; anywhere else (the top of a page, after a heading) it stays in place.
     */
    internal fun note(text: String) {
        val last = if (pane.childCount > 0) pane.getChildAt(pane.childCount - 1) else null
        if (last != null && last.isFocusable) {
            val t = Lang.tr(text)
            descs[last] = descs[last]?.let { "$it\n$t" } ?: t
            return
        }
        inlineNote(text)
    }

    /** An explanation that always shows in place: something to do before the rows below work. */
    internal fun inlineNote(text: String) {
        pane.addView(label(text, 12f, C.TEXT2).apply {
            setLineSpacing(dp(3f).toFloat(), 1f)
            setPadding(dp(2f), dp(6f), dp(2f), dp(2f))
        })
    }

    /** One line at the top of a page saying how things stand. */
    internal fun summary(text: String): TextView {
        val t = label(text, 12f, C.TEXT2).apply {
            background = rounded(0x14FFFFFF, dp(Look.R_SMALL).toFloat())
            setPadding(dp(12f), dp(9f), dp(12f), dp(9f))
            maxLines = 2
        }
        pane.addView(t, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4f); bottomMargin = dp(6f) })
        return t
    }

    internal fun section(title: String) {
        pane.addView(label(title, 12f, C.TEXT2, bold = true), LinearLayout.LayoutParams(-2, -2).apply {
            topMargin = dp(16f)
            bottomMargin = dp(4f)
            leftMargin = dp(2f)
        })
    }

    internal fun add(v: View) {
        when (v) { is RowView -> v.large(); is SliderRow -> v.large(); is SegmentRow -> v.large() }
        pane.addView(v, LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = dp(4f)
            leftMargin = dp(16f) * indent
        })
    }

    internal fun row(title: String, value: String? = null, selected: Boolean? = null, onClick: (() -> Unit)? = null): RowView {
        val r = RowView(this, title, value, selected)
        if (onClick == null) {
            // information only: the cursor skips it, so OK never lands on a row that does nothing
            r.passive = true
            r.isFocusable = false
            r.isClickable = false
        } else {
            r.setOnClickListener { onClick() }
        }
        add(r)
        return r
    }

    /** A row that opens a page one level down; its value says what is set there. */
    internal fun go(key: String, title: String, value: String?): RowView {
        val r = row(title, value) { subPage(key)?.let { open(it) } }
        r.forward()
        return r
    }

    /** An action inside an open row. While it cannot be used it stays in place, greyed out, so the others do not jump. */
    internal fun action(title: String, enabled: Boolean, onClick: () -> Unit): RowView {
        val r = RowView(this, title, null, null)
        if (enabled) r.setOnClickListener { onClick() } else r.passive = true
        add(r)
        return r
    }

    /** A row with a switch: OK flips it. [onLong] is an optional second action on Hold OK. */
    internal fun toggle(title: String, on: Boolean, onLong: (() -> Unit)? = null, onChange: (Boolean) -> Unit): RowView {
        val r = row(title) { onChange(!on) }
        r.switch(on)
        if (onLong != null) r.setOnLongClickListener { onLong(); true }
        return r
    }

    /** A row that opens in place, like a drop-down: [children] adds its choices or actions. */
    internal fun expand(key: String, title: String, value: String?, children: () -> Unit) {
        val open = openKey == key
        val r = row(title, value) {
            openKey = if (open) null else key
            render(-1)
            val h = headers[key]?.let { paneRows().indexOf(it) } ?: 0
            focusRow(if (open) h else h + 1)
        }
        r.chevron(open)
        headers[key] = r
        if (open) {
            indent++
            children()
            indent--
        }
    }

    /** The rarely needed, technical rows of a page, closed until asked for. */
    internal fun advanced(key: String, children: () -> Unit) = expand("adv:$key", "Advanced", null, children)

    /**
     * A choice among more than a handful: a page of its own, the chosen one marked; picking one
     * goes back. (Up to four choices are a row of segments instead, changed with ◀ ▶.)
     */
    internal fun choose(title: String, options: List<Pair<String, String?>>, selected: Int, pick: (Int) -> Unit) {
        open(Page(title) {
            options.forEachIndexed { i, (t, sub) ->
                row(t, sub, i == selected) {
                    pick(i)
                    if (stack.size > 1 && stack.last().title == title) {
                        stack.removeAt(stack.size - 1)
                        render(stack.last().focus)
                    }
                }
            }
        }, selected.coerceAtLeast(0))
    }

    // ---------- lists: OK on an item shows what can be done with it; Move picks it up ----------

    /** An item being moved: ▲ ▼ carry it, OK puts it down, Back puts it back where it was. */
    internal class Moving(val key: String, val from: Int, var at: Int, val size: Int, val commit: (Int, Int) -> Unit)
    internal var moving: Moving? = null
    internal var swallowUp = -1

    /**
     * A list whose items open a small menu on OK: "Move" (when [commit] is given) and [menu]'s
     * own actions. While an item is moved it is drawn where it would land.
     */
    internal fun orderList(
        key: String,
        n: Int,
        title: (Int) -> String,
        value: (Int) -> String?,
        numbered: Boolean = false,
        commit: ((Int, Int) -> Unit)? = null,
        desc: ((Int) -> String?)? = null,
        menu: (Int) -> List<Pair<String, () -> Unit>>
    ) {
        val m = moving?.takeIf { it.key == key && it.size == n }
        val order = (0 until n).toMutableList()
        if (m != null) {
            order.removeAt(m.from)
            order.add(m.at, m.from)
        }
        order.forEachIndexed { p, i ->
            val lifted = m != null && i == m.from
            val name = (if (numbered) "${p + 1}.  " else "") + title(i)
            val r = row(name, if (lifted) "▲ ▼  ·  OK" else value(i)) {
                val acts = ArrayList<Pair<String, () -> Unit>>()
                if (commit != null && n > 1) acts.add("Move" to { startMove(key, i, n, commit) })
                acts.addAll(menu(i))
                if (acts.isEmpty()) return@row
                Popup.menu(this, title(i), acts.map { Lang.tr(it.first) }) { k -> acts[k].second() }
            }
            if (lifted) headers["move:$key"] = r
            desc?.invoke(i)?.let { descs[r] = it }
        }
    }

    internal fun startMove(key: String, from: Int, size: Int, commit: (Int, Int) -> Unit) {
        moving = Moving(key, from, from, size, commit)
        render(-1)
        moving?.let { headers["move:${it.key}"]?.requestFocus() }
        toast("▲ ▼ move  ·  OK put down  ·  Back cancel")
    }

    /** The keys while an item is carried; true when the key was used. */
    internal fun moveKey(event: android.view.KeyEvent): Boolean {
        val m = moving ?: return false
        val code = event.keyCode
        val ours = code == android.view.KeyEvent.KEYCODE_DPAD_UP || code == android.view.KeyEvent.KEYCODE_DPAD_DOWN ||
            code == android.view.KeyEvent.KEYCODE_DPAD_LEFT || code == android.view.KeyEvent.KEYCODE_DPAD_RIGHT ||
            code == android.view.KeyEvent.KEYCODE_DPAD_CENTER || code == android.view.KeyEvent.KEYCODE_ENTER ||
            code == android.view.KeyEvent.KEYCODE_NUMPAD_ENTER || code == android.view.KeyEvent.KEYCODE_BACK
        if (!ours) return false
        if (event.action != android.view.KeyEvent.ACTION_DOWN) return true
        fun refocus() = headers["move:${m.key}"]?.requestFocus()
        when (code) {
            android.view.KeyEvent.KEYCODE_DPAD_UP, android.view.KeyEvent.KEYCODE_DPAD_LEFT -> if (m.at > 0) { m.at--; render(-1); refocus() }
            android.view.KeyEvent.KEYCODE_DPAD_DOWN, android.view.KeyEvent.KEYCODE_DPAD_RIGHT -> if (m.at < m.size - 1) { m.at++; render(-1); refocus() }
            android.view.KeyEvent.KEYCODE_BACK -> {
                // put back: the cursor goes with the item to where it was
                val first = (focusedRow() ?: 0) - m.at
                moving = null
                swallowUp = code
                render(-1)
                focusRow(first + m.from)
            }
            else -> {
                val first = (focusedRow() ?: 0) - m.at
                moving = null
                swallowUp = code
                if (m.at != m.from) m.commit(m.from, m.at) else { render(-1); focusRow(first + m.from) }
            }
        }
        return true
    }

    // ---------- what the entities in the lists show now ----------

    /** The entities' current values, read from Home Assistant once while the settings are open. */
    internal val live = HashMap<String, String>()
    internal val liveAsked = HashSet<String>()
    internal val liveQueue = ArrayList<String>()

    /** What [entity] shows now ("21.5°", "Closed"), "…" while it is being read, null without Home Assistant. */
    internal fun liveValue(entity: String): String? {
        if (!cfg.haEnabled) return null
        live[entity]?.let { return it }
        val client = cfg.client() ?: return null
        if (liveAsked.add(entity)) {
            liveQueue.add(entity)
            // the page asks for all of its entities while it is built: one read for all of them
            if (liveQueue.size == 1) Bg.main.post {
                val ids = liveQueue.toList()
                liveQueue.clear()
                Bg.run({
                    ids.associateWith { e ->
                        try { shownValue(e, client.state(e)) } catch (ex: Exception) { "–" }
                    }
                }) { got ->
                    if (got != null) live.putAll(got)
                    if (!isFinishing) change { }
                }
            }
        }
        return "…"
    }

    internal fun shownValue(entity: String, s: JSONObject): String = when (entity.substringBefore('.')) {
        "scene" -> "Scene"
        "script" -> "Script"
        "button", "input_button" -> "Button"
        "todo" -> s.optString("state").toIntOrNull()?.let { if (it == 1) "1 item" else "$it items" } ?: "–"
        else -> Fmt.value(entity, s)
    }

    /**
     * The panel's two columns, walked like two lists: ▶ from the menu goes to the page's first row
     * (the page chosen now, built at once if the cursor came to it just now), and ▲ ▼ stop at
     * either end of a column instead of jumping over to the other one. ◀ from the page goes back
     * to the menu (each row's left neighbour is the chosen menu entry).
     */
    internal fun edgeKey(code: Int): Boolean {
        val f = window?.decorView?.findFocus() ?: return false
        val navAt = navViews.indexOf(f)
        val rows = paneRows()
        return when (code) {
            android.view.KeyEvent.KEYCODE_DPAD_RIGHT -> {
                if (navAt < 0) return false
                if (navPending >= 0 || navAt != navIndex) {
                    Bg.main.removeCallbacks(navShow)
                    navPending = -1
                    showRoot(navAt, true)
                } else if (rows.isNotEmpty()) {
                    scroll.scrollTo(0, 0)
                    rows[0].requestFocus()
                }
                true
            }
            android.view.KeyEvent.KEYCODE_DPAD_UP -> navAt == 0 || (rows.isNotEmpty() && f === rows[0])
            android.view.KeyEvent.KEYCODE_DPAD_DOWN -> navAt == navViews.size - 1 || (rows.isNotEmpty() && f === rows[rows.size - 1])
            else -> false
        }
    }

    /** Moves an element of a JSON array from one place to another. */
    internal fun moveIn(a: JSONArray, from: Int, to: Int) {
        val items = (0 until a.length()).map { a.get(it) }.toMutableList()
        if (from !in items.indices || to !in items.indices) return
        val x = items.removeAt(from)
        items.add(to, x)
        for (k in items.indices) a.put(k, items[k])
    }

    /**
     * Applies a change and rebuilds the page, keeping focus where the user is: on the same
     * action of the open row (which may have moved to [moveTo]), or on its header once closed.
     */
    internal fun change(close: Boolean = false, moveTo: String? = null, work: () -> Unit) {
        // Something that finished in the background (apps found, a check done) while the user is
        // already stepping through the menu on the left: rebuild the page, but leave the cursor
        // in the menu. Otherwise it would jump to the right in the middle of the menu.
        if (navViews.any { it.isFocused }) {
            if (close) openKey = null else if (moveTo != null) openKey = moveTo
            work()
            render(-1)
            return
        }
        val f = focusedRow() ?: pendingFocus
        pendingFocus = f
        val before = paneRows()
        val h = openKey?.let { headers[it] }?.let { before.indexOf(it) } ?: -1
        val offset = if (h >= 0) f - h else 0
        if (close) openKey = null else if (moveTo != null) openKey = moveTo
        work()
        render(-1)
        val nh = openKey?.let { headers[it] }?.let { paneRows().indexOf(it) } ?: -1
        focusRow(
            when {
                nh >= 0 -> nh + offset
                h >= 0 -> h
                else -> f
            }
        )
    }

    internal fun edit(close: Boolean = false, moveTo: String? = null, block: (JSONObject) -> Unit) =
        change(close, moveTo) { if (!ConfigStore.edit(this, block)) toast("Couldn't save the settings") }

    internal fun pick(title: String, domains: String, cb: (String, String) -> Unit) {
        if (!cfg.haEnabled) {
            toast("Set up or switch on Home Assistant first")
            return
        }
        pendingFocus = focusedRow() ?: 0
        onPicked = cb
        open(Intent(this, PickEntityActivity::class.java).putExtra("title", title).putExtra("domains", domains), 7)
    }

    /** An editable list of entities stored in a JSON array: OK on one shows Move, Rename, Remove. */
    internal fun entityList(id: String, arr: (JSONObject) -> JSONArray, items: List<HaItem>, addTitle: String, domains: String, allowRo: Boolean, max: Int = 0) {
        orderList(id, items.size, { items[it].title }, { liveValue(items[it].entity) ?: items[it].entity },
            commit = { from, to -> edit { r -> moveIn(arr(r), from, to) } }, desc = { items[it].entity }) { i ->
            val item = items[i]
            val acts = ArrayList<Pair<String, () -> Unit>>()
            acts.add("Rename" to {
                Popup.text(this, "Name", item.label) { v -> edit { r -> arr(r).getJSONObject(i).put("label", v) } }
            })
            if (allowRo) acts.add((if (item.ro) "Make it switchable from the TV" else "Show it only, not switchable") to {
                edit { r -> arr(r).getJSONObject(i).put("ro", !item.ro) }
            })
            if (allowRo && item.domain == "device_tracker") {
                acts.add("Choose a picture" to {
                    pick("Choose a picture", "image,camera") { entity, _ -> edit { r -> arr(r).getJSONObject(i).put("picture", entity) } }
                })
                if (item.picture != null) acts.add("Use the automatic picture" to { edit { r -> arr(r).getJSONObject(i).remove("picture") } })
            }
            acts.add("Remove" to { edit { r -> arr(r).remove(i) } })
            acts
        }
        if (max > 0 && items.size >= max) {
            row("Full: at most $max")
            return
        }
        row("+  $addTitle") {
            pick(addTitle, domains) { entity, name ->
                edit { r -> arr(r).put(JSONObject().put("entity", entity).put("label", name)) }
            }
        }
    }

    // ---------- the launcher's buttons on the home screen ----------

    internal fun toast(msg: String) = Toast.makeText(this, Lang.tr(msg), Toast.LENGTH_SHORT).show()
}

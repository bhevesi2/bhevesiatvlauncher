package hu.otthon.launcher

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import hu.otthon.launcher.tv.Adb
import hu.otthon.launcher.tv.AmpRemote
import hu.otthon.launcher.tv.AmpVolume
import hu.otthon.launcher.apps.Apps
import hu.otthon.launcher.kids.Avatars
import hu.otthon.launcher.ui.Backdrop
import hu.otthon.launcher.base.Backgrounds
import hu.otthon.launcher.base.Bg
import hu.otthon.launcher.ui.C
import hu.otthon.launcher.ui.ColScroller
import hu.otthon.launcher.tv.ColorKeys
import hu.otthon.launcher.base.Config
import hu.otthon.launcher.base.ConfigStore
import hu.otthon.launcher.tv.Controllers
import hu.otthon.launcher.base.CrashLog
import hu.otthon.launcher.base.FavStore
import hu.otthon.launcher.base.Fmt
import hu.otthon.launcher.ui.FocusGlide
import hu.otthon.launcher.apps.Folders
import hu.otthon.launcher.ha.Frigate
import hu.otthon.launcher.games.Games
import hu.otthon.launcher.base.HaItem
import hu.otthon.launcher.home.HomeSlots
import hu.otthon.launcher.tv.Inputs
import hu.otthon.launcher.kids.Kids
import hu.otthon.launcher.kids.KidsStore
import hu.otthon.launcher.kids.KidsTime
import hu.otthon.launcher.base.Lang
import hu.otthon.launcher.tv.LocalAdb
import hu.otthon.launcher.ui.Look
import hu.otthon.launcher.lovelace.Lovelace
import hu.otthon.launcher.base.LowRam
import hu.otthon.launcher.media.MediaLib
import hu.otthon.launcher.base.Motion
import hu.otthon.launcher.media.MusicInfo
import hu.otthon.launcher.storage.NasWallpapers
import hu.otthon.launcher.ui.PanelActivity
import hu.otthon.launcher.base.Phase
import hu.otthon.launcher.kids.PinPad
import hu.otthon.launcher.ui.Popup
import hu.otthon.launcher.base.PopupTrigger
import hu.otthon.launcher.base.Prefs
import hu.otthon.launcher.kids.Profile
import hu.otthon.launcher.home.QuickPanel
import hu.otthon.launcher.media.Reco
import hu.otthon.launcher.ui.RowView
import hu.otthon.launcher.base.Secrets
import hu.otthon.launcher.ui.SegmentRow
import hu.otthon.launcher.tv.SettingsKey
import hu.otthon.launcher.ui.SliderRow
import hu.otthon.launcher.storage.Storage
import hu.otthon.launcher.base.Updates
import hu.otthon.launcher.ui.dp
import hu.otthon.launcher.ui.label
import hu.otthon.launcher.ui.rounded

/**
 * Launcher settings: a floating panel over the live background, so background changes
 * are previewed as they are made. Everything is edited here and saved to config.json.
 */
class SettingsActivity : PanelActivity() {

    private class Page(val title: String, val build: () -> Unit) {
        var focus = 0
    }

    private lateinit var cfg: Config
    private lateinit var backdrop: Backdrop
    private lateinit var previewClock: TextView
    private lateinit var previewDate: TextView
    private lateinit var pane: LinearLayout
    private lateinit var scroll: ScrollView
    private lateinit var crumb: TextView
    private val navViews = ArrayList<TextView>()
    private var navIndex = 0
    private val stack = ArrayList<Page>()
    private var onPicked: ((String, String) -> Unit)? = null
    private var pendingFocus = 0

    /** The row that is currently open in place, and every such row on the page by its key. */
    private var openKey: String? = null
    private val headers = HashMap<String, RowView>()
    private var indent = 0

    /**
     * True while the page is being rebuilt. Removing the focused row makes Android hand focus
     * to the first focusable view, which is the first menu entry; without this flag that entry
     * would take it as "the user moved here" and switch the page back to Appearance.
     */
    private var rendering = false
    private var navPending = -1
    private val navShow = Runnable {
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

    /** Apps that publish recommendations, read once when the Home screen page is first shown. */
    private var publishers: List<Pair<String, String>>? = null

    private val roots = listOf("Home screen", "Appearance", "Kids profile", "Smart home", "Media", "Storage", "Remote", "System", "About")

    /** The kids profile's time helpers are looked up in Home Assistant once, when its page is first shown. */
    private var boardsAsked = false
    private var boardsFailed = false
    private var kidsChecked = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        cfg = Config.load(this)

        val root = FrameLayout(this)
        backdrop = Backdrop(this)
        root.addView(backdrop, FrameLayout.LayoutParams(-1, -1))

        // what the home screen shows in the top-left corner, as a preview
        val preview = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        previewClock = label("", 62f, C.TEXT, light = true).apply { letterSpacing = -0.02f }
        previewDate = label("", 15f, C.TEXT2).apply { setPadding(dp(2f), dp(6f), 0, 0) }
        preview.addView(previewClock)
        preview.addView(previewDate)
        root.addView(preview, FrameLayout.LayoutParams(-2, -2).apply { leftMargin = dp(48f); topMargin = dp(34f) })

        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = Look.panel(this@SettingsActivity)
            clipToOutline = true
            outlineProvider = android.view.ViewOutlineProvider.BACKGROUND
        }
        FocusGlide.install(panel)
        val nav = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0x0DFFFFFF)
            setPadding(dp(12f), dp(20f), dp(12f), dp(16f))
        }
        nav.addView(label("Settings", 18f, C.TEXT, bold = true).apply { setPadding(dp(10f), 0, 0, dp(14f)) })
        roots.forEachIndexed { i, s ->
            val v = label(s, 12f, C.TEXT2).apply {
                id = View.generateViewId()
                isFocusable = true
                isClickable = true
                setPadding(dp(10f), dp(8f), dp(10f), dp(8f))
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
            nav.addView(v, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(3f) })
        }
        panel.addView(nav, LinearLayout.LayoutParams(dp(172f), -1))

        val right = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22f), dp(20f), dp(22f), 0)
        }
        crumb = label("", 17f, C.TEXT, bold = true)
        right.addView(crumb)
        scroll = ColScroller(this).apply {
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            clipToPadding = false
            setPadding(0, dp(6f), 0, dp(20f))
        }
        pane = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(pane)
        right.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        descView = label("", 11f, C.TEXT2).apply {
            setLineSpacing(dp(2f).toFloat(), 1f)
            setPadding(dp(4f), dp(8f), dp(4f), dp(12f))
            maxLines = 4
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        right.addView(View(this).apply { setBackgroundColor(Look.DIVIDER) }, LinearLayout.LayoutParams(-1, dp(1f)))
        right.addView(descView, LinearLayout.LayoutParams(-1, dp(80f)))
        panel.addView(right, LinearLayout.LayoutParams(0, -1, 1f))

        root.addView(panel, FrameLayout.LayoutParams(dp(610f), -1, Gravity.END).apply {
            topMargin = dp(26f)
            bottomMargin = dp(26f)
            rightMargin = dp(30f)
        })
        setContentView(root)
        root.viewTreeObserver.addOnGlobalFocusChangeListener { _, now -> showDesc(now) }
        animateIn(panel)

        stack.add(rootPage(0))
        render(-1)
        navViews[0].requestFocus()
        // opened for one thing (the library, a button on the home screen): straight to its page
        val sub = intent.getStringExtra("sub")
        val page = intent.getStringExtra("page") ?: sub?.let { rootOf(it) }
        val i = rootKeys.indexOf(page)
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

    /** The menu on the left, by what one wants to do, the most used first. Deep links use these keys. */
    private val rootKeys = listOf("home", "look", "kids", "smart", "media", "storage", "remote", "system", "about")

    private fun rootPage(i: Int): Page = when (rootKeys.getOrNull(i)) {
        "home" -> Page(roots[i]) { homeRoot() }
        "look" -> Page(roots[i]) { backgroundPage() }
        "kids" -> Page(roots[i]) { kidsPage() }
        "smart" -> Page(roots[i]) { smartRoot() }
        "media" -> Page(roots[i]) { mediaPage() }
        "storage" -> Page(roots[i]) { storagePage() }
        "remote" -> Page(roots[i]) { remotePage() }
        "system" -> Page(roots[i]) { systemPage() }
        else -> Page(roots[roots.size - 1]) { aboutPage() }
    }

    /** The pages one level down, by key (also reached straight from the home screen: "Settings for this"). */
    private fun subPage(key: String): Page? = when (key) {
        "buttons" -> Page("Buttons in the corners") { slotsPart() }
        "favorites" -> Page("Favorites row") { favoritesPage() }
        "status" -> Page("Status bar") { statusPage() }
        "scenes" -> Page("Quick actions") { scenesPage() }
        "nowplaying" -> Page("Now playing card") { nowPlayingPage() }
        "inputs" -> Page("Inputs") { inputsPage() }
        "reco" -> Page("Recommendations") { recoPage() }
        "clock" -> Page("Clock and weather") { clockPage() }
        "ha" -> Page("Connection") { haPage() }
        "dashboard" -> Page("Dashboard") { dashboardPage() }
        "today" -> Page("Today panel") { todayPage() }
        "notify" -> Page("Notifications") { notifyPage() }
        "cameras" -> Page("Cameras") { camerasPage() }
        "qlights" -> Page("Quick settings lights") { quickLightsPage() }
        "kidsapps" -> Page("Allowed apps") { kidsAppsPage() }
        "storage" -> Page("Storage") { storagePage() }
        else -> null
    }

    /** Which menu entry a page one level down belongs to. */
    private fun rootOf(sub: String): String = when (sub) {
        "buttons", "favorites", "status", "scenes", "nowplaying", "inputs", "reco", "clock" -> "home"
        "kidsapps" -> "kids"
        "storage" -> "storage"
        else -> "smart"
    }

    private fun showRoot(i: Int, focusPane: Boolean) {
        navIndex = i
        openKey = null
        moving = null
        stack.clear()
        stack.add(rootPage(i))
        scroll.scrollTo(0, 0)
        render(if (focusPane) 0 else -1)
    }

    private fun open(page: Page, focus: Int = 0) {
        stack.last().focus = focusedRow() ?: 0
        openKey = null
        moving = null
        stack.add(page)
        scroll.scrollTo(0, 0)
        render(focus)
    }

    private fun paneRows(): List<View> {
        val out = ArrayList<View>()
        for (k in 0 until pane.childCount) {
            val c = pane.getChildAt(k)
            if (c.isFocusable) out.add(c)
        }
        return out
    }

    private fun focusedRow(): Int? {
        val f = currentFocus ?: return null
        val i = paneRows().indexOf(f)
        return if (i >= 0) i else null
    }

    private fun refresh() = render(focusedRow() ?: pendingFocus)

    /** Rebuilds the current page. [focus] is the row to focus, or -1 to leave focus alone. */
    private fun render(focus: Int) {
        cfg = Config.load(this)
        val now = ZonedDateTime.now()
        previewClock.text = now.format(Lang.dtf(if (cfg.clock24) "HH:mm" else "h:mm"))
        previewDate.text = now.format(Lang.dtf("EEEE, MMMM d"))
        previewDate.visibility = if (cfg.clockDate) View.VISIBLE else View.GONE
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
            crumb.text = if (stack.size > 1) "‹  " + Lang.tr(page.title) else page.title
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
        showDesc(currentFocus)
    }

    private fun focusRow(i: Int) {
        val rows = paneRows()
        if (rows.isNotEmpty()) rows[i.coerceIn(0, rows.size - 1)].requestFocus()
    }

    private fun paintNav() {
        // the page about to be shown is already the chosen one: its mark must not stay behind
        val chosen = if (navPending >= 0) navPending else navIndex
        navViews.forEachIndexed { i, v ->
            val f = v.isFocused
            v.background = when {
                f -> FocusGlide.fill(v, dp(Look.R_SMALL).toFloat())
                i == chosen -> rounded(0x1FFFFFFF, dp(Look.R_SMALL).toFloat())
                else -> null
            }
            v.setTextColor(if (f) C.DARK else if (i == chosen) C.TEXT else C.TEXT2)
        }
    }

    // ---------- building blocks ----------

    /** What the row under the cursor is for, at the bottom of the panel (instead of text under every row). */
    private lateinit var descView: TextView
    private val descs = HashMap<View, String>()

    private fun showDesc(v: View?) {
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
    private fun note(text: String) {
        val last = if (pane.childCount > 0) pane.getChildAt(pane.childCount - 1) else null
        if (last != null && last.isFocusable) {
            val t = Lang.tr(text)
            descs[last] = descs[last]?.let { "$it\n$t" } ?: t
            return
        }
        inlineNote(text)
    }

    /** An explanation that always shows in place: something to do before the rows below work. */
    private fun inlineNote(text: String) {
        pane.addView(label(text, 11f, C.TEXT3).apply {
            setLineSpacing(dp(3f).toFloat(), 1f)
            setPadding(dp(2f), dp(6f), dp(2f), dp(2f))
        })
    }

    /** One line at the top of a page saying how things stand. */
    private fun summary(text: String): TextView {
        val t = label(text, 12f, C.TEXT2).apply {
            background = rounded(0x14FFFFFF, dp(Look.R_SMALL).toFloat())
            setPadding(dp(12f), dp(9f), dp(12f), dp(9f))
            maxLines = 2
        }
        pane.addView(t, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4f); bottomMargin = dp(6f) })
        return t
    }

    private fun section(title: String) {
        pane.addView(label(title, 11f, C.TEXT2, bold = true), LinearLayout.LayoutParams(-2, -2).apply {
            topMargin = dp(16f)
            bottomMargin = dp(4f)
            leftMargin = dp(2f)
        })
    }

    private fun add(v: View) {
        pane.addView(v, LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = dp(4f)
            leftMargin = dp(16f) * indent
        })
    }

    private fun row(title: String, value: String? = null, selected: Boolean? = null, onClick: (() -> Unit)? = null): RowView {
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
    private fun go(key: String, title: String, value: String?): RowView {
        val r = row(title, value) { subPage(key)?.let { open(it) } }
        r.forward()
        return r
    }

    /** An action inside an open row. While it cannot be used it stays in place, greyed out, so the others do not jump. */
    private fun action(title: String, enabled: Boolean, onClick: () -> Unit): RowView {
        val r = RowView(this, title, null, null)
        if (enabled) r.setOnClickListener { onClick() } else r.passive = true
        add(r)
        return r
    }

    /** A row with a switch: OK flips it. [onLong] is an optional second action on Hold OK. */
    private fun toggle(title: String, on: Boolean, onLong: (() -> Unit)? = null, onChange: (Boolean) -> Unit): RowView {
        val r = row(title) { onChange(!on) }
        r.switch(on)
        if (onLong != null) r.setOnLongClickListener { onLong(); true }
        return r
    }

    /** A row that opens in place, like a drop-down: [children] adds its choices or actions. */
    private fun expand(key: String, title: String, value: String?, children: () -> Unit) {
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
    private fun advanced(key: String, children: () -> Unit) = expand("adv:$key", "Advanced", null, children)

    /**
     * A choice among more than a handful: a page of its own, the chosen one marked; picking one
     * goes back. (Up to four choices are a row of segments instead, changed with ◀ ▶.)
     */
    private fun choose(title: String, options: List<Pair<String, String?>>, selected: Int, pick: (Int) -> Unit) {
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
    private class Moving(val key: String, val from: Int, var at: Int, val size: Int, val commit: (Int, Int) -> Unit)
    private var moving: Moving? = null
    private var swallowUp = -1

    /**
     * A list whose items open a small menu on OK: "Move" (when [commit] is given) and [menu]'s
     * own actions. While an item is moved it is drawn where it would land.
     */
    private fun orderList(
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

    private fun startMove(key: String, from: Int, size: Int, commit: (Int, Int) -> Unit) {
        moving = Moving(key, from, from, size, commit)
        render(-1)
        moving?.let { headers["move:${it.key}"]?.requestFocus() }
        toast("▲ ▼ move  ·  OK put down  ·  Back cancel")
    }

    /** The keys while an item is carried; true when the key was used. */
    private fun moveKey(event: android.view.KeyEvent): Boolean {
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
    private val live = HashMap<String, String>()
    private val liveAsked = HashSet<String>()
    private val liveQueue = ArrayList<String>()

    /** What [entity] shows now ("21.5°", "Closed"), "…" while it is being read, null without Home Assistant. */
    private fun liveValue(entity: String): String? {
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

    private fun shownValue(entity: String, s: JSONObject): String = when (entity.substringBefore('.')) {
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
    private fun edgeKey(code: Int): Boolean {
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
    private fun moveIn(a: JSONArray, from: Int, to: Int) {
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
    private fun change(close: Boolean = false, moveTo: String? = null, work: () -> Unit) {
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

    private fun edit(close: Boolean = false, moveTo: String? = null, block: (JSONObject) -> Unit) =
        change(close, moveTo) { if (!ConfigStore.edit(this, block)) toast("Couldn't save the settings") }

    private fun pick(title: String, domains: String, cb: (String, String) -> Unit) {
        if (!cfg.haEnabled) {
            toast("Set up or switch on Home Assistant first")
            return
        }
        pendingFocus = focusedRow() ?: 0
        onPicked = cb
        open(Intent(this, PickEntityActivity::class.java).putExtra("title", title).putExtra("domains", domains), 7)
    }

    /** An editable list of entities stored in a JSON array: OK on one shows Move, Rename, Remove. */
    private fun entityList(id: String, arr: (JSONObject) -> JSONArray, items: List<HaItem>, addTitle: String, domains: String, allowRo: Boolean, max: Int = 0) {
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

    private fun saveSlots(l: HomeSlots.Layout?, key: String?, full: String? = null) {
        if (l == null) {
            if (full != null) toast(full)
            return
        }
        edit(moveTo = key) { r -> l.write(r) }
    }

    /** Why a placed button may not show on the home screen right now. */
    private fun slotNote(id: String): String? = when (id) {
        HomeSlots.LIBRARY -> if (MediaLib.sources(this).isEmpty()) "Shows once the Library has a source" else null
        HomeSlots.GAMES -> if (!Games.found(this)) "Shows once the Games folder has games" else null
        HomeSlots.CAMERAS -> if (!cfg.haEnabled) "Needs Home Assistant" else if (cfg.cameras.isEmpty()) "Shows once cameras are chosen" else null
        HomeSlots.MUSIC, HomeSlots.DASHBOARD, HomeSlots.TODAY -> if (!cfg.haEnabled) "Needs Home Assistant" else null
        HomeSlots.STATUS -> if (!cfg.haEnabled) "Needs Home Assistant" else if (cfg.status.isEmpty() && !(cfg.weatherChip && cfg.weather != null)) "Empty: the dashboard button shows instead" else null
        else -> null
    }

    private fun slotsPart() {
        val l = cfg.slots
        add(SegmentRow(this, "Button names", listOf("Icon only", "Icon and name"), if (cfg.buttonLabels) 1 else 0) { i ->
            ConfigStore.edit(this) { it.put("button_labels", i == 1) }
            cfg = Config.load(this)
        })
        note("With names, each button in the corners has its short name under it, so it is clear what it opens.")
        fun corner(ids: List<String>, top: Boolean) {
            orderList(if (top) "slots-top" else "slots-bottom", ids.size, { HomeSlots.name(ids[it]) }, { slotNote(ids[it]) }, numbered = true,
                commit = { from, to ->
                    val list = ids.toMutableList()
                    val x = list.removeAt(from)
                    list.add(to, x)
                    saveSlots(if (top) HomeSlots.normalize(l.bottom, list) else HomeSlots.normalize(list, l.top), null)
                }) { i ->
                val id = ids[i]
                val acts = ArrayList<Pair<String, () -> Unit>>()
                if (top && id !in HomeSlots.TOP_ONLY && l.bottom.size < HomeSlots.BOTTOM_MAX) acts.add("Move to the bottom left" to { saveSlots(HomeSlots.add(l, id, false), null) })
                if (!top && l.top.size < HomeSlots.TOP_MAX) acts.add("Move to the top right" to { saveSlots(HomeSlots.add(l, id, true), null) })
                if (id !in HomeSlots.ALWAYS) acts.add("Remove from the home screen" to { saveSlots(HomeSlots.remove(l, id), null) })
                else acts.add("Can't be removed: the settings open from it" to { })
                acts
            }
            if (ids.isEmpty()) row("Empty")
        }
        section("Bottom left  ·  up to ${HomeSlots.BOTTOM_MAX}")
        corner(l.bottom, false)
        section("Top right  ·  up to ${HomeSlots.TOP_MAX}")
        corner(l.top, true)
        val rest = l.unplaced()
        if (rest.isNotEmpty()) {
            section("Not on the home screen")
            for (id in rest) {
                row("+  " + Lang.tr(HomeSlots.name(id)), slotNote(id)) {
                    val acts = ArrayList<Pair<String, () -> Unit>>()
                    if (id !in HomeSlots.TOP_ONLY && l.bottom.size < HomeSlots.BOTTOM_MAX) acts.add("Add to the bottom left" to { saveSlots(HomeSlots.add(l, id, false), null) })
                    if (l.top.size < HomeSlots.TOP_MAX) acts.add("Add to the top right" to { saveSlots(HomeSlots.add(l, id, true), null) })
                    if (acts.isEmpty()) toast("Both corners are full: move or remove a button first")
                    else Popup.menu(this, HomeSlots.name(id), acts.map { Lang.tr(it.first) }) { k -> acts[k].second() }
                }
            }
        }
        section("More")
        action("Reset the buttons", l.custom) { edit(close = true) { r -> r.remove("home_bottom"); r.remove("home_top") } }
        note("Back to the corners as they came: all apps, library, games, cameras and music at the bottom; the status bar, Today and the quick settings at the top.")
        inlineNote("OK on a button: move it, put it in the other corner, or take it off. The status bar only fits at the top; the quick settings stay, as the settings open from them.")
    }

    // ---------- pages ----------

    /** The tier's reason in Hungarian (LowRam.reason is English, for logs and Home Assistant). */
    private fun tierReasonHu(): String = LowRam.reason
        .replace("set in the settings", "kézzel beállítva")
        .replace("Android calls it a low-RAM TV", "az Android kevés RAM-os tévének jelöli")
        .replace(" GB RAM", " GB RAM").replace(Regex("(\\d)\\.(\\d) GB"), "$1,$2 GB")
        .replace(Regex(" · (\\d) steps? lower after "), " · $1 szinttel lejjebb ezért: ")
        .replace("running out of memory", "elfogyott a memória")
        .replace("the graphics memory running out", "elfogyott a grafikus memória")

    private fun backgroundPage() {
        section("Background")
        val options = Backgrounds.options(this)
        row("Picture set", options.firstOrNull { it.key == cfg.background }?.title ?: cfg.background) {
            choose("Picture set", options.map { it.title to it.subtitle }, options.indexOfFirst { it.key == cfg.background }) { i ->
                ConfigStore.edit(this) { it.put("background", options[i].key) }
                cfg = Config.load(this)
            }
        }.forward()
        note("Each picture set has four pictures. The launcher switches between them at dawn, during the day, at dusk and at night, following the real sunrise and sunset. The picture behind this panel is a live preview.")
        if (Backgrounds.isPhoto(cfg.background)) {
            row("Next wallpaper") {
                Backgrounds.next(this)
                backdrop.show(cfg.background, Backgrounds.phase(this, cfg), true)
            }
        }
        nasSection()
        add(SliderRow(this, "Darkening", cfg.dim, 0f, 0.9f, 0.05f, { "${Math.round(it * 100)}%" }) { v ->
            backdrop.setDim(v)
            ConfigStore.edit(this) { it.put("dim", Math.round(v * 100) / 100.0) }
        })
        val phases = listOf(Phase.HAJNAL, Phase.NAPPAL, Phase.ALKONY, Phase.EJSZAKA)
        val previewed = Prefs.phaseOverride(this)
        add(SegmentRow(this, "Preview", listOf("Auto", "Dawn", "Day", "Dusk", "Night"), if (previewed == null) 0 else phases.indexOf(previewed) + 1) { i ->
            Prefs.setPhaseOverride(this, if (i == 0) null else phases[i - 1])
            backdrop.show(cfg.background, Backgrounds.phase(this, cfg), true)
        })
        note("A preview lasts 10 minutes, then the picture follows the sun again.")
        section("Motion")
        val levels = listOf("full", "reduced", "off")
        add(SegmentRow(this, "Animations", listOf("Full", "Reduced", "Off"), levels.indexOf(cfg.animations).coerceAtLeast(0)) { i ->
            ConfigStore.edit(this) { it.put("animations", levels[i]) }
            cfg = Config.load(this)
        })
        note("Reduced keeps only short fades. Off also stops the gliding cursor and the smooth scrolling.")
        toggle("OLED pixel shift", cfg.pixelShift) { on -> edit { it.put("pixel_shift", on) } }
        note("For OLED screens: the home screen moves by a pixel or two every minute, so nothing stays in one place long enough to burn in. LCD screens (the TCL) don't need it.")
        section("Little visitors")
        add(SegmentRow(this, "Bears and bunnies", listOf("Off", "A few", "Lots"), cfg.critters) { i ->
            ConfigStore.edit(this) { it.put("critters", i) }
            cfg = Config.load(this)
        })
        note("They walk along the tops of the tiles and buttons on the home screen, sit down now and then, and hop from one to the next.")
        toggle("Christmas", cfg.christmas) { on -> edit { it.put("christmas", on) } }
        note("Reindeer take the place of the bears and bunnies, Santa's sleigh flies across the screen now and then, and the app tiles light up with a string of fairy lights instead of the glow.")
        section("Language")
        add(SegmentRow(this, "Language", listOf("English", "Magyar"), if (Lang.hu) 1 else 0) { i ->
            val code = if (i == 1) "hu" else "en"
            if ((code == "hu") != Lang.hu) {
                ConfigStore.edit(this) { it.put("language", code) }
                cfg = Config.load(this)
                recreate()
            }
        })
        note("The launcher's language. The TV's own menus follow the TV's language.")
    }

    private fun favoritesPage() {
        toggle("Show the favorites row", cfg.favoritesRow) { on -> edit { it.put("favorites_row", on) } }
        note("Hidden: the home screen shows no row of apps; the apps are under All apps. The favorites are kept for when the row is switched on again.")
        if (cfg.favoritesRow) {
            toggle("App names under the tiles", cfg.appNames) { on -> edit { it.put("app_names", on) } }
            note("For apps whose banner has no name, or only a small one.")
        }
        section("Order")
        val favs = FavStore.get(this, cfg)
        orderList("fav", favs.size, { i ->
            val pkg = favs[i]
            Apps.one(this, pkg)?.label ?: Folders.get(this, Folders.idOf(pkg))?.let { "▣ " + it.name } ?: pkg
        }, { null }, numbered = true, commit = { from, to ->
            change {
                val x = favs.removeAt(from)
                favs.add(to, x)
                FavStore.set(this, favs)
            }
        }) { i ->
            listOf("Remove" to {
                change {
                    favs.removeAt(i)
                    FavStore.set(this, favs)
                }
            })
        }
        if (favs.isNotEmpty()) note("OK on an app: move or remove it. On the home screen, hold OK on a tile for the same.")
        section("More")
        row("+  Add apps", "All apps") { open(Intent(this, AllAppsActivity::class.java)) }
        row("Reset to the default favorites") {
            change(close = true) { FavStore.reset(this) }
            toast("Favorites reset")
        }
    }

    /** Hands the Home button to this launcher or back to Google TV home, through Home Assistant's ADB connection. */
    private fun setDefaultHome(ours: Boolean) {
        val client = cfg.client()
        if (client == null) {
            toast("Set up or switch on Home Assistant first: the TV only lets this be changed over ADB")
            return
        }
        if (!ours && !Apps.stockInstalled(this)) {
            toast("Google TV home is not installed on this TV")
            return
        }
        val want = if (ours) packageName else Apps.stock(this)
        if (Apps.defaultHome(this) == want) {
            change(close = true) { }
            return
        }
        toast("Switching…")
        Adb.run(this, cfg, Apps.homeCommand(this, ours)) { r ->
            Bg.main.postDelayed({
                when {
                    r != Adb.Result.OK -> toast(Adb.explain(r))
                    Apps.defaultHome(this) == want -> toast(if (ours) "The Home button now opens this launcher" else "The Home button now opens Google TV home")
                    else -> toast("The TV did not switch")
                }
                change(close = true) { }
            }, 700)
        }
    }

    private fun camerasPage() {
        section("Camera wall")
        entityList("cameras", { r -> ConfigStore.array(r, "cameras") }, cfg.cameras, "Add camera", "camera", false)
        note("Every camera listed here is on the camera wall, in this order.")
        toggle("Live video instead of pictures", cfg.liveVideo) { on ->
            edit { r -> ConfigStore.obj(r, "live").put("enabled", on) }
        }
        note("Full screen and the pop-ups play the cameras' video from Frigate's RTSP restream; the camera wall stays pictures. If a stream does not start within ten seconds, pictures are shown as before.")
        if (cfg.liveVideo) advanced("live") {
            row("Stream address", cfg.liveUrl) {
                Popup.text(this, "Stream address", cfg.liveUrl, "{host}: Home Assistant's address, {camera}: the camera's name") { v ->
                    edit { r -> ConfigStore.obj(r, "live").put("url", v.ifBlank { Config.DEFAULT_LIVE_URL }) }
                }
            }
            note("Frigate's add-on only offers the restream when its port 8554 is open.")
            cfg.cameras.firstOrNull()?.let { cam -> row("Example", cfg.stream(cam.entity) ?: "") }
        }

        section("Pop-ups")
        toggle("Show cameras over other apps", cfg.popups) { on ->
            edit { r -> ConfigStore.obj(r, "popups").put("enabled", on) }
            PopupService.sync(this)
        }
        note("When one of the sensors below turns on, its camera appears in the bottom right corner for a while, over whatever is on. While it is up, Back closes it, OK opens the camera full screen and any other key just closes it.")
        if (!cfg.popups) return
        if (!PopupService.allowed(this)) {
            row("Allow pop-ups over other apps", "needs Home Assistant") {
                Adb.run(this, cfg, PopupService.allowCommand(this)) { r ->
                    Bg.main.postDelayed({
                        toast(if (r == Adb.Result.OK && PopupService.allowed(this)) "Pop-ups allowed" else Adb.explain(r))
                        change { }
                    }, 600)
                }
            }
        }
        val lengths = listOf(10, 20, 30, 60)
        add(SegmentRow(this, "Show for", lengths.map { "$it s" }, lengths.indexOf(cfg.popupSeconds).let { if (it < 0) 1 else it }) { i ->
            ConfigStore.edit(this) { r -> ConfigStore.obj(r, "popups").put("seconds", lengths[i]) }
            cfg = Config.load(this)
            PopupService.sync(this)
        })
        val triggers = cfg.popupTriggers
        // the first edit writes the automatic list into the settings file, so it can be changed
        fun list(r: JSONObject): JSONArray {
            val o = ConfigStore.obj(r, "popups")
            if (!o.has("triggers")) {
                val a = JSONArray()
                triggers.forEach { a.put(JSONObject().put("entity", it.entity).put("camera", it.camera)) }
                o.put("triggers", a)
            }
            return o.getJSONArray("triggers")
        }
        section("Pop up when")
        if (triggers.isEmpty()) row("No sensors yet")
        orderList("pop", triggers.size, { triggers[it].title }, { i -> cfg.cameras.firstOrNull { it.entity == triggers[i].camera }?.title ?: triggers[i].camera },
            desc = { triggers[it].entity + "  →  " + triggers[it].camera }) { i ->
            val t = triggers[i]
            listOf(
                "Choose the camera" to {
                    pick("Camera to show", "camera") { entity, _ ->
                        edit { r -> list(r).getJSONObject(i).put("camera", entity) }
                        PopupService.sync(this)
                    }
                },
                "Show it now" to { PopupService.test(this, t.camera) },
                "Remove" to {
                    edit { r -> list(r).remove(i) }
                    PopupService.sync(this)
                }
            )
        }
        row("+  Add sensor", "for example a person on a camera") {
            pick("Sensor that opens the pop-up", "binary_sensor") { entity, _ ->
                edit { r -> list(r).put(JSONObject().put("entity", entity).put("camera", PopupTrigger.cameraFor(entity))) }
                PopupService.sync(this)
            }
        }
    }

    private fun inputsPage() {
        val all = Inputs.all(this)
        note("The TV's HDMI inputs, at the bottom right of the home screen. OK shows or hides one, Hold OK renames it.")
        section("Show on the home screen")
        if (all.isEmpty()) row("This TV reports no HDMI inputs")
        for (inp in all) {
            val hidden = inp.id in cfg.inputsHidden
            val custom = cfg.inputNames[inp.id]
            toggle((custom ?: inp.name) + (inp.device?.let { "  ·  $it" } ?: ""), !hidden, onLong = {
                Popup.text(this, "Input name", custom ?: inp.name, "Empty: use the TV's name (${inp.name})") { v ->
                    edit { r -> if (v.isBlank()) ConfigStore.obj(r, "input_names").remove(inp.id) else ConfigStore.obj(r, "input_names").put(inp.id, v) }
                }
            }) { show ->
                edit { r ->
                    val set = cfg.inputsHidden.toMutableSet()
                    if (show) set.remove(inp.id) else set.add(inp.id)
                    val a = JSONArray()
                    set.forEach { a.put(it) }
                    r.put("inputs_hidden", a)
                }
            }
        }
    }

    private fun remotePage() {
        note("The red, green, yellow and blue buttons of the remote, each with a Home Assistant action: a scene, a script, a light or switch to turn on or off, a button to press, or a camera to pop up.")
        section("Colour buttons")
        for ((key, title, _) in ColorKeys.KEYS) {
            val item = cfg.colorKeys[key]
            expand("color_$key", title, item?.title ?: "Nothing") {
                row(if (item == null) "Choose an action" else "Choose another action") {
                    pick(title, ColorKeys.DOMAINS) { entity, name ->
                        edit { r -> ConfigStore.obj(r, "color_keys").put(key, JSONObject().put("entity", entity).put("label", name)) }
                    }
                }
                if (item?.entity != ColorKeys.QUICK) row("Open the quick settings") {
                    // for remotes without a gear button
                    edit { r -> ConfigStore.obj(r, "color_keys").put(key, JSONObject().put("entity", ColorKeys.QUICK).put("label", "Quick settings")) }
                    if (!KeyService.isOn(this) && cfg.haEnabled) {
                        Adb.run(this, cfg, ColorKeys.enableCommand(this)) { r -> if (r != Adb.Result.OK) toast(Adb.explain(r)) }
                    }
                }
                if (item != null) {
                    row("Name", item.title) {
                        Popup.text(this, "Name", item.label, "Shown when the button is pressed") { v ->
                            edit { r -> ConfigStore.obj(r, "color_keys").optJSONObject(key)?.put("label", v) }
                        }
                    }
                    row("Nothing") { edit { r -> ConfigStore.obj(r, "color_keys").remove(key) } }
                }
            }
        }
        section("Where they work")
        val everywhere = cfg.colorKeysEverywhere
        add(SegmentRow(this, "Colour buttons work", listOf("On the home screen", "In every app"), if (everywhere) 1 else 0) { i ->
            setColorKeysEverywhere(i == 1)
        })
        if (everywhere && !KeyService.isOn(this)) note("Waiting for the TV to start the button service. If this stays, choose “In every app” again.")
        note("In every app, the launcher watches the colour buttons through an accessibility service, switched on over ADB by Home Assistant's Android TV integration. Only buttons that have an action are taken over; the others keep working as before in the apps, for example for teletext or the programme guide.")
        section("Gear button")
        val modes = SettingsKey.MODES
        val names = listOf("Automatic", "Quick settings", "Display & sound", "All settings", "TV decides")
        val cur = modes.indexOf(cfg.settingsKey).coerceAtLeast(0)
        row("Gear button opens", names[cur]) {
            choose("Gear button opens", names.map { it to null }, cur) { i ->
                ConfigStore.edit(this) { it.put("settings_key", modes[i]) }
                cfg = Config.load(this)
                if (modes[i] != "tv" && !KeyService.isOn(this) && cfg.haEnabled) {
                    Adb.run(this, cfg, ColorKeys.enableCommand(this)) { r -> if (r != Adb.Result.OK) toast(Adb.explain(r)) }
                }
            }
        }.forward()
        row("Try the quick settings") { QuickPanel.show(this) }
        note("Google TV home answers the gear button with its settings panel. Automatic: while Google TV home is switched off, the button opens the launcher's own quick settings instead, in every app (through the same accessibility service as the colour buttons). Quick settings: always the launcher's panel, even with Google TV home on. The gear in the home screen's top right corner opens it too.")
        if (cfg.haEnabled) {
            ampSection()
        }
    }

    /** The volume buttons working an infrared-only amplifier through a Home Assistant IR remote. */
    private fun ampSection() {
        section("Volume buttons")
        val amp = cfg.amp
        row("Volume buttons work", if (amp == null) "The TV" else "The amplifier · ${amp.remote}") {
            pick("Infrared remote that reaches the amplifier", "remote") { entity, _ ->
                edit { r -> ConfigStore.obj(r, "amp_volume").put("remote", entity) }
                if (!KeyService.isOn(this)) {
                    Adb.run(this, cfg, ColorKeys.enableCommand(this)) { r -> if (r != Adb.Result.OK) toast(Adb.explain(r)) }
                }
            }
        }
        if (amp == null) {
            note("For an amplifier that only listens to infrared: the TV remote's volume and mute buttons are sent to it through an infrared remote in Home Assistant (a Broadlink), in every app.")
            return
        }
        fun learn(title: String, command: String) {
            toast("Point the amplifier's remote at the Broadlink and press $title")
            val c = cfg
            Bg.run({
                try {
                    c.client()!!.call("remote", "learn_command", JSONObject()
                        .put("entity_id", amp.remote).put("device", amp.device).put("command", command).put("timeout", 15), 25000)
                    true
                } catch (e: Exception) { false }
            }) { ok -> toast(if (ok == true) "Done: try it with “Try” below" else "Nothing was learnt, try again") }
        }
        fun test(title: String, command: String) {
            AmpVolume.test(this, cfg, command) { ok -> if (!ok) toast("Couldn't send $title") }
        }
        row("Try: volume up") { test("volume up", amp.up) }
        row("Try: volume down") { test("volume down", amp.down) }
        row("Try: mute") { test("mute", amp.mute) }
        expand("amp_learn", "Teach the Broadlink the amplifier's buttons", "Commands of “${amp.device}”") {
            row("Learn volume up") { learn("Volume +", amp.up) }
            row("Learn volume down") { learn("Volume −", amp.down) }
            row("Learn mute") { learn("Mute", amp.mute) }
            row("Commands saved as", amp.device) {
                Popup.text(this, "Commands saved as", amp.device, "The device name in the Broadlink, e.g. ${AmpRemote.DEVICE}") { v ->
                    if (v.isNotBlank()) edit { r -> ConfigStore.obj(r, "amp_volume").put("device", v.trim()) }
                }
            }
        }
        row("Give the volume buttons back to the TV") { edit { r -> r.remove("amp_volume") } }
        note("The volume and mute buttons go to the amplifier in every app; holding a button keeps stepping. The amplifier tells nothing back, so the corner sign shows the direction, not the level. Set the TV's optical output to a fixed level, so the TV does not turn the sound down before the amplifier.")
    }

    private fun nasSection() {
        val nas = cfg.nas
        go("storage", "Wallpapers from a network folder", nas?.label ?: "Not set")
        if (nas != null && cfg.background != NasWallpapers.KEY) row("Use these wallpapers") {
            edit { it.put("background", NasWallpapers.KEY) }
        }
        note("Pictures for a part of the day have a word for it in their name or folder: hajnal / dawn, nappal / day, alkony / dusk, éjszaka / night (others suit any time). Pictures with karácsony / christmas in their name or folder are for Christmas mode. Whatever is in the folder is used; the launcher looks again every half hour.")
    }

    private fun setColorKeysEverywhere(on: Boolean) {
        if (on == cfg.colorKeysEverywhere && on == KeyService.isOn(this)) return
        if (!cfg.haEnabled) {
            toast("Set up or switch on Home Assistant first: the TV only lets this be switched on over ADB")
            change { }
            return
        }
        if (!on && cfg.kids.on) {
            // the service stays: the kids profile's app lock needs it
            edit { it.put("color_keys_everywhere", false) }
            return
        }
        toast(if (on) "Switching on…" else "Switching off…")
        Adb.run(this, cfg, if (on) ColorKeys.enableCommand(this) else ColorKeys.disableCommand()) { r ->
            Bg.main.postDelayed({
                when {
                    r != Adb.Result.OK -> toast(Adb.explain(r))
                    on && !KeyService.isOn(this) -> toast("The TV did not start the button service")
                    on -> toast("The colour buttons now work in every app")
                    else -> toast("The colour buttons now work on the home screen only")
                }
                edit { it.put("color_keys_everywhere", on && (r == Adb.Result.OK)) }
            }, 1500)
        }
    }

    private fun homeRoot() {
        val l = cfg.slots
        go("buttons", "Buttons in the corners", "Bottom ${l.bottom.size} · top ${l.top.size}")
        note("The launcher's own buttons: up to five in the bottom left corner, up to four in the top right one. On the home screen, hold OK on a button to move or remove it there.")
        val favs = FavStore.get(this, cfg).size
        go("favorites", "Favorites row", if (!cfg.favoritesRow) "Hidden" else if (favs == 1) "1 app" else "$favs apps")
        note("The row of apps in the middle of the home screen: shown or hidden, and in what order.")
        go("status", "Status bar", if (!cfg.haEnabled) "Needs Home Assistant" else if (cfg.status.size == 1) "1 item" else "${cfg.status.size} items")
        note("The Home Assistant statuses in one capsule at the top right, and the weather before them. OK on it opens the dashboard.")
        go("scenes", "Quick actions", if (!cfg.haEnabled) "Needs Home Assistant" else if (cfg.scenes.size == 1) "1 item" else "${cfg.scenes.size} items")
        note("The scenes, scripts and switches in the middle of the bottom row.")
        go("nowplaying", "Now playing card", if (!cfg.haEnabled) "Needs Home Assistant" else if (cfg.nowPlaying != null) cfg.nowPlayingLabel else "None")
        note("A card below the clock while music plays, with play and pause.")
        val inputs = Inputs.all(this)
        go("inputs", "Inputs", if (inputs.isEmpty()) "None" else "${inputs.count { it.id !in cfg.inputsHidden }} / ${inputs.size}")
        note("The TV's HDMI inputs at the bottom right: which are shown, and their names.")
        go("reco", "Recommendations", if (cfg.recommendations) "On" else "Off")
        note("The streaming apps' rows below the home screen, reached with Down on the bottom row.")
        section("Look")
        add(SegmentRow(this, "Tiles", listOf("Standard", "Live"), if (cfg.design == "live") 1 else 0) { i ->
            ConfigStore.edit(this) { it.put("design", if (i == 1) "live" else "standard") }
            cfg = Config.load(this)
        })
        note("Live: taller favourite tiles that show what each app recommends right now, with the app's badge in the corner. The tile under the cursor moves on to the next recommendation every few seconds. Standard: the apps' own banners.")
        val clockSum = listOf(
            if (cfg.clockStyle == "analog") "Analog" else if (cfg.clock24) "24 h" else "12 h",
            if (cfg.clockCenter) "Centre" else "Left",
            when {
                !cfg.weatherChip -> "no weather"
                cfg.weatherByClock -> "weather beside it"
                else -> "weather in the status bar"
            }
        ).joinToString("  ·  ") { Lang.tr(it) }
        go("clock", "Clock and weather", clockSum)
        note("The clock's look and place, the date, and where the weather shows: beside the clock or in the status bar.")
    }

    private fun clockPage() {
        section("Clock")
        add(SegmentRow(this, "Style", listOf("Digital", "Analog"), if (cfg.clockStyle == "analog") 1 else 0) { i ->
            ConfigStore.edit(this) { it.put("clock", if (i == 1) "analog" else "digital") }
            cfg = Config.load(this)
        })
        note("Analog: a thin ring with two hands, drawn once a minute.")
        add(SegmentRow(this, "Time format", listOf("24 h", "12 h"), if (cfg.clock24) 0 else 1) { i ->
            ConfigStore.edit(this) { it.put("clock_format", if (i == 1) "12" else "24") }
            cfg = Config.load(this)
            render(focusedRow() ?: 0)
        })
        note("13:05 or 1:05. The kids screen's clock follows it too.")
        toggle("Date below the clock", cfg.clockDate) { on -> edit { it.put("clock_date", on) } }
        add(SegmentRow(this, "Position", listOf("Left", "Centre"), if (cfg.clockCenter) 1 else 0) { i ->
            ConfigStore.edit(this) { it.put("clock_position", if (i == 1) "center" else "left") }
            cfg = Config.load(this)
        })
        note("Centre: the clock in the middle of the top, the background framed around it. The buttons stay in the top right corner.")
        section("Weather")
        val place = if (!cfg.weatherChip) 0 else if (cfg.weatherByClock) 2 else 1
        add(SegmentRow(this, "Weather", listOf("Off", "Status bar", "Beside the clock"), place) { i ->
            ConfigStore.edit(this) { r ->
                r.put("weather_chip", i != 0)
                if (i != 0) r.put("weather_place", if (i == 2) "clock" else "bar")
            }
            cfg = Config.load(this)
        })
        note("Status bar: small, first in the capsule at the top right. Beside the clock: the temperature large, with the sky's icon, which leaves the top right corner room.")
        if (cfg.weather == null) inlineNote("Choose a weather source first: Smart home › Dashboard › Weather source.")
    }

    private fun statusPage() {
        if (!cfg.haEnabled) inlineNote("Set up Home Assistant first (Smart home › Connection).")
        add(SegmentRow(this, "Style", listOf("Full", "Compact"), if (cfg.statusCompact) 1 else 0) { i ->
            ConfigStore.edit(this) { it.put("status_style", if (i == 1) "compact" else "full") }
            cfg = Config.load(this)
        })
        note("Full: the name and the value (“Living room 21.5°”). Compact: the icon and the value only. When the full ones do not fit beside the clock, the bar turns compact by itself, and if that is still too wide the last ones step aside.")
        val weatherWhere = if (!cfg.weatherChip) "Off" else if (cfg.weatherByClock) "Beside the clock" else "In the status bar"
        go("clock", "Weather", weatherWhere)
        note("Where the weather shows is set with the clock: Home screen › Clock and weather.")
        section("Statuses  ·  up to 4")
        entityList("status", { r -> ConfigStore.array(r, "status") }, cfg.status, "Add status", "", false, max = 4)
        note("Any Home Assistant entity: a temperature, the gate, the power use. OK on one moves, renames or removes it.")
    }

    private fun scenesPage() {
        if (!cfg.haEnabled) inlineNote("Set up Home Assistant first (Smart home › Connection).")
        section("Quick actions  ·  up to 6")
        entityList(
            "scenes", { r -> ConfigStore.array(r, "scenes") }, cfg.scenes, "Add quick action",
            "scene,script,light,switch,input_boolean,button,input_button,automation,fan", false, max = 6
        )
        note("A scene, a script, a light or switch to turn on or off, a button to press. OK on one moves, renames or removes it.")
    }

    private fun nowPlayingPage() {
        row("Media player", cfg.nowPlaying ?: "None") {
            pick("Choose media player", "media_player") { entity, name ->
                edit { r -> r.put("now_playing", entity); if (r.optString("now_playing_label").isBlank()) r.put("now_playing_label", name) }
            }
        }
        note("The card only shows while this player is playing. On the card, OK plays or pauses and Hold OK opens Music zones.")
        if (cfg.nowPlaying != null) {
            row("Card label", cfg.nowPlayingLabel) {
                Popup.text(this, "Card label", cfg.nowPlayingLabel) { v -> edit { it.put("now_playing_label", v) } }
            }
            row("Remove the card") { edit { it.remove("now_playing") } }
        }
        row("Music zones", "Roon") { open(Intent(this, MusicActivity::class.java)) }
        note("Every Roon zone with playback buttons; OK on a zone puts it on the home screen.")
    }

    private fun recoPage() {
        toggle("Show recommendations", cfg.recommendations) { on -> edit { it.put("recommendations", on) } }
        note("The streaming apps' rows below the home screen; Down on the bottom row slides up to them.")
        if (!cfg.recommendations) return
        toggle("Continue watching", cfg.recoWatchNext) { on -> edit { it.put("reco_watch_next", on) } }
        note("What you started watching in the apps, as the first row.")
        toggle("New in the library", cfg.recoLibrary) { on -> edit { it.put("reco_library", on) } }
        note("The films and series added to the library in the last two months, as a row after Continue watching; OK opens the title in the library.")
        toggle("“Recommendations” mark at the bottom", cfg.recoMarker) { on -> edit { it.put("reco_marker", on) } }
        note("The small mark at the bottom edge of the home screen that shows there are rows below. Down on the bottom row reaches them either way.")
        section("Apps")
        val list = publishers
        when {
            !Reco.allowed(this) -> inlineNote("Press Down on the bottom row of the home screen and choose Allow; then the apps can be chosen here.")
            list == null -> {
                row("Looking for apps…")
                val app = applicationContext
                Bg.run({ Reco.publishers(app) }) { found ->
                    publishers = found ?: emptyList()
                    change { }
                }
            }
            list.isEmpty() -> row("No app has published recommendations yet")
            else -> for ((pkg, name) in list) {
                toggle(name, pkg !in cfg.recoHidden) { on ->
                    edit { r ->
                        val set = cfg.recoHidden.toMutableSet()
                        if (on) set.remove(pkg) else set.add(pkg)
                        r.put("reco_hidden", JSONArray().apply { set.forEach { put(it) } })
                    }
                }
            }
        }
        section("Row order")
        action("Reset the row order", cfg.recoOrder.isNotEmpty()) { edit { it.remove("reco_order") } }
        note("On the home screen, hold OK on a recommendation to move its row up or down.")
    }

    private fun smartRoot() {
        val line = summary(when {
            !cfg.haOn -> "Home Assistant is switched off"
            !cfg.haEnabled -> "Home Assistant is not set up yet"
            else -> "Home Assistant: checking…"
        })
        cfg.client()?.let { client ->
            Bg.run({ client.ping() }) { v ->
                line.text = Lang.tr(if (v != null) "Home Assistant: connected" else "Home Assistant: not reachable") + (v?.let { "  ·  $it" } ?: "")
            }
        }
        go("ha", "Connection", if (!cfg.haOn) "Off" else cfg.haUrl ?: "Not set")
        note("The server's address and the access token; Home Assistant can also be switched off here.")
        if (!cfg.haOn) return
        go("dashboard", "Dashboard", Lovelace.chosenTitle(this))
        note("What opens from the status bar or the dashboard button: one of Home Assistant's dashboards or the built-in one, and the weather.")
        go("cameras", "Cameras", if (cfg.cameras.size == 1) "1 item" else "${cfg.cameras.size} items")
        note("The camera wall, live video and the camera pop-ups over other apps.")
        go("today", "Today panel", if (cfg.todoLists.size == 1) "1 item" else "${cfg.todoLists.size} items")
        note("The to-do lists on the Today panel.")
        go("notify", "Notifications", if (cfg.notify) "On" else "Off")
        note("Short messages from Home Assistant as a card over whatever is on.")
        go("qlights", "Quick settings lights", if (cfg.quickLights.isEmpty()) "Automatic" else if (cfg.quickLights.size == 1) "1 item" else "${cfg.quickLights.size} items")
        note("The lights on the quick settings' Home tiles. With none chosen, the light groups of the TV's room.")
    }

    private fun notifyPage() {
        toggle("Show Home Assistant notifications", cfg.notify) { on ->
            edit { r -> ConfigStore.obj(r, "notify").put("enabled", on) }
            PopupService.sync(this)
        }
        note("Short messages from Home Assistant's \"TV notification\" script appear as a card in the top right corner for a few seconds, over whatever is on. The card takes no keys: the remote keeps working in the app.")
        if (!cfg.notify) return
        if (!PopupService.allowed(this)) {
            row("Allow cards over other apps", "needs Home Assistant") {
                Adb.run(this, cfg, PopupService.allowCommand(this)) { r ->
                    Bg.main.postDelayed({
                        toast(if (r == Adb.Result.OK && PopupService.allowed(this)) "Allowed" else Adb.explain(r))
                        change { }
                    }, 600)
                }
            }
        }
        val lengths = listOf(8, 12, 20, 30)
        add(SegmentRow(this, "Show for", lengths.map { "$it s" }, lengths.indexOf(cfg.notifySeconds).let { if (it < 0) 1 else it }) { i ->
            ConfigStore.edit(this) { r -> ConfigStore.obj(r, "notify").put("seconds", lengths[i]) }
            cfg = Config.load(this)
            PopupService.sync(this)
        })
        row("Show a test notification") { PopupService.testNote(this) }
        advanced("notify") {
            row("Text helper", cfg.notifyEntity) {
                pick("Helper the notifications are written to", "input_text") { entity, _ ->
                    edit { r -> ConfigStore.obj(r, "notify").put("entity", entity) }
                    PopupService.sync(this)
                }
            }
            note("The input_text helper the script writes the message into.")
        }
    }

    private fun todayPage() {
        section("To-do lists")
        entityList("todo", { r ->
            if (!r.has("todo_lists")) r.put("todo_lists", JSONArray().put(JSONObject().put("entity", "todo.shopping_list").put("label", "")))
            ConfigStore.array(r, "todo_lists")
        }, cfg.todoLists, "Add to-do list", "todo", false)
        note("Shown on the Today panel, opened with the Today button.")
    }

    private fun quickLightsPage() {
        section("Lights")
        entityList("qlights", { r -> ConfigStore.array(r, "quick_lights") }, cfg.quickLights, "Add a light", "light", false)
        note("The Home tiles of the quick settings: the cameras, all the lights of the TV's room, and these lights. With none chosen, the light groups of the TV's room are shown (at most four).")
    }

    private fun systemPage() {
        val version = try { packageManager.getPackageInfo(packageName, 0).versionName } catch (e: Exception) { "?" }
        LocalAdb.init(this)
        summary("$version  ·  " + Lang.tr("memory: " + LowRam.name()) + "  ·  ADB: " + Lang.tr(if (LocalAdb.ready()) "own" else "Home Assistant's"))
        section("Updates")
        updateRow()
        section("Home button")
        val current = Apps.defaultHome(this)
        val opens = when (current) {
            packageName -> "This launcher"
            Apps.STOCK_ATV, Apps.STOCK_GTV -> "Google TV home"
            null, "android" -> "The TV asks"
            else -> Apps.one(this, current)?.label ?: current
        }
        row("Home button opens", opens) {
            choose("Home button opens", listOf("This launcher" to null, "Google TV home" to null),
                if (current == packageName) 0 else if (current == Apps.stock(this)) 1 else -1) { i -> setDefaultHome(i == 0) }
        }.forward()
        note("The TV only allows this change over ADB. Choosing this launcher switches the Google TV home app off, because the TV otherwise always prefers it; choosing Google TV home switches it back on. Nothing is uninstalled.")
        section("ADB")
        row("This TV's own ADB", if (LocalAdb.ready()) "Allowed" else "Not allowed yet · OK to ask") {
            toast("Answer on the TV: tick Always allow, then Allow")
            Bg.slow({ LocalAdb.shell("echo ok", askMs = 90_000) != null }) { ok ->
                toast(if (ok == true) "Allowed: the launcher no longer needs Home Assistant for this" else "Not allowed")
                refresh()
            }
        }
        note("What only ADB may do (closing apps, turning the TV off, permissions, updates) the launcher does on the TV's own network ADB once it is allowed; Home Assistant's ADB is used while it is not.")
        row("This TV in Home Assistant", cfg.adbEntity ?: "Automatic") {
            pick("Choose this TV's Android TV (ADB) player", "media_player") { entity, _ -> edit { it.put("adb_entity", entity) } }
        }
        note("The Android TV (ADB) player Home Assistant reaches this TV with.")
        section("Performance")
        val perf = listOf("auto", "high", "medium", "low")
        val chosen = perf.indexOf(ConfigStore.read(this).optString("performance", "auto")).coerceAtLeast(0)
        add(SegmentRow(this, "Memory tier", listOf("Auto", "High", "Medium", "Low"), chosen) { i ->
            if (i == chosen) return@SegmentRow
            ConfigStore.edit(this) { it.put("performance", perf[i]) }
            // the tier is read when the launcher starts: it starts again
            Bg.main.postDelayed({ CrashLog.restartNow(this) }, 300)
        })
        note(if (Lang.hu) "Most: ${mapOf("high" to "erős", "medium" to "közepes", "low" to "gyenge")[LowRam.name()]} (${tierReasonHu()}). Automatikusan a tévé memóriájából; egy memóriahiba miatti összeomlás után a launcher magától lejjebb lép. Váltáskor újraindul."
            else "Now: ${LowRam.name()} (${LowRam.reason}). Automatic from the TV's memory; after a crash for want of memory the launcher steps down by itself. It restarts when this is changed.")
        section("Troubleshooting")
        row("Error log") { CrashLog.showLog(this) }
        note("What went wrong lately, if anything: the launcher keeps the last crashes here.")
        row("Settings file", "Android/data/$packageName/files/config.json")
        section("Shortcuts")
        if (Apps.stockHomeIntent(this) != null) row("Open Google TV home", "stock launcher") { Apps.openStockHome(this) }
        row("Open Android TV settings") {
            if (!Apps.openSystemSettings(this)) toast("Android settings are not available")
        }
    }

    // ---------- kids profile ----------

    private fun kidsEdit(block: (JSONObject) -> Unit) = edit { r -> block(ConfigStore.obj(r, "kids")) }

    private fun kidsPage() {
        val k = cfg.kids
        toggle("Kids profile", k.on) { on ->
            kidsEdit { it.put("enabled", on) }
            if (on && KidsTime.pin(this, cfg).isBlank()) askPin()
        }
        note("A profile for the kids: only the apps you choose, on big friendly tiles, and leaving it needs your PIN. An app they may not use (opened by voice search, from another app, or cast from a phone) sends the TV straight back to their screen.")
        if (!k.on) return
        row("Switch to the kids profile") {
            Profile.set(this, true)
            finish()
        }
        note("The TV is theirs straight away; back to the grown-ups' profile with the PIN.")

        section("Profiles")
        row("Name", k.name) {
            Popup.text(this, "Name", k.name, "The kids screen says: Hi, …!") { v -> if (v.isNotBlank()) kidsEdit { it.put("name", v) } }
        }
        row("Kids' picture", avatarName(k.avatar)) { chooseAvatar(true) }
        row("Grown-ups' profile name", k.mainName) {
            Popup.text(this, "Grown-ups' profile name", k.mainName, "Shown on the profile picker") { v -> if (v.isNotBlank()) kidsEdit { it.put("main_name", v) } }
        }
        row("Grown-ups' picture", avatarName(k.mainAvatar)) { chooseAvatar(false) }
        val pin = KidsTime.pin(this, cfg)
        row("PIN", if (pin.isBlank()) "Not set" else if (KidsTime.haPinHelper) "•••• · Home Assistant" else "••••") { askPin() }
        note(when {
            KidsTime.haPinHelper -> "The PIN is kept in Home Assistant (Kids TV PIN), shared by every TV, and can be changed there as well. A PIN set here is saved there too."
            pin.isBlank() -> "Without a PIN anyone can open the grown-ups' profile."
            else -> "The PIN opens the grown-ups' profile, from the kids screen and on the profile picker."
        })
        val wakes = listOf("ask", "kids", "last")
        add(SegmentRow(this, "When the TV wakes up", listOf("Who's watching?", "Kids profile", "Last profile"), wakes.indexOf(k.onWake).coerceAtLeast(0)) { i ->
            KidsStore.edit(this) { it.put("on_wake", wakes[i]); it.remove("start_kids") }
            cfg = Config.load(this)
        })
        note("Who's watching? shows the profiles as big round pictures whenever the TV wakes up or starts; the grown-ups' profile then asks for the PIN, so it is never left open for the kids.")

        section("Apps")
        val count = k.apps.count { Apps.one(this, it) != null }
        go("kidsapps", "Allowed apps", if (count == 1) "1 app" else "$count apps")
        note("The apps the kids profile shows and may open, in this order.")
        val guard = KeyService.isOn(this)
        row("App lock", if (guard) "On" else "Off – switch on") { enableGuard() }
        note(if (guard) "The launcher sees which app comes to the front and closes the ones the kids may not use, also the TV settings and the Play Store."
             else "Without it the kids profile only hides the other apps. It is switched on over ADB by Home Assistant's Android TV integration (the same service as the colour buttons).")

        section("Time")
        if (!kidsChecked && cfg.haEnabled) {
            kidsChecked = true
            val c = cfg
            Bg.run({ KidsTime.refresh(c, true) }) { change { } }
        }
        if (KidsTime.haReady) {
            val st = KidsTime.status(this, cfg)
            row("Time left today", st.left?.let { "$it min" } ?: "No limit")
            row("Bedtime", st.bedtime ?: "None")
            row("Wake-up", st.wake ?: "None")
            inlineNote("Set in Home Assistant (Kids TV), for every TV together, so they can be changed from the phone too, where more time can also be added. The minutes watched are counted there.")
        } else {
            val limits = listOf(0, 30, 45, 60, 90, 120)
            add(SegmentRow(this, "Daily time", listOf("No limit", "30 min", "45 min", "1 h", "1½ h", "2 h"), limits.indexOf(k.limit).coerceAtLeast(0)) { i ->
                KidsStore.edit(this) { it.put("limit", limits[i]) }
                cfg = Config.load(this)
            })
            note("When the day's time is used up, the kids screen shows a sleepy moon instead of the apps, and ten minutes later the TV goes to sleep.")
            val beds = listOf("", "19:00", "19:30", "20:00", "20:30", "21:00")
            add(SegmentRow(this, "Bedtime", listOf("None") + beds.drop(1), beds.indexOf(k.bedtime ?: "").coerceAtLeast(0)) { i ->
                KidsStore.edit(this) { it.put("bedtime", beds[i]) }
                cfg = Config.load(this)
            })
            note("After bedtime the kids screen shows a sleepy moon instead of the apps, and ten minutes later the TV goes to sleep.")
            val wakeTimes = listOf("", "06:30", "07:00", "07:30", "08:00")
            add(SegmentRow(this, "Wake-up", listOf("None", "6:30", "7:00", "7:30", "8:00"), wakeTimes.indexOf(k.wake ?: "").coerceAtLeast(0)) { i ->
                KidsStore.edit(this) { it.put("wake", wakeTimes[i]) }
                cfg = Config.load(this)
            })
            note("Before wake-up the apps stay asleep. With Home Assistant's Kids TV helpers these are set there instead.")
        }
    }

    private fun avatarName(choice: String): String = when {
        choice.startsWith("emoji:") -> choice.removePrefix("emoji:")
        choice.startsWith("photo:") -> "Photo"
        else -> "Letter"
    }

    /** The profile picture: the letter, a built-in picture or a Home Assistant person's photo. */
    private fun chooseAvatar(kids: Boolean) {
        val c = cfg
        val key = if (kids) "avatar" else "main_avatar"
        Avatars.choose(this, c, kids) { choice, person ->
            if (person == null) {
                if (!choice.startsWith("photo:")) Avatars.forget(this, kids)
                kidsEdit { it.put(key, choice) }
                return@choose
            }
            toast("Fetching the picture…")
            Bg.run({ Avatars.savePhoto(this, c, person, kids) }) { ok ->
                if (ok == true) kidsEdit { it.put(key, choice) } else toast("Couldn't fetch the picture")
            }
        }
    }

    private fun askPin() {
        PinPad.ask(this, "New PIN", "Opens the grown-ups' profile") { a ->
            PinPad.ask(this, "The same PIN again", null) { b ->
                if (a != b) {
                    toast("The two PINs were different, try again")
                    return@ask
                }
                val c = cfg
                Bg.run({ KidsTime.savePin(this, c, a) }) { ok ->
                    toast(if (ok == true) "PIN saved" else "Couldn't save the PIN")
                    change { }
                }
            }
        }
    }

    private fun kidsAppsPage() {
        inlineNote("Tick the ones made for kids, like YouTube Kids; in apps with their own profiles (Netflix, Disney+) choose the kids profile inside the app as well.")
        val chosen = cfg.kids.apps.toMutableList()
        val all = Apps.all(this)
        section("Allowed")
        val shown = chosen.mapNotNull { p -> all.firstOrNull { it.pkg == p } }
        if (shown.isEmpty()) row("None yet")
        orderList("kid", shown.size, { shown[it].label }, { null }, numbered = true, commit = { from, to ->
            change {
                val list = shown.map { it.pkg }.toMutableList()
                val x = list.removeAt(from)
                list.add(to, x)
                // apps not installed now keep their place at the end
                KidsStore.setApps(this, list + chosen.filter { it !in list })
            }
        }) { i ->
            listOf("Remove" to { change { chosen.remove(shown[i].pkg); KidsStore.setApps(this, chosen) } })
        }
        section("Add")
        for (app in all) {
            if (app.pkg in chosen) continue
            row("+  ${app.label}") {
                change {
                    chosen.add(app.pkg)
                    KidsStore.setApps(this, chosen)
                }
            }
        }
    }

    private fun enableGuard() {
        if (!cfg.haEnabled) {
            toast("Set up or switch on Home Assistant first: the TV only lets this be switched on over ADB")
            return
        }
        toast("Switching on…")
        Adb.run(this, cfg, ColorKeys.enableCommand(this)) { r ->
            Bg.main.postDelayed({
                toast(when {
                    r != Adb.Result.OK -> Adb.explain(r)
                    !KeyService.isOn(this) -> "The TV did not start the app lock"
                    else -> "The app lock is on"
                })
                change { }
            }, 1500)
        }
    }

    private fun dashSections(r: JSONObject): JSONArray = ConfigStore.array(ConfigStore.obj(r, "dashboard"), "sections")

    private fun dashboardPage() {
        val chosen = Lovelace.chosen(this)
        if (!boardsAsked && cfg.haEnabled) {
            // the list as Home Assistant has it now; the one kept from last time shows meanwhile
            boardsAsked = true
            val c = cfg
            Bg.run({ Lovelace.fetchBoards(applicationContext, c) }) { got -> if (got == null) boardsFailed = true; change { } }
        }
        val r = row("Shown on this TV", Lovelace.chosenTitle(this)) {
            val boards = Lovelace.cachedBoards(this)
            val options = listOf("Built-in" to null) + boards.map { it.title to null }
            val paths = listOf(Lovelace.BUILT_IN) + boards.map { it.path }
            if (boards.isEmpty()) toast(if (boardsFailed) "Home Assistant's dashboards could not be read" else "Asking Home Assistant…")
            choose("Dashboard", options, paths.indexOf(chosen)) { i ->
                Lovelace.choose(this, paths[i])
            }
        }
        r.forward()
        note("A Home Assistant dashboard is drawn by the launcher itself, with its switches, sliders and pop-ups: OK runs a card's tap action, Hold OK its hold action or the details. Each TV chooses on its own. Maps, web pages and some custom cards are left out on the TV.")
        section("Weather")
        row("Weather source", cfg.weather ?: "None") {
            pick("Choose weather source", "weather") { entity, _ ->
                edit { r -> ConfigStore.obj(r, "dashboard").put("weather", entity) }
            }
        }
        note("Used by the weather in the status bar and on the built-in dashboard.")
        if (cfg.weather != null) row("Remove the weather") { edit { r -> ConfigStore.obj(r, "dashboard").remove("weather") } }
        section(if (chosen == Lovelace.BUILT_IN) "Built-in dashboard  ·  sections" else "Built-in dashboard  ·  not shown now")
        orderList("dash", cfg.sections.size, { cfg.sections[it].title }, { i ->
            val s = cfg.sections[i]
            val count = if (s.items.size == 1) "1 item" else "${s.items.size} items"
            if (s.hideWhen != null) "$count  ·  can hide" else count
        }, commit = { from, to -> edit { r -> moveIn(dashSections(r), from, to) } }) { i ->
            listOf("Open" to { open(sectionPage(i)) })
        }
        note("OK on a section: open it to change its items, or move it.")
        row("+  Add section") {
            Popup.text(this, "Section name", "") { v ->
                if (v.isNotBlank()) edit { r -> dashSections(r).put(JSONObject().put("title", v).put("items", JSONArray())) }
            }
        }
    }

    private fun sectionPage(i: Int): Page = Page("Dashboard section") {
        val s = cfg.sections.getOrNull(i)
        if (s == null) {
            inlineNote("This section no longer exists.")
        } else {
            section("Section")
            row("Name", s.title) {
                Popup.text(this, "Section name", s.title) { v -> if (v.isNotBlank()) edit { r -> dashSections(r).getJSONObject(i).put("title", v) } }
            }
            row("Hide while this is on", s.hideWhen ?: "Never hidden") {
                pick("Hide while this is on", "input_boolean,binary_sensor,switch") { entity, _ ->
                    edit { r -> dashSections(r).getJSONObject(i).put("hide_when", entity) }
                }
            }
            if (s.hideWhen != null) row("Never hide") { edit { r -> dashSections(r).getJSONObject(i).remove("hide_when") } }
            section("Items")
            entityList("sec", { r -> ConfigStore.array(dashSections(r).getJSONObject(i), "items") }, s.items, "Add item", "", true)
            section("More")
            expand("delete", "Delete section", null) {
                row("Yes, delete “${s.title}”") {
                    openKey = null
                    ConfigStore.edit(this) { r -> dashSections(r).remove(i) }
                    onBackPressed()
                }
            }
        }
    }

    private fun haPage() {
        toggle("Use Home Assistant", cfg.haOn) { on ->
            edit { it.put("ha_on", on) }
            PopupService.sync(this)
        }
        note("Switched off: the launcher works on its own, without the dashboard, cameras, Today panel, quick actions, statuses, the Now playing card, pop-ups and the colour buttons. Everything set up for them is kept.")
        if (!cfg.haOn) return
        section("Connection")
        row("Server address", cfg.haUrl ?: "Not set") {
            Popup.text(this, "Server address", cfg.haUrl ?: "http://", "http://192.168.1.10:8123") { v -> edit { it.put("ha_url", v) } }
        }
        note("For example http://192.168.1.10:8123")
        val token = cfg.haToken
        row("Access token", if (token == null) "Not set" else "Saved  ·  ends in " + token.takeLast(4)) {
            Popup.text(this, "Long-lived access token", "", "Paste or type the token") { v ->
                if (v.isNotBlank()) edit { it.put("ha_token", v) }
            }
        }
        note("Tokens are created in Home Assistant under your profile › Security › Long-lived access tokens. It is kept sealed on this TV.")
        val status = row("Status", if (cfg.haEnabled) "Checking…" else "Not set up")
        cfg.client()?.let { client ->
            Bg.run({ client.ping() }) { v ->
                status.valueView.text = if (v != null) "Connected  ·  Home Assistant $v" else "Not reachable"
            }
        }
        section("Sunrise and sunset")
        row("Location", String.format(Locale.US, "%.2f, %.2f", cfg.lat, cfg.lon))
        val client = cfg.client()
        if (client != null) row("Use Home Assistant's location") {
            Bg.run({ client.config() }) { c ->
                val lat = c?.optDouble("latitude", Double.NaN) ?: Double.NaN
                val lon = c?.optDouble("longitude", Double.NaN) ?: Double.NaN
                if (lat.isNaN() || lon.isNaN()) toast("Home Assistant did not return a location")
                else edit { r -> r.put("lat", Math.round(lat * 100) / 100.0); r.put("lon", Math.round(lon * 100) / 100.0) }
            }
        }
        note("The background pictures follow the real sunrise and sunset here.")
    }

    // ---------- the film and series library ----------

    private fun mediaPage() {
        note("Films and series from folders on the NAS and from USB drives, with pictures and stories from TMDB. Open it with the film button on the home screen.")
        section("Where the films are")
        val sources = MediaLib.sources(this)
        go("storage", "Folders", if (sources.isEmpty()) "None yet" else sources.joinToString(", ") { it.name.ifBlank { it.label } })
        note("The library's folders on the NAS and the USB drives, with the wallpapers' and the games' folders: all in Storage, where they can be added, checked, changed and looked into.")
        section("Film data")
        val key = MediaLib.tmdbKey(this)
        row("TMDB key", if (key.isBlank()) "Not set: no pictures or stories" else "Set (…" + key.takeLast(4) + ")") {
            Popup.text(this, "TMDB key", "", "The API key or the API Read Access Token from themoviedb.org › Settings › API") { v ->
                if (v.isBlank()) return@text
                MediaLib.setTmdbKey(this, v)
                toast("Checking the key…")
                val app = applicationContext
                Bg.run({ MediaLib.checkKey(app) }) { r ->
                    toast(if (r == "OK") "The key works" else (r ?: "TMDB not reachable"))
                    render(focusedRow() ?: 0)
                }
            }
        }
        section("Library")
        val scanned = Prefs.of(this).getLong("media_scanned_at", 0L)
        row("Look through the folders now", if (MediaLib.scanning) MediaLib.progress + "…" else if (scanned == 0L) "Never yet" else
            android.text.format.DateFormat.format("yyyy.MM.dd HH:mm", scanned).toString() + " · " +
                Lang.tr(Prefs.of(this).getString("media_scan_result", "") ?: "")) {
            if (MediaLib.scanning) return@row
            toast("Looking through the folders…")
            val app = applicationContext
            Bg.slow({ MediaLib.scan(app) }) { r -> toast(r ?: "Could not look through the folders"); render(focusedRow() ?: 0) }
        }
        // the turning posters and drifting backdrop: only where there is memory for them
        if (LowRam.on) row("3D effects", "Not on this TV: it needs more memory") { }
        else toggle("3D effects", MediaActivity.threeD(this)) { on -> Prefs.of(this).edit().putBoolean("media_3d", on).apply() }
        row("Open the library") { MediaActivity.open(this) }
        if (cfg.haEnabled && Prefs.of(this).getBoolean("ma_present", true)) {
            section("Music")
            // the music library's stories and pictures: fetched in the background once a day
            row("Music stories", if (MusicInfo.prefetching) Lang.tr("Fetching…") + " " + MusicInfo.progress
                else Prefs.of(this).getString("music_info_result", "")?.ifBlank { null } ?: Lang.tr("Fetched in the background once a day")) {
                MusicInfo.prefetch(this, cfg.client(), force = true)
                toast("Fetching the stories in the background…")
                render(focusedRow() ?: 0)
            }
        }
        section("Games")
        go("storage", "Games folder", Games.placeLabel(this))
        row("Controllers", Controllers.connected().size.let { if (it == 0) "None connected" else if (it == 1) "1 connected" else "$it connected" }) {
            open(Intent(this, ControllersActivity::class.java))
        }.forward()
        note("The connected game controllers, their batteries, pairing a new one, and a test of every button.")
        row("Look for games now", if (Games.found(this)) Lang.tr("Games found: ") + Games.list(this).size else Lang.tr("None found yet")) { lookForGames() }
        note("DOS games, one folder or .zip file per game, a picture beside it as its cover. They are played with the Games button on the home screen.")
    }

    // ---------- storage: every folder the launcher reads, in one place ----------

    private fun storagePage() {
        val all = Storage.all(this)
        val servers = all.groupBy { it.server }
        summary(if (all.isEmpty()) Lang.tr("No folders yet") else
            Lang.tr(if (all.size == 1) "1 folder" else "${all.size} folders") + "  ·  " +
                Lang.tr(servers.keys.count { it != "usb" }.let { if (it == 1) "1 NAS" else "$it NAS" }))
        row("Open the file manager") { FilesActivity.open(this) }.forward()
        note("Look inside the folders: the library's films play, pictures show. Nothing is changed or deleted.")
        for ((server, places) in servers) {
            section(if (server == "usb") "USB drives" else "\\\\" + places.first().src.host)
            for (pl in places) {
                val name = if (pl.smb) pl.src.share + (if (pl.src.path.isBlank()) "" else "\\" + pl.src.path.replace('/', '\\')) else "USB"
                row(name, Lang.tr(pl.use.word) + (if (pl.smb && pl.src.user.isNotBlank()) "  ·  " + pl.src.user else "")) { placeMenu(pl) }
                note(when (pl.use) {
                    Storage.Use.LIBRARY -> "A folder of the film library."
                    Storage.Use.WALLPAPERS -> "The wallpapers' folder (Appearance › Picture set › Wallpapers (NAS))."
                    Storage.Use.GAMES -> "The games' folder."
                })
            }
        }
        section("Add")
        row("+  A folder for the library", "Films and series") { addSmbSource() }
        if (MediaLib.sources(this).none { it.kind == "usb" }) row("+  USB drives for the library", "Every drive plugged into the TV") {
            MediaLib.saveSources(this, MediaLib.sources(this) + MediaLib.Source("usb", "USB", "usb", "", "", "", ""))
            toast("Added. The TV must allow the launcher to read all files (done over ADB).")
            render(focusedRow() ?: 0)
        }
        if (cfg.nas == null) row("+  A folder for wallpapers") { askPlacePath(Storage.Place(Storage.NAS, Storage.Use.WALLPAPERS,
            MediaLib.Source(Storage.NAS, "Wallpapers", "smb", "", "", "", "")), "\\\\NAS\\Wallpapers", fresh = true) }
        if (Games.place(this) == null) row("+  A folder for games", "Now: found by itself") { setGamesFolder("\\\\NAS\\Games") }
    }

    /** OK on a folder: what can be done with it. */
    private fun placeMenu(pl: Storage.Place) {
        val acts = ArrayList<Pair<String, () -> Unit>>()
        acts.add("Look inside" to { FilesActivity.open(this, pl.key) })
        acts.add("Check it" to {
            toast("Checking…")
            val app = applicationContext
            Bg.slow({ Storage.check(app, pl) ?: "" }) { r -> toast(if (r.isNullOrEmpty()) "It works" else r) }
        })
        if (pl.smb) {
            acts.add("Change the path" to { askPlacePath(pl, pl.label, fresh = false) })
            acts.add("Change the user and password" to { askLogin(pl) })
        }
        when (pl.use) {
            Storage.Use.LIBRARY -> {
                if (pl.smb) acts.add("Rename" to {
                    Popup.text(this, "Name", pl.src.name) { v ->
                        MediaLib.saveSources(this, MediaLib.sources(this).map { if (it.id == pl.src.id) it.copy(name = v) else it })
                        render(focusedRow() ?: 0)
                    }
                })
                acts.add("Remove from the library" to { Storage.remove(this, pl); render(0) })
            }
            Storage.Use.WALLPAPERS -> {
                acts.add("Read the folder again" to {
                    toast("Reading ${pl.label}…")
                    Bg.slow({ NasWallpapers.refresh(applicationContext, cfg) }) { ok ->
                        toast(if (ok == true) NasWallpapers.describe(this) else (NasWallpapers.lastError(this) ?: "Couldn't read the folder"))
                        if (cfg.background == NasWallpapers.KEY) backdrop.show(cfg.background, Backgrounds.phase(this, cfg), true)
                    }
                })
                acts.add("Forget this folder" to { Storage.remove(this, pl); Secrets.put(this, "nas_password", ""); render(0) })
            }
            Storage.Use.GAMES -> {
                acts.add("Look for games now" to { lookForGames() })
                acts.add("Find the games by itself instead" to { Storage.remove(this, pl); lookForGames(); render(0) })
            }
        }
        Popup.menu(this, pl.label, acts.map { Lang.tr(it.first) }) { k -> acts[k].second() }
    }

    /** A folder's network path; the folder is tried with its sign-in before it is kept. */
    private fun askPlacePath(pl: Storage.Place, now: String, fresh: Boolean) {
        Popup.text(this, "Network path", now, "As in Windows, e.g. \\\\NAS\\Filmek or \\\\192.168.2.2\\Media\\4K") { input ->
            if (input.isBlank()) return@text
            val parsed = MediaLib.parsePath(input)
            if (parsed == null) {
                toast("Write the NAS and the share too, e.g. \\\\NAS\\Filmek")
                askPlacePath(pl, input, fresh)
                return@text
            }
            val (host, share, folder) = parsed
            fun tryIt(user: String, pw: String?) {
                val src = pl.src.copy(host = host, share = share, path = folder, user = user)
                val password = pw ?: Storage.password(this, pl)
                toast("Trying the folder…")
                val app = applicationContext
                Bg.slow({ MediaLib.test(app, src, password) ?: "" }) { problem ->
                    if (!problem.isNullOrEmpty()) {
                        toast(problem)
                        askPlacePath(pl, input, fresh)
                        return@slow
                    }
                    Storage.save(this, pl, host, share, folder, user, pw)
                    toast("Saved")
                    render(focusedRow() ?: 0)
                    if (pl.use == Storage.Use.WALLPAPERS) Bg.slow({ NasWallpapers.refresh(app, Config.load(app)) }) { }
                }
            }
            if (!fresh) tryIt(pl.src.user, null)
            else Popup.text(this, "User name", Storage.all(this).firstOrNull { it.smb && it.src.host.equals(host, true) }?.src?.user ?: "", "Empty: guest") { user ->
                Popup.text(this, "Password", "", "Kept on this TV only") { pw -> tryIt(user.trim(), pw) }
            }
        }
    }

    /**
     * A folder's user and password. When other folders on the same NAS were reached with the same
     * user, the new password can be given to them too, in one go.
     */
    private fun askLogin(pl: Storage.Place) {
        val others = Storage.sameLogin(this, pl)
        Popup.text(this, "User name", pl.src.user, "Empty: guest") { user0 ->
            val user = user0.trim()
            Popup.text(this, "Password", "", "Empty: keep the one kept now") { pw0 ->
                val pw = pw0.ifEmpty { null }
                toast("Trying the folder…")
                val app = applicationContext
                Bg.slow({ MediaLib.test(app, pl.src.copy(user = user), pw ?: Storage.password(app, pl)) ?: "" }) { problem ->
                    if (!problem.isNullOrEmpty()) {
                        toast(problem)
                        return@slow
                    }
                    Storage.save(this, pl, pl.src.host, pl.src.share, pl.src.path, user, pw)
                    render(focusedRow() ?: 0)
                    if (others.isEmpty()) {
                        toast("Saved")
                        return@slow
                    }
                    val q = Lang.tr("The same for the other folders on this NAS?") + " (" + others.size + ")"
                    Popup.menu(this, q, listOf(Lang.tr("Yes, for all of them"), Lang.tr("No, only this one"))) { k ->
                        if (k == 0) for (o in others) Storage.save(this, o, o.src.host, o.src.share, o.src.path, user, pw)
                        toast("Saved")
                        render(focusedRow() ?: 0)
                    }
                }
            }
        }
    }

    /**
     * A new NAS folder: its network path in one field (as in Windows: \\\\NAS\\Filmek), then the user
     * name and the password. The share is tried before it is kept; when it cannot be read, the
     * questions come again with the answers given.
     */
    private fun addSmbSource(path0: String = "", user0: String? = null) {
        Popup.text(this, "Network path", path0, "As in Windows, e.g. \\\\192.168.2.2\\Filmek or \\\\NAS\\Media\\Sorozatok") { input ->
            if (input.isBlank()) return@text
            val parsed = MediaLib.parsePath(input)
            if (parsed == null) {
                toast("Write the NAS and the share too, e.g. \\\\NAS\\Filmek")
                addSmbSource(input, user0)
                return@text
            }
            val (host, share, folder) = parsed
            Popup.text(this, "User name", user0 ?: cfg.nas?.user ?: "", "Empty: guest") { user ->
                Popup.text(this, "Password", "", "Kept on this TV only") { pw ->
                    val id = "s" + java.lang.Long.toString(System.currentTimeMillis(), 36)
                    val name = (listOf(share) + folder.split('/').filter { it.isNotBlank() }).last()
                    val src = MediaLib.Source(id, name, "smb", host, share, folder, user.trim())
                    toast("Trying the folder…")
                    val app = applicationContext
                    Bg.slow({ MediaLib.test(app, src, pw) ?: "" }) { problem ->
                        if (!problem.isNullOrEmpty()) {
                            toast(problem)
                            addSmbSource(input, user)
                            return@slow
                        }
                        MediaLib.saveSources(this, MediaLib.sources(this) + src)
                        if (pw.isNotEmpty()) MediaLib.setPassword(this, id, pw)
                        toast("Added. Looking through it…")
                        render(focusedRow() ?: 0)
                        Bg.slow({ MediaLib.scan(app) }) { r -> toast(r ?: "Could not read the folder"); render(focusedRow() ?: 0) }
                    }
                }
            }
        }
    }

    private fun lookForGames() {
        toast("Looking for games…")
        val app = applicationContext
        Bg.slow({ Games.scan(app) }) { list ->
            toast(if (list.isNullOrEmpty()) Lang.tr("No games found") else Lang.tr("Games found: ") + list.size)
            render(focusedRow() ?: 0)
        }
    }

    /** The games folder by hand: its network path, then the sign-in (the library's, when it is the same NAS). */
    private fun setGamesFolder(path0: String) {
        Popup.text(this, "Network path", path0, "As in Windows, e.g. \\\\NAS\\Games or \\\\192.168.2.2\\Media\\Games") { input ->
            if (input.isBlank()) return@text
            val parsed = MediaLib.parsePath(input)
            if (parsed == null) {
                toast("Write the NAS and the share too, e.g. \\\\NAS\\Games")
                setGamesFolder(input)
                return@text
            }
            val (host, share, folder) = parsed
            val same = MediaLib.sources(this).firstOrNull { it.kind == "smb" && it.host.equals(host, true) }
            Popup.text(this, "User name", same?.user ?: cfg.nas?.user ?: "", "Empty: guest") { user ->
                Popup.text(this, "Password", "", if (same != null && same.user == user.trim()) "Empty: the same as the film library's" else "Kept on this TV only") { pw0 ->
                    val pw = if (pw0.isEmpty() && same != null && same.user == user.trim()) MediaLib.password(this, same.id) else pw0
                    val src = MediaLib.Source(Games.SOURCE_ID, "Games", "smb", host, share, folder, user.trim())
                    toast("Trying the folder…")
                    val app = applicationContext
                    Bg.slow({ MediaLib.test(app, src, pw) ?: "" }) { problem ->
                        if (!problem.isNullOrEmpty()) {
                            toast(problem)
                            setGamesFolder(input)
                            return@slow
                        }
                        Games.setPlace(this, src, pw)
                        lookForGames()
                    }
                }
            }
        }
    }

    private fun aboutPage() {
        val version = try { packageManager.getPackageInfo(packageName, 0).versionName } catch (e: Exception) { "?" }
        inlineNote("A clean home screen for this TV. No ads, no recommendations, no tracking.")
        // seven presses on the version: Répakaland, the bunny's game
        var presses = 0
        row("Version", version) {
            presses++
            when {
                presses >= 7 -> { presses = 0; startActivity(Intent(this, BunnyGameActivity::class.java)) }
                presses >= 4 -> toast("${7 - presses} more…")
            }
        }
        row("Source", "github.com/bhevesi2/bhevesiatvlauncher")
        row("Photos", "Unsplash")
        section("Film data")
        inlineNote("This product uses the TMDB API but is not endorsed or certified by TMDB.")
        inlineNote("Without a key, or where TMDB has nothing: series from TVmaze, films from Wikipedia (CC BY-SA), no key needed.")
    }

    private var release: Updates.Release? = null
    private var updating = false

    /** Checks GitHub for a newer build; OK on a found one downloads it and has Home Assistant install it. */
    private fun updateRow() {
        val r = release
        val newer = r != null && Updates.isNewer(this, r)
        val status = when {
            updating -> "Installing…"
            r == null -> "OK: check now"
            newer -> "${r.name} is ready  ·  OK: install"
            else -> "Up to date  ·  ${r.name}"
        }
        row(if (newer) "New version available" else "Check for updates", status) {
            when {
                updating -> {}
                newer -> install(r!!)
                else -> {
                    toast("Checking…")
                    Bg.slow({ Updates.latest() }) { found ->
                        Updates.remember(this, found)
                        if (found == null) toast("Couldn't reach GitHub")
                        release = found
                        change { }
                    }
                }
            }
        }
        if (newer) note("The launcher closes for a few seconds while it updates, then opens again.")
    }

    private fun install(r: Updates.Release) {
        if (!cfg.haEnabled && !LocalAdb.ready()) {
            toast("Set up or switch on Home Assistant first, or run update.bat on the PC")
            return
        }
        updating = true
        change { }
        toast("Downloading ${r.name}…")
        Bg.slow({ Updates.download(this, r) }) { apk ->
            if (apk == null) {
                updating = false
                toast("The download did not work")
                change { }
                return@slow
            }
            toast("Installing…")
            // the install ends this process on purpose: not a crash to recover from
            Prefs.of(this).edit().putBoolean("front", false).commit()
            Adb.run(this, cfg, Updates.installCommand(this, apk), 90000) { res ->
                // if this runs at all, the install did not replace the running launcher
                CrashLog.stillFront(this)
                updating = false
                if (res != Adb.Result.OK) toast(Adb.explain(res))
                change { }
            }
        }
    }

    private fun toast(msg: String) = Toast.makeText(this, Lang.tr(msg), Toast.LENGTH_SHORT).show()
}

package hu.otthon.launcher

import android.app.Activity
import android.app.Dialog
import android.graphics.Bitmap
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import java.time.ZonedDateTime
import java.util.concurrent.Executors
import hu.otthon.launcher.scenery.Backdrop
import hu.otthon.launcher.scenery.Backgrounds
import hu.otthon.launcher.base.Bg
import hu.otthon.launcher.ui.C
import hu.otthon.launcher.ui.ChartView
import hu.otthon.launcher.ui.ColScroller
import hu.otthon.launcher.base.Config
import hu.otthon.launcher.base.CrashLog
import hu.otthon.launcher.lovelace.FlowRow
import hu.otthon.launcher.lovelace.FocusBox
import hu.otthon.launcher.ui.FocusGlide
import hu.otthon.launcher.lovelace.GridFlow
import hu.otthon.launcher.ha.Ha
import hu.otthon.launcher.ha.HaApi
import hu.otthon.launcher.lovelace.HaMeta
import hu.otthon.launcher.ui.IconView
import hu.otthon.launcher.core.Lang
import hu.otthon.launcher.lovelace.LiveHa
import hu.otthon.launcher.ui.Look
import hu.otthon.launcher.lovelace.LoveCards
import hu.otthon.launcher.lovelace.LoveFmt
import hu.otthon.launcher.lovelace.LoveHost
import hu.otthon.launcher.lovelace.LoveSize
import hu.otthon.launcher.lovelace.Lovelace
import hu.otthon.launcher.base.LowRam
import hu.otthon.launcher.ui.Mdi
import hu.otthon.launcher.ui.PanelActivity
import hu.otthon.launcher.ui.Popup
import hu.otthon.launcher.ui.RowScroller
import hu.otthon.launcher.lovelace.SkyLayout
import hu.otthon.launcher.lovelace.St
import hu.otthon.launcher.ui.dp
import hu.otthon.launcher.ui.label

/**
 * One of Home Assistant's own dashboards, drawn natively: the views as tabs along the top, the
 * sections and cards as Home Assistant lays them out, live states, templates and actions. The
 * dashboard shown is chosen per TV in Settings › Dashboard ([Lovelace.chosen]).
 */
class LovelaceActivity : PanelActivity(), LoveHost {

    override val activity: Activity get() = this
    override var meta: HaMeta? = null
        private set

    private lateinit var cfg: Config
    private var client: HaApi? = null
    private var live: LiveHa? = null
    private val exec = Executors.newFixedThreadPool(3)
    private val main = Handler(Looper.getMainLooper())
    private val cards = LoveCards(this)

    private var path = Lovelace.DEFAULT
    private var conf: JSONObject? = null
    private var viewIndex = 0
    private val back = ArrayList<Pair<String, Int>>()
    private val seen = HashMap<String, JSONObject>()
    private var fetched = HashSet<String>()

    private lateinit var backdrop: Backdrop
    private lateinit var panel: FrameLayout
    private lateinit var wall: ImageView
    private lateinit var title: TextView
    private lateinit var tabs: LinearLayout
    private lateinit var link: TextView
    private lateinit var clock: TextView
    private lateinit var message: TextView
    private lateinit var scroll: ColScroller
    private lateinit var body: FrameLayout
    private val clockFmt = Lang.dtf("EEEE, MMMM d   ·   HH:mm")

    // ---------- pages and what they keep live ----------

    /** Everything one open page (the view, a pop-up, the details of an entity) keeps live. */
    private inner class Scope {
        var alive = true
        val index = HashMap<String, ArrayList<() -> Unit>>()
        val handles = ArrayList<Int>()
        val timers = ArrayList<Runnable>()

        fun close() {
            alive = false
            live?.let { l -> handles.forEach { l.unsubscribe(it) } }
            handles.clear()
            timers.forEach { main.removeCallbacks(it) }
            timers.clear()
            index.clear()
        }
    }

    private var page = Scope()
    private var building = page
    private val open = ArrayList<Scope>()
    private val popups = HashMap<String, Triple<JSONArray, String?, String?>>()

    override fun st(id: String): St? = live?.states?.get(id)

    override fun bind(ids: Collection<String>, fn: () -> Unit) {
        val s = building
        for (id in ids) s.index.getOrPut(id) { ArrayList() }.add(fn)
        try { fn() } catch (e: Exception) { android.util.Log.w("OtthonLovelace", "bind: ${e.message}") }
    }

    override fun template(t: String, vars: JSONObject?, cb: (String?) -> Unit) {
        val l = live ?: return cb(null)
        val s = building
        s.handles.add(l.template(t, vars) { r -> if (s.alive) safe { cb(r) } })
    }

    override fun subscribe(cmd: JSONObject, cb: (JSONObject) -> Unit) {
        val l = live ?: return
        val s = building
        s.handles.add(l.subscribe(cmd) { ev -> if (s.alive) safe { cb(ev) } })
    }

    override fun request(cmd: JSONObject, cb: (Any?, String?) -> Unit) {
        val l = live ?: return
        val s = building
        l.request(cmd) { r, e -> if (s.alive) safe { cb(r, e) } }
    }

    override fun every(ms: Long, fn: () -> Unit) {
        val s = building
        val r = object : Runnable {
            override fun run() {
                if (!s.alive) return
                safe(fn)
                main.postDelayed(this, ms)
            }
        }
        s.timers.add(r)
        main.postDelayed(r, ms)
    }

    private val history = HashMap<String, Pair<Long, List<Pair<Long, Float>>>>()

    override fun history(id: String, hours: Int, cb: (List<Pair<Long, Float>>) -> Unit) {
        val c = client ?: return
        val key = "$id|$hours"
        val now = System.currentTimeMillis()
        history[key]?.let { (t, pts) -> if (now - t < 5 * 60_000L) { cb(pts); return } }
        val s = building
        try {
            exec.execute {
                val pts = try {
                    c.history(id, hours).mapNotNull { (t, v) -> v.toFloatOrNull()?.let { Pair(t, it) } }
                } catch (e: Exception) { null }
                main.post {
                    if (pts != null) history[key] = Pair(System.currentTimeMillis(), pts)
                    if (s.alive && pts != null) safe { cb(pts) }
                }
            }
        } catch (e: Exception) { }
    }

    override fun image(path: String, maxW: Int, cb: (Bitmap?) -> Unit) {
        val c = client ?: return
        val s = building
        try {
            exec.execute {
                val b = try { c.bitmap(path, maxW, 10_000) } catch (e: Exception) { null }
                main.post { if (s.alive) safe { cb(b) } }
            }
        } catch (e: Exception) { }
    }

    private inline fun safe(work: () -> Unit) {
        try { work() } catch (e: Exception) { android.util.Log.w("OtthonLovelace", "card: ${e.message}") } catch (e: Throwable) { CrashLog.note(e) }
    }

    override fun part(build: () -> View?): Pair<View?, () -> Unit> {
        val scope = Scope()
        open.add(scope)
        val before = building
        building = scope
        try {
            val v = build()
            return v to { scope.close(); open.remove(scope) }
        } finally {
            building = before
        }
    }

    /** Entities templates found on this page (auto-entities), kept live with the config's own. */
    private val extra = LinkedHashSet<String>()

    override fun watchMore(ids: Collection<String>) {
        if (extra.containsAll(ids)) return
        extra.addAll(ids)
        val c = conf ?: return
        live?.watch(Lovelace.entitiesIn(c) + extra)
    }

    override fun popup(hash: String, cards: JSONArray, title: String?, icon: String?) {
        if (hash.isNotBlank()) popups[hash] = Triple(cards, title, icon)
    }

    private fun changed(ids: Set<String>) {
        val run = LinkedHashSet<() -> Unit>()
        for (s in listOf(page) + open) {
            if (!s.alive) continue
            for (id in ids) s.index[id]?.let { run.addAll(it) }
        }
        for (fn in run) try { fn() } catch (e: Exception) { android.util.Log.w("OtthonLovelace", "update: ${e.message}") }
    }

    // ---------- actions ----------

    override fun run(action: JSONObject?, entity: String?, fallback: String) {
        val kind = action?.optString("action", "")?.ifBlank { null } ?: fallback
        val confirm = action?.opt("confirmation")
        val go = {
            when (kind) {
                "toggle" -> entity?.let { toggle(it) }
                "more-info" -> (action?.optString("entity", "")?.ifBlank { null } ?: entity)?.let { moreInfo(it) }
                "perform-action", "call-service" -> {
                    val svc = action?.optString("perform_action", "")?.ifBlank { null } ?: action?.optString("service", "")
                    if (!svc.isNullOrBlank()) call(svc, action?.optJSONObject("data") ?: action?.optJSONObject("service_data"), action?.optJSONObject("target"))
                }
                "navigate" -> action?.optString("navigation_path")?.let { navigate(it) }
                "url" -> toast("Web pages open only in a browser")
                "select" -> entity?.let { cards.chooseOption(it) }
                else -> {}
            }
            Unit
        }
        if (confirm == true || confirm is JSONObject) {
            val text = (confirm as? JSONObject)?.optString("text", "")?.ifBlank { null } ?: Lang.tr("Are you sure?")
            Popup.menu(this, text, listOf("Yes", "Cancel")) { i -> if (i == 0) go() }
        } else go()
    }

    /** On, off, run, open, lock: what one press means for each kind of entity. Doors and locks ask first. */
    override fun toggle(id: String) {
        val st = st(id)
        val d = id.substringBefore('.')
        val on = LoveFmt.isOn(id, st)
        val dc = st?.attrs?.optString("device_class", "") ?: ""
        val (svc, ask) = when (d) {
            "scene" -> Pair("scene.turn_on", false)
            "script" -> Pair(if (st?.state == "on") "script.turn_off" else "script.turn_on", false)
            "button", "input_button" -> Pair("$d.press", false)
            "lock" -> Pair(if (st?.state == "locked") "lock.unlock" else "lock.lock", true)
            "cover" -> Pair("cover.toggle", dc == "garage" || dc == "gate" || dc == "door")
            "valve" -> Pair("valve.toggle", false)
            "vacuum" -> Pair(if (st?.state == "cleaning") "vacuum.return_to_base" else "vacuum.start", false)
            "lawn_mower" -> Pair(if (st?.state == "mowing") "lawn_mower.dock" else "lawn_mower.start_mowing", false)
            "media_player" -> Pair(if (on) "media_player.turn_off" else "media_player.turn_on", false)
            "alarm_control_panel" -> { moreInfo(id); return }
            "light", "switch", "input_boolean", "fan", "automation", "siren", "humidifier", "remote", "water_heater", "climate" ->
                Pair("$d." + if (on) "turn_off" else "turn_on", false)
            else -> Pair("homeassistant.toggle", false)
        }
        val go = { call(svc, null, JSONObject().put("entity_id", id)) }
        if (ask) Popup.menu(this, cards.friendly(id) + "  ·  " + Lang.tr("Are you sure?"), listOf("Yes", "Cancel")) { i -> if (i == 0) go() }
        else go()
    }

    override fun call(service: String, data: JSONObject?, target: JSONObject?) {
        val l = live ?: return
        val domain = service.substringBefore('.')
        val name = service.substringAfter('.')
        if (domain.isEmpty() || name.isEmpty()) return
        l.call(domain, name, data, target) { err -> if (err != null) toast(Lang.tr("Home Assistant said no") + ": " + err) }
    }

    private fun toast(text: String) = Toast.makeText(this, Lang.tr(text), Toast.LENGTH_SHORT).show()

    // ---------- lifecycle ----------

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        path = intent.getStringExtra("path")?.ifBlank { null } ?: Lovelace.chosen(this).ifBlank { Lovelace.DEFAULT }
        val root = FrameLayout(this)
        backdrop = Backdrop(this)
        root.addView(backdrop, FrameLayout.LayoutParams(-1, -1))
        panel = FrameLayout(this).apply {
            background = Look.panel(this@LovelaceActivity)
            clipToOutline = true
            outlineProvider = android.view.ViewOutlineProvider.BACKGROUND
        }
        wall = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP; visibility = View.GONE }
        panel.addView(wall, FrameLayout.LayoutParams(-1, -1))
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        FocusGlide.install(col)
        panel.addView(col, FrameLayout.LayoutParams(-1, -1))

        val header = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        title = label("", 16f, C.TEXT, bold = true)
        header.addView(title)
        val tabScroll = RowScroller(this).apply { isHorizontalScrollBarEnabled = false; clipToPadding = false }
        tabs = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(6f), dp(4f), dp(6f), dp(4f)) }
        tabScroll.addView(tabs)
        header.addView(tabScroll, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(12f) })
        link = label("", 10f, C.TEXT3).apply { setPadding(dp(8f), 0, dp(10f), 0) }
        header.addView(link)
        clock = label("", 12f, C.TEXT2)
        header.addView(clock)
        col.addView(header, LinearLayout.LayoutParams(-1, -2).apply {
            leftMargin = dp(22f)
            rightMargin = dp(22f)
            topMargin = dp(14f)
        })
        message = label("", 12f, C.TEXT2).apply { setPadding(dp(22f), dp(20f), dp(22f), 0); visibility = View.GONE }
        col.addView(message)
        scroll = ColScroller(this).apply {
            clipToPadding = false
            setPadding(dp(22f), dp(10f), dp(22f), dp(22f))
            isVerticalFadingEdgeEnabled = true
            setFadingEdgeLength(dp(14f))
        }
        body = FrameLayout(this)
        scroll.addView(body, FrameLayout.LayoutParams(-1, -2))
        col.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))

        root.addView(panel, FrameLayout.LayoutParams(-1, -1).apply {
            leftMargin = dp(30f)
            rightMargin = dp(30f)
            topMargin = dp(24f)
            bottomMargin = dp(24f)
        })
        setContentView(root)
        animateIn(panel)
    }

    override fun onStart() {
        super.onStart()
        cfg = Config.load(this)
        backdrop.setDim(cfg.dim)
        backdrop.show(cfg.background, Backgrounds.phase(this, cfg), false)
        clock.text = ZonedDateTime.now().format(clockFmt)
        val url = cfg.haUrl
        val token = cfg.haToken
        if (!cfg.haEnabled || url == null || token == null) {
            showMessage("Home Assistant is not set up yet. Open Settings › Smart home.")
            return
        }
        client = Ha.connect(url, token)
        live = LiveHa(url, token, { changed(it) }, { on -> link.text = if (on) "" else Lang.tr("Reconnecting…") },
            { err -> link.text = Lang.tr("Home Assistant said no") + ": " + err }).start()
        tick()
        load(path, keepView = true)
    }

    override fun onStop() {
        super.onStop()
        closeAll()
        live?.stop()
        live = null
        main.removeCallbacksAndMessages(null)
    }

    override fun onDestroy() {
        super.onDestroy()
        exec.shutdownNow()
    }

    private val dialogs = ArrayList<Dialog>()
    private var pendingHash: String? = null

    private fun closeAll() {
        // pop-ups and details belong to the page they were opened on
        for (d in dialogs.toList()) try { d.dismiss() } catch (e: Exception) { }
        dialogs.clear()
        page.close()
        for (s in open.toList()) s.close()
        open.clear()
    }

    private fun tick() {
        clock.text = ZonedDateTime.now().format(clockFmt)
        main.postDelayed({ if (live != null) tick() }, 20_000L)
    }

    private fun showMessage(text: String) {
        message.text = Lang.tr(text)
        message.visibility = View.VISIBLE
    }

    override fun onBackPressed() {
        if (back.isNotEmpty()) {
            val (p, v) = back.removeAt(back.size - 1)
            if (p == path) select(v) else {
                viewIndex = v
                load(p, keepView = true)
            }
            return
        }
        super.onBackPressed()
    }

    // ---------- loading ----------

    /**
     * Shows dashboard [p]: at once from what was kept last time, then again if Home Assistant
     * has something newer. The icons and words of Home Assistant come along once a day.
     */
    private fun load(p: String, keepView: Boolean, viewName: String? = null) {
        path = p
        val ctx = applicationContext
        val c = cfg
        val known = seen[p]
        Bg.run({
            Mdi.warm(ctx)
            if (meta == null) HaMeta.cached(ctx)?.let { m -> main.post { if (meta == null) meta = m } }
            if (known == null) Lovelace.cachedConfig(ctx, p) else null
        }) { cached ->
            if (path != p) return@run
            val first = known ?: cached
            if (first != null) show(p, first, keepView, viewName)
            else if (conf == null) showMessage("Loading the dashboard…")
            if (p in fetched && first != null) return@run
            Bg.slow({
                try { Lovelace.fetch(ctx, c, p, !HaMeta.fresh(ctx) || meta == null) } catch (e: Exception) { e }
            }) { r ->
                if (path != p) return@slow
                @Suppress("UNCHECKED_CAST")
                val got = r as? Pair<JSONObject, HaMeta?>
                if (got == null) {
                    if (first == null) showMessage(Lang.tr("Home Assistant's dashboard could not be read") + ": " + ((r as? Exception)?.message ?: ""))
                    return@slow
                }
                fetched.add(p)
                val metaChanged = got.second != null
                got.second?.let { meta = it }
                if (first == null || first.toString() != got.first.toString() || metaChanged) show(p, got.first, keepView = true, viewName = if (first == null) viewName else null)
            }
        }
    }

    private fun show(p: String, c: JSONObject, keepView: Boolean, viewName: String?) {
        seen[p] = c
        conf = c
        path = p
        message.visibility = View.GONE
        extra.clear()
        live?.watch(Lovelace.entitiesIn(c))
        val title0 = c.optString("title", "").ifBlank { null }
            ?: Lovelace.cachedBoards(this).firstOrNull { it.path == p }?.title ?: if (p == Lovelace.DEFAULT) "Overview" else p
        title.text = title0
        val views = c.optJSONArray("views")
        if (views == null || views.length() == 0) {
            closeAll()
            body.removeAllViews()
            tabs.removeAllViews()
            showMessage(if (c.has("strategy")) "This dashboard is made by Home Assistant itself on the fly; the TV draws only dashboards with their own cards."
                        else "This dashboard has no views.")
            return
        }
        val want = viewName?.let { indexOf(c, it) } ?: if (keepView) viewIndex else 0
        render(want.coerceIn(0, views.length() - 1))
    }

    private fun indexOf(c: JSONObject, name: String): Int? {
        val views = c.optJSONArray("views") ?: return null
        for (i in 0 until views.length()) if (views.optJSONObject(i)?.optString("path") == name) return i
        return name.toIntOrNull()?.takeIf { it in 0 until views.length() }
    }

    // ---------- navigation ----------

    private fun select(i: Int) {
        if (i == viewIndex && body.childCount > 0) return
        render(i)
    }

    /** Where a navigate action leads: another view, another dashboard, a pop-up (#hash), or back (..). */
    private fun navigate(to: String) {
        val p = to.trim()
        if (p.startsWith("#")) {
            openPopup(p)
            return
        }
        if (p == ".." || p == "back") {
            onBackPressed()
            return
        }
        val hash = p.substringAfter('#', "").takeIf { it.isNotEmpty() }?.let { "#$it" }
        val parts = p.substringBefore('#').trim('/').split('/').filter { it.isNotEmpty() }
        if (parts.isEmpty()) return
        val dash = parts[0]
        val view = parts.getOrNull(1)
        val panels = setOf("config", "history", "logbook", "map", "energy", "media-browser", "developer-tools", "profile", "todo", "calendar", "hassio")
        if (dash in panels) {
            toast("This part of Home Assistant is not on the TV")
            return
        }
        back.add(Pair(path, viewIndex))
        // a pop-up of the page navigated to opens once that page is drawn
        pendingHash = hash
        if (dash == path) {
            val i = view?.let { indexOf(conf ?: return, it) } ?: 0
            render(i)
        } else {
            viewIndex = 0
            load(dash, keepView = false, viewName = view)
        }
    }

    // ---------- drawing a view ----------

    private fun visibleViews(c: JSONObject): List<Int> {
        val views = c.optJSONArray("views") ?: return emptyList()
        return (0 until views.length()).filter { i ->
            val v = views.optJSONObject(i) ?: return@filter false
            !v.optBoolean("subview", false) && v.opt("visible") != false
        }
    }

    private fun paintTabs(c: JSONObject) {
        tabs.removeAllViews()
        val views = c.optJSONArray("views") ?: return
        val list = visibleViews(c).toMutableList()
        if (viewIndex !in list) list.add(viewIndex)
        if (list.size <= 1 && views.optJSONObject(viewIndex)?.optBoolean("subview") != true) return
        for (i in list) {
            val v = views.optJSONObject(i) ?: continue
            val sub = v.optBoolean("subview", false)
            val box = FocusBox(this, dp(15f).toFloat(), if (i == viewIndex) 0x33FFFFFF else 0)
            box.gravity = Gravity.CENTER_VERTICAL
            box.setPadding(dp(11f), dp(5f), dp(12f), dp(5f))
            val name = v.optString("title", "").ifBlank { null }
            val icon = v.optString("icon", "").ifBlank { null }
            if (sub) box.addView(box.ink(IconView(this, 13f), 1).apply { this.icon = "mdi:arrow-left" }, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(5f) })
            if (icon != null && (name == null || !sub)) box.addView(box.ink(IconView(this, 13f), 1).apply { this.icon = icon },
                LinearLayout.LayoutParams(-2, -2).apply { if (name != null) rightMargin = dp(5f) })
            if (name != null) box.addView(box.ink(label(name, 11f, C.TEXT, bold = i == viewIndex), 1))
            box.clickable({ if (sub) onBackPressed() else { back.clear(); select(i) } }, null)
            box.paint()
            box.tag = i
            tabs.addView(box, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(4f) })
        }
    }

    private fun render(i: Int) {
        val c = conf ?: return
        val views = c.optJSONArray("views") ?: return
        val v = views.optJSONObject(i) ?: return
        val onTabs = currentFocus?.let { isIn(it, tabs) } == true
        viewIndex = i
        message.visibility = View.GONE
        closeAll()
        page = Scope()
        building = page
        popups.clear()
        body.removeAllViews()
        paintTabs(c)
        if (onTabs) (0 until tabs.childCount).map { tabs.getChildAt(it) }.firstOrNull { it.tag == i }?.requestFocus()
        wallpaper(v)

        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val gap = dp(LoveSize.GAP)
        v.optJSONArray("badges")?.let { a ->
            val flow = FlowRow(this, center = true)
            for (k in 0 until a.length()) {
                val b = a.optJSONObject(k) ?: JSONObject().put("entity", a.optString(k))
                cards.badge(b)?.let { bv ->
                    cards.visibility(b.optJSONArray("visibility"), bv)
                    flow.addView(bv)
                }
            }
            if (flow.childCount > 0) col.addView(flow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10f) })
        }
        v.optJSONObject("header")?.optJSONObject("card")?.let { hc ->
            cards.build(hc)?.let { col.addView(it, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10f) }) }
        }
        val widthDp = resources.displayMetrics.widthPixels / resources.displayMetrics.density - 104f
        val fit = Math.max(1, ((widthDp + 16f) / (250f + 16f)).toInt())
        when (v.optString("type", if (v.has("sections")) "sections" else "masonry")) {
            "sections" -> {
                val cols = Math.max(1, Math.min(v.optInt("max_columns", 4), fit))
                val sky = SkyLayout(this, cols, dp(16f), dp(14f))
                val secs = v.optJSONArray("sections") ?: JSONArray()
                for (k in 0 until secs.length()) {
                    val s = secs.optJSONObject(k) ?: continue
                    val span = s.optInt("column_span", 1).coerceIn(1, cols)
                    val grid = GridFlow(this, 12 * span)
                    val list = s.optJSONArray("cards") ?: continue
                    var n = 0
                    for (j in 0 until list.length()) {
                        val cc = list.optJSONObject(j) ?: continue
                        val view = cards.build(cc) ?: continue
                        val size = cards.size(cc, 12 * span)
                        grid.add(view, size[0], size[1])
                        n++
                    }
                    if (n == 0) continue
                    cards.visibility(s.optJSONArray("visibility"), grid)
                    sky.add(grid, span)
                }
                col.addView(sky, LinearLayout.LayoutParams(-1, -2))
            }
            "panel" -> {
                v.optJSONArray("cards")?.optJSONObject(0)?.let { cc -> cards.build(cc)?.let { col.addView(it, LinearLayout.LayoutParams(-1, -2)) } }
            }
            else -> {
                val sky = SkyLayout(this, Math.min(fit, 3), gap, gap)
                val list = v.optJSONArray("cards") ?: JSONArray()
                for (j in 0 until list.length()) {
                    val cc = list.optJSONObject(j) ?: continue
                    val view = cards.build(cc) ?: continue
                    val rows = cards.size(cc, 12)[1]
                    if (rows > 0) view.minimumHeight = rows * dp(LoveSize.ROW) + (rows - 1) * gap
                    sky.add(view, 1)
                }
                col.addView(sky, LinearLayout.LayoutParams(-1, -2))
            }
        }
        body.addView(col, FrameLayout.LayoutParams(-1, -2))
        pendingHash?.let { hsh ->
            pendingHash = null
            main.post { openPopup(hsh) }
        }
        scroll.scrollTo(0, 0)
        if (col.childCount == 0 || !hasFocusable(col)) showMessage("Nothing on this view can be shown on the TV.")
        afterEnter {
            if (!onTabs || currentFocus == null) {
                firstFocusable(col)?.requestFocus() ?: tabs.getChildAt(0)?.requestFocus()
            }
        }
    }

    private fun isIn(v: View, parent: View): Boolean {
        var p: View? = v
        while (p != null) {
            if (p === parent) return true
            p = p.parent as? View
        }
        return false
    }

    private fun hasFocusable(v: View): Boolean = firstFocusable(v) != null

    private fun firstFocusable(v: View): View? {
        if (v.visibility != View.VISIBLE) return null
        if (v.isFocusable && v !is ViewGroup) return v
        if (v.isFocusable && v is FocusBox) return v
        if (v is ViewGroup) for (k in 0 until v.childCount) firstFocusable(v.getChildAt(k))?.let { return it }
        return if (v.isFocusable) v else null
    }

    /** The view's own background picture, faint behind the cards. */
    private fun wallpaper(v: JSONObject) {
        wall.visibility = View.GONE
        wall.setImageDrawable(null)
        if (LowRam.on) return
        val bg = v.opt("background") ?: return
        var opacity = 0.5f
        val path: String? = when (bg) {
            is JSONObject -> {
                opacity = bg.optInt("opacity", 100) / 100f
                when (val img = bg.opt("image")) {
                    is String -> img
                    is JSONObject -> img.optString("media_content_id").takeIf { it.startsWith("media-source://image_upload/") }
                        ?.let { "/api/image/serve/" + it.substringAfterLast('/') + "/original" }
                    else -> null
                }
            }
            is String -> Regex("url\\(['\"]?([^'\")]+)['\"]?\\)").find(bg)?.groupValues?.get(1)
            else -> null
        }
        if (path.isNullOrBlank()) return
        val s = building
        image(path, Math.min(1280, resources.displayMetrics.widthPixels)) { b ->
            if (b == null || !s.alive) return@image
            wall.setImageBitmap(b)
            wall.alpha = (opacity * 0.55f).coerceIn(0.08f, 0.6f)
            wall.visibility = View.VISIBLE
        }
    }

    // ---------- pop-ups and details ----------

    private fun dialogShell(titleText: String, icon: String?, widthDp: Float, scope: Scope): Pair<Dialog, LinearLayout> {
        val d = Dialog(this, android.R.style.Theme_Translucent_NoTitleBar)
        val root = FrameLayout(this)
        root.setBackgroundColor(0xB3000000.toInt())
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Look.panel(this@LovelaceActivity)
            setPadding(dp(18f), dp(16f), dp(18f), dp(16f))
        }
        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        if (icon != null) head.addView(IconView(this, 17f).apply { this.icon = icon }, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(9f) })
        head.addView(label(titleText, 15f, C.TEXT, bold = true), LinearLayout.LayoutParams(0, -2, 1f))
        head.addView(label("Back: close", 10f, C.TEXT3))
        box.addView(head, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10f) })
        val sc = ColScroller(this).apply { clipToPadding = false }
        val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(2f), 0, dp(4f)) }
        FocusGlide.install(content)
        sc.addView(content)
        box.addView(sc, LinearLayout.LayoutParams(-1, -2))
        root.addView(box, FrameLayout.LayoutParams(dp(widthDp), -2, Gravity.CENTER).apply { topMargin = dp(30f); bottomMargin = dp(30f) })
        d.setContentView(root)
        d.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        d.window?.setWindowAnimations(0)
        d.setOnDismissListener {
            scope.close()
            open.remove(scope)
            dialogs.remove(d)
        }
        dialogs.add(d)
        return Pair(d, content)
    }

    private fun openPopup(hash: String) {
        val (list, name, icon) = popups[hash] ?: return
        val scope = Scope()
        open.add(scope)
        val (d, content) = dialogShell(name ?: hash.removePrefix("#"), icon, 760f, scope)
        val before = building
        building = scope
        try {
            val grid = GridFlow(this, 12)
            for (j in 0 until list.length()) {
                val cc = list.optJSONObject(j) ?: continue
                val v = cards.build(cc) ?: continue
                val size = cards.size(cc, 12)
                grid.add(v, size[0], size[1])
            }
            content.addView(grid, LinearLayout.LayoutParams(-1, -2))
        } finally {
            building = before
        }
        d.show()
        firstFocusable(content)?.requestFocus()
    }

    /** The details of an entity: its controls by kind, and for numbers the last day's curve. */
    override fun moreInfo(id: String) {
        val st0 = st(id)
        val d = id.substringBefore('.')
        val scope = Scope()
        open.add(scope)
        val (dialog, content) = dialogShell(cards.friendly(id), cards.iconOf(id, st0, null), 560f, scope)
        val before = building
        building = scope
        try {
            val a = st0?.attrs ?: JSONObject()
            val feats = JSONArray()
            fun f(t: String) = feats.put(JSONObject().put("type", t))
            fun has(k: String) = a.has(k) && !a.isNull(k)
            when (d) {
                "light" -> {
                    val modes = a.optJSONArray("supported_color_modes")?.toString() ?: ""
                    if (modes.isEmpty() || !modes.contains("onoff") || modes.contains("brightness")) f("light-brightness")
                    if (modes.contains("color_temp")) f("light-color-temp")
                    f("toggle")
                }
                "fan" -> { f("toggle"); if (has("percentage")) f("fan-speed"); if (has("preset_modes")) f("fan-preset-modes") }
                "cover" -> { f("cover-open-close"); if (has("current_position")) f("cover-position"); if (has("current_tilt_position")) f("cover-tilt-position") }
                "climate" -> {
                    if (has("temperature")) f("target-temperature")
                    if (has("hvac_modes")) f("climate-hvac-modes")
                    if (has("preset_modes")) f("climate-preset-modes")
                    if (has("fan_modes")) f("climate-fan-modes")
                    if (has("swing_modes")) f("climate-swing-modes")
                }
                "media_player" -> { f("media-player-playback"); if (has("volume_level")) f("media-player-volume-slider"); f("toggle") }
                "input_select", "select" -> f("select-options")
                "input_number", "number" -> f("numeric-input")
                "vacuum" -> feats.put(JSONObject().put("type", "vacuum-commands").put("commands", JSONArray(listOf("start_pause", "stop", "return_home", "locate"))))
                "lawn_mower" -> f("lawn-mower-commands")
                "lock" -> f("lock-commands")
                "alarm_control_panel" -> feats.put(JSONObject().put("type", "alarm-modes").put("modes", JSONArray(listOf("armed_home", "armed_away", "armed_night", "disarmed"))))
                "humidifier" -> { f("toggle"); if (has("humidity")) f("target-humidity") }
                "water_heater" -> if (has("operation_list")) f("water-heater-operation-modes")
                "switch", "input_boolean", "automation", "siren", "script", "scene", "button", "input_button", "remote", "valve" -> f("toggle")
            }
            val card: JSONObject = when (d) {
                "camera", "image" -> JSONObject().put("type", "picture-entity").put("entity", id).put("show_name", false)
                "weather" -> JSONObject().put("type", "weather-forecast").put("entity", id)
                "todo" -> JSONObject().put("type", "todo-list").put("entity", id)
                else -> JSONObject().put("type", "tile").put("entity", id).put("features", feats)
                    .put("tap_action", JSONObject().put("action", if (d in LoveFmt.TOGGLES || d == "scene" || d == "button") "toggle" else "none"))
                    .put("hold_action", JSONObject().put("action", "none"))
            }
            cards.build(card)?.let { v ->
                val rows = cards.size(card, 12)[1]
                content.addView(v, LinearLayout.LayoutParams(-1, if (rows > 0 && d !in setOf("camera", "image", "weather", "todo"))
                    rows * dp(LoveSize.ROW) + (rows - 1) * dp(LoveSize.GAP) else -2))
            }
            val numeric = st0?.state?.toDoubleOrNull() != null && d in setOf("sensor", "number", "input_number", "counter")
            if (numeric) {
                val chart = ChartView(this)
                content.addView(chart, LinearLayout.LayoutParams(-1, dp(190f)).apply { topMargin = dp(12f) })
                val unit = a.optString("unit_of_measurement", "")
                history(id, 24) { pts ->
                    val end = System.currentTimeMillis()
                    chart.setData(pts, end - 24 * 3600_000L, end, unit)
                }
            }
            val facts = TextView(this).apply {
                textSize = 10.5f
                setTextColor(C.TEXT3)
                setLineSpacing(dp(3f).toFloat(), 1f)
            }
            content.addView(facts, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12f); leftMargin = dp(4f) })
            bind(listOf(id)) {
                val st = st(id)
                val lines = ArrayList<String>()
                lines.add(LoveFmt.state(id, st, meta))
                if (st != null) lines.add(Lang.tr("Changed") + " " + LoveFmt.ago(st.changed))
                facts.text = lines.joinToString("   ·   ")
            }
        } finally {
            building = before
        }
        dialog.show()
        firstFocusable(content)?.requestFocus()
    }
}

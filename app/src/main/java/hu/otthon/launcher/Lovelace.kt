package hu.otthon.launcher

import android.content.Context
import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * Home Assistant's own dashboards (Lovelace), drawn natively on the TV. This file holds what is
 * not a view: fetching and caching the dashboards, the live link (states, templates, actions),
 * and Home Assistant's own icons, translations and number formats.
 */
object Lovelace {
    const val BUILT_IN = ""
    /** The default dashboard ("Overview"), which has no url_path of its own. */
    const val DEFAULT = "lovelace"

    data class Board(val path: String, val title: String, val icon: String?)

    /** The dashboard this TV opens, from its own settings: [BUILT_IN] for the launcher's own. */
    fun chosen(ctx: Context): String = Prefs.of(ctx).getString("ha_dashboard", BUILT_IN) ?: BUILT_IN

    fun choose(ctx: Context, path: String) {
        Prefs.of(ctx).edit().putString("ha_dashboard", path).apply()
    }

    /** The name of the chosen dashboard, as Home Assistant last told it. */
    fun chosenTitle(ctx: Context): String {
        val p = chosen(ctx)
        if (p == BUILT_IN) return "Built-in"
        return cachedBoards(ctx).firstOrNull { it.path == p }?.title ?: p
    }

    private fun dir(ctx: Context) = File(ctx.filesDir, "lovelace").apply { mkdirs() }

    fun cachedBoards(ctx: Context): List<Board> = try {
        parseBoards(JSONArray(File(dir(ctx), "boards.json").readText()))
    } catch (e: Exception) { emptyList() }

    private fun parseBoards(a: JSONArray): List<Board> {
        val out = ArrayList<Board>()
        out.add(Board(DEFAULT, "Overview", "mdi:view-dashboard"))
        for (i in 0 until a.length()) {
            val o = a.optJSONObject(i) ?: continue
            val path = o.optString("url_path", "")
            if (path.isEmpty() || path == DEFAULT) continue
            // the map, the energy panel and others are dashboards in name only
            if (o.optString("mode", "storage") != "storage" && o.optString("mode") != "yaml") continue
            out.add(Board(path, o.optString("title", path), o.optString("icon", "").ifBlank { null }))
        }
        return out
    }

    /** Home Assistant's dashboards, asked for now. Background thread. */
    fun fetchBoards(ctx: Context, cfg: Config): List<Board> {
        val url = cfg.haUrl ?: throw IllegalStateException("Home Assistant is not set up")
        val token = cfg.haToken ?: throw IllegalStateException("Home Assistant is not set up")
        val r = HaWs.call(url, token, JSONObject().put("type", "lovelace/dashboards/list")) as? JSONArray ?: JSONArray()
        try { File(dir(ctx), "boards.json").writeText(r.toString()) } catch (e: Exception) { }
        return parseBoards(r)
    }

    private fun safeName(path: String) = path.replace(Regex("[^a-zA-Z0-9_-]"), "_")

    fun cachedConfig(ctx: Context, path: String): JSONObject? = try {
        JSONObject(File(dir(ctx), "cfg_" + safeName(path) + ".json").readText())
    } catch (e: Exception) { null }

    /**
     * One dashboard's configuration, together with what Home Assistant knows for drawing it
     * ([HaMeta]): one sign-in for all of it. Background thread; throws when HA cannot be asked.
     */
    fun fetch(ctx: Context, cfg: Config, path: String, wantMeta: Boolean): Pair<JSONObject, HaMeta?> {
        val url = cfg.haUrl ?: throw IllegalStateException("Home Assistant is not set up")
        val token = cfg.haToken ?: throw IllegalStateException("Home Assistant is not set up")
        val s = HaSocket(url, token, 25_000)
        try {
            val cmd = JSONObject().put("type", "lovelace/config").put("force", false)
            if (path != DEFAULT) cmd.put("url_path", path)
            val conf = s.result(s.command(cmd)) as? JSONObject ?: throw IllegalStateException("The dashboard is empty")
            try { File(dir(ctx), "cfg_" + safeName(path) + ".json").writeText(conf.toString()) } catch (e: Exception) { }
            val meta = if (wantMeta) HaMeta.fetch(ctx, s, conf) else null
            return Pair(conf, meta)
        } finally {
            s.close()
        }
    }

    /** Every entity id named anywhere in [node]: the ones to keep live. */
    fun entitiesIn(node: Any?, out: MutableSet<String> = LinkedHashSet()): MutableSet<String> {
        when (node) {
            is JSONObject -> for (k in node.keys()) {
                if (k == "card_mod" || k == "styles" || k == "style") continue
                entitiesIn(node.opt(k), out)
            }
            is JSONArray -> for (i in 0 until node.length()) entitiesIn(node.opt(i), out)
            is String -> {
                if (ENTITY.matches(node)) out.add(node)
                else if (node.contains("{{") || node.contains("{%")) {
                    // states('x.y'), is_state("x.y", ...) and the like inside templates
                    for (m in QUOTED.findAll(node)) out.add(m.groupValues[1])
                }
            }
        }
        return out
    }

    private val DOMAINS = "air_quality|alarm_control_panel|automation|binary_sensor|button|calendar|camera|climate|counter|cover|date|datetime|device_tracker|event|fan|group|humidifier|image|input_boolean|input_button|input_datetime|input_number|input_select|input_text|lawn_mower|light|lock|media_player|number|person|remote|scene|schedule|script|select|sensor|siren|sun|switch|text|time|timer|todo|update|vacuum|valve|water_heater|weather|zone"
    private val ENTITY = Regex("^(?:$DOMAINS)\\.[a-z0-9_]+$")
    private val QUOTED = Regex("['\"]((?:$DOMAINS)\\.[a-z0-9_]+)['\"]")
}

/** An entity's state as the live link holds it. */
class St(val state: String, val attrs: JSONObject, val changed: Long, val updated: Long) {
    val dead get() = state == "unavailable" || state == "unknown" || state.isEmpty()

    /** The shape the rest of the launcher knows ([Fmt], [DashTile]). */
    fun json(): JSONObject = JSONObject().put("state", state).put("attributes", attrs)
}

/**
 * The lasting link to Home Assistant while a dashboard is open: the states of its entities
 * (subscribe_entities), live templates (render_template), weather forecasts and other
 * subscriptions, and actions. Reconnects by itself and subscribes everything again.
 * [onChange] hears, on the main thread and a few at a time, which entities changed.
 */
class LiveHa(
    private val base: String,
    private val token: String,
    private val onChange: (Set<String>) -> Unit,
    private val onLink: (Boolean) -> Unit
) {
    val states = ConcurrentHashMap<String, St>()
    private val main by lazy { Handler(Looper.getMainLooper()) }
    private val io by lazy { Executors.newSingleThreadExecutor() }
    @Volatile private var socket: HaSocket? = null
    @Volatile private var running = true
    @Volatile var connected = false
        private set
    private val thread = Thread({ loop() }, "lovelace-live")

    private class Sub(val cmd: JSONObject, val cb: (JSONObject) -> Unit) {
        @Volatile var on: HaSocket? = null
        @Volatile var id = -1
        @Volatile var active = true
    }

    private val subs = ConcurrentHashMap<Int, Sub>()
    private val byId = ConcurrentHashMap<Int, Sub>()
    private val waiting = ConcurrentHashMap<Int, (Boolean, Any?, String?) -> Unit>()
    @Volatile private var nextHandle = 1

    private var entities: List<String> = emptyList()
    private var entitiesOn: HaSocket? = null
    private var entitySub = -1

    private val changed = HashSet<String>()
    private var flushPending = false

    fun start(): LiveHa {
        thread.isDaemon = true
        thread.start()
        return this
    }

    fun stop() {
        running = false
        for (sub in subs.values) sub.active = false
        socket?.close()
        thread.interrupt()
        io.shutdownNow()
    }

    /** The entities to keep live; a new list replaces the old subscription. */
    fun watch(list: Collection<String>) {
        val l = list.distinct().sorted()
        post {
            if (l == entities && entitiesOn === socket) return@post
            entities = l
            sendEntities()
        }
    }

    /** Any subscription (render_template, weather/subscribe_forecast …): [cb] hears its events on the main thread. */
    fun subscribe(cmd: JSONObject, cb: (JSONObject) -> Unit): Int {
        val h = synchronized(this) { nextHandle++ }
        val sub = Sub(cmd, cb)
        subs[h] = sub
        post { ensure(sub) }
        return h
    }

    fun unsubscribe(h: Int) {
        val sub = subs.remove(h) ?: return
        sub.active = false
        post {
            val s = socket
            if (s != null && sub.on === s && sub.id >= 0) {
                byId.remove(sub.id)
                try { s.command(JSONObject().put("type", "unsubscribe_events").put("subscription", sub.id)) } catch (e: Exception) { }
            }
        }
    }

    fun unsubscribeAll() {
        for (h in subs.keys.toList()) unsubscribe(h)
    }

    /** A live template: [cb] hears each new result, or null when it failed. */
    fun template(template: String, variables: JSONObject?, cb: (String?) -> Unit): Int {
        val cmd = JSONObject().put("type", "render_template").put("template", template).put("report_errors", true)
        if (variables != null) cmd.put("variables", variables)
        return subscribe(cmd) { ev ->
            if (ev.has("result")) cb(ev.opt("result")?.let { if (it == JSONObject.NULL) "" else it.toString() } ?: "")
            else if (ev.has("error")) cb(null)
        }
    }

    /** A one-off command; [cb] hears the result (or the error) on the main thread. */
    fun request(cmd: JSONObject, cb: (Any?, String?) -> Unit) {
        post {
            val s = socket
            if (s != null) {
                try {
                    val id = s.command(JSONObject(cmd.toString()))
                    waiting[id] = { ok, r, err -> main.post { try { cb(if (ok) r else null, if (ok) null else err ?: "failed") } catch (e: Throwable) { CrashLog.note(e) } } }
                    return@post
                } catch (e: Exception) { }
            }
            val r = try { Pair(HaWs.call(base, token, JSONObject(cmd.toString())), null) } catch (e: Exception) { Pair(null, e.message ?: "failed") }
            main.post { try { cb(r.first, r.second) } catch (e: Throwable) { CrashLog.note(e) } }
        }
    }

    /** Runs an action ("light.turn_on"); [done] hears an error message, or null. */
    fun call(domain: String, service: String, data: JSONObject?, target: JSONObject?, done: (String?) -> Unit = {}) {
        val cmd = JSONObject().put("type", "call_service").put("domain", domain).put("service", service)
        if (data != null && data.length() > 0) cmd.put("service_data", data)
        if (target != null && target.length() > 0) cmd.put("target", target)
        post {
            val s = socket
            if (s != null) {
                try {
                    val id = s.command(cmd)
                    waiting[id] = { ok, _, err -> main.post { done(if (ok) null else err ?: "failed") } }
                    return@post
                } catch (e: Exception) { }
            }
            // no live link at the moment: the same over REST
            val body = JSONObject(data?.toString() ?: "{}")
            target?.let { t -> for (k in t.keys()) body.put(k, t.opt(k)) }
            val err = try { HaClient(base, token).call(domain, service, body); null } catch (e: Exception) { e.message ?: "failed" }
            main.post { done(err) }
        }
    }

    private fun post(work: () -> Unit) {
        try {
            io.execute {
                try { work() } catch (e: Exception) { } catch (e: Throwable) { CrashLog.note(e) }
            }
        } catch (e: Exception) { }
    }

    private fun sendEntities() {
        val s = socket ?: return
        if (entitiesOn === s && entitySub >= 0) {
            try { s.command(JSONObject().put("type", "unsubscribe_events").put("subscription", entitySub)) } catch (e: Exception) { }
        }
        entitySub = -1
        entitiesOn = s
        if (entities.isEmpty()) return
        entitySub = s.command(JSONObject().put("type", "subscribe_entities").put("entity_ids", JSONArray(entities)))
    }

    private fun ensure(sub: Sub) {
        val s = socket ?: return
        if (sub.on === s) return
        if (!sub.active) return
        sub.on = s
        val id = s.command(JSONObject(sub.cmd.toString()))
        sub.id = id
        byId[id] = sub
    }

    private fun loop() {
        var wait = 1_000L
        while (running) {
            try {
                val s = HaSocket(base, token, 30_000)
                try {
                    socket = s
                    byId.clear()
                    connected = true
                    main.post { onLink(true) }
                    wait = 1_000L
                    post {
                        sendEntities()
                        for (sub in subs.values) ensure(sub)
                    }
                    var quiet = 0
                    while (running) {
                        val m = s.next()
                        if (m == null) {
                            if (++quiet > 2) throw IllegalStateException("no answer from Home Assistant")
                            s.ping()
                            continue
                        }
                        quiet = 0
                        handle(m)
                    }
                } finally {
                    connected = false
                    socket = null
                    s.close()
                    // what was asked on this link will not be answered: said so, not left waiting
                    for (id in waiting.keys.toList()) waiting.remove(id)?.let { w -> try { w(false, null, "the link to Home Assistant dropped") } catch (e: Throwable) { } }
                    if (running) main.post { onLink(false) }
                }
            } catch (e: Exception) {
                if (!running) return
                android.util.Log.w("OtthonLovelace", "live link: ${e.message}; again in ${wait / 1000} s")
            } catch (e: Throwable) {
                CrashLog.note(e)
            }
            try { Thread.sleep(wait) } catch (e: InterruptedException) { return }
            wait = minOf(30_000L, wait * 2)
        }
    }

    private fun handle(m: JSONObject) {
        val id = m.optInt("id", -1)
        when (m.optString("type")) {
            "event" -> {
                val ev = m.optJSONObject("event") ?: return
                if (id == entitySub) {
                    queue(merge(ev))
                    return
                }
                val sub = byId[id] ?: return
                main.post { if (sub.active) try { sub.cb(ev) } catch (e: Throwable) { CrashLog.note(e) } }
            }
            "result" -> {
                val ok = m.optBoolean("success")
                val w = waiting.remove(id)
                if (w != null) {
                    w(ok, m.opt("result"), m.optJSONObject("error")?.optString("message"))
                    return
                }
                if (!ok) {
                    val sub = byId[id] ?: return
                    val err = JSONObject().put("error", m.optJSONObject("error")?.optString("message") ?: "failed")
                    main.post { if (sub.active) sub.cb(err) }
                }
            }
        }
    }

    /** subscribe_entities speaks in short keys: "a" whole states, "c" changes ("+" new, "-" gone), "r" removed. */
    internal fun merge(ev: JSONObject): Set<String> {
        val got = HashSet<String>()
        ev.optJSONObject("a")?.let { a ->
            for (e in a.keys()) {
                val o = a.optJSONObject(e) ?: continue
                val lu = o.optDouble("lu", 0.0)
                val lc = o.optDouble("lc", lu)
                states[e] = St(o.optString("s"), o.optJSONObject("a") ?: JSONObject(), (lc * 1000).toLong(), (lu * 1000).toLong())
                got.add(e)
            }
        }
        ev.optJSONObject("c")?.let { c ->
            for (e in c.keys()) {
                val d = c.optJSONObject(e) ?: continue
                val old = states[e] ?: continue
                val plus = d.optJSONObject("+")
                val minus = d.optJSONObject("-")?.optJSONArray("a")
                var attrs = old.attrs
                val addA = plus?.optJSONObject("a")
                if ((addA != null && addA.length() > 0) || (minus != null && minus.length() > 0)) {
                    attrs = JSONObject()
                    for (k in old.attrs.keys()) attrs.put(k, old.attrs.opt(k))
                    if (minus != null) for (i in 0 until minus.length()) attrs.remove(minus.optString(i))
                    if (addA != null) for (k in addA.keys()) attrs.put(k, addA.opt(k))
                }
                var changedMs = old.changed
                var updatedMs = old.updated
                if (plus != null) {
                    if (plus.has("lc")) {
                        changedMs = (plus.optDouble("lc") * 1000).toLong()
                        updatedMs = changedMs
                    } else if (plus.has("lu")) {
                        updatedMs = (plus.optDouble("lu") * 1000).toLong()
                    }
                }
                states[e] = St(plus?.optString("s", old.state) ?: old.state, attrs, changedMs, updatedMs)
                got.add(e)
            }
        }
        ev.optJSONArray("r")?.let { r ->
            for (i in 0 until r.length()) {
                val e = r.optString(i)
                if (states.remove(e) != null) got.add(e)
            }
        }
        return got
    }

    private fun queue(got: Set<String>) {
        if (got.isEmpty()) return
        synchronized(changed) {
            changed.addAll(got)
            if (flushPending) return
            flushPending = true
        }
        // a few changes at a time: one pass over the cards instead of one per entity
        main.postDelayed({
            val batch: Set<String>
            synchronized(changed) {
                batch = HashSet(changed)
                changed.clear()
                flushPending = false
            }
            try { onChange(batch) } catch (e: Throwable) { CrashLog.note(e) }
        }, 90)
    }
}

/**
 * What Home Assistant's own frontend knows beyond the states: the icon of each kind of entity in
 * each state, the words for the states in the chosen language, display precision. Asked for once
 * a day and kept in the app's files.
 */
class HaMeta(
    private val icons: JSONObject,
    private val entityIcons: JSONObject,
    private val words: Map<String, String>,
    private val reg: JSONObject,
    val tempUnit: String
) {
    companion object {
        private const val DAY = 24 * 3600_000L

        private fun file(ctx: Context) = File(File(ctx.filesDir, "lovelace").apply { mkdirs() }, "meta_" + (if (Lang.hu) "hu" else "en") + ".json")

        fun cached(ctx: Context): HaMeta? = try { from(JSONObject(file(ctx).readText())) } catch (e: Exception) { null }

        fun fresh(ctx: Context): Boolean {
            val f = file(ctx)
            return f.exists() && System.currentTimeMillis() - f.lastModified() < DAY
        }

        private fun from(j: JSONObject): HaMeta {
            val w = HashMap<String, String>()
            j.optJSONObject("words")?.let { o -> for (k in o.keys()) w[k] = o.optString(k) }
            return HaMeta(j.optJSONObject("icons") ?: JSONObject(), j.optJSONObject("entity_icons") ?: JSONObject(), w,
                j.optJSONObject("reg") ?: JSONObject(), j.optString("temp_unit", "°C"))
        }

        private fun ask(s: HaSocket, cmd: JSONObject): Any? = try { s.result(s.command(cmd)) } catch (e: Exception) { null }

        /** Asks over an open socket [s]; keeps what it got. The dashboard [conf] limits the integrations asked about. */
        fun fetch(ctx: Context, s: HaSocket, conf: JSONObject): HaMeta? {
            val lang = if (Lang.hu) "hu" else "en"
            val out = JSONObject()
            val units = ask(s, JSONObject().put("type", "get_config")) as? JSONObject
            out.put("temp_unit", units?.optJSONObject("unit_system")?.optString("temperature", "°C") ?: "°C")
            // the registry, short: platform, translation key, icon, display precision
            val reg = JSONObject()
            val platforms = HashSet<String>()
            val wanted = Lovelace.entitiesIn(conf)
            (ask(s, JSONObject().put("type", "config/entity_registry/list_for_display")) as? JSONObject)?.optJSONArray("entities")?.let { a ->
                for (i in 0 until a.length()) {
                    val o = a.optJSONObject(i) ?: continue
                    val id = o.optString("ei")
                    if (id !in wanted) continue
                    val pl = o.optString("pl", "")
                    if (pl.isNotEmpty()) platforms.add(pl)
                    val r = JSONArray().put(pl).put(o.optString("tk", "")).put(o.optString("ic", ""))
                    r.put(if (o.has("dp")) o.optInt("dp") else -1)
                    reg.put(id, r)
                }
            }
            out.put("reg", reg)
            (ask(s, JSONObject().put("type", "frontend/get_icons").put("category", "entity_component")) as? JSONObject)
                ?.optJSONObject("resources")?.let { out.put("icons", it) }
            if (platforms.isNotEmpty()) {
                (ask(s, JSONObject().put("type", "frontend/get_icons").put("category", "entity").put("integration", JSONArray(platforms.toList()))) as? JSONObject)
                    ?.optJSONObject("resources")?.let { out.put("entity_icons", it) }
            }
            val words = JSONObject()
            fun keep(r: Any?) {
                val res = (r as? JSONObject)?.optJSONObject("resources") ?: return
                for (k in res.keys()) if (k.contains(".state.")) words.put(k, res.optString(k))
            }
            keep(ask(s, JSONObject().put("type", "frontend/get_translations").put("language", lang).put("category", "entity_component")))
            if (platforms.isNotEmpty()) {
                keep(ask(s, JSONObject().put("type", "frontend/get_translations").put("language", lang).put("category", "entity")
                    .put("integration", JSONArray(platforms.toList()))))
            }
            out.put("words", words)
            if (!out.has("icons") && words.length() == 0) return cached(ctx)
            try { file(ctx).writeText(out.toString()) } catch (e: Exception) { }
            return from(out)
        }
    }

    private fun regOf(id: String): JSONArray? = reg.optJSONArray(id)
    fun platform(id: String) = regOf(id)?.optString(0, "") ?: ""
    private fun key(id: String) = regOf(id)?.optString(1, "") ?: ""
    fun regIcon(id: String) = regOf(id)?.optString(2, "")?.ifBlank { null }
    fun precision(id: String): Int = regOf(id)?.optInt(3, -1) ?: -1

    fun word(k: String): String? = words[k]

    /** The state in words, as Home Assistant's frontend says it; null when it has no words for it. */
    fun stateWord(id: String, state: String, deviceClass: String): String? {
        val domain = id.substringBefore('.')
        val pl = platform(id)
        val tk = key(id)
        if (pl.isNotEmpty() && tk.isNotEmpty()) words["component.$pl.entity.$domain.$tk.state.$state"]?.let { return it }
        if (deviceClass.isNotEmpty()) words["component.$domain.entity_component.$deviceClass.state.$state"]?.let { return it }
        return words["component.$domain.entity_component._.state.$state"]
    }

    fun attributeWord(id: String, attr: String, value: String): String? {
        val domain = id.substringBefore('.')
        val pl = platform(id)
        val tk = key(id)
        if (pl.isNotEmpty() && tk.isNotEmpty()) words["component.$pl.entity.$domain.$tk.state_attributes.$attr.state.$value"]?.let { return it }
        return words["component.$domain.entity_component._.state_attributes.$attr.state.$value"]
    }

    /** The icon Home Assistant would show for [id] in [state], before any icon set by hand. */
    fun icon(id: String, state: String, deviceClass: String): String? {
        val domain = id.substringBefore('.')
        val pl = platform(id)
        val tk = key(id)
        if (pl.isNotEmpty() && tk.isNotEmpty()) {
            entityIcons.optJSONObject(pl)?.optJSONObject(domain)?.optJSONObject(tk)?.let { def -> pick(def, state)?.let { return it } }
        }
        val d = icons.optJSONObject(domain) ?: return null
        val def = (if (deviceClass.isNotEmpty()) d.optJSONObject(deviceClass) else null) ?: d.optJSONObject("_") ?: return null
        return pick(def, state) ?: d.optJSONObject("_")?.let { pick(it, state) }
    }

    private fun pick(def: JSONObject, state: String): String? {
        def.optJSONObject("state")?.optString(state, "")?.ifBlank { null }?.let { return it }
        val range = def.optJSONObject("range")
        val n = state.toDoubleOrNull()
        if (range != null && n != null) {
            var best: String? = null
            var bestAt = Double.NEGATIVE_INFINITY
            for (k in range.keys()) {
                val at = k.toDoubleOrNull() ?: continue
                if (at <= n && at > bestAt) {
                    bestAt = at
                    best = range.optString(k)
                }
            }
            if (best != null) return best
        }
        return def.optString("default", "").ifBlank { null }
    }
}

/** How Home Assistant puts states, numbers and times into words, and the colours it gives them. */
object LoveFmt {
    private val locale: Locale get() = Lang.locale

    fun number(raw: String, decimals: Int, unit: String): String {
        val n = raw.toDoubleOrNull() ?: return if (unit.isEmpty()) raw else "$raw $unit"
        val d = if (decimals >= 0) decimals else raw.substringAfter('.', "").let { if (raw.contains('.') && !raw.contains('e', true)) it.length.coerceAtMost(4) else 0 }
        val nf = java.text.NumberFormat.getNumberInstance(locale)
        nf.minimumFractionDigits = d
        nf.maximumFractionDigits = d
        nf.isGroupingUsed = Math.abs(n) >= 10000
        val txt = nf.format(n).replace(' ', ' ').replace(' ', ' ')
        return when {
            unit.isEmpty() -> txt
            unit == "%" -> "$txt%"
            unit == "°" -> "$txt°"
            else -> "$txt $unit"
        }
    }

    fun ago(ms: Long, now: Long = System.currentTimeMillis()): String {
        if (ms <= 0) return ""
        val s = ((now - ms) / 1000).coerceAtLeast(0)
        val hu = Lang.hu
        return when {
            s < 45 -> if (hu) "most" else "now"
            s < 3600 -> { val m = Math.max(1, Math.round(s / 60.0)); if (hu) "$m perce" else if (m == 1L) "1 minute ago" else "$m minutes ago" }
            s < 86400 -> { val h = Math.round(s / 3600.0); if (hu) "$h órája" else if (h == 1L) "1 hour ago" else "$h hours ago" }
            else -> { val d = Math.round(s / 86400.0); if (hu) "$d napja" else if (d == 1L) "1 day ago" else "$d days ago" }
        }
    }

    private fun words(s: String) = s.replace('_', ' ').replaceFirstChar { it.uppercase() }

    /** The state of [id] in words, as the frontend would write it. */
    fun state(id: String, st: St?, meta: HaMeta?): String {
        if (st == null) return "–"
        val domain = id.substringBefore('.')
        val a = st.attrs
        val dc = a.optString("device_class", "")
        if (st.state == "unavailable") return if (Lang.hu) "Nem elérhető" else "Unavailable"
        if (st.state == "unknown" || st.state.isEmpty()) return if (Lang.hu) "Ismeretlen" else "Unknown"
        val unit = a.optString("unit_of_measurement", "")
        if (domain in NUMERIC && st.state.toDoubleOrNull() != null && (dc != "enum")) {
            return number(st.state, meta?.precision(id) ?: -1, unit)
        }
        if ((domain == "sensor" && dc == "timestamp") || domain == "input_datetime" && st.state.contains('T')) {
            val t = try { java.time.OffsetDateTime.parse(st.state).toInstant().toEpochMilli() } catch (e: Exception) { 0L }
            if (t > 0) {
                val now = System.currentTimeMillis()
                return if (t > now) at(t) else ago(t, now)
            }
        }
        if (domain == "scene" || domain == "button" || domain == "input_button") {
            val t = try { java.time.OffsetDateTime.parse(st.state).toInstant().toEpochMilli() } catch (e: Exception) { 0L }
            return if (t > 0) ago(t) else words(st.state)
        }
        meta?.stateWord(id, st.state, dc)?.let { return it }
        if (domain == "climate" || domain == "media_player" || domain == "vacuum" || domain == "cover") return Lang.tr(words(st.state))
        return Fmt.value(id, st.json())
    }

    fun at(ms: Long): String {
        val z = java.time.Instant.ofEpochMilli(ms).atZone(java.time.ZoneId.systemDefault())
        val today = java.time.LocalDate.now()
        val f = if (z.toLocalDate() == today) java.time.format.DateTimeFormatter.ofPattern("HH:mm", locale)
        else java.time.format.DateTimeFormatter.ofPattern(if (Lang.hu) "MMM d. HH:mm" else "MMM d, HH:mm", locale)
        return z.format(f)
    }

    /** An attribute in words (state_content: "current_temperature", "brightness" …). */
    fun attribute(id: String, st: St?, attr: String, meta: HaMeta?): String {
        if (st == null) return ""
        when (attr) {
            "state" -> return state(id, st, meta)
            "last_changed" -> return ago(st.changed)
            "last_updated" -> return ago(st.updated)
        }
        val v = st.attrs.opt(attr) ?: return ""
        if (v == JSONObject.NULL) return ""
        val s = v.toString()
        val n = s.toDoubleOrNull()
        return when {
            attr == "brightness" && n != null -> "${Math.round(n / 2.55)}%"
            attr.contains("temperature") && n != null -> number(s, if (s.contains('.')) 1 else 0, meta?.tempUnit ?: "°C")
            attr.contains("humidity") && n != null -> number(s, 0, "%")
            attr == "current_position" || attr == "percentage" || attr == "battery_level" -> number(s, 0, "%")
            attr == "volume_level" && n != null -> "${Math.round(n * 100)}%"
            n != null -> number(s, -1, "")
            else -> meta?.attributeWord(id, attr, s) ?: words(s)
        }
    }

    private val NUMERIC = setOf("sensor", "number", "input_number", "counter")

    /** Domains that toggle on OK. */
    val TOGGLES = setOf("light", "switch", "input_boolean", "fan", "automation", "siren", "humidifier", "group", "cover", "lock",
        "valve", "media_player", "script", "remote", "water_heater", "lawn_mower", "vacuum")

    fun isOn(id: String, st: St?): Boolean {
        if (st == null || st.dead) return false
        val s = st.state
        return when (id.substringBefore('.')) {
            "light", "switch", "input_boolean", "fan", "automation", "siren", "humidifier", "group", "remote", "binary_sensor",
            "script", "schedule", "timer" -> s == "on" || s == "active"
            "cover", "valve" -> s == "open" || s == "opening" || s == "closing"
            "lock" -> s != "locked"
            "media_player" -> s != "off" && s != "standby" && s != "idle"
            "climate" -> s != "off"
            "water_heater" -> s != "off"
            "vacuum", "lawn_mower" -> s == "cleaning" || s == "returning" || s == "mowing"
            "person", "device_tracker" -> s == "home"
            "alarm_control_panel" -> s != "disarmed"
            "update" -> s == "on"
            "sun" -> s == "above_horizon"
            else -> false
        }
    }

    /** A colour from the config: a Home Assistant colour name, #rgb, #rrggbb or rgb(r, g, b). */
    fun color(name: String?): Int? {
        if (name.isNullOrBlank()) return null
        val n = name.trim().lowercase()
        NAMED[n]?.let { return it }
        try {
            if (n.startsWith("#")) {
                val h = n.substring(1)
                return when (h.length) {
                    3 -> (0xFF000000.toInt() or (Integer.parseInt(h.substring(0, 1).repeat(2) + h.substring(1, 2).repeat(2) + h.substring(2, 3).repeat(2), 16)))
                    6 -> (0xFF000000.toInt() or Integer.parseInt(h, 16))
                    8 -> (Integer.parseInt(h.substring(6, 8), 16) shl 24) or Integer.parseInt(h.substring(0, 6), 16)
                    else -> null
                }
            }
            if (n.startsWith("rgb")) {
                val p = n.substringAfter('(').substringBefore(')').split(',').map { it.trim().toFloat() }
                if (p.size >= 3) return (0xFF000000.toInt() or (p[0].toInt() shl 16) or (p[1].toInt() shl 8) or p[2].toInt())
            }
        } catch (e: Exception) { }
        return null
    }

    private val NAMED = mapOf(
        "primary" to 0xFF03A9F4.toInt(), "accent" to 0xFFFF9800.toInt(),
        "red" to 0xFFF44336.toInt(), "pink" to 0xFFE91E63.toInt(), "purple" to 0xFF926BC7.toInt(),
        "deep-purple" to 0xFF6E41AB.toInt(), "indigo" to 0xFF3F51B5.toInt(), "blue" to 0xFF2196F3.toInt(),
        "light-blue" to 0xFF03A9F4.toInt(), "cyan" to 0xFF00BCD4.toInt(), "teal" to 0xFF009688.toInt(),
        "green" to 0xFF4CAF50.toInt(), "light-green" to 0xFF8BC34A.toInt(), "lime" to 0xFFCDDC39.toInt(),
        "yellow" to 0xFFFFEB3B.toInt(), "amber" to 0xFFFFC107.toInt(), "orange" to 0xFFFF9800.toInt(),
        "deep-orange" to 0xFFFF6F22.toInt(), "brown" to 0xFF795548.toInt(), "light-grey" to 0xFFBDBDBD.toInt(),
        "grey" to 0xFF9E9E9E.toInt(), "gray" to 0xFF9E9E9E.toInt(), "dark-grey" to 0xFF606060.toInt(),
        "blue-grey" to 0xFF607D8B.toInt(), "black" to 0xFF000000.toInt(), "white" to 0xFFFFFFFF.toInt(),
        "disabled" to 0xFFBDBDBD.toInt(), "none" to 0x00000000
    )

    /** The colour of an entity that is on, open, home …: Home Assistant's state colours, roughly. */
    fun active(id: String, st: St?): Int {
        val domain = id.substringBefore('.')
        val a = st?.attrs
        val s = st?.state ?: ""
        val dc = a?.optString("device_class", "") ?: ""
        return when (domain) {
            "light" -> {
                val rgb = a?.optJSONArray("rgb_color")
                if (rgb != null && rgb.length() >= 3) 0xFF000000.toInt() or (rgb.optInt(0) shl 16) or (rgb.optInt(1) shl 8) or rgb.optInt(2)
                else 0xFFFFC107.toInt()
            }
            "climate", "water_heater" -> when (a?.optString("hvac_action", "")?.ifBlank { s } ?: s) {
                "cooling", "cool" -> 0xFF2B9AF9.toInt()
                "drying", "dry" -> 0xFFEFBD07.toInt()
                "fan", "fan_only" -> 0xFF8A8A8A.toInt()
                "heat_cool", "auto" -> 0xFF4CAF50.toInt()
                else -> 0xFFFF8100.toInt()
            }
            "lock" -> if (s == "locked") 0xFF4CAF50.toInt() else 0xFFF44336.toInt()
            "person", "device_tracker" -> 0xFF4CAF50.toInt()
            "cover", "valve" -> 0xFF926BC7.toInt()
            "binary_sensor" -> if (dc in ALERT) 0xFFFF9800.toInt() else 0xFF03A9F4.toInt()
            "alarm_control_panel" -> if (s == "triggered") 0xFFF44336.toInt() else 0xFF4CAF50.toInt()
            "media_player" -> 0xFF4CAF50.toInt()
            "vacuum", "lawn_mower" -> 0xFF009688.toInt()
            "sun" -> 0xFFFFC107.toInt()
            "update" -> 0xFFFF9800.toInt()
            else -> 0xFF03A9F4.toInt()
        }
    }

    private val ALERT = setOf("problem", "safety", "smoke", "gas", "moisture", "tamper", "door", "garage_door", "window", "opening",
        "lock", "motion", "occupancy", "heat", "cold", "vibration", "carbon_monoxide", "battery")

    /** A fallback icon when Home Assistant's own list did not come. */
    fun fallbackIcon(id: String, st: St?): String {
        val on = isOn(id, st)
        val dc = st?.attrs?.optString("device_class", "") ?: ""
        return when (id.substringBefore('.')) {
            "light" -> if (on) "mdi:lightbulb" else "mdi:lightbulb-outline"
            "switch" -> if (on) "mdi:toggle-switch-variant" else "mdi:toggle-switch-variant-off"
            "input_boolean" -> if (on) "mdi:check-circle-outline" else "mdi:close-circle-outline"
            "fan" -> if (on) "mdi:fan" else "mdi:fan-off"
            "automation" -> if (on) "mdi:robot" else "mdi:robot-off"
            "script" -> "mdi:script-text"
            "scene" -> "mdi:palette"
            "climate" -> "mdi:thermostat"
            "cover" -> if (on) "mdi:window-shutter-open" else "mdi:window-shutter"
            "lock" -> if (on) "mdi:lock-open-variant" else "mdi:lock"
            "media_player" -> "mdi:cast"
            "camera" -> "mdi:video"
            "image" -> "mdi:image"
            "person" -> "mdi:account"
            "device_tracker" -> if (on) "mdi:home-account" else "mdi:account-arrow-right"
            "vacuum" -> "mdi:robot-vacuum"
            "weather" -> "mdi:weather-partly-cloudy"
            "sun" -> if (on) "mdi:white-balance-sunny" else "mdi:weather-night"
            "input_select", "select" -> "mdi:format-list-bulleted"
            "input_number", "number" -> "mdi:ray-vertex"
            "button", "input_button" -> "mdi:gesture-tap-button"
            "alarm_control_panel" -> if (on) "mdi:shield-lock" else "mdi:shield-off"
            "binary_sensor" -> when (dc) {
                "door" -> if (on) "mdi:door-open" else "mdi:door-closed"
                "garage_door" -> if (on) "mdi:garage-open" else "mdi:garage"
                "window" -> if (on) "mdi:window-open" else "mdi:window-closed"
                "motion", "occupancy", "presence" -> if (on) "mdi:motion-sensor" else "mdi:motion-sensor-off"
                "connectivity" -> if (on) "mdi:check-network-outline" else "mdi:close-network-outline"
                else -> if (on) "mdi:checkbox-marked-circle" else "mdi:radiobox-blank"
            }
            "sensor" -> when (dc) {
                "temperature" -> "mdi:thermometer"
                "humidity" -> "mdi:water-percent"
                "power" -> "mdi:flash"
                "energy" -> "mdi:lightning-bolt"
                "battery" -> "mdi:battery"
                "illuminance" -> "mdi:brightness-5"
                "timestamp" -> "mdi:clock"
                else -> "mdi:eye"
            }
            "todo" -> "mdi:clipboard-list"
            "update" -> "mdi:package-up"
            else -> "mdi:bookmark"
        }
    }

    fun weatherIcon(condition: String): String = when (condition) {
        "sunny" -> "mdi:weather-sunny"
        "clear-night" -> "mdi:weather-night"
        "partlycloudy" -> "mdi:weather-partly-cloudy"
        "cloudy" -> "mdi:weather-cloudy"
        "fog" -> "mdi:weather-fog"
        "hail" -> "mdi:weather-hail"
        "lightning" -> "mdi:weather-lightning"
        "lightning-rainy" -> "mdi:weather-lightning-rainy"
        "pouring" -> "mdi:weather-pouring"
        "rainy" -> "mdi:weather-rainy"
        "snowy" -> "mdi:weather-snowy"
        "snowy-rainy" -> "mdi:weather-snowy-rainy"
        "windy" -> "mdi:weather-windy"
        "windy-variant" -> "mdi:weather-windy-variant"
        else -> "mdi:weather-cloudy-alert"
    }
}

/** The visibility rules of cards, badges and sections, and the conditions of the conditional card. */
object LoveCond {
    /** All of [conds] hold (an empty list: always). */
    fun all(conds: JSONArray?, st: (String) -> St?): Boolean {
        if (conds == null) return true
        for (i in 0 until conds.length()) {
            val c = conds.optJSONObject(i) ?: continue
            if (!one(c, st)) return false
        }
        return true
    }

    fun one(c: JSONObject, st: (String) -> St?): Boolean {
        return when (c.optString("condition", if (c.has("entity")) "state" else "")) {
            "state" -> {
                val e = c.optString("entity", "")
                val s = st(e)
                val attr = c.optString("attribute", "")
                val value = if (attr.isNotEmpty()) s?.attrs?.opt(attr)?.toString() ?: "" else s?.state ?: "unavailable"
                when {
                    c.has("state") -> value in list(c.opt("state"), st)
                    c.has("state_not") -> value !in list(c.opt("state_not"), st)
                    else -> true
                }
            }
            "numeric_state" -> {
                val s = st(c.optString("entity", ""))
                val v = s?.state?.toDoubleOrNull() ?: return false
                val above = num(c.opt("above"), st)
                val below = num(c.opt("below"), st)
                (above == null || v > above) && (below == null || v < below)
            }
            "screen" -> screen(c.optString("media_query", ""))
            "and" -> all(c.optJSONArray("conditions"), st)
            "or" -> {
                val a = c.optJSONArray("conditions") ?: return true
                (0 until a.length()).any { i -> a.optJSONObject(i)?.let { one(it, st) } ?: false }
            }
            "not" -> {
                val a = c.optJSONArray("conditions") ?: return true
                !(0 until a.length()).any { i -> a.optJSONObject(i)?.let { one(it, st) } ?: false }
            }
            else -> true   // user, location: this is the household's TV
        }
    }

    /** A state to compare with may be an entity, whose state is meant then. */
    private fun list(v: Any?, st: (String) -> St?): List<String> {
        val raw = when (v) {
            is JSONArray -> (0 until v.length()).map { v.optString(it) }
            null -> emptyList()
            else -> listOf(v.toString())
        }
        return raw.map { s -> if (s.contains('.') && !s.contains(' ')) st(s)?.state ?: s else s }
    }

    private fun num(v: Any?, st: (String) -> St?): Double? {
        if (v == null || v == JSONObject.NULL) return null
        if (v is Number) return v.toDouble()
        val s = v.toString()
        return s.toDoubleOrNull() ?: st(s)?.state?.toDoubleOrNull()
    }

    /** The TV counts as a wide screen: 1920 px across, landscape. */
    private fun screen(q: String): Boolean {
        val w = 1920
        val parts = Regex("\\((min|max)-width:\\s*(\\d+)px\\)").findAll(q).toList()
        if (parts.isEmpty()) return !q.contains("portrait")
        return parts.all { m ->
            val px = m.groupValues[2].toInt()
            if (m.groupValues[1] == "min") w >= px else w <= px
        }
    }
}

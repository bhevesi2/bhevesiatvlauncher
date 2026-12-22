package hu.otthon.launcher.lovelace

import android.content.Context
import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import hu.otthon.launcher.base.CrashLog
import hu.otthon.launcher.ha.Ha
import hu.otthon.launcher.ha.HaSocket
import hu.otthon.launcher.ha.HaWs
import hu.otthon.launcher.core.Lang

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
    private val onLink: (Boolean) -> Unit,
    private val onRefused: (String) -> Unit = {}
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
    @Volatile private var entitySub = -1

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
        // one malformed id and Home Assistant refuses the whole list
        val l = list.filter { Lovelace.isEntity(it) }.distinct().sorted()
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

    /**
     * Sends [cmd] on the live link, [answer] hears what comes back. False when it did not go out
     * (no link, or it broke): then [answer] is not kept either, the caller asks another way.
     */
    private fun ask(cmd: JSONObject, answer: (Boolean, Any?, String?) -> Unit): Boolean {
        val s = socket ?: return false
        var sent = -1
        return try {
            s.command(cmd) { id -> sent = id; waiting[id] = answer }
            true
        } catch (e: Exception) {
            // already told that the link dropped: not asked a second time
            sent >= 0 && waiting.remove(sent) == null
        }
    }

    /** A one-off command; [cb] hears the result (or the error) on the main thread. */
    fun request(cmd: JSONObject, cb: (Any?, String?) -> Unit) {
        post {
            if (ask(JSONObject(cmd.toString())) { ok, r, err ->
                    main.post { try { cb(if (ok) r else null, if (ok) null else err ?: "failed") } catch (e: Throwable) { CrashLog.note(e) } }
                }) return@post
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
            if (ask(cmd) { ok, _, err -> main.post { done(if (ok) null else err ?: "failed") } }) return@post
            // no live link at the moment: the same over REST
            val body = JSONObject(data?.toString() ?: "{}")
            target?.let { t -> for (k in t.keys()) body.put(k, t.opt(k)) }
            val err = try { Ha.connect(base, token).call(domain, service, body); null } catch (e: Exception) { e.message ?: "failed" }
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
        // the states come at once, on the reading thread: the id must be known before they do
        s.command(JSONObject().put("type", "subscribe_entities").put("entity_ids", JSONArray(entities))) { entitySub = it }
    }

    private fun ensure(sub: Sub) {
        val s = socket ?: return
        if (sub.on === s) return
        if (!sub.active) return
        sub.on = s
        s.command(JSONObject(sub.cmd.toString())) { id ->
            sub.id = id
            byId[id] = sub
        }
    }

    private fun loop() {
        var wait = 1_000L
        while (running) {
            try {
                val s = HaSocket(base, token, 30_000)
                try {
                    // first: once the socket is seen, new subscriptions are written in here
                    byId.clear()
                    socket = s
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
                if (!ok && id == entitySub) {
                    // without this subscription no card has a value: never silently
                    val err = m.optJSONObject("error")?.optString("message") ?: "failed"
                    android.util.Log.w("OtthonLovelace", "states refused: $err")
                    main.post { if (running) onRefused(err) }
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

package hu.otthon.launcher.lovelace

import hu.otthon.launcher.core.Scan
import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import hu.otthon.launcher.base.Config
import hu.otthon.launcher.ha.HaSocket
import hu.otthon.launcher.ha.HaWs
import hu.otthon.launcher.base.Prefs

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
        hu.otthon.launcher.base.Keep.text(File(dir(ctx), "boards.json"), r.toString())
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
            hu.otthon.launcher.base.Keep.text(File(dir(ctx), "cfg_" + safeName(path) + ".json"), conf.toString())
            val meta = if (wantMeta) HaMeta.fetch(ctx, s, conf) else null
            return Pair(conf, meta)
        } finally {
            s.close()
        }
    }

    /**
     * Whether [id] is an entity id as Home Assistant takes it: no "_" at either end of the name,
     * no "__" anywhere. The start of a name in a template ('sensor.heating_') is not one.
     */
    fun isEntity(id: String): Boolean = ENTITY.matches(id) && !id.endsWith("_") && !id.contains("._") && !id.contains("__")

    /** Every entity id named anywhere in [node]: the ones to keep live. */
    fun entitiesIn(node: Any?, out: MutableSet<String> = LinkedHashSet()): MutableSet<String> {
        when (node) {
            is JSONObject -> for (k in node.keys()) {
                if (k == "card_mod" || k == "styles" || k == "style") continue
                entitiesIn(node.opt(k), out)
            }
            is JSONArray -> for (i in 0 until node.length()) entitiesIn(node.opt(i), out)
            is String -> {
                if (isEntity(node)) out.add(node)
                else if (node.contains("{{") || node.contains("{%")) {
                    // states('x.y'), is_state("x.y", ...) and the like inside templates
                    Scan.each(QUOTED, node) { m -> m.group(1)?.let { if (isEntity(it)) out.add(it) } }
                }
            }
        }
        return out
    }

    /**
     * A template's list as Home Assistant gave it: JSON, or (from older setups) a Python list
     * written out with single quotes. null when it is not a list.
     */
    fun listOf(text: String): JSONArray? {
        val t = text.trim()
        if (!t.startsWith("[")) return null
        try { return JSONArray(t) } catch (e: Exception) { }
        return try { JSONArray(pyToJson(t)) } catch (e: Exception) { null }
    }

    /** Python's literals ('x', True, False, None) as JSON's. */
    fun pyToJson(t: String): String {
        val out = StringBuilder()
        var i = 0
        while (i < t.length) {
            val ch = t[i]
            if (ch == '\'' || ch == '"') {
                // a quoted string: written again with double quotes
                val q = ch
                val sb = StringBuilder()
                i++
                while (i < t.length && t[i] != q) {
                    if (t[i] == '\\' && i + 1 < t.length) { sb.append(t[i + 1]); i += 2; continue }
                    sb.append(t[i]); i++
                }
                i++
                out.append(JSONObject.quote(sb.toString()))
                continue
            }
            when {
                t.startsWith("True", i) -> { out.append("true"); i += 4 }
                t.startsWith("False", i) -> { out.append("false"); i += 5 }
                t.startsWith("None", i) -> { out.append("null"); i += 4 }
                else -> { out.append(ch); i++ }
            }
        }
        return out.toString()
    }

    /**
     * The entities a custom card shows, as rows of an entities card: each entity found in it
     * (outside its actions), named as the card names it where it does ("name", "title",
     * "left_title"…). Pictures, cameras and zones are left out.
     */
    fun valueRows(c: JSONObject): JSONArray {
        val rows = LinkedHashMap<String, String?>()
        fun walk(node: Any?, name: String?) {
            when (node) {
                is JSONObject -> {
                    val own = node.optString("name", "").ifBlank { null } ?: node.optString("title", "").ifBlank { null }
                    for (k in node.keys()) {
                        if (k.endsWith("_action") || k == "actions" || k == "card_mod" || k == "styles" || k == "style") continue
                        val v = node.opt(k)
                        if (v is String && ENTITY.matches(v)) {
                            // "left_entity" is named by "left_title", "entity" and "entity_id" by the object's name
                            val label = if (k.endsWith("_entity")) node.optString(k.removeSuffix("_entity") + "_title", "").ifBlank { null } else own
                            if (v !in rows || rows[v] == null) rows[v] = label
                        } else walk(v, own)
                    }
                }
                is JSONArray -> for (i in 0 until node.length()) walk(node.opt(i), name)
            }
        }
        walk(c, null)
        val out = JSONArray()
        for ((id, label) in rows) {
            val domain = id.substringBefore('.')
            if (domain == "image" || domain == "camera" || domain == "zone") continue
            out.put(JSONObject().put("entity", id).apply { if (label != null) put("name", label) })
            if (out.length() >= 16) break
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

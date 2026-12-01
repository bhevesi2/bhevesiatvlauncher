package hu.otthon.launcher.lovelace

import android.content.Context
import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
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

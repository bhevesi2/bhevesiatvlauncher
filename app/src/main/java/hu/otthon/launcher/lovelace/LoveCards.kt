package hu.otthon.launcher.lovelace

import android.app.Activity
import android.graphics.Bitmap
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import hu.otthon.launcher.ui.C
import hu.otthon.launcher.ui.IconView
import hu.otthon.launcher.core.Lang
import hu.otthon.launcher.ui.Popup
import hu.otthon.launcher.ui.SwitchDot
import hu.otthon.launcher.ui.chip
import hu.otthon.launcher.ui.dp
import hu.otthon.launcher.ui.label
import hu.otthon.launcher.ui.rounded
import hu.otthon.launcher.ui.weatherIcon

/** What the cards need from the screen they are on. All on the main thread. */
interface LoveHost {
    val activity: Activity
    val meta: HaMeta?
    fun st(id: String): St?
    /** Calls [fn] now and whenever one of [ids] changes, while the page it belongs to is open. */
    fun bind(ids: Collection<String>, fn: () -> Unit)
    /** A live Home Assistant template; [cb] hears each result, or null when it failed. */
    fun template(t: String, vars: JSONObject?, cb: (String?) -> Unit)
    /** A tap action (toggle, perform-action, navigate, more-info …); [fallback] when none is set. */
    fun run(action: JSONObject?, entity: String?, fallback: String)
    fun toggle(id: String)
    fun call(service: String, data: JSONObject?, target: JSONObject?)
    fun moreInfo(id: String)
    fun image(path: String, maxW: Int, cb: (Bitmap?) -> Unit)
    fun history(id: String, hours: Int, cb: (List<Pair<Long, Float>>) -> Unit)
    fun subscribe(cmd: JSONObject, cb: (JSONObject) -> Unit)
    fun request(cmd: JSONObject, cb: (Any?, String?) -> Unit)
    fun every(ms: Long, fn: () -> Unit)
    /** A Bubble Card pop-up of the page, opened by navigating to its #hash. */
    fun popup(hash: String, cards: JSONArray, title: String?, icon: String?)
    /**
     * A part of a card that is built again and again (what auto-entities lists): [build] runs in
     * a scope of its own, and the returned function lets go of its live parts (bindings, templates).
     */
    fun part(build: () -> View?): Pair<View?, () -> Unit>
    /** More entities to keep live on this page (ones a template found, not named in the config). */
    fun watchMore(ids: Collection<String>)
}

/**
 * Builds the native views of Lovelace cards. What a TV cannot show (maps, iframes, the energy
 * panels, unknown custom cards) is left out; everything else follows its configuration: names,
 * icons, colours, features, visibility, actions.
 */
class LoveCards(private val h: LoveHost) {
    private val ctx: Activity get() = h.activity
    private fun dp(v: Float) = ctx.dp(v)
    private val radius get() = dp(LoveSize.RADIUS).toFloat()

    // ---------- sizes ----------

    fun size(c: JSONObject, cols: Int): IntArray = sizeOf(c, cols)

    companion object {
    /** Columns (of [cols]) and rows (0: as tall as it needs) of a card in a section's grid. */
    fun sizeOf(c: JSONObject, cols: Int): IntArray {
        val type = c.optString("type")
        var w = cols
        var r = 0
        when (type) {
            "tile" -> {
                w = 6
                val feats = c.optJSONArray("features")?.length() ?: 0
                r = 1 + (if (c.optBoolean("vertical")) 1 else 0) + (if (c.optString("features_position") == "inline") 0 else feats)
            }
            "button" -> { w = 3; r = 2 }
            "entity", "sensor" -> { w = 6; r = 2 }
            "gauge" -> { w = 6; r = 3 }
            "light" -> { w = 6; r = 3 }
            "custom:bubble-card" -> when (c.optString("card_type")) {
                "button" -> { w = 6; r = 1 }
                else -> { w = cols; r = 0 }
            }
            "conditional" -> c.optJSONObject("card")?.let { return sizeOf(it, cols) }
            else -> if (type.startsWith("custom:mushroom-") && type != "custom:mushroom-chips-card" && type != "custom:mushroom-title-card") {
                w = 6
                r = if (type == "custom:mushroom-template-card" || c.optString("layout") == "vertical") 0 else 1
            }
        }
        val g = c.optJSONObject("grid_options")
        if (g != null) {
            g.opt("columns")?.let { v -> w = if (v == "full") cols else (v as? Number)?.toInt() ?: v.toString().toIntOrNull() ?: w }
            g.opt("rows")?.let { v -> r = if (v == "auto") 0 else (v as? Number)?.toInt() ?: v.toString().toIntOrNull() ?: r }
        } else c.optJSONObject("layout_options")?.let { l ->
            // the older grid had 4 columns
            l.opt("grid_columns")?.let { v -> w = if (v == "full") cols else ((v as? Number)?.toInt() ?: v.toString().toIntOrNull() ?: 4) * 3 }
            l.opt("grid_rows")?.let { v -> r = if (v == "auto") 0 else (v as? Number)?.toInt() ?: v.toString().toIntOrNull() ?: r }
        }
        return intArrayOf(w.coerceIn(1, cols), r.coerceIn(0, 12))
    }
    }

    // ---------- the cards ----------

    /** The view of one card, or null when it is not drawn on the TV. */
    fun build(c: JSONObject): View? {
        val v = try { make(c) } catch (e: Exception) {
            android.util.Log.w("OtthonLovelace", "card ${c.optString("type")}: ${e.message}")
            null
        } ?: return null
        visibility(c.optJSONArray("visibility"), v)
        return v
    }

    /** Shows [v] only while [conds] hold. */
    fun visibility(conds: JSONArray?, v: View) {
        if (conds == null || conds.length() == 0) return
        h.bind(Lovelace.entitiesIn(conds)) {
            val show = LoveCond.all(conds) { h.st(it) }
            val vis = if (show) View.VISIBLE else View.GONE
            if (v.visibility != vis) v.visibility = vis
        }
    }

    private fun make(c: JSONObject): View? {
        val type = c.optString("type")
        return when (type) {
            "tile" -> tile(c)
            "button" -> button(c)
            "heading" -> heading(c)
            "markdown" -> markdown(c)
            "entities" -> entities(c)
            "glance" -> glance(c)
            "entity" -> entityCard(c, spark = false)
            "sensor" -> entityCard(c, spark = true)
            "gauge" -> gauge(c)
            "light" -> tile(JSONObject(c.toString()).put("features", JSONArray().put(JSONObject().put("type", "light-brightness"))))
            "thermostat" -> thermostat(c)
            "humidifier" -> tile(JSONObject(c.toString()).put("features", JSONArray().put(JSONObject().put("type", "target-humidity"))))
            "media-control" -> media(c)
            "picture-entity", "picture-glance", "picture" -> picture(c)
            "weather-forecast" -> weather(c)
            "todo-list", "shopping-list" -> todo(c)
            "history-graph", "statistics-graph", "custom:mini-graph-card" -> graph(c)
            "alarm-panel" -> tile(JSONObject(c.toString()).put("features", JSONArray().put(JSONObject().put("type", "alarm-modes"))))
            "vertical-stack" -> stack(c, vertical = true)
            "horizontal-stack" -> stack(c, vertical = false)
            "grid" -> grid(c)
            "conditional" -> conditional(c)
            "custom:mushroom-template-card" -> mushroomTemplate(c)
            "custom:mushroom-chips-card" -> chips(c)
            "custom:mushroom-title-card" -> mushroomTitle(c)
            "custom:bubble-card" -> bubble(c)
            "custom:vertical-stack-in-card", "custom:stack-in-card" -> stack(c, vertical = c.optString("mode") != "horizontal")
            "custom:advanced-camera-card", "custom:frigate-card", "custom:webrtc-camera" -> {
                val cam = c.optJSONArray("cameras")?.optJSONObject(0)?.optString("camera_entity")?.ifBlank { null } ?: c.optString("entity")
                if (cam.isBlank()) null else picture(JSONObject().put("type", "picture-entity").put("entity", cam).put("show_name", false))
            }
            "custom:weather-forecast-card", "custom:clock-weather-card" -> weather(JSONObject(c.toString()).put("type", "weather-forecast"))
            "custom:auto-entities" -> autoEntities(c)
            else -> if (type.startsWith("custom:mushroom-")) mushroomEntity(c) else valuesOf(c)
        }
    }

    // ---------- auto-entities ----------

    /**
     * auto-entities: the card it wraps ("card"), with the list its filter gives put under
     * "card_param" (entities by default). The filter's template is rendered live by Home Assistant;
     * the fixed "entities" come first, entity ids become rows, whole objects (chips, cards) stay as
     * they are. Built again whenever the list changes; empty and show_empty false: nothing shown.
     */
    private fun autoEntities(c: JSONObject): View? {
        val inner = c.optJSONObject("card") ?: JSONObject().put("type", "entities")
        val param = c.optString("card_param", "entities").ifBlank { "entities" }
        val fixed = c.optJSONArray("entities") ?: JSONArray()
        val filter = c.optJSONObject("filter")
        val template = filter?.optString("template", "")?.ifBlank { null }
        val box = FrameLayout(ctx)
        var shown: String? = null
        var release: (() -> Unit)? = null
        fun show(list: JSONArray) {
            val key = list.toString()
            if (key == shown) return
            shown = key
            release?.invoke()
            release = null
            box.removeAllViews()
            val items = JSONArray()
            for (i in 0 until list.length()) {
                when (val x = list.opt(i)) {
                    is String -> if (x.isNotBlank()) items.put(
                        if (param == "chips") JSONObject().put("type", "entity").put("entity", x)
                        else if (param == "cards") JSONObject().put("type", "tile").put("entity", x)
                        else JSONObject().put("entity", x))
                    is JSONObject -> items.put(x)
                }
            }
            if (items.length() == 0 && !c.optBoolean("show_empty", true)) { box.visibility = View.GONE; return }
            box.visibility = View.VISIBLE
            // the template's entities are kept live too (they need not be named in the config)
            h.watchMore(Lovelace.entitiesIn(items))
            val card = JSONObject(inner.toString()).put(param, items)
            val (v, free) = h.part { build(card) }
            release = free
            if (v != null) box.addView(v, FrameLayout.LayoutParams(-1, -2))
        }
        if (template == null) { show(fixed); return box }
        show(fixed)
        h.template(template, null) { r ->
            if (r == null) return@template
            val list = Lovelace.listOf(r) ?: return@template
            val all = JSONArray()
            for (i in 0 until fixed.length()) all.put(fixed.opt(i))
            for (i in 0 until list.length()) all.put(list.opt(i))
            show(all)
        }
        return box
    }

    // ---------- cards the TV has no drawing of ----------

    /**
     * A custom card the TV cannot draw (a vehicle card, a Sankey chart, a map…): rather than
     * leaving it out, the values of the entities it shows, as an entities card under its title,
     * with the picture of an image entity on top when it has one. Nothing when it names none.
     */
    private fun valuesOf(c: JSONObject): View? {
        val rows = Lovelace.valueRows(c)
        if (rows.length() == 0) return null
        val pic = Lovelace.entitiesIn(c).firstOrNull { it.startsWith("image.") }
        val title = c.optString("title", "").ifBlank { c.optString("name", "") }
        val list = JSONObject().put("type", "entities").put("entities", rows)
        if (title.isNotBlank()) list.put("title", title)
        if (pic == null) return entities(list)
        return stack(JSONObject().put("cards", JSONArray()
            .put(JSONObject().put("type", "picture-entity").put("entity", pic).put("show_name", false).put("show_state", false))
            .put(list)), vertical = true)
    }

    // ---------- shared parts ----------

    fun friendly(id: String): String =
        h.st(id)?.attrs?.optString("friendly_name", "")?.ifBlank { null } ?: id.substringAfter('.').replace('_', ' ').replaceFirstChar { it.uppercase() }

    private fun nameOf(c: JSONObject, id: String): String {
        val n = c.opt("name")
        return if (n is String && n.isNotBlank()) n else friendly(id)
    }

    fun iconOf(id: String, st: St?, custom: String?): String {
        if (!custom.isNullOrBlank() && !custom.contains("{")) return custom
        st?.attrs?.optString("icon", "")?.ifBlank { null }?.let { return it }
        h.meta?.regIcon(id)?.let { return it }
        h.meta?.icon(id, st?.state ?: "", st?.attrs?.optString("device_class", "") ?: "")?.let { return it }
        return LoveFmt.fallbackIcon(id, st)
    }

    private val ONOFF = setOf("light", "switch", "input_boolean", "fan", "automation", "siren", "humidifier", "group", "remote",
        "binary_sensor", "script", "cover", "valve", "lock", "media_player", "climate", "water_heater", "vacuum", "lawn_mower",
        "person", "device_tracker", "alarm_control_panel", "update", "sun", "timer", "schedule")

    fun activeOf(id: String, st: St?): Boolean =
        if (id.substringBefore('.') in ONOFF) LoveFmt.isOn(id, st) else st != null && !st.dead

    private fun colorOf(cfg: String?, id: String, st: St?): Int =
        if (cfg.isNullOrBlank() || cfg == "state" || cfg.contains("{")) LoveFmt.active(id, st) else LoveFmt.color(cfg) ?: LoveFmt.active(id, st)

    private fun tapDefault(id: String): String {
        val d = id.substringBefore('.')
        return if (id.isNotEmpty() && (d in LoveFmt.TOGGLES || d == "scene" || d == "button" || d == "input_button")) "toggle" else "more-info"
    }

    /** OK runs the tap action (on the TV, where an icon cannot be tapped apart, a toggle is what OK does); Hold, the hold action. */
    private fun actions(box: FocusBox, c: JSONObject, id: String, tapFallback: String = tapDefault(id)) {
        val tap = c.optJSONObject("tap_action")
        val icon = c.optJSONObject("icon_tap_action")
        val hold = c.optJSONObject("hold_action")
        val ok: JSONObject? = when {
            tap != null && tap.optString("action") != "more-info" -> tap
            icon != null && icon.optString("action") != "none" -> icon
            else -> tap
        }
        val okFallback = if (tap == null && icon == null) tapFallback else "more-info"
        val holdUsed = hold != null && hold.optString("action") != "none"
        box.clickable({ h.run(ok, id.ifEmpty { null }, okFallback) }, {
            if (holdUsed) h.run(hold, id.ifEmpty { null }, "more-info")
            else if (id.isNotEmpty()) h.moreInfo(id)
        })
        if (ok?.optString("action") == "none" && !holdUsed && id.isEmpty()) {
            box.isFocusable = false
            box.isClickable = false
        }
    }

    private fun text(sp: Float, color: Int = C.TEXT, bold: Boolean = false, lines: Int = 1): TextView =
        ctx.label("", sp, color, bold = bold).apply {
            // Home Assistant's own dashboards keep its density: their cards are made for this size
            textSize = sp
            maxLines = lines
            ellipsize = TextUtils.TruncateAt.END
        }

    /** A config value that may be a template: [cb] hears the text, at once or when rendered. */
    private fun live(value: String?, vars: JSONObject?, cb: (String) -> Unit) {
        if (value == null) return
        if (value.contains("{{") || value.contains("{%")) h.template(value, vars) { cb(it ?: "") } else cb(value)
    }

    private fun vars(c: JSONObject, id: String): JSONObject {
        val v = JSONObject().put("config", c)
        if (id.isNotEmpty()) v.put("entity", id)
        return v
    }

    // ---------- tile ----------

    private class Feat(val view: View, val interactive: Boolean, val update: (St?) -> Unit)

    private fun tile(c: JSONObject): View {
        val id = c.optString("entity")
        val vertical = c.optBoolean("vertical", false)
        val inline = c.optString("features_position") == "inline"
        val feats = ArrayList<Feat>()
        c.optJSONArray("features")?.let { a -> for (i in 0 until a.length()) a.optJSONObject(i)?.let { f -> feature(f, id, c.optString("color"))?.let { feats.add(it) } } }
        val interactive = feats.any { it.interactive }

        val card = LinearLayout(ctx).apply { orientation = if (inline) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL }
        val target: FocusBox
        if (interactive) {
            card.background = rounded(LoveSize.GLASS, radius)
            card.setPadding(dp(4f), dp(4f), dp(4f), dp(4f))
            target = FocusBox(ctx, radius - dp(3f), 0)
            card.addView(target, LinearLayout.LayoutParams(if (inline) 0 else -1, if (inline) -1 else -2, if (inline) 1f else 0f))
        } else {
            target = FocusBox(ctx, radius, LoveSize.GLASS)
            target.orientation = if (inline) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        }
        val head = LinearLayout(ctx).apply {
            orientation = if (vertical) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
            gravity = if (vertical) Gravity.CENTER else Gravity.CENTER_VERTICAL
            setPadding(dp(8f), dp(6f), dp(8f), dp(6f))
        }
        val bubble = IconBubble(ctx, if (vertical) 34f else 30f)
        head.addView(bubble, LinearLayout.LayoutParams(dp(if (vertical) 34f else 30f), dp(if (vertical) 34f else 30f)))
        val texts = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = if (vertical) Gravity.CENTER_HORIZONTAL else Gravity.CENTER_VERTICAL
        }
        val nameV = target.ink(text(11.5f, bold = true), 1)
        val stateV = target.ink(text(10f, C.TEXT3), 2)
        if (vertical) {
            nameV.gravity = Gravity.CENTER
            stateV.gravity = Gravity.CENTER
        }
        texts.addView(nameV)
        if (!c.optBoolean("hide_state", false)) texts.addView(stateV, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(2f) })
        if (vertical) head.addView(texts, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4f) })
        else head.addView(texts, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(9f) })
        target.addView(head, LinearLayout.LayoutParams(if (inline && !interactive) 0 else -1, -2, if (inline && !interactive) 1f else 0f))
        val featBox = if (inline) LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        else LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        for (f in feats) {
            val lp = if (inline) LinearLayout.LayoutParams(0, dp(30f), 1f).apply { leftMargin = dp(4f) }
            else LinearLayout.LayoutParams(-1, dp(32f)).apply { topMargin = dp(3f); leftMargin = dp(4f); rightMargin = dp(4f) }
            featBox.addView(f.view, lp)
        }
        if (feats.isNotEmpty()) {
            val parent: LinearLayout = if (interactive) card else target
            parent.addView(featBox, if (inline) LinearLayout.LayoutParams(0, -1, 1f) else LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(4f) })
        }
        actions(target, c, id)
        val content = c.opt("state_content")
        val ids = if (id.isNotEmpty()) listOf(id) else emptyList()
        h.bind(ids) {
            val st = h.st(id)
            val active = activeOf(id, st)
            val col = colorOf(c.optString("color"), id, st)
            nameV.text = nameOf(c, id)
            bubble.set(iconOf(id, st, c.optString("icon")), col, active && c.optBoolean("show_entity_picture").not())
            target.keep(bubble.icon, active)
            stateV.text = tileState(id, st, content)
            for (f in feats) f.update(st)
        }
        live(c.optString("color").takeIf { it.contains("{") }, vars(c, id)) { r ->
            val col = LoveFmt.color(r) ?: return@live
            val st = h.st(id)
            bubble.set(iconOf(id, st, c.optString("icon")), col, activeOf(id, st))
        }
        live(c.optString("icon").takeIf { it.contains("{") }, vars(c, id)) { r ->
            val st = h.st(id)
            bubble.set(r.trim().ifBlank { iconOf(id, st, null) }, colorOf(null, id, st), activeOf(id, st))
        }
        return if (interactive) card else target
    }

    private fun tileState(id: String, st: St?, content: Any?): String {
        if (st == null) return "–"
        val parts: List<String> = when (content) {
            is String -> listOf(content)
            is JSONArray -> (0 until content.length()).map { content.optString(it) }
            else -> emptyList()
        }
        if (parts.isNotEmpty()) return parts.map { LoveFmt.attribute(id, st, it, h.meta) }.filter { it.isNotBlank() }.joinToString("  ·  ")
        val d = id.substringBefore('.')
        val s = LoveFmt.state(id, st, h.meta)
        return when {
            d == "light" && st.state == "on" && st.attrs.has("brightness") && !st.attrs.isNull("brightness") ->
                "${Math.round(st.attrs.optDouble("brightness") / 2.55)}%"
            d == "climate" -> {
                val cur = st.attrs.optDouble("current_temperature", Double.NaN)
                val action = st.attrs.optString("hvac_action", "")
                val head = if (action.isNotEmpty() && st.state != "off") h.meta?.attributeWord(id, "hvac_action", action) ?: s else s
                if (cur.isNaN()) head else head + "  ·  " + LoveFmt.number(cur.toString(), 1, h.meta?.tempUnit ?: "°C")
            }
            d == "cover" && st.attrs.has("current_position") && st.state == "open" -> s + "  ·  " + st.attrs.optInt("current_position") + "%"
            d == "media_player" && st.state == "playing" -> st.attrs.optString("media_title", "").ifBlank { s }
            else -> s
        }
    }

    // ---------- features ----------

    private fun feature(f: JSONObject, id: String, colorCfg: String): Feat? {
        val type = f.optString("type")
        val color = { st: St? -> colorOf(colorCfg, id, st) }
        fun slider(step: Float, fmt: (Float) -> String, read: (St) -> Float?, onSet: (Float) -> Unit, range: ((St) -> Pair<Float, Float>)? = null): Feat {
            val s = LoveSlider(ctx, color(h.st(id)), step, fmt, onSet)
            return Feat(s, true) { st ->
                if (st == null) { s.dead = true; return@Feat }
                range?.invoke(st)?.let { (lo, hi) -> s.min = lo; s.max = hi }
                val v = read(st)
                s.dead = st.dead
                s.tint(color(st))
                s.show(v ?: s.min)
            }
        }
        return when (type) {
            "light-brightness" -> slider(10f, { if (it <= 0f) Lang.tr("Off") else "${it.toInt()}%" },
                { st -> if (st.state == "on") (st.attrs.optDouble("brightness", 255.0) / 2.55).toFloat() else 0f },
                { v -> if (v <= 0f) h.call("light.turn_off", null, target(id)) else h.call("light.turn_on", JSONObject().put("brightness_pct", v.toInt()), target(id)) })
            "light-color-temp" -> slider(100f, { "${it.toInt()} K" },
                { st -> st.attrs.optDouble("color_temp_kelvin", Double.NaN).toFloat().takeIf { !it.isNaN() } },
                { v -> h.call("light.turn_on", JSONObject().put("color_temp_kelvin", v.toInt()), target(id)) },
                { st -> Pair(st.attrs.optDouble("min_color_temp_kelvin", 2000.0).toFloat(), st.attrs.optDouble("max_color_temp_kelvin", 6500.0).toFloat()) })
            "cover-position" -> slider(10f, { "${it.toInt()}%" }, { st -> st.attrs.optDouble("current_position", Double.NaN).toFloat().takeIf { !it.isNaN() } },
                { v -> h.call("cover.set_cover_position", JSONObject().put("position", v.toInt()), target(id)) })
            "cover-tilt-position" -> slider(10f, { "${it.toInt()}%" }, { st -> st.attrs.optDouble("current_tilt_position", Double.NaN).toFloat().takeIf { !it.isNaN() } },
                { v -> h.call("cover.set_cover_tilt_position", JSONObject().put("tilt_position", v.toInt()), target(id)) })
            "fan-speed" -> slider(10f, { if (it <= 0f) Lang.tr("Off") else "${it.toInt()}%" },
                { st -> if (st.state == "on") st.attrs.optDouble("percentage", 0.0).toFloat() else 0f },
                { v -> h.call("fan.set_percentage", JSONObject().put("percentage", v.toInt()), target(id)) })
            "media-player-volume-slider" -> slider(5f, { "${it.toInt()}%" }, { st -> (st.attrs.optDouble("volume_level", 0.0) * 100).toFloat() },
                { v -> h.call("media_player.volume_set", JSONObject().put("volume_level", v / 100.0), target(id)) })
            "target-humidity" -> slider(5f, { "${it.toInt()}%" }, { st -> st.attrs.optDouble("humidity", Double.NaN).toFloat().takeIf { !it.isNaN() } },
                { v -> h.call("humidifier.set_humidity", JSONObject().put("humidity", v.toInt()), target(id)) },
                { st -> Pair(st.attrs.optDouble("min_humidity", 0.0).toFloat(), st.attrs.optDouble("max_humidity", 100.0).toFloat()) })
            "numeric-input" -> {
                val d = id.substringBefore('.')
                val st0 = h.st(id)
                val step = st0?.attrs?.optDouble("step", 1.0)?.toFloat() ?: 1f
                val unit = st0?.attrs?.optString("unit_of_measurement", "") ?: ""
                if (f.optString("style") == "buttons") plusMinus(id, { st -> st.state.toDoubleOrNull() }, { step.toDouble() }, unit) { v ->
                    h.call("$d.set_value", JSONObject().put("value", v), target(id))
                } else slider(step, { LoveFmt.number(it.toString(), if (step < 1f) 1 else 0, unit) }, { st -> st.state.toFloatOrNull() },
                    { v -> h.call("$d.set_value", JSONObject().put("value", v.toDouble()), target(id)) },
                    { st -> Pair(st.attrs.optDouble("min", 0.0).toFloat(), st.attrs.optDouble("max", 100.0).toFloat()) })
            }
            "target-temperature" -> plusMinus(id, { st -> st.attrs.optDouble("temperature", Double.NaN).takeIf { !it.isNaN() } },
                { st -> st?.attrs?.optDouble("target_temp_step", Double.NaN)?.takeIf { !it.isNaN() } ?: 0.5 }, h.meta?.tempUnit ?: "°C") { v ->
                h.call("climate.set_temperature", JSONObject().put("temperature", v), target(id))
            }
            "toggle" -> buttons(id, listOf(Btn("mdi:power", null, { st -> LoveFmt.isOn(id, st) }) { h.toggle(id) }))
            "cover-open-close" -> buttons(id, listOf(
                Btn("mdi:arrow-up", null) { h.call("cover.open_cover", null, target(id)) },
                Btn("mdi:stop", null) { h.call("cover.stop_cover", null, target(id)) },
                Btn("mdi:arrow-down", null) { h.call("cover.close_cover", null, target(id)) }))
            "lock-commands" -> buttons(id, listOf(
                Btn("mdi:lock", "Lock", { st -> st?.state == "locked" }) { h.call("lock.lock", null, target(id)) },
                Btn("mdi:lock-open-variant", "Unlock", { st -> st?.state == "unlocked" }) { h.call("lock.unlock", null, target(id)) }))
            "vacuum-commands" -> {
                val cmds = f.optJSONArray("commands")?.let { a -> (0 until a.length()).map { a.optString(it) } } ?: listOf("start_pause", "return_home")
                buttons(id, cmds.mapNotNull { cmd ->
                    when (cmd) {
                        "start_pause" -> Btn("mdi:play-pause", null) { h.call(if (h.st(id)?.state == "cleaning") "vacuum.pause" else "vacuum.start", null, target(id)) }
                        "stop" -> Btn("mdi:stop", null) { h.call("vacuum.stop", null, target(id)) }
                        "clean_spot" -> Btn("mdi:target-variant", null) { h.call("vacuum.clean_spot", null, target(id)) }
                        "locate" -> Btn("mdi:map-marker", null) { h.call("vacuum.locate", null, target(id)) }
                        "return_home" -> Btn("mdi:home-map-marker", null) { h.call("vacuum.return_to_base", null, target(id)) }
                        else -> null
                    }
                })
            }
            "lawn-mower-commands" -> buttons(id, listOf(
                Btn("mdi:play", null) { h.call("lawn_mower.start_mowing", null, target(id)) },
                Btn("mdi:pause", null) { h.call("lawn_mower.pause", null, target(id)) },
                Btn("mdi:home-import-outline", null) { h.call("lawn_mower.dock", null, target(id)) }))
            "media-player-playback" -> buttons(id, listOf(
                Btn("mdi:skip-previous", null) { h.call("media_player.media_previous_track", null, target(id)) },
                Btn("mdi:play-pause", null, { st -> st?.state == "playing" }) { h.call("media_player.media_play_pause", null, target(id)) },
                Btn("mdi:skip-next", null) { h.call("media_player.media_next_track", null, target(id)) }))
            "media-player-volume-buttons" -> buttons(id, listOf(
                Btn("mdi:volume-minus", null) { h.call("media_player.volume_down", null, target(id)) },
                Btn("mdi:volume-plus", null) { h.call("media_player.volume_up", null, target(id)) }))
            "climate-hvac-modes" -> {
                val modes = f.optJSONArray("hvac_modes")?.let { a -> (0 until a.length()).map { a.optString(it) } }
                    ?: h.st(id)?.attrs?.optJSONArray("hvac_modes")?.let { a -> (0 until a.length()).map { a.optString(it) } } ?: emptyList()
                buttons(id, modes.map { m ->
                    Btn(hvacIcon(m), null, { st -> st?.state == m }) { h.call("climate.set_hvac_mode", JSONObject().put("hvac_mode", m), target(id)) }
                })
            }
            "climate-preset-modes" -> chooser(id, "preset_mode", "preset_modes", "climate.set_preset_mode", "preset_mode")
            "climate-fan-modes" -> chooser(id, "fan_mode", "fan_modes", "climate.set_fan_mode", "fan_mode")
            "climate-swing-modes" -> chooser(id, "swing_mode", "swing_modes", "climate.set_swing_mode", "swing_mode")
            "fan-preset-modes" -> chooser(id, "preset_mode", "preset_modes", "fan.set_preset_mode", "preset_mode")
            "water-heater-operation-modes" -> chooser(id, "operation_mode", "operation_list", "water_heater.set_operation_mode", "operation_mode")
            "select-options" -> chooser(id, null, "options", id.substringBefore('.') + ".select_option", "option")
            "alarm-modes" -> {
                val modes = f.optJSONArray("modes")?.let { a -> (0 until a.length()).map { a.optString(it) } } ?: listOf("armed_home", "armed_away", "disarmed")
                buttons(id, modes.map { m ->
                    val icon = when (m) {
                        "armed_home" -> "mdi:shield-home"
                        "armed_away" -> "mdi:shield-lock"
                        "armed_night" -> "mdi:shield-moon"
                        "armed_vacation" -> "mdi:shield-airplane"
                        "armed_custom_bypass" -> "mdi:security"
                        else -> "mdi:shield-off"
                    }
                    Btn(icon, null, { st -> st?.state == m }) {
                        val svc = if (m == "disarmed") "alarm_disarm" else "alarm_" + m.replace("armed_", "arm_")
                        h.call("alarm_control_panel.$svc", null, target(id))
                    }
                })
            }
            "trend-graph" -> {
                val spark = Sparkline(ctx)
                val hours = f.optInt("hours_to_show", 24)
                var last = 0L
                Feat(spark, false) { st ->
                    spark.color = color(st)
                    val now = System.currentTimeMillis()
                    if (now - last > 5 * 60_000L) {
                        last = now
                        h.history(id, hours) { pts -> spark.set(pts, System.currentTimeMillis() - hours * 3600_000L, System.currentTimeMillis()) }
                    }
                }
            }
            "bar-gauge" -> {
                val bar = LevelView(ctx, arc = false)
                val holder = FrameLayout(ctx)
                holder.addView(bar, FrameLayout.LayoutParams(-1, dp(8f), Gravity.CENTER_VERTICAL))
                val lo = f.optDouble("min", 0.0)
                val hi = f.optDouble("max", 100.0)
                Feat(holder, false) { st ->
                    val v = st?.state?.toDoubleOrNull() ?: lo
                    bar.color = color(st)
                    bar.fraction = ((v - lo) / (hi - lo).coerceAtLeast(1e-9)).toFloat()
                }
            }
            else -> null
        }
    }

    private fun target(id: String) = JSONObject().put("entity_id", id)

    private fun hvacIcon(m: String) = when (m) {
        "off" -> "mdi:power"
        "heat" -> "mdi:fire"
        "cool" -> "mdi:snowflake"
        "heat_cool" -> "mdi:sun-snowflake-variant"
        "auto" -> "mdi:thermostat-auto"
        "dry" -> "mdi:water-percent"
        "fan_only" -> "mdi:fan"
        else -> "mdi:thermostat"
    }

    private class Btn(val icon: String, val label: String?, val selected: ((St?) -> Boolean)? = null, val press: () -> Unit)

    /** A row of small buttons; the one that matches the state is lit. */
    private fun buttons(id: String, list: List<Btn>): Feat? {
        if (list.isEmpty()) return null
        val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        val boxes = ArrayList<Pair<FocusBox, IconView>>()
        list.forEachIndexed { i, b ->
            val box = FocusBox(ctx, dp(8f).toFloat(), 0x14FFFFFF)
            box.gravity = Gravity.CENTER
            box.orientation = LinearLayout.HORIZONTAL
            val ic = box.ink(IconView(ctx, 15f), 1)
            box.addView(ic)
            if (b.label != null && list.size <= 2) box.addView(box.ink(ctx.label(b.label, 10f, C.TEXT), 1), LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(5f) })
            ic.icon = b.icon
            box.clickable(b.press, null)
            boxes.add(Pair(box, ic))
            row.addView(box, LinearLayout.LayoutParams(0, -1, 1f).apply { if (i > 0) leftMargin = dp(4f) })
        }
        return Feat(row, true) { st ->
            list.forEachIndexed { i, b ->
                val (box, ic) = boxes[i]
                val on = b.selected?.invoke(st) == true
                if (!box.isFocused) box.background = rounded(if (on) (LoveFmt.active(id, st) and 0x00FFFFFF) or 0x55000000 else 0x14FFFFFF, dp(8f).toFloat())
                ic.setTextColor(if (box.isFocused) C.DARK else C.TEXT)
            }
        }
    }

    /** −, the value, +: each press moves it one step; it is sent a moment after the last one. */
    private fun plusMinus(id: String, read: (St) -> Double?, step: (St?) -> Double, unit: String, set: (Double) -> Unit): Feat {
        val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val value = ctx.label("–", 12f, C.TEXT, bold = true).apply { gravity = Gravity.CENTER }
        var pending: Double? = null
        var touched = 0L
        val send = Runnable { pending?.let(set) }
        fun press(dir: Int) {
            val st = h.st(id) ?: return
            val base = pending ?: read(st) ?: return
            val s = step(st)
            val lo = st.attrs.optDouble("min_temp", st.attrs.optDouble("min", -1e9))
            val hi = st.attrs.optDouble("max_temp", st.attrs.optDouble("max", 1e9))
            val next = (Math.round((base + dir * s) / s) * s).coerceIn(lo, hi)
            pending = next
            touched = System.currentTimeMillis()
            value.text = LoveFmt.number(next.toString(), if (s < 1) 1 else 0, unit)
            row.removeCallbacks(send)
            row.postDelayed(send, 700)
        }
        for ((i, icon) in listOf("mdi:minus", "mdi:plus").withIndex()) {
            val box = FocusBox(ctx, dp(8f).toFloat(), 0x14FFFFFF)
            box.gravity = Gravity.CENTER
            val ic = box.ink(IconView(ctx, 15f), 1)
            ic.icon = icon
            box.addView(ic)
            box.clickable({ press(if (i == 0) -1 else 1) }, null)
            if (i == 1) row.addView(value, LinearLayout.LayoutParams(0, -2, 1.2f))
            row.addView(box, LinearLayout.LayoutParams(0, -1, 1f))
        }
        return Feat(row, true) { st ->
            if (System.currentTimeMillis() - touched < 3000) return@Feat
            pending = null
            val v = st?.let(read)
            val s = step(st)
            value.text = if (v == null) "–" else LoveFmt.number(v.toString(), if (s < 1) 1 else 0, unit)
        }
    }

    /** The current choice; OK opens the list of the others. */
    private fun chooser(id: String, attr: String?, listAttr: String, service: String, field: String): Feat {
        val box = FocusBox(ctx, dp(8f).toFloat(), 0x14FFFFFF)
        box.orientation = LinearLayout.HORIZONTAL
        box.gravity = Gravity.CENTER_VERTICAL
        box.setPadding(dp(10f), 0, dp(8f), 0)
        val value = box.ink(text(10.5f, bold = true), 1)
        val arrow = box.ink(IconView(ctx, 14f), 2)
        arrow.icon = "mdi:menu-down"
        box.addView(value, LinearLayout.LayoutParams(0, -2, 1f))
        box.addView(arrow)
        fun word(st: St?, v: String) = if (attr == null) v else h.meta?.attributeWord(id, attr, v) ?: v.replace('_', ' ').replaceFirstChar { it.uppercase() }
        box.clickable({
            val st = h.st(id) ?: return@clickable
            val opts = st.attrs.optJSONArray(listAttr) ?: return@clickable
            val list = (0 until opts.length()).map { opts.optString(it) }
            val cur = if (attr == null) st.state else st.attrs.optString(attr)
            Popup.menu(ctx, friendly(id), list.map { word(st, it) }, list.indexOf(cur)) { i ->
                h.call(service, JSONObject().put(field, list[i]), target(id))
            }
        }, null)
        return Feat(box, true) { st ->
            val cur = if (st == null) "" else if (attr == null) st.state else st.attrs.optString(attr, "")
            value.text = if (cur.isEmpty()) "–" else word(st, cur)
        }
    }

    // ---------- button, entity, gauge ----------

    private fun button(c: JSONObject): View {
        val id = c.optString("entity")
        val box = FocusBox(ctx, radius, LoveSize.GLASS)
        box.orientation = LinearLayout.VERTICAL
        box.gravity = Gravity.CENTER
        box.setPadding(dp(6f), dp(6f), dp(6f), dp(6f))
        val h0 = c.optString("icon_height").removeSuffix("px").toFloatOrNull()
        val icon = box.ink(IconView(ctx, if (h0 != null) (h0 * 0.55f).coerceIn(16f, 34f) else 24f), 1)
        val name = box.ink(text(11f, bold = true), 1).apply { gravity = Gravity.CENTER }
        val state = box.ink(text(10f, C.TEXT3), 2).apply { gravity = Gravity.CENTER }
        if (c.optBoolean("show_icon", true)) box.addView(icon)
        if (c.optBoolean("show_name", true)) box.addView(name, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(4f) })
        if (c.optBoolean("show_state", false)) box.addView(state, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(1f) })
        actions(box, c, id)
        val stateColor = c.optBoolean("state_color", id.substringBefore('.') in LoveFmt.TOGGLES || id.startsWith("light."))
        h.bind(if (id.isEmpty()) emptyList() else listOf(id)) {
            val st = h.st(id)
            name.text = if (id.isEmpty()) c.optString("name") else nameOf(c, id)
            icon.icon = if (id.isEmpty()) c.optString("icon").ifBlank { "mdi:gesture-tap-button" } else iconOf(id, st, c.optString("icon"))
            val on = id.isNotEmpty() && stateColor && activeOf(id, st)
            icon.setTextColor(if (on) LoveFmt.active(id, st) else C.TEXT)
            box.keep(icon, on)
            state.text = if (id.isEmpty()) "" else LoveFmt.state(id, st, h.meta)
        }
        return box
    }

    private fun entityCard(c: JSONObject, spark: Boolean): View {
        val id = c.optString("entity")
        val box = FocusBox(ctx, radius, LoveSize.GLASS)
        box.orientation = LinearLayout.VERTICAL
        box.setPadding(dp(12f), dp(9f), dp(12f), dp(8f))
        val top = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val name = box.ink(text(10.5f, C.TEXT3), 2)
        val icon = box.ink(IconView(ctx, 15f), 2)
        top.addView(name, LinearLayout.LayoutParams(0, -2, 1f))
        top.addView(icon)
        box.addView(top)
        val value = box.ink(ctx.label("", 20f, C.TEXT, light = true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }, 1)
        box.addView(value, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4f) })
        val line = Sparkline(ctx)
        if (spark) box.addView(line, LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = dp(4f) })
        actions(box, c, id, "more-info")
        val hours = c.optInt("hours_to_show", 24)
        var last = 0L
        h.bind(listOf(id)) {
            val st = h.st(id)
            name.text = nameOf(c, id)
            icon.icon = iconOf(id, st, c.optString("icon"))
            val attr = c.optString("attribute", "")
            value.text = if (attr.isNotEmpty()) LoveFmt.attribute(id, st, attr, h.meta) + c.optString("unit", "").let { if (it.isEmpty()) "" else " $it" }
            else LoveFmt.state(id, st, h.meta)
            if (spark && System.currentTimeMillis() - last > 5 * 60_000L) {
                last = System.currentTimeMillis()
                line.color = LoveFmt.color(c.optString("color")) ?: 0xFF03A9F4.toInt()
                h.history(id, hours) { pts -> line.set(pts, System.currentTimeMillis() - hours * 3600_000L, System.currentTimeMillis()) }
            }
        }
        return box
    }

    private fun gauge(c: JSONObject): View {
        val id = c.optString("entity")
        val box = FocusBox(ctx, radius, LoveSize.GLASS)
        box.orientation = LinearLayout.VERTICAL
        box.gravity = Gravity.CENTER_HORIZONTAL
        box.setPadding(dp(10f), dp(10f), dp(10f), dp(8f))
        val frame = FrameLayout(ctx)
        val arc = LevelView(ctx, arc = true)
        frame.addView(arc, FrameLayout.LayoutParams(-1, -1))
        val value = box.ink(ctx.label("", 15f, C.TEXT, bold = true).apply { gravity = Gravity.CENTER }, 1)
        frame.addView(value, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        box.addView(frame, LinearLayout.LayoutParams(-1, 0, 1f))
        val name = box.ink(text(10.5f, C.TEXT3), 2).apply { gravity = Gravity.CENTER }
        box.addView(name, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4f) })
        actions(box, c, id, "more-info")
        val lo = c.optDouble("min", 0.0)
        val hi = c.optDouble("max", 100.0)
        val sev = c.optJSONObject("severity")
        h.bind(listOf(id)) {
            val st = h.st(id)
            name.text = nameOf(c, id)
            val v = st?.state?.toDoubleOrNull()
            value.text = if (v == null) "–" else LoveFmt.number(st.state, h.meta?.precision(id) ?: -1, c.optString("unit", st.attrs.optString("unit_of_measurement", "")))
            arc.fraction = if (v == null) 0f else ((v - lo) / (hi - lo).coerceAtLeast(1e-9)).toFloat()
            arc.color = when {
                sev == null || v == null -> 0xFF03A9F4.toInt()
                sev.has("red") && v >= sev.optDouble("red") -> 0xFFF44336.toInt()
                sev.has("yellow") && v >= sev.optDouble("yellow") -> 0xFFFFC107.toInt()
                else -> 0xFF4CAF50.toInt()
            }
        }
        return box
    }

    // ---------- heading, markdown, titles ----------

    private fun heading(c: JSONObject): View {
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2f), dp(8f), dp(2f), dp(2f))
        }
        val sub = c.optString("heading_style") == "subtitle"
        val titleBox = FocusBox(ctx, dp(6f).toFloat(), 0)
        titleBox.orientation = LinearLayout.HORIZONTAL
        titleBox.gravity = Gravity.CENTER_VERTICAL
        if (c.optString("icon").isNotBlank()) {
            val ic = titleBox.ink(IconView(ctx, if (sub) 13f else 15f), if (sub) 2 else 1)
            ic.icon = c.optString("icon")
            titleBox.addView(ic, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(7f) })
        }
        titleBox.addView(titleBox.ink(text(if (sub) 11f else 13.5f, if (sub) C.TEXT3 else C.TEXT, bold = !sub).apply { text = c.optString("heading") }, if (sub) 2 else 1))
        val tap = c.optJSONObject("tap_action")
        if (tap != null && tap.optString("action") != "none") {
            titleBox.setPadding(dp(4f), dp(3f), dp(8f), dp(3f))
            titleBox.clickable({ h.run(tap, null, "none") }, null)
        }
        row.addView(titleBox, LinearLayout.LayoutParams(0, -2, 1f))
        c.optJSONArray("badges")?.let { a ->
            for (i in 0 until a.length()) {
                val b = a.optJSONObject(i) ?: JSONObject().put("entity", a.optString(i))
                headingBadge(b)?.let { v ->
                    visibility(b.optJSONArray("visibility"), v)
                    row.addView(v, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(6f) })
                }
            }
        }
        return row
    }

    private fun headingBadge(b: JSONObject): View? {
        val type = b.optString("type", "entity")
        val box = FocusBox(ctx, dp(14f).toFloat(), 0x12FFFFFF)
        box.orientation = LinearLayout.HORIZONTAL
        box.gravity = Gravity.CENTER_VERTICAL
        box.setPadding(dp(8f), dp(4f), dp(10f), dp(4f))
        val ic = box.ink(IconView(ctx, 13f), 1)
        val tx = box.ink(text(10.5f), 1)
        box.addView(ic)
        box.addView(tx, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(5f) })
        val tap = b.optJSONObject("tap_action")
        if (type == "button") {
            ic.icon = b.optString("icon").ifBlank { "mdi:gesture-tap" }
            tx.text = b.optString("text")
            if (tx.text.isEmpty()) tx.visibility = View.GONE
            LoveFmt.color(b.optString("color"))?.let { ic.setTextColor(it); box.keep(ic, true) }
            box.clickable({ h.run(tap, null, "none") }, null)
            return box
        }
        val id = b.optString("entity")
        if (id.isEmpty()) return null
        if (tap != null && tap.optString("action") != "none") box.clickable({ h.run(tap, id, "more-info") }, { h.moreInfo(id) })
        else box.background = null
        h.bind(listOf(id)) {
            val st = h.st(id)
            if (b.optBoolean("show_icon", true)) ic.icon = iconOf(id, st, b.optString("icon")) else ic.visibility = View.GONE
            val col = LoveFmt.color(b.optString("color"))
            if (col != null || activeOf(id, st)) {
                ic.setTextColor(col ?: LoveFmt.active(id, st))
                box.keep(ic, true)
            }
            tx.text = if (b.optBoolean("show_state", true)) tileState(id, st, b.opt("state_content")) else ""
            tx.visibility = if (tx.text.isEmpty()) View.GONE else View.VISIBLE
        }
        return box
    }

    private fun markdown(c: JSONObject): View {
        val col = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = if (c.optBoolean("text_only")) null else rounded(LoveSize.GLASS, radius)
            setPadding(dp(14f), dp(10f), dp(14f), dp(10f))
        }
        c.optString("title").takeIf { it.isNotBlank() }?.let {
            col.addView(ctx.label(it, 13f, C.TEXT, bold = true), LinearLayout.LayoutParams(-2, -2).apply { bottomMargin = dp(6f) })
        }
        val body = TextView(ctx).apply {
            textSize = 11.5f
            setTextColor(C.TEXT)
            setLineSpacing(dp(3f).toFloat(), 1f)
        }
        col.addView(body)
        live(c.optString("content"), vars(c, "")) { r -> body.text = LoveMarkdown.render(ctx, r) }
        return col
    }

    private fun mushroomTitle(c: JSONObject): View {
        val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(4f), dp(6f), dp(4f), dp(2f)) }
        val t = ctx.label("", 16f, C.TEXT, bold = true)
        val s = ctx.label("", 11f, C.TEXT3)
        col.addView(t)
        col.addView(s)
        live(c.optString("title"), vars(c, "")) { t.text = it; t.visibility = if (it.isBlank()) View.GONE else View.VISIBLE }
        live(c.optString("subtitle"), vars(c, "")) { s.text = it; s.visibility = if (it.isBlank()) View.GONE else View.VISIBLE }
        if (!c.has("subtitle")) s.visibility = View.GONE
        return col
    }

    // ---------- lists ----------

    private fun cardTitle(parent: LinearLayout, c: JSONObject) {
        val t = c.optString("title")
        if (t.isBlank()) return
        val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        c.optString("icon").takeIf { it.isNotBlank() }?.let { name ->
            row.addView(IconView(ctx, 14f).apply { icon = name }, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(7f) })
        }
        row.addView(ctx.label(t, 12.5f, C.TEXT, bold = true))
        parent.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(6f); leftMargin = dp(4f) })
    }

    private fun entities(c: JSONObject): View {
        val col = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(LoveSize.GLASS, radius)
            setPadding(dp(8f), dp(10f), dp(8f), dp(8f))
        }
        cardTitle(col, c)
        val a = c.optJSONArray("entities") ?: JSONArray()
        val stateColor = c.optBoolean("state_color", false)
        for (i in 0 until a.length()) {
            val r = a.optJSONObject(i) ?: JSONObject().put("entity", a.optString(i))
            entityRow(r, stateColor)?.let { v ->
                col.addView(v, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(2f) })
            }
        }
        return col
    }

    private fun entityRow(r: JSONObject, stateColor: Boolean): View? {
        when (r.optString("type")) {
            "section" -> return ctx.label(r.optString("label"), 10.5f, C.TEXT3, bold = true).apply { setPadding(dp(6f), dp(10f), 0, dp(3f)) }
            "divider" -> return View(ctx).apply {
                setBackgroundColor(0x1FFFFFFF)
                layoutParams = LinearLayout.LayoutParams(-1, dp(1f))
                minimumHeight = dp(1f)
            }
            "conditional" -> {
                val inner = r.optJSONObject("row") ?: return null
                val v = entityRow(inner, stateColor) ?: return null
                visibility(r.optJSONArray("conditions"), v)
                return v
            }
            "buttons" -> {
                val flow = FlowRow(ctx, center = false)
                val list = r.optJSONArray("entities") ?: return null
                for (i in 0 until list.length()) {
                    val b = list.optJSONObject(i) ?: JSONObject().put("entity", list.optString(i))
                    val id = b.optString("entity")
                    val box = FocusBox(ctx, dp(14f).toFloat(), 0x14FFFFFF)
                    box.gravity = Gravity.CENTER_VERTICAL
                    box.setPadding(dp(9f), dp(5f), dp(11f), dp(5f))
                    val ic = box.ink(IconView(ctx, 14f), 1)
                    val tx = box.ink(text(10.5f), 1)
                    box.addView(ic)
                    box.addView(tx, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(5f) })
                    actions(box, b, id)
                    h.bind(listOf(id)) {
                        val st = h.st(id)
                        ic.icon = iconOf(id, st, b.optString("icon"))
                        tx.text = if (b.optBoolean("show_name", true)) nameOf(b, id) else ""
                    }
                    flow.addView(box)
                }
                return flow
            }
            "weblink", "cast" -> return null
        }
        if (r.optString("type").startsWith("custom:")) return null
        val id = r.optString("entity")
        val actionRow = r.optString("type") == "button" || r.optString("type") == "call-service" || r.optString("type") == "perform-action"
        if (id.isEmpty() && !actionRow) {
            if (r.optString("type") == "text") {
                return ctx.label(r.optString("name") + "   " + r.optString("text"), 11f, C.TEXT2).apply { setPadding(dp(6f), dp(6f), dp(6f), dp(6f)) }
            }
            return null
        }
        val box = FocusBox(ctx, dp(8f).toFloat(), 0)
        box.orientation = LinearLayout.HORIZONTAL
        box.gravity = Gravity.CENTER_VERTICAL
        box.setPadding(dp(6f), dp(6f), dp(8f), dp(6f))
        val ic = box.ink(IconView(ctx, 16f), 1)
        val name = box.ink(text(11.5f), 1)
        val sec = box.ink(text(9.5f, C.TEXT3), 2)
        val names = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        names.addView(name)
        val value = box.ink(text(11f, C.TEXT3), 2)
        val dot = SwitchDot(ctx)
        box.addView(ic, LinearLayout.LayoutParams(dp(24f), -2))
        box.addView(names, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(10f) })
        val d = id.substringBefore('.')
        val switchable = d in setOf("light", "switch", "input_boolean", "fan", "automation", "siren", "humidifier", "group")
        if (switchable) box.addView(dot, LinearLayout.LayoutParams(dp(30f), dp(17f)).apply { leftMargin = dp(8f) })
        else box.addView(value, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(8f) })
        if (r.has("secondary_info")) names.addView(sec)
        box.setOnFocusChangeListener { _, _ -> box.paint(); dot.dark = box.isFocused }
        if (actionRow) {
            val act = r.optJSONObject("tap_action") ?: JSONObject().put("action", "perform-action")
                .put("perform_action", r.optString("action", r.optString("service")))
                .put("data", r.optJSONObject("data") ?: r.optJSONObject("service_data") ?: JSONObject())
                .put("target", r.optJSONObject("target") ?: JSONObject())
            box.clickable({ h.run(act, id.ifEmpty { null }, "none") }, null)
            box.setOnFocusChangeListener { _, _ -> box.paint() }
            value.text = r.optString("action_name", Lang.tr("Run"))
        } else {
            val fallback = when (d) {
                "input_select", "select" -> "select"
                else -> tapDefault(id)
            }
            val tap = r.optJSONObject("tap_action")
            box.clickable({
                if (tap == null && fallback == "select") chooseOption(id) else h.run(tap, id, fallback)
            }, { r.optJSONObject("hold_action")?.let { h.run(it, id, "more-info") } ?: h.moreInfo(id) })
            box.setOnFocusChangeListener { _, _ -> box.paint(); dot.dark = box.isFocused }
        }
        val ids = if (id.isEmpty()) emptyList() else listOf(id)
        h.bind(ids) {
            val st = h.st(id)
            name.text = if (id.isEmpty()) r.optString("name") else nameOf(r, id)
            ic.icon = if (id.isEmpty()) r.optString("icon").ifBlank { "mdi:gesture-tap-button" } else iconOf(id, st, r.optString("icon"))
            val on = id.isNotEmpty() && activeOf(id, st)
            val tint = (stateColor || d == "light") && on && !actionRow
            ic.setTextColor(if (tint) LoveFmt.active(id, st) else C.TEXT2)
            box.keep(ic, tint)
            dot.on = LoveFmt.isOn(id, st)
            if (!actionRow) {
                val attr = r.optString("attribute", "")
                value.text = if (attr.isNotEmpty()) LoveFmt.attribute(id, st, attr, h.meta) else when (d) {
                    "scene", "script", "button", "input_button" -> Lang.tr("Run")
                    else -> LoveFmt.state(id, st, h.meta)
                }
            }
            when (r.optString("secondary_info")) {
                "last-changed" -> sec.text = LoveFmt.ago(st?.changed ?: 0)
                "last-updated" -> sec.text = LoveFmt.ago(st?.updated ?: 0)
                "entity-id" -> sec.text = id
                "brightness" -> sec.text = LoveFmt.attribute(id, st, "brightness", h.meta)
                "position" -> sec.text = LoveFmt.attribute(id, st, "current_position", h.meta)
                "" -> {}
                else -> sec.text = LoveFmt.attribute(id, st, r.optString("secondary_info").replace('-', '_'), h.meta)
            }
        }
        return box
    }

    fun chooseOption(id: String) {
        val st = h.st(id) ?: return
        val opts = st.attrs.optJSONArray("options") ?: return
        val list = (0 until opts.length()).map { opts.optString(it) }
        Popup.menu(ctx, friendly(id), list.map { o -> h.meta?.stateWord(id, o, "") ?: o }, list.indexOf(st.state)) { i ->
            h.call(id.substringBefore('.') + ".select_option", JSONObject().put("option", list[i]), target(id))
        }
    }

    private fun glance(c: JSONObject): View {
        val col = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(LoveSize.GLASS, radius)
            setPadding(dp(8f), dp(10f), dp(8f), dp(8f))
        }
        cardTitle(col, c)
        val a = c.optJSONArray("entities") ?: JSONArray()
        val columns = c.optInt("columns", Math.min(5, Math.max(1, a.length())))
        val grid = EvenGrid(ctx, columns, square = false)
        for (i in 0 until a.length()) {
            val e = a.optJSONObject(i) ?: JSONObject().put("entity", a.optString(i))
            val id = e.optString("entity")
            if (id.isEmpty()) continue
            val box = FocusBox(ctx, dp(8f).toFloat(), 0)
            box.orientation = LinearLayout.VERTICAL
            box.gravity = Gravity.CENTER_HORIZONTAL
            box.setPadding(dp(4f), dp(6f), dp(4f), dp(6f))
            val name = box.ink(text(10f, C.TEXT2), 2).apply { gravity = Gravity.CENTER }
            val ic = box.ink(IconView(ctx, 18f), 1)
            val state = box.ink(text(10f, C.TEXT), 1).apply { gravity = Gravity.CENTER }
            if (c.optBoolean("show_name", true)) box.addView(name)
            if (c.optBoolean("show_icon", true)) box.addView(ic, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(3f); bottomMargin = dp(3f) })
            if (c.optBoolean("show_state", true) && e.optBoolean("show_state", true)) box.addView(state)
            actions(box, e, id, "more-info")
            h.bind(listOf(id)) {
                val st = h.st(id)
                name.text = nameOf(e, id)
                ic.icon = iconOf(id, st, e.optString("icon"))
                val on = c.optBoolean("state_color", true) && activeOf(id, st) && id.substringBefore('.') in ONOFF
                ic.setTextColor(if (on) LoveFmt.active(id, st) else C.TEXT)
                box.keep(ic, on)
                state.text = LoveFmt.state(id, st, h.meta)
            }
            grid.addView(box)
        }
        col.addView(grid, LinearLayout.LayoutParams(-1, -2))
        return col
    }

    // ---------- climate, media, pictures, weather, to-do, graphs ----------

    private fun thermostat(c: JSONObject): View {
        val id = c.optString("entity")
        val col = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(LoveSize.GLASS, radius)
            setPadding(dp(10f), dp(10f), dp(10f), dp(8f))
        }
        val top = FocusBox(ctx, dp(8f).toFloat(), 0)
        top.orientation = LinearLayout.VERTICAL
        top.gravity = Gravity.CENTER_HORIZONTAL
        top.setPadding(dp(6f), dp(4f), dp(6f), dp(4f))
        val name = top.ink(text(11f, C.TEXT2), 2).apply { gravity = Gravity.CENTER }
        val big = top.ink(ctx.label("", 30f, C.TEXT, light = true).apply { gravity = Gravity.CENTER }, 1)
        val sub = top.ink(text(10.5f, C.TEXT3), 2).apply { gravity = Gravity.CENTER }
        top.addView(name)
        top.addView(big)
        top.addView(sub)
        top.clickable({ h.moreInfo(id) }, { h.moreInfo(id) })
        col.addView(top, LinearLayout.LayoutParams(-1, -2))
        val pm = plusMinus(id, { st -> st.attrs.optDouble("temperature", Double.NaN).takeIf { !it.isNaN() } },
            { st -> st?.attrs?.optDouble("target_temp_step", Double.NaN)?.takeIf { !it.isNaN() } ?: 0.5 }, h.meta?.tempUnit ?: "°C") { v ->
            h.call("climate.set_temperature", JSONObject().put("temperature", v), target(id))
        }
        col.addView(pm.view, LinearLayout.LayoutParams(-1, dp(34f)).apply { topMargin = dp(6f) })
        val modes = chooser(id, null, "hvac_modes", "climate.set_hvac_mode", "hvac_mode")
        col.addView(modes.view, LinearLayout.LayoutParams(-1, dp(32f)).apply { topMargin = dp(5f) })
        val unit = h.meta?.tempUnit ?: "°C"
        h.bind(listOf(id)) {
            val st = h.st(id)
            name.text = nameOf(c, id)
            val cur = st?.attrs?.optDouble("current_temperature", Double.NaN) ?: Double.NaN
            val tgt = st?.attrs?.optDouble("temperature", Double.NaN) ?: Double.NaN
            val primaryCurrent = c.optBoolean("show_current_as_primary", false)
            val main = if (primaryCurrent || tgt.isNaN()) cur else tgt
            big.text = if (main.isNaN()) "–" else LoveFmt.number(main.toString(), 1, unit)
            val action = st?.attrs?.optString("hvac_action", "") ?: ""
            val actionWord = if (action.isNotEmpty()) h.meta?.attributeWord(id, "hvac_action", action) ?: action else LoveFmt.state(id, st, h.meta)
            val other = if (primaryCurrent) tgt else cur
            sub.text = actionWord + if (!other.isNaN()) "  ·  " + (if (primaryCurrent) "→ " else "") + LoveFmt.number(other.toString(), 1, unit) else ""
            big.setTextColor(if (top.isFocused) C.DARK else if (activeOf(id, st)) LoveFmt.active(id, st) else C.TEXT)
            top.keep(big, !top.isFocused && activeOf(id, st))
            pm.update(st)
            modes.update(st)
        }
        return col
    }

    private fun media(c: JSONObject): View {
        val id = c.optString("entity")
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            background = rounded(LoveSize.GLASS, radius)
            setPadding(dp(8f), dp(8f), dp(8f), dp(8f))
            gravity = Gravity.CENTER_VERTICAL
        }
        val art = ImageView(ctx).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            clipToOutline = true
            background = rounded(0x22FFFFFF, dp(6f).toFloat())
            outlineProvider = android.view.ViewOutlineProvider.BACKGROUND
        }
        row.addView(art, LinearLayout.LayoutParams(dp(68f), dp(68f)))
        val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val head = FocusBox(ctx, dp(6f).toFloat(), 0)
        head.orientation = LinearLayout.VERTICAL
        head.setPadding(dp(6f), dp(2f), dp(6f), dp(2f))
        val title = head.ink(text(12f, bold = true), 1)
        val artist = head.ink(text(10.5f, C.TEXT3), 2)
        head.addView(title)
        head.addView(artist)
        head.clickable({ h.moreInfo(id) }, { h.moreInfo(id) })
        col.addView(head, LinearLayout.LayoutParams(-1, -2))
        val ctl = buttons(id, listOf(
            Btn("mdi:skip-previous", null) { h.call("media_player.media_previous_track", null, target(id)) },
            Btn("mdi:play-pause", null, { st -> st?.state == "playing" }) { h.call("media_player.media_play_pause", null, target(id)) },
            Btn("mdi:skip-next", null) { h.call("media_player.media_next_track", null, target(id)) },
            Btn("mdi:power", null) { h.toggle(id) }))!!
        col.addView(ctl.view, LinearLayout.LayoutParams(-1, dp(30f)).apply { topMargin = dp(5f) })
        row.addView(col, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(10f) })
        var shown: String? = null
        h.bind(listOf(id)) {
            val st = h.st(id)
            val playing = st != null && (st.state == "playing" || st.state == "paused")
            title.text = if (playing) st!!.attrs.optString("media_title", "").ifBlank { nameOf(c, id) } else nameOf(c, id)
            artist.text = if (playing) st!!.attrs.optString("media_artist", "").ifBlank { st.attrs.optString("media_album_name", "") }
            else LoveFmt.state(id, st, h.meta)
            ctl.update(st)
            val pic = st?.attrs?.optString("entity_picture", "")?.ifBlank { null }
            if (pic != shown) {
                shown = pic
                if (pic == null) art.setImageDrawable(null)
                else h.image(pic, dp(68f)) { b -> if (shown == pic) art.setImageBitmap(b) }
            }
        }
        return row
    }

    private fun picture(c: JSONObject): View {
        val id = c.optString("entity", c.optString("camera_image"))
        val box = FocusBox(ctx, radius, LoveSize.GLASS)
        box.orientation = LinearLayout.VERTICAL
        val frame = FrameLayout(ctx).apply {
            clipToOutline = true
            background = rounded(0x22000000, radius)
            outlineProvider = android.view.ViewOutlineProvider.BACKGROUND
        }
        val img = ImageView(ctx).apply { scaleType = ImageView.ScaleType.CENTER_CROP; adjustViewBounds = false }
        frame.addView(img, FrameLayout.LayoutParams(-1, -1))
        val caption = ctx.label("", 10.5f, C.TEXT, bold = true).apply {
            setPadding(dp(10f), dp(14f), dp(10f), dp(6f))
            background = android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.BOTTOM_TOP, intArrayOf(0xAA000000.toInt(), 0x00000000))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        frame.addView(caption, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        box.addView(frame, LinearLayout.LayoutParams(-1, dp(150f)))
        val transparent = c.optJSONObject("card_mod")?.toString()?.contains("transparent") == true
        if (transparent) box.background = null
        val showName = c.optBoolean("show_name", true) && c.optString("type") != "picture"
        if (!showName) caption.visibility = View.GONE
        actions(box, c, id, "more-info")
        if (id.isEmpty() && c.optString("image").isNotBlank()) {
            h.image(c.optString("image"), dp(420f)) { b -> img.setImageBitmap(b) }
            return box
        }
        val camera = id.startsWith("camera.")
        var shown: String? = null
        var lastCam = 0L
        fun load() {
            val st = h.st(id)
            val path = when {
                camera -> "/api/camera_proxy/$id?t=${System.currentTimeMillis()}"
                else -> st?.attrs?.optString("entity_picture", "")?.ifBlank { null } ?: return
            }
            if (!camera && path == shown) return
            shown = path
            lastCam = System.currentTimeMillis()
            h.image(path, dp(420f)) { b -> if (b != null) img.setImageBitmap(b) }
        }
        h.bind(listOf(id)) {
            caption.text = nameOf(c, id) + if (c.optBoolean("show_state", false)) "  ·  " + LoveFmt.state(id, h.st(id), h.meta) else ""
            if (!camera || System.currentTimeMillis() - lastCam > 5000) load()
        }
        if (camera) h.every(10_000L) { load() }
        return box
    }

    private fun weather(c: JSONObject): View {
        val id = c.optString("entity")
        val col = FocusBox(ctx, radius, LoveSize.GLASS)
        col.orientation = LinearLayout.VERTICAL
        col.setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
        val now = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val ic = col.ink(IconView(ctx, 30f), 1)
        val temp = col.ink(ctx.label("", 24f, C.TEXT, light = true), 1)
        val words = col.ink(text(11.5f, bold = true), 1)
        val sub = col.ink(text(10f, C.TEXT3), 2)
        val texts = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        texts.addView(words)
        texts.addView(sub)
        now.addView(ic)
        now.addView(texts, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(10f) })
        now.addView(temp)
        if (c.optBoolean("show_current", true)) col.addView(now)
        val days = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        if (c.optBoolean("show_forecast", true)) col.addView(days, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10f) })
        col.clickable({ h.moreInfo(id) }, { h.moreInfo(id) })
        val unit = h.meta?.tempUnit ?: "°C"
        h.bind(listOf(id)) {
            val st = h.st(id)
            ic.icon = LoveFmt.weatherIcon(st?.state ?: "")
            val cond = st?.state ?: ""
            words.text = h.meta?.stateWord(id, cond, "") ?: Lang.tr(cond.replace("partlycloudy", "partly cloudy").replace('-', ' ').replaceFirstChar { c0 -> c0.uppercase() })
            val t = st?.attrs?.optDouble("temperature", Double.NaN) ?: Double.NaN
            temp.text = if (t.isNaN()) "" else LoveFmt.number(t.toString(), if (c.optBoolean("round_temperatures")) 0 else 1, st!!.attrs.optString("temperature_unit", unit))
            val hum = st?.attrs?.optDouble("humidity", Double.NaN) ?: Double.NaN
            val wind = st?.attrs?.optDouble("wind_speed", Double.NaN) ?: Double.NaN
            sub.text = listOfNotNull(
                if (!hum.isNaN()) LoveFmt.number(hum.toString(), 0, "%") else null,
                if (!wind.isNaN()) LoveFmt.number(wind.toString(), 0, st?.attrs?.optString("wind_speed_unit", "km/h") ?: "km/h") else null
            ).joinToString("  ·  ")
        }
        val slots = c.optInt("forecast_slots", 5)
        val type = c.optString("forecast_type", "daily")
        h.subscribe(JSONObject().put("type", "weather/subscribe_forecast").put("entity_id", id).put("forecast_type", type)) { ev ->
            val f = ev.optJSONArray("forecast") ?: return@subscribe
            days.removeAllViews()
            for (i in 0 until Math.min(slots, f.length())) {
                val o = f.optJSONObject(i) ?: continue
                val cell = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
                val time = try { java.time.OffsetDateTime.parse(o.optString("datetime")) } catch (e: Exception) { null }
                val label = if (time == null) "" else if (type == "daily") time.atZoneSameInstant(java.time.ZoneId.systemDefault()).format(Lang.dtf("EEE"))
                else time.atZoneSameInstant(java.time.ZoneId.systemDefault()).format(java.time.format.DateTimeFormatter.ofPattern("HH:mm"))
                cell.addView(col.ink(text(9.5f, C.TEXT3), 2).apply { text = label; gravity = Gravity.CENTER })
                cell.addView(col.ink(IconView(ctx, 17f), 1).apply { icon = LoveFmt.weatherIcon(o.optString("condition")) },
                    LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(3f); bottomMargin = dp(3f) })
                val hi = o.optDouble("temperature", Double.NaN)
                val lo = o.optDouble("templow", Double.NaN)
                val digits = if (c.optBoolean("round_temperatures")) 0 else 1
                cell.addView(col.ink(text(10f), 1).apply { text = if (hi.isNaN()) "" else LoveFmt.number(hi.toString(), digits, "°"); gravity = Gravity.CENTER })
                if (!lo.isNaN()) cell.addView(col.ink(text(9.5f, C.TEXT3), 2).apply { text = LoveFmt.number(lo.toString(), digits, "°"); gravity = Gravity.CENTER })
                days.addView(cell, LinearLayout.LayoutParams(0, -2, 1f))
            }
            col.paint()
        }
        return col
    }

    private fun todo(c: JSONObject): View {
        val id = c.optString("entity")
        val col = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(LoveSize.GLASS, radius)
            setPadding(dp(8f), dp(10f), dp(8f), dp(8f))
        }
        val titleCfg = JSONObject().put("title", c.optString("title").ifBlank { friendly(id) })
        cardTitle(col, titleCfg)
        val list = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        col.addView(list)
        fun load() {
            h.request(JSONObject().put("type", "todo/item/list").put("entity_id", id)) { r, _ ->
                val items = (r as? JSONObject)?.optJSONArray("items") ?: return@request
                list.removeAllViews()
                var shown = 0
                for (i in 0 until items.length()) {
                    val item = items.optJSONObject(i) ?: continue
                    if (item.optString("status") != "needs_action" || shown >= 10) continue
                    shown++
                    val box = FocusBox(ctx, dp(8f).toFloat(), 0)
                    box.gravity = Gravity.CENTER_VERTICAL
                    box.setPadding(dp(6f), dp(5f), dp(6f), dp(5f))
                    val ic = box.ink(IconView(ctx, 15f), 2)
                    ic.icon = "mdi:checkbox-blank-circle-outline"
                    box.addView(ic)
                    box.addView(box.ink(text(11f, lines = 2), 1).apply { text = item.optString("summary") },
                        LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(8f) })
                    val uid = item.optString("uid", item.optString("summary"))
                    box.clickable({
                        ic.icon = "mdi:checkbox-marked-circle"
                        h.call("todo.update_item", JSONObject().put("item", uid).put("status", "completed"), target(id))
                    }, null)
                    list.addView(box)
                }
                if (shown == 0) list.addView(ctx.label("Nothing to do", 11f, C.TEXT3).apply { setPadding(dp(6f), dp(4f), 0, dp(4f)) })
            }
        }
        h.bind(listOf(id)) { load() }
        return col
    }

    private fun graph(c: JSONObject): View {
        val col = FocusBox(ctx, radius, LoveSize.GLASS)
        col.orientation = LinearLayout.VERTICAL
        col.setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
        val title = c.optString("title", c.optString("name"))
        if (title.isNotBlank()) col.addView(col.ink(text(12.5f, bold = true), 1).apply { text = title }, LinearLayout.LayoutParams(-2, -2).apply { bottomMargin = dp(6f) })
        val a = c.optJSONArray("entities") ?: JSONArray()
        val hours = when {
            c.has("hours_to_show") -> c.optInt("hours_to_show", 24)
            c.has("days_to_show") -> c.optInt("days_to_show", 1) * 24
            else -> 24
        }.coerceIn(1, 168)
        val colors = intArrayOf(0xFF03A9F4.toInt(), 0xFFFF9800.toInt(), 0xFF4CAF50.toInt(), 0xFFE91E63.toInt(), 0xFF926BC7.toInt())
        val ids = ArrayList<String>()
        for (i in 0 until Math.min(a.length(), 5)) {
            val e = a.optJSONObject(i) ?: JSONObject().put("entity", a.optString(i))
            val id = e.optString("entity")
            if (id.isEmpty()) continue
            ids.add(id)
            val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            val name = col.ink(text(10.5f, C.TEXT2), 2)
            val value = col.ink(text(11f, bold = true), 1)
            row.addView(name, LinearLayout.LayoutParams(0, -2, 1f))
            row.addView(value)
            col.addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4f) })
            val line = Sparkline(ctx).apply { color = colors[i % colors.size] }
            col.addView(line, LinearLayout.LayoutParams(-1, dp(36f)).apply { topMargin = dp(2f) })
            var last = 0L
            h.bind(listOf(id)) {
                val st = h.st(id)
                name.text = nameOf(e, id)
                value.text = LoveFmt.state(id, st, h.meta)
                if (System.currentTimeMillis() - last > 5 * 60_000L) {
                    last = System.currentTimeMillis()
                    h.history(id, hours) { pts -> line.set(pts, System.currentTimeMillis() - hours * 3600_000L, System.currentTimeMillis()) }
                }
            }
        }
        if (ids.isEmpty()) return col
        col.clickable({ h.moreInfo(ids[0]) }, { h.moreInfo(ids[0]) })
        return col
    }

    // ---------- containers ----------

    private fun stack(c: JSONObject, vertical: Boolean): View? {
        val cards = c.optJSONArray("cards") ?: return null
        // Bubble Card's older pop-ups: a vertical stack led by the pop-up card
        val first = cards.optJSONObject(0)
        if (vertical && first?.optString("type") == "custom:bubble-card" && first.optString("card_type") == "pop-up") {
            val rest = JSONArray()
            for (i in 1 until cards.length()) rest.put(cards.opt(i))
            h.popup(first.optString("hash"), rest, first.optString("name").ifBlank { null }, first.optString("icon").ifBlank { null })
            return null
        }
        val box = LinearLayout(ctx).apply {
            orientation = if (vertical) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
            isBaselineAligned = false
        }
        c.optString("title").takeIf { it.isNotBlank() }?.let { cardTitle(box, c) }
        var n = 0
        for (i in 0 until cards.length()) {
            val cc = cards.optJSONObject(i) ?: continue
            val v = build(cc) ?: continue
            val rows = size(cc, 12)[1]
            val hgt = if (rows > 0) rows * dp(LoveSize.ROW) + (rows - 1) * dp(LoveSize.GAP) else -2
            if (vertical) box.addView(v, LinearLayout.LayoutParams(-1, hgt).apply { if (n > 0) topMargin = dp(LoveSize.GAP) })
            else box.addView(v, LinearLayout.LayoutParams(0, hgt, 1f).apply { if (n > 0) leftMargin = dp(LoveSize.GAP) })
            n++
        }
        return if (n == 0) null else box
    }

    private fun grid(c: JSONObject): View? {
        val cards = c.optJSONArray("cards") ?: return null
        val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        c.optString("title").takeIf { it.isNotBlank() }?.let { cardTitle(col, c) }
        val g = EvenGrid(ctx, c.optInt("columns", 3).coerceIn(1, 6), c.optBoolean("square", true))
        var n = 0
        for (i in 0 until cards.length()) {
            val v = cards.optJSONObject(i)?.let { build(it) } ?: continue
            g.addView(v)
            n++
        }
        if (n == 0) return null
        col.addView(g, LinearLayout.LayoutParams(-1, -2))
        return col
    }

    private fun conditional(c: JSONObject): View? {
        val inner = c.optJSONObject("card") ?: return null
        val v = build(inner) ?: return null
        visibility(c.optJSONArray("conditions"), v)
        return v
    }

    // ---------- Mushroom ----------

    private fun mushroomTemplate(c: JSONObject): View {
        val id = c.optString("entity")
        val vertical = c.optString("layout") == "vertical"
        val box = FocusBox(ctx, radius, LoveSize.GLASS)
        box.orientation = if (vertical) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
        box.gravity = if (vertical) Gravity.CENTER_HORIZONTAL else Gravity.CENTER_VERTICAL
        box.setPadding(dp(10f), dp(8f), dp(10f), dp(8f))
        val bubble = IconBubble(ctx, 32f)
        val texts = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = if (vertical) Gravity.CENTER_HORIZONTAL else Gravity.CENTER_VERTICAL }
        val primary = box.ink(text(11.5f, bold = true), 1)
        val secondary = box.ink(text(10f, C.TEXT3, lines = if (c.optBoolean("multiline_secondary")) 4 else 1), 2)
        if (vertical) { primary.gravity = Gravity.CENTER; secondary.gravity = Gravity.CENTER }
        texts.addView(primary)
        texts.addView(secondary, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(1f) })
        if (c.optString("icon").isNotBlank()) box.addView(bubble, LinearLayout.LayoutParams(dp(32f), dp(32f)))
        box.addView(texts, if (vertical) LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(5f) }
            else LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(10f) })
        actions(box, c, id, if (id.isNotEmpty()) "more-info" else "none")
        val v = vars(c, id)
        var icon = ""
        var color: Int? = null
        fun paintBubble() {
            bubble.set(icon.trim().ifBlank { "mdi:help-circle-outline" }, color ?: C.TEXT2, color != null)
            box.keep(bubble.icon, color != null)
        }
        live(c.optString("icon"), v) { icon = it; paintBubble() }
        live(c.optString("icon_color", c.optString("color")).ifBlank { null }, v) { color = LoveFmt.color(it); paintBubble() }
        live(c.optString("primary"), v) { primary.text = it; primary.visibility = if (it.isBlank()) View.GONE else View.VISIBLE }
        live(c.optString("secondary"), v) { secondary.text = it.trim(); secondary.visibility = if (it.isBlank()) View.GONE else View.VISIBLE }
        if (!c.has("secondary")) secondary.visibility = View.GONE
        return box
    }

    /** Mushroom's entity, light, fan, cover … cards: a tile with the matching controls. */
    private fun mushroomEntity(c: JSONObject): View? {
        val type = c.optString("type").removePrefix("custom:mushroom-").removeSuffix("-card")
        val id = c.optString("entity")
        if (id.isEmpty()) return null
        val t = JSONObject(c.toString()).put("type", "tile")
        val feats = JSONArray()
        fun f(name: String) = feats.put(JSONObject().put("type", name))
        when (type) {
            "light" -> if (c.optBoolean("show_brightness_control")) f("light-brightness")
            "fan" -> if (c.optBoolean("show_percentage_control")) f("fan-speed")
            "cover" -> {
                if (c.optBoolean("show_buttons_control")) f("cover-open-close")
                if (c.optBoolean("show_position_control")) f("cover-position")
            }
            "climate" -> {
                if (c.optBoolean("show_temperature_control")) f("target-temperature")
                if ((c.optJSONArray("hvac_modes")?.length() ?: 0) > 0) feats.put(JSONObject().put("type", "climate-hvac-modes").put("hvac_modes", c.optJSONArray("hvac_modes")))
            }
            "media-player" -> {
                if ((c.optJSONArray("media_controls")?.length() ?: 0) > 0) f("media-player-playback")
                if ((c.optJSONArray("volume_controls")?.length() ?: 0) > 0) f("media-player-volume-slider")
            }
            "number" -> f("numeric-input")
            "select" -> f("select-options")
            "vacuum" -> if ((c.optJSONArray("commands")?.length() ?: 0) > 0) feats.put(JSONObject().put("type", "vacuum-commands").put("commands", c.optJSONArray("commands")))
            "lock" -> f("lock-commands")
            "alarm-control-panel" -> f("alarm-modes")
            "humidifier" -> if (c.optBoolean("show_target_humidity_control")) f("target-humidity")
        }
        t.put("features", feats)
        if (c.optString("layout") == "vertical") t.put("vertical", true)
        when (c.optString("secondary_info")) {
            "last-changed" -> t.put("state_content", "last_changed")
            "last-updated" -> t.put("state_content", "last_updated")
            "none" -> t.put("hide_state", true)
        }
        c.optString("icon_color").takeIf { it.isNotBlank() }?.let { t.put("color", it) }
        return tile(t)
    }

    private fun chips(c: JSONObject): View? {
        val a = c.optJSONArray("chips") ?: return null
        val flow = FlowRow(ctx, center = c.optString("alignment") == "center")
        for (i in 0 until a.length()) {
            val ch = a.optJSONObject(i) ?: continue
            chip(ch)?.let { v ->
                flow.addView(v)
                if (ch.optString("type") == "conditional") visibility(ch.optJSONArray("conditions"), v)
            }
        }
        return if (flow.childCount == 0) null else flow
    }

    private fun chip(ch: JSONObject): View? {
        val type = ch.optString("type")
        if (type == "conditional") return ch.optJSONObject("chip")?.let { chip(it) }
        if (type == "spacer" || type == "menu") return null
        val id = ch.optString("entity")
        val box = FocusBox(ctx, dp(15f).toFloat(), 0x17FFFFFF)
        box.gravity = Gravity.CENTER_VERTICAL
        box.setPadding(dp(9f), dp(5f), dp(11f), dp(5f))
        val ic = box.ink(IconView(ctx, 14f), 1)
        val tx = box.ink(text(10.5f), 1)
        box.addView(ic)
        box.addView(tx, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(5f) })
        val v = vars(ch, id)
        when (type) {
            "back" -> {
                ic.icon = ch.optString("icon").ifBlank { "mdi:arrow-left" }
                tx.visibility = View.GONE
                box.clickable({ h.run(JSONObject().put("action", "navigate").put("navigation_path", ".."), null, "none") }, null)
                return box
            }
            "action" -> {
                ic.icon = ch.optString("icon").ifBlank { "mdi:flash" }
                tx.visibility = View.GONE
                LoveFmt.color(ch.optString("icon_color"))?.let { ic.setTextColor(it); box.keep(ic, true) }
                actions(box, ch, "", "none")
                return box
            }
            "template" -> {
                live(ch.optString("icon"), v) { ic.icon = it.trim().ifBlank { null }; ic.visibility = if (it.isBlank()) View.GONE else View.VISIBLE }
                if (!ch.has("icon")) ic.visibility = View.GONE
                live(ch.optString("icon_color").ifBlank { null }, v) { r -> LoveFmt.color(r)?.let { ic.setTextColor(it); box.keep(ic, true) } }
                live(ch.optString("content"), v) { tx.text = it.trim(); tx.visibility = if (it.isBlank()) View.GONE else View.VISIBLE }
                if (!ch.has("content")) tx.visibility = View.GONE
                actions(box, ch, id, if (id.isNotEmpty()) "more-info" else "none")
                return box
            }
            "weather" -> {
                actions(box, ch, id, "more-info")
                h.bind(listOf(id)) {
                    val st = h.st(id)
                    ic.icon = LoveFmt.weatherIcon(st?.state ?: "")
                    val t = st?.attrs?.optDouble("temperature", Double.NaN) ?: Double.NaN
                    tx.text = if (t.isNaN()) "" else LoveFmt.number(t.toString(), 0, "°")
                }
                return box
            }
        }
        if (id.isEmpty()) return null
        actions(box, ch, id, if (type == "light") "toggle" else "more-info")
        h.bind(listOf(id)) {
            val st = h.st(id)
            ic.icon = iconOf(id, st, ch.optString("icon"))
            val col = LoveFmt.color(ch.optString("icon_color"))
            val on = activeOf(id, st)
            ic.setTextColor(if (col != null) col else if (on && id.substringBefore('.') in ONOFF) LoveFmt.active(id, st) else C.TEXT)
            box.keep(ic, col != null || on)
            tx.text = when (ch.optString("content_info", "state")) {
                "name" -> nameOf(ch, id)
                "none" -> ""
                "last-changed" -> LoveFmt.ago(st?.changed ?: 0)
                else -> LoveFmt.state(id, st, h.meta)
            }
            tx.visibility = if (tx.text.isEmpty()) View.GONE else View.VISIBLE
        }
        return box
    }

    // ---------- Bubble Card ----------

    private fun bubble(c: JSONObject): View? {
        when (c.optString("card_type")) {
            "pop-up" -> {
                h.popup(c.optString("hash"), c.optJSONArray("cards") ?: JSONArray(), c.optString("name").ifBlank { null }, c.optString("icon").ifBlank { null })
                return null
            }
            "separator" -> return heading(JSONObject().put("heading", c.optString("name")).put("icon", c.optString("icon")).put("heading_style", "subtitle"))
            "horizontal-buttons-stack" -> {
                val flow = FlowRow(ctx, center = false)
                var i = 1
                while (c.has("${i}_link")) {
                    val box = FocusBox(ctx, dp(15f).toFloat(), 0x17FFFFFF)
                    box.gravity = Gravity.CENTER_VERTICAL
                    box.setPadding(dp(10f), dp(6f), dp(12f), dp(6f))
                    val ic = box.ink(IconView(ctx, 14f), 1)
                    ic.icon = c.optString("${i}_icon").ifBlank { "mdi:circle-small" }
                    box.addView(ic)
                    box.addView(box.ink(text(10.5f), 1).apply { text = c.optString("${i}_name") }, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(5f) })
                    val link = c.optString("${i}_link")
                    box.clickable({ h.run(JSONObject().put("action", "navigate").put("navigation_path", link), null, "none") }, null)
                    flow.addView(box)
                    i++
                }
                return if (flow.childCount == 0) null else flow
            }
            "button", "" -> {}
            "cover", "media-player", "climate", "select" -> {
                val t = JSONObject().put("type", "tile").put("entity", c.optString("entity"))
                    .put("name", c.optString("name")).put("icon", c.optString("icon"))
                val f = when (c.optString("card_type")) {
                    "cover" -> "cover-open-close"
                    "media-player" -> "media-player-playback"
                    "climate" -> "target-temperature"
                    else -> "select-options"
                }
                t.put("features", JSONArray().put(JSONObject().put("type", f)))
                return tile(t)
            }
            else -> return null
        }
        val id = c.optString("entity")
        val kind = c.optString("button_type", "switch")
        val ba = c.optJSONObject("button_action")
        val tap = ba?.optJSONObject("tap_action") ?: c.optJSONObject("tap_action")
        val hold = ba?.optJSONObject("hold_action") ?: c.optJSONObject("hold_action")
        if (kind == "slider" && id.isNotEmpty()) {
            val feat = if (id.startsWith("light.")) "light-brightness" else if (id.startsWith("cover.")) "cover-position"
            else if (id.startsWith("media_player.")) "media-player-volume-slider" else if (id.startsWith("fan.")) "fan-speed" else "numeric-input"
            val t = JSONObject().put("type", "tile").put("entity", id).put("name", c.optString("name")).put("icon", c.optString("icon"))
                .put("features", JSONArray().put(JSONObject().put("type", feat))).put("features_position", "inline")
            if (tap != null) t.put("tap_action", tap)
            if (hold != null) t.put("hold_action", hold)
            return tile(t)
        }
        val t = JSONObject().put("type", "tile").put("entity", id).put("name", c.optString("name")).put("icon", c.optString("icon"))
        if (tap != null) t.put("tap_action", tap) else t.put("tap_action", JSONObject().put("action", if (kind == "switch") "toggle" else "more-info"))
        if (hold != null) t.put("hold_action", hold)
        if (!c.optBoolean("show_state", kind != "name")) t.put("hide_state", true)
        val view = tile(t)
        // Bubble's own words for the state: a template
        c.optString("state_content").takeIf { it.contains("{") }?.let { tpl ->
            val stateV = findState(view)
            live(tpl, vars(c, id)) { r -> stateV?.text = r.trim() }
        }
        return view
    }

    /** The state line of a tile [v] made by [tile] (its second text). */
    private fun findState(v: View): TextView? {
        val found = ArrayList<TextView>()
        fun walk(x: View) {
            if (x is IconView) return
            if (x is TextView) found.add(x)
            if (x is ViewGroup) for (i in 0 until x.childCount) walk(x.getChildAt(i))
        }
        walk(v)
        return found.getOrNull(1)
    }

    // ---------- view badges ----------

    /** A badge at the top of a view: icon, name and state in a capsule. */
    fun badge(b: JSONObject): View? {
        val id = b.optString("entity")
        if (b.optString("type", "entity") != "entity" || id.isEmpty()) {
            if (b.optString("type").startsWith("custom:mushroom")) return b.optJSONArray("chips")?.let { chips(b) }
            return null
        }
        val box = FocusBox(ctx, dp(16f).toFloat(), 0x1FFFFFFF)
        box.gravity = Gravity.CENTER_VERTICAL
        box.setPadding(dp(10f), dp(6f), dp(12f), dp(6f))
        val ic = box.ink(IconView(ctx, 15f), 1)
        val texts = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val nameOnly = !b.optBoolean("show_state", true)
        val name = if (nameOnly) box.ink(text(11f, bold = true), 1) else box.ink(text(9f, C.TEXT3), 2)
        val state = box.ink(text(11f, bold = true), 1)
        if (b.optBoolean("show_icon", true)) box.addView(ic)
        if (b.optBoolean("show_name", false)) texts.addView(name)
        if (b.optBoolean("show_state", true)) texts.addView(state)
        if (texts.childCount > 0) box.addView(texts, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(7f) })
        val tap = b.optJSONObject("tap_action")
        box.clickable({ h.run(tap, id, "more-info") }, { b.optJSONObject("hold_action")?.let { h.run(it, id, "more-info") } ?: h.moreInfo(id) })
        h.bind(listOf(id)) {
            val st = h.st(id)
            ic.icon = iconOf(id, st, b.optString("icon"))
            val col = LoveFmt.color(b.optString("color"))
            ic.setTextColor(col ?: if (activeOf(id, st)) LoveFmt.active(id, st) else C.TEXT)
            box.keep(ic, true)
            name.text = nameOf(b, id)
            state.text = tileState(id, st, b.opt("state_content"))
        }
        return box
    }
}

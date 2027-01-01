package hu.otthon.launcher.home

import android.content.Context
import android.view.View
import android.widget.LinearLayout
import hu.otthon.launcher.base.Bg
import hu.otthon.launcher.base.Config
import hu.otthon.launcher.core.RoomLights
import hu.otthon.launcher.ha.HaApi
import hu.otthon.launcher.ui.C
import hu.otthon.launcher.ui.dp
import hu.otthon.launcher.ui.label
import org.json.JSONArray
import org.json.JSONObject

/**
 * The room's lamps as sliders, in the quick settings and in the Metro wall's lamp tile: all lamps
 * of the room, then the chosen ones. It asks and tells Home Assistant while it is on the screen.
 * [fallback]: where the cursor goes when its lamp is no longer among the rows.
 */
internal class LampRows(ctx: Context, private val cfg: Config, private val ha: HaApi, private val fallback: () -> View?) : LinearLayout(ctx) {
    private val sliders = LinkedHashMap<String, LampSlider>()
    /** Told when the rows are there, or others than before. */
    var onRows: () -> Unit = {}

    init { orientation = VERTICAL }

    companion object {
        private const val ALL = ""
        /** The lamps as they were last seen: shown at once, until Home Assistant answers. */
        var last: RoomLights? = null
            private set

        /** Background thread. Null: no answer. */
        fun ask(cfg: Config, ha: HaApi): RoomLights? = try {
            RoomLights.parse(ha.template(RoomLights.question(cfg.adbEntity ?: "", cfg.quickLights.map { it.entity })))
        } catch (e: Exception) {
            android.util.Log.w("OtthonQuick", "lights: no answer from Home Assistant", e)
            null
        }

        /** Main thread. */
        fun remember(r: RoomLights) { last = r }
    }

    fun start() {
        last?.let { show(it, 0L) }
        askNow()
    }

    private fun below(gap: Float) = LayoutParams(-1, -2).apply { topMargin = context.dp(gap) }

    private fun askNow() {
        val asked = android.os.SystemClock.elapsedRealtime()
        Bg.run({ ask(cfg, ha) }) { r ->
            if (!isAttachedToWindow) return@run
            if (r != null) { last = r; show(r, asked) }
            else if (sliders.isEmpty()) {
                removeAllViews()
                addView(context.label("Couldn't reach Home Assistant", 12f, C.TEXT3), below(11f))
            }
        }
    }

    /** The lamp is asked again when it has had time to get there. */
    private fun askSoon() {
        postDelayed({ if (isAttachedToWindow) askNow() }, 1700)
    }

    /** Rows that are there already only change. */
    private fun show(r: RoomLights, asked: Long) {
        val keys = (if (r.total > 0) listOf(ALL) else emptyList()) + r.lamps.map { it.entity }
        if (sliders.keys.toList() != keys) {
            val focused = sliders.entries.firstOrNull { it.value.isFocused }?.key
            removeAllViews()
            sliders.clear()
            if (keys.isEmpty()) return
            addView(context.label(r.name.ifBlank { "Lights" }, 12f, C.TEXT2, bold = true), below(11f))
            if (r.total > 0) add(ALL, "All lights", true) { slider -> switchAll(slider) }.onSet = { _, by -> dimAll(by) }
            for (l in r.lamps) {
                val name = cfg.quickLights.firstOrNull { it.entity == l.entity }?.label?.takeIf { it.isNotBlank() } ?: l.name
                add(l.entity, name, l.dims) { slider -> switchOne(l.entity, slider) }.onSet = { pct, _ -> dimOne(l.entity, pct, l.dims) }
            }
            if (focused != null) (sliders[focused] ?: fallback())?.requestFocus()
            onRows()
        }
        sliders[ALL]?.show(r.pct, asked) { p -> if (p == 0) "Off" else if (r.on.isEmpty()) "$p%" else "${r.on.size} of ${r.total} on" }
        for (l in r.lamps) sliders[l.entity]?.show(l.pct, asked)
    }

    private fun add(key: String, name: String, dims: Boolean, onClick: (LampSlider) -> Unit): LampSlider {
        val s = LampSlider(context, name, dims)
        s.setOnClickListener { onClick(s) }
        addView(s, LayoutParams(-1, context.dp(33f)).apply { topMargin = context.dp(QuickLook.GAP) })
        sliders[key] = s
        return s
    }

    private fun light(service: String, data: JSONObject) {
        Bg.run({ ha.call("light", service, data) }) { askSoon() }
    }

    private fun switchOne(entity: String, s: LampSlider) {
        val on = s.pct == 0
        // how bright it comes on is the lamp's own matter: full until it tells
        s.expect(if (on) 100 else 0)
        light(if (on) "turn_on" else "turn_off", JSONObject().put("entity_id", entity))
    }

    private fun dimOne(entity: String, pct: Int, dims: Boolean) {
        val data = JSONObject().put("entity_id", entity)
        if (pct == 0) light("turn_off", data) else light("turn_on", if (dims) data.put("brightness_pct", pct) else data)
    }

    private fun switchAll(s: LampSlider) {
        val r = last ?: return
        val on = s.pct == 0
        s.expect(if (on) 100 else 0)
        light(if (on) "turn_on" else "turn_off", JSONObject().put("area_id", r.area))
    }

    /** Only the lit lamps get brighter or dimmer, each from where it is; with none lit, all come on. */
    private fun dimAll(by: Int) {
        val r = last ?: return
        if (r.on.isEmpty()) { if (by > 0) light("turn_on", JSONObject().put("area_id", r.area).put("brightness_pct", by)) }
        else light("turn_on", JSONObject().put("entity_id", JSONArray(r.on)).put("brightness_step_pct", by))
    }
}

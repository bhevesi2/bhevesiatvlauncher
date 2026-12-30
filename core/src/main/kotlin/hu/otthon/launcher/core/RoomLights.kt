package hu.otthon.launcher.core

import org.json.JSONArray
import org.json.JSONObject

/** The lamps of the TV's room as the quick settings show them, asked from Home Assistant in one question. */
class RoomLights(
    val area: String,
    val name: String,
    /** Every single lamp of the room (a group is not counted beside its own lamps). */
    val total: Int,
    /** The ones that are on now. */
    val on: List<String>,
    /** How bright the lit ones are on average, 0..100. */
    val pct: Int,
    val lamps: List<Lamp>
) {
    /** One lamp or group. [dims]: its brightness can be set, not only on and off. */
    class Lamp(val entity: String, val name: String, val on: Boolean, val pct: Int, val dims: Boolean)

    companion object {
        /**
         * The question: the lamps of the room that [tv] is in, and the [chosen] ones; without a
         * choice the room's first four light groups.
         */
        fun question(tv: String, chosen: List<String>): String =
            "{% set a = area_id('$tv') %}{% set ls = (area_entities(a) | select('match', 'light\\.') | list) if a else [] %}" +
                "{% set c = namespace(l=${JSONArray(chosen)}, groups=[], single=[], on=[], sum=0, o=[]) %}" +
                "{% for l in ls %}{% set m = state_attr(l, 'group_entities') or state_attr(l, 'entity_id') or [] %}" +
                "{% if m %}{% set c.groups = c.groups + [l] %}{% endif %}" +
                "{% if not (m | select('in', ls) | list) %}{% set c.single = c.single + [l] %}" +
                "{% if is_state(l, 'on') %}{% set c.on = c.on + [l] %}{% set c.sum = c.sum + (state_attr(l, 'brightness') or 255) %}{% endif %}{% endif %}{% endfor %}" +
                "{% if not c.l %}{% set c.l = c.groups[:4] %}{% endif %}" +
                "{% for l in c.l %}{% set c.o = c.o + [{'id': l, 'name': state_attr(l, 'friendly_name') or l, 'on': is_state(l, 'on'), " +
                "'pct': ((state_attr(l, 'brightness') or 0) / 2.55) | round(0) | int, " +
                "'dims': (state_attr(l, 'supported_color_modes') or ['brightness']) != ['onoff']}] %}{% endfor %}" +
                "{{ {'area': a or '', 'name': (area_name(a) or '') if a else '', 'total': c.single | length, 'on': c.on, " +
                "'pct': (c.sum / (c.on | length) / 2.55) | round(0) | int if c.on else 0, 'lamps': c.o} | tojson }}"

        /** The answer; throws when it is not one. */
        fun parse(answer: String): RoomLights {
            val o = JSONObject(answer)
            val on = o.optJSONArray("on") ?: JSONArray()
            val lamps = o.optJSONArray("lamps") ?: JSONArray()
            return RoomLights(o.optString("area"), o.optString("name"), o.optInt("total"),
                (0 until on.length()).map { on.getString(it) }, o.optInt("pct"),
                (0 until lamps.length()).map { lamps.getJSONObject(it) }.map { l ->
                    val lit = l.optBoolean("on")
                    val pct = l.optInt("pct")
                    // a lamp that is on without telling how bright: full
                    Lamp(l.getString("id"), l.optString("name"), lit, if (!lit) 0 else if (pct > 0) pct else 100, l.optBoolean("dims", true))
                })
        }

        /** The next brightness on a press of ◀ or ▶: by five, by ten while the button is held. */
        fun step(pct: Int, up: Boolean, dims: Boolean, held: Boolean): Int = when {
            !dims -> if (up) 100 else 0
            else -> (pct + (if (held) 10 else 5) * (if (up) 1 else -1)).coerceIn(0, 100)
        }
    }
}

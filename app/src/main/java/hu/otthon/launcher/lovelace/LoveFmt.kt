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
import hu.otthon.launcher.ui.C
import hu.otthon.launcher.base.Fmt
import hu.otthon.launcher.base.Lang
import hu.otthon.launcher.scenery.eye
import hu.otthon.launcher.ui.weatherIcon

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

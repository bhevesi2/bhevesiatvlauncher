package hu.otthon.launcher.base

import hu.otthon.launcher.core.Lang
import org.json.JSONObject
import java.util.Locale

/** Turns Home Assistant states into short, readable text. */
object Fmt {
    fun num(v: Double, unit: String = ""): String {
        val a = Math.abs(v)
        val english = when {
            a >= 100 || v == Math.floor(v) -> String.format(Locale.US, "%,d", Math.round(v)).replace(',', ' ')
            a >= 1 -> String.format(Locale.US, "%.1f", v).removeSuffix(".0")
            else -> String.format(Locale.US, "%.2f", v).trimEnd('0').trimEnd('.')
        }
        // Hungarian writes a decimal comma
        val txt = if (Lang.hu) english.replace('.', ',') else english
        return when {
            unit.isEmpty() -> txt
            unit.startsWith("°") -> "$txt°"
            unit == "%" -> "$txt%"
            else -> "$txt $unit"
        }
    }

    /** A door that stands open: a state, not the button "Open", which the word list translates. */
    val open: String get() = if (Lang.hu) "Nyitva" else "Open"

    private fun words(s: String) = s.replace('_', ' ').replaceFirstChar { it.uppercase() }

    fun isOn(domain: String, state: String): Boolean = when (domain) {
        "switch", "light", "input_boolean", "fan", "binary_sensor", "automation" -> state == "on"
        "vacuum" -> state == "cleaning"
        "climate" -> state != "off"
        else -> false
    }

    fun value(entity: String, s: JSONObject): String {
        val state = s.optString("state", "")
        val a = s.optJSONObject("attributes") ?: JSONObject()
        val domain = entity.substringBefore('.')
        if (state == "unavailable" || state == "unknown" || state.isEmpty()) return "–"
        return when (domain) {
            "climate" -> {
                val cur = a.optDouble("current_temperature", Double.NaN)
                val target = a.optDouble("temperature", Double.NaN)
                val action = a.optString("hvac_action", "")
                val parts = ArrayList<String>()
                if (!cur.isNaN()) parts.add(num(cur, "°"))
                if (!target.isNaN() && state != "off") parts.add("→ " + num(target, "°"))
                if (state == "off") parts.add("off") else if (action.isNotEmpty()) parts.add("· $action")
                parts.joinToString(" ")
            }
            "binary_sensor" -> {
                val on = state == "on"
                when (a.optString("device_class", "")) {
                    "door", "garage_door", "window", "opening" -> if (on) open else "Closed"
                    "lock" -> if (on) "Unlocked" else "Locked"
                    "motion", "occupancy", "presence" -> if (on) "Detected" else if (Lang.hu) "Nincs észlelés" else "Clear"
                    "connectivity" -> if (on) "Connected" else "Offline"
                    "problem", "safety", "smoke", "gas", "moisture", "tamper" -> if (on) "Alert" else "OK"
                    else -> if (on) "On" else "Off"
                }
            }
            "switch", "light", "input_boolean", "fan", "automation" -> if (state == "on") "On" else "Off"
            "person", "device_tracker" -> when (state) { "home" -> "Home"; "not_home" -> "Away"; else -> words(state) }
            "weather" -> {
                val t = a.optDouble("temperature", Double.NaN)
                (if (!t.isNaN()) num(t, "°") + " " else "") + words(state)
            }
            "scene", "script", "button", "input_button" -> "Run"
            else -> {
                val unit = a.optString("unit_of_measurement", "")
                val n = state.toDoubleOrNull()
                if (n != null) num(n, unit) else words(state)
            }
        }
    }

    fun chip(item: HaItem, s: JSONObject): String {
        val v = value(item.entity, s)
        // the value in words translated by itself: with the label before it no phrase would match
        if (item.label.isBlank()) return v
        val said = Lang.tr(v)
        // in Hungarian a word after another one starts small: "Kapu zárva"
        val word = Lang.hu && said.drop(1).none { it.isUpperCase() || it.isDigit() }
        return item.label + " " + if (word) said.replaceFirstChar { it.lowercase() } else said
    }
}

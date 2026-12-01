package hu.otthon.launcher.base

import org.json.JSONArray
import org.json.JSONObject

/**
 * One setting in the settings file: where it is (a key, or "group/key" inside an object), its type,
 * its default, and how the stored value maps to it. [Config] reads with [get], the settings screen
 * writes with [put], so each key is spelled once, in [Schema], and a typo is a compile error.
 * A missing key or a value of the wrong type gives the default.
 */
class Pref<T>(
    val path: String,
    val default: T,
    private val read: (JSONObject, String) -> T?,
    private val write: (T) -> Any?
) {
    private val group = path.substringBefore('/', "")
    val key: String = path.substringAfter('/')

    private fun holder(json: JSONObject, make: Boolean): JSONObject? = when {
        group.isEmpty() -> json
        make -> json.optJSONObject(group) ?: JSONObject().also { json.put(group, it) }
        else -> json.optJSONObject(group)
    }

    fun get(json: JSONObject): T {
        val h = holder(json, false) ?: return default
        if (!h.has(key) || h.isNull(key)) return default
        return read(h, key) ?: default
    }

    fun put(json: JSONObject, value: T) {
        val v = write(value)
        if (v == null) clear(json) else holder(json, true)!!.put(key, v)
    }

    fun clear(json: JSONObject) {
        holder(json, false)?.remove(key)
    }

    companion object {
        private fun bool(h: JSONObject, k: String): Boolean? = when (val v = h.opt(k)) {
            is Boolean -> v
            is String -> v.lowercase().toBooleanStrictOrNull()
            else -> null
        }

        private fun number(h: JSONObject, k: String): Double? = when (val v = h.opt(k)) {
            is Number -> v.toDouble()
            is String -> v.trim().toDoubleOrNull()
            else -> null
        }

        fun flag(path: String, default: Boolean) = Pref(path, default, ::bool) { it }

        fun int(path: String, default: Int, range: IntRange) =
            Pref(path, default, { h, k -> number(h, k)?.toInt()?.coerceIn(range) }) { it }

        fun double(path: String, default: Double) = Pref(path, default, ::number) { it }

        /** A fraction kept to two decimals (0.7, not 0.69999). */
        fun fraction(path: String, default: Float) =
            Pref(path, default, { h, k -> number(h, k)?.toFloat()?.coerceIn(0f, 1f) }) { Math.round(it * 100) / 100.0 }

        /** Text, cleaned by [clean]; blank after cleaning gives the default. */
        fun text(path: String, default: String, clean: (String) -> String = { it }) =
            Pref(path, default, { h, k -> clean(h.optString(k, "")).ifBlank { null } }) { it }

        /** Optional text: null when missing or blank, and writing null removes it. */
        fun optional(path: String, clean: (String) -> String? = { it }) =
            Pref<String?>(path, null, { h, k -> clean(h.optString(k, ""))?.ifBlank { null } }) { it?.ifBlank { null } }

        /** One of [options]; anything else gives the default. */
        fun choice(path: String, default: String, options: Collection<String>) =
            Pref(path, default, { h, k -> h.optString(k, "").takeIf { it in options } }) { it }

        /** A yes/no kept as one of two words ("24"/"12", "center"/"left"). Any other word is the default. */
        fun named(path: String, default: Boolean, yes: String, no: String) =
            Pref(path, default, { h, k -> when (h.optString(k, "")) { yes -> true; no -> false; else -> null } }) { if (it) yes else no }

        /** A list of words, kept as a JSON array. */
        fun words(path: String) = Pref<List<String>>(path, emptyList(), { h, k ->
            h.optJSONArray(k)?.let { a -> (0 until a.length()).mapNotNull { a.optString(it, "").ifBlank { null } } }
        }) { list -> JSONArray().apply { list.forEach { put(it) } } }
    }
}

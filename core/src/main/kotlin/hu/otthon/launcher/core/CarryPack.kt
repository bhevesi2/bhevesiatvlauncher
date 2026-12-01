package hu.otthon.launcher.core

import org.json.JSONArray
import org.json.JSONObject

/**
 * The settings and stored values packed into one file to carry to a new install (or back after
 * the app's data was cleared), and read back. What belongs to the one install stays behind.
 */
object CarryPack {
    /** Stored values that belong to this one install and must not be carried. */
    private val SKIP = setOf("local_adb", "local_adb_asked", "front", "front_app", "restarts", "restarts_at", "update_checked", "update_name")

    /** The settings and the stored values as one JSON object. */
    fun pack(config: JSONObject, prefs: Map<String, *>): JSONObject {
        val p = JSONObject()
        for ((k, v) in prefs) {
            if (k in SKIP || v == null) continue
            val e = when (v) {
                is String -> JSONObject().put("t", "s").put("v", v)
                is Boolean -> JSONObject().put("t", "b").put("v", v)
                is Int -> JSONObject().put("t", "i").put("v", v)
                is Long -> JSONObject().put("t", "l").put("v", v)
                is Float -> JSONObject().put("t", "f").put("v", v.toDouble())
                is Set<*> -> JSONObject().put("t", "ss").put("v", JSONArray(v.map { it.toString() }))
                else -> continue
            }
            p.put(k, e)
        }
        return JSONObject().put("v", 1).put("config", config).put("prefs", p)
    }

    /** One stored value to put back: its key, its kind ("s", "b", "i", "l", "f", "ss") and its value. */
    class Value(val key: String, val kind: String, val value: Any)

    /** The stored values in a carried file, ready to put back. */
    fun values(carried: JSONObject): List<Value> {
        val out = ArrayList<Value>()
        val p = carried.optJSONObject("prefs") ?: return out
        for (k in p.keys()) {
            if (k in SKIP) continue
            val e = p.optJSONObject(k) ?: continue
            val v: Any = when (e.optString("t")) {
                "s" -> e.optString("v")
                "b" -> e.optBoolean("v")
                "i" -> e.optInt("v")
                "l" -> e.optLong("v")
                "f" -> e.optDouble("v").toFloat()
                "ss" -> e.optJSONArray("v")?.let { a -> (0 until a.length()).map { a.optString(it) }.toSet() } ?: continue
                else -> continue
            }
            out.add(Value(k, e.optString("t"), v))
        }
        return out
    }
}

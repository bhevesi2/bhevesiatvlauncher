package hu.otthon.launcher.core

import org.json.JSONObject

/** Where a film was left: position and length (ms), seen to the end, and when that was. */
data class Watch(val position: Long, val duration: Long, val watched: Boolean, val at: Long)

/**
 * What each TV writes to the Network Storage of the films watched on it: one file for every TV, so
 * two of them never write over each other; every TV reads all the files, the latest word counts.
 */
object WatchLog {
    fun write(files: Map<String, Watch>): String {
        val o = JSONObject()
        for ((path, w) in files) o.put(path, org.json.JSONArray().put(w.position).put(w.duration).put(if (w.watched) 1 else 0).put(w.at))
        return JSONObject().put("version", 1).put("files", o).toString()
    }

    /** Nothing when it cannot be read. */
    fun read(text: String): Map<String, Watch> = try {
        val o = JSONObject(text).getJSONObject("files")
        val out = HashMap<String, Watch>()
        for (k in o.keys()) {
            val a = o.optJSONArray(k) ?: continue
            if (a.length() >= 4) out[k] = Watch(a.optLong(0), a.optLong(1), a.optInt(2) == 1, a.optLong(3))
        }
        out
    } catch (e: org.json.JSONException) { emptyMap() }

    /** The latest of each film, the paths in small letters (a share does not mind them). [now]: a TV whose clock runs ahead does not win for ever. */
    fun merge(all: List<Map<String, Watch>>, now: Long): Map<String, Watch> {
        val out = HashMap<String, Watch>()
        for (m in all) for ((path, w) in m) {
            val k = path.lowercase()
            val x = if (w.at > now) w.copy(at = now) else w
            if (x.at > (out[k]?.at ?: 0L)) out[k] = x
        }
        return out
    }
}

package hu.otthon.launcher.core

import org.json.JSONObject

/**
 * What the launcher has to know of Magnus, the house's own music server, that needs no Android:
 * where it may be, and how its answers read on the screen. The app interface of the server is
 * plain HTTP on the home network; a device is let in once with a six-digit code from its web page.
 */
object Magnus {
    /** Of Magnus Symphonia (the server of its own) and of Magnus Concert (inside Home Assistant). */
    val PORTS = listOf(5580, 5590)
    /** A server asked "who is here?" on this UDP port tells its name and its real port. */
    const val FIND_PORT = 5580
    const val FIND_WORD = "magnus-brio?"
    /** The name of the player without a name of its own: the streamer at the DAC. */
    const val STREAMER = "Magnus Fluvius"

    /** The addresses to try for what was typed: "192.168.1.20", with or without http:// and a port. */
    fun addresses(typed: String): List<String> {
        val host = typed.trim().removePrefix("http://").trimEnd('/')
        if (host.isEmpty() || host.any { it.isWhitespace() || it == '/' || it == '@' }) return emptyList()
        return (if (':' in host) listOf(host) else PORTS.map { "$host:$it" }).map { "http://$it" }
    }

    /** A greeting of a server, or null: something else lives at that address. */
    fun hello(text: String): JSONObject? =
        try { JSONObject(text).takeIf { it.optInt("magnus") == 1 } } catch (e: Exception) { null }

    /** The peaks of a track, 0 to 1: the server sends two hexadecimal digits for each part of it. */
    fun wave(hex: String): FloatArray {
        val n = hex.length / 2
        val out = FloatArray(n)
        for (i in 0 until n) out[i] = (hex.substring(2 * i, 2 * i + 2).toIntOrNull(16) ?: return FloatArray(0)) / 255f
        return out
    }

    /** [wave] in [bars] bars (the highest peak of each), the loudest of them 1. */
    fun bars(wave: FloatArray, bars: Int): FloatArray {
        if (wave.isEmpty() || bars <= 0) return FloatArray(0)
        val out = FloatArray(bars) { i ->
            val from = i * wave.size / bars
            val to = maxOf(from + 1, (i + 1) * wave.size / bars)
            var top = 0f
            for (k in from until minOf(to, wave.size)) top = maxOf(top, wave[k])
            top
        }
        val top = out.maxOrNull() ?: 0f
        return if (top <= 0f) FloatArray(0) else FloatArray(bars) { out[it] / top }
    }

    /** What the player plays, in the words of its file: "FLAC · 96 kHz · 24 bit". */
    fun quality(track: JSONObject): String =
        (listOf(track.optString("kind")) + track.optString("detail").split(" / ", ", "))
            .map { it.trim() }.filter { it.isNotEmpty() }.distinct()
            .joinToString(" · ")

    /** What happens to the music on its way to the DAC: "Bit-perfect", "To DSD256", or nothing worth a word. */
    fun way(state: JSONObject): String {
        val p = state.optJSONObject("path") ?: return ""
        if (p.optBoolean("exact")) return "Bit-perfect"
        return p.optString("work").substringBefore(':').trim()
    }

    /** The tracks after the one that plays, as far as the order is known. */
    fun next(state: JSONObject, queue: List<JSONObject>): JSONObject? {
        if (state.optBoolean("live")) return null
        val at = state.optInt("index")
        return when (state.optString("repeat")) {
            "one" -> null
            "all" -> if (queue.size > 1) queue.getOrNull((at + 1) % queue.size) else null
            else -> queue.getOrNull(at + 1)
        }
    }
}

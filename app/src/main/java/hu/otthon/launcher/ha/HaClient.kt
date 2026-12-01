package hu.otthon.launcher.ha

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.util.JsonReader
import android.util.JsonToken
import org.json.JSONObject
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant
import java.time.OffsetDateTime
import java.util.Locale
import java.util.concurrent.Executors

data class EntityInfo(val id: String, val name: String, val state: String) {
    val domain: String get() = id.substringBefore('.')
}

data class Forecast(val time: Long, val condition: String, val hi: Double, val lo: Double, val rain: Double = Double.NaN)

/**
 * Whether [url] is on the same server as [base]: the same scheme, host and port, compared as
 * parts, not as text ("http://ha:8123@elsewhere/" starts like "http://ha:8123" but is elsewhere).
 */
fun sameOrigin(url: String, base: String): Boolean = try {
    val a = java.net.URI(url)
    val b = java.net.URI(base)
    fun port(u: java.net.URI) = if (u.port != -1) u.port else if (u.scheme.equals("https", true)) 443 else 80
    a.scheme.equals(b.scheme, true) && a.rawUserInfo == null && a.host != null &&
        a.host.equals(b.host, true) && port(a) == port(b)
} catch (e: Exception) { false }

/** Minimal Home Assistant REST client. Call only from background threads. */
class HaClient(private val base: String, private val token: String) {

    private fun open(path: String, readMs: Int = 6000): HttpURLConnection {
        val foreign = path.startsWith("http") && !sameOrigin(path, base)
        val url = if (path.startsWith("http")) path else base + path
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 4000
        c.readTimeout = readMs
        // the token is for Home Assistant only: a picture hosted elsewhere must not receive it
        if (!foreign) c.setRequestProperty("Authorization", "Bearer $token")
        c.setRequestProperty("Content-Type", "application/json")
        return c
    }

    private fun getJson(path: String): JSONObject {
        val c = open(path)
        try {
            if (c.responseCode != 200) throw IllegalStateException("HTTP ${c.responseCode}")
            return JSONObject(c.inputStream.bufferedReader().readText())
        } finally {
            c.disconnect()
        }
    }

    fun state(entity: String): JSONObject = getJson("/api/states/$entity")

    fun call(domain: String, service: String, entity: String) {
        call(domain, service, JSONObject().put("entity_id", entity))
    }

    fun call(domain: String, service: String, data: JSONObject, readMs: Int = 6000) {
        val c = open("/api/services/$domain/$service", readMs)
        try {
            c.requestMethod = "POST"
            c.doOutput = true
            c.outputStream.use { it.write(data.toString().toByteArray()) }
            val code = c.responseCode
            if (code !in 200..299) throw IllegalStateException("HTTP $code")
        } finally {
            c.disconnect()
        }
    }

    /** Fires an event on Home Assistant's event bus (POST /api/events/<type>). */
    fun fireEvent(type: String, data: JSONObject) {
        val c = open("/api/events/$type")
        try {
            c.requestMethod = "POST"
            c.doOutput = true
            c.outputStream.use { it.write(data.toString().toByteArray()) }
            val code = c.responseCode
            if (code !in 200..299) throw IllegalStateException("HTTP $code")
        } finally {
            c.disconnect()
        }
    }

    /**
     * Sets the state of an entity of the launcher's own (POST /api/states): Home Assistant shows
     * it like any sensor until it restarts, so it is sent again now and then.
     */
    fun setState(entity: String, state: String, attributes: JSONObject) {
        val c = open("/api/states/$entity")
        try {
            c.requestMethod = "POST"
            c.doOutput = true
            c.outputStream.use { it.write(JSONObject().put("state", state).put("attributes", attributes).toString().toByteArray()) }
            val code = c.responseCode
            if (code !in 200..299) throw IllegalStateException("HTTP $code")
        } finally {
            c.disconnect()
        }
    }

    /** Calls a service that answers with data (Music Assistant's library, search) and returns that answer. */
    fun callResponse(domain: String, service: String, data: JSONObject, readMs: Int = 15000): JSONObject {
        val c = open("/api/services/$domain/$service?return_response", readMs)
        try {
            c.requestMethod = "POST"
            c.doOutput = true
            c.outputStream.use { it.write(data.toString().toByteArray()) }
            val code = c.responseCode
            if (code !in 200..299) throw IllegalStateException("HTTP $code")
            val j = JSONObject(c.inputStream.bufferedReader().readText())
            return j.optJSONObject("service_response") ?: JSONObject()
        } finally {
            c.disconnect()
        }
    }

    /** Renders a template in Home Assistant and returns the text. Needs an administrator's token. */
    fun template(template: String): String {
        val c = open("/api/template", 10000)
        try {
            c.requestMethod = "POST"
            c.doOutput = true
            c.outputStream.use { it.write(JSONObject().put("template", template).toString().toByteArray()) }
            if (c.responseCode != 200) throw IllegalStateException("HTTP ${c.responseCode}")
            return c.inputStream.bufferedReader().readText()
        } finally {
            c.disconnect()
        }
    }

    /** Server info: version, latitude, longitude. Throws if the API does not answer. */
    fun config(): JSONObject = getJson("/api/config")

    fun ping(): String = config().optString("version", "?")

    /** Every entity with its friendly name and state, read as a stream to keep memory low. */
    fun states(): List<EntityInfo> {
        val c = open("/api/states", 20000)
        try {
            if (c.responseCode != 200) throw IllegalStateException("HTTP ${c.responseCode}")
            val out = ArrayList<EntityInfo>(2048)
            JsonReader(InputStreamReader(c.inputStream, Charsets.UTF_8)).use { r ->
                r.beginArray()
                while (r.hasNext()) {
                    var id = ""
                    var state = ""
                    var name = ""
                    r.beginObject()
                    while (r.hasNext()) {
                        when (r.nextName()) {
                            "entity_id" -> id = str(r)
                            "state" -> state = str(r)
                            "attributes" -> {
                                r.beginObject()
                                while (r.hasNext()) {
                                    if (r.nextName() == "friendly_name" && r.peek() == JsonToken.STRING) name = r.nextString()
                                    else r.skipValue()
                                }
                                r.endObject()
                            }
                            else -> r.skipValue()
                        }
                    }
                    r.endObject()
                    if (id.isNotEmpty()) out.add(EntityInfo(id, name.ifBlank { id.substringAfter('.') }, state))
                }
            }
            return out
        } finally {
            c.disconnect()
        }
    }

    private fun str(r: JsonReader): String = when (r.peek()) {
        JsonToken.NULL -> { r.nextNull(); "" }
        JsonToken.STRING, JsonToken.NUMBER -> r.nextString()
        JsonToken.BOOLEAN -> r.nextBoolean().toString()
        else -> { r.skipValue(); "" }
    }

    /** State changes of one entity over the last [hours], oldest first. */
    fun history(entity: String, hours: Int): List<Pair<Long, String>> {
        val end = Instant.now()
        val start = end.minusSeconds(hours * 3600L)
        val path = "/api/history/period/$start?filter_entity_id=$entity&end_time=$end&minimal_response&no_attributes"
        val c = open(path, 45000)
        try {
            if (c.responseCode != 200) throw IllegalStateException("HTTP ${c.responseCode}")
            val out = ArrayList<Pair<Long, String>>(1024)
            JsonReader(InputStreamReader(c.inputStream, Charsets.UTF_8)).use { r ->
                r.beginArray()
                if (r.hasNext()) {
                    r.beginArray()
                    while (r.hasNext()) {
                        var s = ""
                        var t = ""
                        r.beginObject()
                        while (r.hasNext()) {
                            when (r.nextName()) {
                                "state" -> s = str(r)
                                "last_changed" -> t = str(r)
                                else -> r.skipValue()
                            }
                        }
                        r.endObject()
                        if (t.isNotEmpty()) {
                            val ms = try { OffsetDateTime.parse(t).toInstant().toEpochMilli() } catch (e: Exception) { 0L }
                            if (ms > 0) out.add(Pair(ms, s))
                        }
                    }
                }
            }
            return out
        } finally {
            c.disconnect()
        }
    }

    /** Calendars: entity id and name. */
    fun calendars(): List<Pair<String, String>> {
        val c = open("/api/calendars")
        try {
            if (c.responseCode != 200) throw IllegalStateException("HTTP ${c.responseCode}")
            val arr = org.json.JSONArray(c.inputStream.bufferedReader().readText())
            return (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                Pair(o.optString("entity_id"), o.optString("name"))
            }
        } finally {
            c.disconnect()
        }
    }

    data class Event(val summary: String, val start: java.time.LocalDateTime, val allDay: Boolean, val calendar: String)

    /** Events of a calendar between two times, in the TV's time zone. */
    fun events(calendar: String, name: String, from: Instant, to: Instant): List<Event> {
        val c = open("/api/calendars/$calendar?start=$from&end=$to", 10000)
        try {
            if (c.responseCode != 200) throw IllegalStateException("HTTP ${c.responseCode}")
            val arr = org.json.JSONArray(c.inputStream.bufferedReader().readText())
            val zone = java.time.ZoneId.systemDefault()
            return (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val st = o.optJSONObject("start") ?: return@mapNotNull null
                val date = st.optString("date", "")
                val time = st.optString("dateTime", "")
                val start = when {
                    date.isNotBlank() -> java.time.LocalDate.parse(date).atStartOfDay()
                    time.isNotBlank() -> OffsetDateTime.parse(time).atZoneSameInstant(zone).toLocalDateTime()
                    else -> return@mapNotNull null
                }
                Event(o.optString("summary", ""), start, date.isNotBlank(), name)
            }
        } finally {
            c.disconnect()
        }
    }

    data class TodoItem(val uid: String, val summary: String)

    /** Items still to do on a to-do list. */
    fun todoItems(entity: String): List<TodoItem> {
        val c = open("/api/services/todo/get_items?return_response", 10000)
        try {
            c.requestMethod = "POST"
            c.doOutput = true
            val body = JSONObject().put("entity_id", entity).put("status", org.json.JSONArray().put("needs_action"))
            c.outputStream.use { it.write(body.toString().toByteArray()) }
            if (c.responseCode != 200) throw IllegalStateException("HTTP ${c.responseCode}")
            val root = JSONObject(c.inputStream.bufferedReader().readText())
            val arr = root.optJSONObject("service_response")?.optJSONObject(entity)?.optJSONArray("items") ?: return emptyList()
            return (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                TodoItem(o.optString("uid"), o.optString("summary"))
            }
        } finally {
            c.disconnect()
        }
    }

    /** Daily forecast from a weather entity. */
    fun forecast(entity: String): List<Forecast> = forecast(entity, "daily")

    /** Forecast of a weather entity: "daily" or "hourly". */
    fun forecast(entity: String, type: String): List<Forecast> {
        val c = open("/api/services/weather/get_forecasts?return_response", 12000)
        try {
            c.requestMethod = "POST"
            c.doOutput = true
            val body = JSONObject().put("entity_id", entity).put("type", type)
            c.outputStream.use { it.write(body.toString().toByteArray()) }
            if (c.responseCode != 200) throw IllegalStateException("HTTP ${c.responseCode}")
            val root = JSONObject(c.inputStream.bufferedReader().readText())
            val arr = root.optJSONObject("service_response")?.optJSONObject(entity)?.optJSONArray("forecast")
                ?: return emptyList()
            val out = ArrayList<Forecast>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val ms = try { OffsetDateTime.parse(o.optString("datetime")).toInstant().toEpochMilli() } catch (e: Exception) { continue }
                out.add(Forecast(ms, o.optString("condition", ""), o.optDouble("temperature", Double.NaN), o.optDouble("templow", Double.NaN), o.optDouble("precipitation", Double.NaN)))
            }
            return out
        } finally {
            c.disconnect()
        }
    }

    /** Fetches an image; with maxW > 0 it is downsampled to roughly that width. */
    fun bitmap(path: String, maxW: Int = 0, readMs: Int = 6000): Bitmap? {
        val c = open(path, readMs)
        try {
            if (c.responseCode != 200) return null
            val bytes = c.inputStream.use { it.readBytes() }
            if (maxW <= 0) return BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            var sample = 1
            while (bounds.outWidth / (sample * 2) >= maxW) sample *= 2
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        } finally {
            c.disconnect()
        }
    }
}

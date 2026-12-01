package hu.otthon.launcher.ha

import android.graphics.Bitmap
import org.json.JSONObject
import java.time.Instant

/**
 * What the launcher asks of Home Assistant. [HaClient] does it over the REST API; the screens only
 * see this, and get it from [Ha.connect], so a test can answer in Home Assistant's place.
 */
interface HaApi {
    fun state(entity: String): JSONObject

    fun call(domain: String, service: String, entity: String) {
        call(domain, service, JSONObject().put("entity_id", entity))
    }

    fun call(domain: String, service: String, data: JSONObject, readMs: Int = 6000)

    fun fireEvent(type: String, data: JSONObject)

    fun setState(entity: String, state: String, attributes: JSONObject)

    /** A service that answers (return_response). */
    fun callResponse(domain: String, service: String, data: JSONObject, readMs: Int = 15000): JSONObject

    fun template(template: String): String

    /** Server info: version, latitude, longitude. Throws if the API does not answer. */
    fun config(): JSONObject

    fun ping(): String = config().optString("version", "?")

    /** Every entity with its friendly name and state. */
    fun states(): List<EntityInfo>

    fun history(entity: String, hours: Int): List<Pair<Long, String>>

    fun calendars(): List<Pair<String, String>>

    fun events(calendar: String, name: String, from: Instant, to: Instant): List<Event>

    fun todoItems(entity: String): List<TodoItem>

    fun forecast(entity: String): List<Forecast> = forecast(entity, "daily")

    fun forecast(entity: String, type: String): List<Forecast>

    /** A picture from Home Assistant (a camera, an entity's picture), scaled down to [maxW] when given. */
    fun bitmap(path: String, maxW: Int = 0, readMs: Int = 6000): Bitmap?

    data class Event(val summary: String, val start: java.time.LocalDateTime, val allDay: Boolean, val calendar: String)

    data class TodoItem(val uid: String, val summary: String)
}

/** Where the screens get their [HaApi]. Tests replace [connect]. */
object Ha {
    @Volatile var connect: (url: String, token: String) -> HaApi = { url, token -> HaClient(url, token) }
}

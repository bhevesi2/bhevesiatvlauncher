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
import hu.otthon.launcher.base.HaItem

/** What pressing OK on an entity does. */
object Actions {
    enum class Kind { TOGGLE, RUN, SELECT, VACUUM, NONE }

    fun kind(item: HaItem): Kind = if (item.ro) Kind.NONE else when (item.domain) {
        "switch", "light", "input_boolean", "fan", "automation" -> Kind.TOGGLE
        "scene", "script", "button", "input_button" -> Kind.RUN
        "input_select", "select" -> Kind.SELECT
        "vacuum" -> Kind.VACUUM
        else -> Kind.NONE
    }

    /** Runs the default action for toggles and one-shot entities. Background thread only. */
    fun fire(client: HaClient, item: HaItem) {
        when (item.domain) {
            "scene", "script" -> client.call(item.domain, "turn_on", item.entity)
            "button", "input_button" -> client.call(item.domain, "press", item.entity)
            else -> client.call("homeassistant", "toggle", item.entity)
        }
    }
}

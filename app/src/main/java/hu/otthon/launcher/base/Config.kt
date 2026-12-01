package hu.otthon.launcher.base

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import hu.otthon.launcher.tv.AmpRemote
import hu.otthon.launcher.ui.FocusGlide
import hu.otthon.launcher.ha.HaClient
import hu.otthon.launcher.home.HomeSlots
import hu.otthon.launcher.kids.Kids
import hu.otthon.launcher.storage.NasSource
import hu.otthon.launcher.tv.SettingsKey
import hu.otthon.launcher.ui.label

data class HaItem(
    val entity: String,
    val label: String,
    val icon: String = "",
    val ro: Boolean = false,
    /** For a car: an image or camera entity, or a URL, to show as its picture. */
    val picture: String? = null
) {
    val domain: String get() = entity.substringBefore('.')
    val title: String get() = label.ifBlank { entity.substringAfter('.').replace('_', ' ') }
}

data class DashSection(val title: String, val hideWhen: String?, val items: List<HaItem>)

data class Config(
    val haUrl: String?,
    val haToken: String?,
    /** The main switch: off, the launcher works without Home Assistant and keeps its settings. */
    val haOn: Boolean,
    val lat: Double,
    val lon: Double,
    val favorites: List<String>,
    val status: List<HaItem>,
    val scenes: List<HaItem>,
    val cameras: List<HaItem>,
    val nowPlaying: String?,
    val nowPlayingLabel: String,
    val background: String,
    val dim: Float,
    val weather: String?,
    val sections: List<DashSection>,
    val inputsHidden: Set<String>,
    val inputNames: Map<String, String>,
    val animations: String,
    /** This TV's Android TV (ADB) media player in Home Assistant; null = find it by the TV's address. */
    val adbEntity: String?,
    /** Camera pop-ups over other apps. */
    val popups: Boolean,
    val popupSeconds: Int,
    val popupTriggers: List<PopupTrigger>,
    /** Home Assistant notifications as a card over other apps (script "TV notification"). */
    val notify: Boolean,
    val notifySeconds: Int,
    /** The text helper Home Assistant writes the notifications into. */
    val notifyEntity: String,
    /** Tell Home Assistant what the TV is doing ([TvState]). */
    val reportState: Boolean,
    /** The sensor for that; null: from the TV's name. */
    val stateEntity: String?,
    /** The outside weather as the first chip on the home screen. */
    val weatherChip: Boolean,
    /** To-do lists shown on the Today panel. */
    val todoLists: List<HaItem>,
    /** Live camera video over RTSP instead of still pictures. */
    val liveVideo: Boolean,
    /** Stream address; {host} is Home Assistant's address, {camera} the camera's name. */
    val liveUrl: String,
    /** The streaming apps' recommendation rows below the home screen. */
    val recommendations: Boolean,
    val recoHidden: Set<String>,
    /** The "Continue watching" row at the top of the recommendations. */
    val recoWatchNext: Boolean,
    /** Recommendation rows in the order chosen on the home screen (row keys); the rest follow. */
    val recoOrder: List<String>,
    /** Bears and bunnies on the home screen: 0 none, 1 a few, 2 a whole family. */
    val critters: Int,
    /** Christmas: reindeer instead of bears and bunnies, Santa's sleigh, fairy lights as the cursor. */
    val christmas: Boolean,
    /** OLED care: the home screen moves by a few pixels every minute. Not needed on LCD TVs. */
    val pixelShift: Boolean = true,
    /** The remote's colour buttons ("red", "green", "yellow", "blue") and what each one does. */
    val colorKeys: Map<String, HaItem>,
    /** True: the colour buttons work in every app (KeyService), not only on the home screen. */
    val colorKeysEverywhere: Boolean,
    /** "standard": the app banners as tiles; "live": taller tiles showing the apps' recommendations. */
    val design: String,
    /** The Windows share with the "Wallpapers (NAS)" picture set; null: none. */
    val nas: NasSource?,
    /** The amplifier the volume buttons work, through a Home Assistant IR remote; null: the TV's own volume. */
    val amp: AmpRemote? = null,
    /** Lights on the quick settings' Home tiles; empty: the light groups of the TV's room. */
    val quickLights: List<HaItem>,
    /** What the remote's gear button opens: "auto", "display_sound", "settings" or "tv" (see [SettingsKey]). */
    val settingsKey: String,
    /** The kids profile: its apps, PIN and time limits. */
    val kids: Kids,
    /** The launcher's buttons in the bottom left and top right corners ([HomeSlots]). */
    val slots: HomeSlots.Layout = HomeSlots.DEFAULT,
    /** The favourites row on the home screen. */
    val favoritesRow: Boolean = true,
    /** "digital" or "analog". */
    val clockStyle: String = "digital",
    /** 24-hour time (13:05) or 12-hour (1:05). */
    val clock24: Boolean = true,
    /** The date under the clock. */
    val clockDate: Boolean = true,
    /** The clock in the middle of the top instead of the left. */
    val clockCenter: Boolean = false,
    /** The weather beside the clock instead of in the status bar ([weatherChip] still switches it on). */
    val weatherByClock: Boolean = false,
    /** The status bar with icons and values only, no names. */
    val statusCompact: Boolean = false,
    /** The "Recommendations" mark at the bottom edge of the home screen. */
    val recoMarker: Boolean = true,
    /** Names under the corner buttons. */
    val buttonLabels: Boolean = false,
    /** Names under the favourite tiles. */
    val appNames: Boolean = false,
    /** The "New in the library" row among the recommendations. */
    val recoLibrary: Boolean = true
) {
    val haEnabled: Boolean get() = haOn && !haUrl.isNullOrBlank() && !haToken.isNullOrBlank()

    /** A Home Assistant client, or null when Home Assistant is not set up or switched off. */
    fun client(): HaClient? = if (haEnabled) HaClient(haUrl!!, haToken!!) else null

    /** The live stream of a camera entity, or null when live video is off. */
    fun stream(camera: String): String? {
        if (!liveVideo) return null
        val host = try { android.net.Uri.parse(haUrl ?: "").host } catch (e: Exception) { null } ?: return null
        return liveUrl.replace("{host}", host).replace("{camera}", camera.substringAfter('.'))
    }

    companion object {
        /** Frigate's RTSP restream (port 8554 of the Frigate add-on). */
        const val DEFAULT_LIVE_URL = "rtsp://{host}:8554/{camera}"

        /** Where Home Assistant's "TV notification" script puts the latest notification. */
        const val DEFAULT_NOTIFY_ENTITY = "input_text.tv_notification"

        val DEFAULT_FAVORITES = listOf(
            "com.netflix.ninja",
            "com.google.android.youtube.tv",
            "com.skyshowtime.skyshowtime.google",
            "com.amazon.amazonvideo.livingroom",
            "com.wbd.stream",
            "org.videolan.vlc"
        )

        fun load(ctx: Context): Config {
            ConfigStore.migrate(ctx)
            return parse(ConfigStore.read(ctx))
        }

        /** The settings from the settings file's JSON (with its secrets merged back in). */
        fun parse(json: JSONObject): Config {
            val dash = json.optJSONObject("dashboard") ?: JSONObject()
            val names = HashMap<String, String>()
            json.optJSONObject("input_names")?.let { o -> o.keys().forEach { k -> names[k] = o.optString(k) } }
            val animations = json.optString("animations", "full").let { if (it == "reduced" || it == "off") it else "full" }
            Motion.level = when (animations) { "off" -> Motion.OFF; "reduced" -> Motion.REDUCED; else -> Motion.FULL }
            FocusGlide.festive = json.optBoolean("christmas", false)
            Lang.set(json.optString("language", "en"))
            return Config(
                haUrl = json.optString("ha_url", "").trim().trimEnd('/').ifBlank { null },
                haToken = json.optString("ha_token", "").trim().ifBlank { null },
                haOn = json.optBoolean("ha_on", true),
                lat = json.optDouble("lat", 47.63),
                lon = json.optDouble("lon", 17.73),
                favorites = strings(json.optJSONArray("favorites")).ifEmpty { DEFAULT_FAVORITES },
                status = items(json.optJSONArray("status")),
                scenes = items(json.optJSONArray("scenes")),
                cameras = items(json.optJSONArray("cameras")),
                nowPlaying = json.optString("now_playing", "").ifBlank { null },
                nowPlayingLabel = json.optString("now_playing_label", "").ifBlank { "Now playing" },
                background = Backgrounds.normalize(json.optString("background", "alpine")),
                dim = json.optDouble("dim", 0.7).toFloat().coerceIn(0f, 1f),
                weather = dash.optString("weather", "").ifBlank { null },
                sections = sections(dash.optJSONArray("sections")),
                inputsHidden = strings(json.optJSONArray("inputs_hidden")).toSet(),
                inputNames = names,
                animations = animations,
                adbEntity = json.optString("adb_entity", "").ifBlank { null },
                popups = (json.optJSONObject("popups") ?: JSONObject()).optBoolean("enabled", true),
                popupSeconds = (json.optJSONObject("popups") ?: JSONObject()).optInt("seconds", 20).coerceIn(5, 120),
                popupTriggers = popupTriggers(json),
                notify = (json.optJSONObject("notify") ?: JSONObject()).optBoolean("enabled", true),
                notifySeconds = (json.optJSONObject("notify") ?: JSONObject()).optInt("seconds", 12).coerceIn(5, 60),
                notifyEntity = (json.optJSONObject("notify") ?: JSONObject()).optString("entity", "").ifBlank { DEFAULT_NOTIFY_ENTITY },
                reportState = json.optBoolean("report_state", true),
                stateEntity = json.optString("state_entity", "").trim().takeIf { it.startsWith("sensor.") },
                weatherChip = json.optBoolean("weather_chip", true),
                todoLists = json.optJSONArray("todo_lists")?.let { items(it) } ?: listOf(HaItem("todo.shopping_list", "")),
                liveVideo = (json.optJSONObject("live") ?: JSONObject()).optBoolean("enabled", false),
                liveUrl = (json.optJSONObject("live") ?: JSONObject()).optString("url", "").ifBlank { DEFAULT_LIVE_URL },
                recommendations = json.optBoolean("recommendations", true),
                recoHidden = strings(json.optJSONArray("reco_hidden")).toSet(),
                recoWatchNext = json.optBoolean("reco_watch_next", true),
                recoOrder = strings(json.optJSONArray("reco_order")),
                critters = json.optInt("critters", 0).coerceIn(0, 2),
                christmas = json.optBoolean("christmas", false),
                pixelShift = json.optBoolean("pixel_shift", true),
                colorKeys = colorKeys(json.optJSONObject("color_keys")),
                colorKeysEverywhere = json.optBoolean("color_keys_everywhere", false),
                quickLights = items(json.optJSONArray("quick_lights")),
                nas = NasSource.from(json.optJSONObject("nas")),
                amp = AmpRemote.from(json.optJSONObject("amp_volume")),
                design = json.optString("design", "standard").let { if (it == "live") "live" else "standard" },
                settingsKey = json.optString("settings_key", "auto").let { if (it in SettingsKey.MODES) it else "auto" },
                kids = Kids.from(json.optJSONObject("kids")),
                slots = HomeSlots.from(json),
                favoritesRow = json.optBoolean("favorites_row", true),
                clockStyle = if (json.optString("clock", "digital") == "analog") "analog" else "digital",
                clock24 = json.optString("clock_format", "24") != "12",
                clockDate = json.optBoolean("clock_date", true),
                clockCenter = json.optString("clock_position", "left") == "center",
                weatherByClock = json.optString("weather_place", "bar") == "clock",
                statusCompact = json.optString("status_style", "full") == "compact",
                recoMarker = json.optBoolean("reco_marker", true),
                buttonLabels = json.optBoolean("button_labels", false),
                appNames = json.optBoolean("app_names", false),
                recoLibrary = json.optBoolean("reco_library", true)
            )
        }

        /**
         * What opens a camera pop-up. Until the list is edited in the settings, every camera on the
         * camera wall except indoor ones pops up when Frigate sees a person on it.
         */
        fun popupTriggers(json: JSONObject): List<PopupTrigger> {
            val arr = json.optJSONObject("popups")?.optJSONArray("triggers")
            if (arr != null) {
                return (0 until arr.length()).mapNotNull { i ->
                    val o = arr.optJSONObject(i) ?: return@mapNotNull null
                    val e = o.optString("entity", "")
                    if (e.isBlank()) null else PopupTrigger(e, o.optString("camera", "").ifBlank { null } ?: PopupTrigger.cameraFor(e))
                }
            }
            return items(json.optJSONArray("cameras"))
                .filter { !it.entity.contains("indoor") }
                .map { cam -> PopupTrigger("binary_sensor." + cam.entity.substringAfter('.') + "_person_occupancy", cam.entity) }
        }

        private fun strings(arr: JSONArray?): List<String> {
            if (arr == null) return emptyList()
            return (0 until arr.length()).mapNotNull { arr.optString(it, "").ifBlank { null } }
        }

        private fun colorKeys(o: JSONObject?): Map<String, HaItem> {
            if (o == null) return emptyMap()
            val map = LinkedHashMap<String, HaItem>()
            for (k in o.keys()) {
                val e = o.optJSONObject(k) ?: continue
                val entity = e.optString("entity", "")
                if (entity.isNotBlank()) map[k] = HaItem(entity, e.optString("label", ""))
            }
            return map
        }

        fun items(arr: JSONArray?): List<HaItem> {
            if (arr == null) return emptyList()
            return (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val entity = o.optString("entity", "")
                if (entity.isBlank()) null
                else HaItem(
                    entity, o.optString("label", ""), o.optString("icon", ""), o.optBoolean("ro", false),
                    o.optString("picture", "").ifBlank { null }
                )
            }
        }

        private fun sections(arr: JSONArray?): List<DashSection> {
            if (arr == null) return emptyList()
            return (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                DashSection(
                    o.optString("title", "").ifBlank { "Section ${i + 1}" },
                    o.optString("hide_when", "").ifBlank { null },
                    items(o.optJSONArray("items"))
                )
            }
        }
    }
}

/** A sensor that opens a camera pop-up when it turns on, and the camera to show. */
data class PopupTrigger(val entity: String, val camera: String) {
    /** "Entrance · person" from binary_sensor.entrance_camera_person_occupancy. */
    val title: String
        get() {
            val cam = camera.substringAfter('.').removeSuffix("_camera").replace('_', ' ').replaceFirstChar { it.uppercase() }
            val what = entity.substringAfter('.').removePrefix(camera.substringAfter('.')).trim('_')
                .removeSuffix("_occupancy").removeSuffix("occupancy").replace('_', ' ').trim()
            return if (what.isBlank()) cam else "$cam · $what"
        }

    companion object {
        /** binary_sensor.driveway_camera_person_occupancy → camera.driveway_camera */
        fun cameraFor(entity: String): String {
            val name = entity.substringAfter('.')
            val i = name.indexOf("_camera")
            return "camera." + if (i > 0) name.substring(0, i + 7) else name.substringBeforeLast('_')
        }
    }
}

/** How much the launcher animates. Follows the "animations" setting whenever it is loaded. */
object Motion {
    const val OFF = 0
    const val REDUCED = 1
    const val FULL = 2
    var level = FULL

    /** The "emphasized" easing: a quick start that settles slowly and softly. */
    val EASE: android.view.animation.Interpolator = android.view.animation.PathInterpolator(0.2f, 0f, 0f, 1f)
}

/**
 * Follows a target the way a critically damped spring does: it never overshoots, and a new
 * target on the way bends the motion smoothly instead of restarting it. [stiffness] is the
 * spring's angular frequency: about 14 settles in half a second. Runs on the display's frames.
 */
class Follow(private val stiffness: Float, private val apply: (Float) -> Unit) : android.view.Choreographer.FrameCallback {
    var value = 0f
        private set
    var target = 0f
        private set
    private var velocity = 0f
    private var last = 0L
    var running = false
        private set
    /** Called once the value has come to rest on the target. */
    var onRest: (() -> Unit)? = null

    fun snap(v: Float) {
        stop()
        value = v
        target = v
        apply(v)
        onRest?.invoke()
    }

    fun to(t: Float) {
        target = t
        if (Motion.level == Motion.OFF) { snap(t); return }
        if (!running) {
            if (value == t) return
            running = true
            last = 0L
            android.view.Choreographer.getInstance().postFrameCallback(this)
        }
    }

    fun stop() {
        if (running) android.view.Choreographer.getInstance().removeFrameCallback(this)
        running = false
        velocity = 0f
    }

    override fun doFrame(now: Long) {
        if (!running) return
        val dt = if (last == 0L) 1f / 60f else ((now - last) / 1e9f).coerceIn(0.001f, 0.05f)
        last = now
        val w = stiffness
        // the exact step of a critically damped spring, so it stays smooth on slow frames too
        val x = value - target
        val e = kotlin.math.exp(-w * dt)
        val nx = (x + (velocity + w * x) * dt) * e
        velocity = (velocity - w * (velocity + w * x) * dt) * e
        value = target + nx
        if (kotlin.math.abs(nx) < 0.4f && kotlin.math.abs(velocity) < 8f) {
            value = target
            velocity = 0f
            running = false
            apply(value)
            onRest?.invoke()
            return
        }
        apply(value)
        android.view.Choreographer.getInstance().postFrameCallback(this)
    }
}

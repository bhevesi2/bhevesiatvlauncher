package hu.otthon.launcher.base

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import hu.otthon.launcher.tv.AmpRemote
import hu.otthon.launcher.ha.Ha
import hu.otthon.launcher.ha.HaApi
import hu.otthon.launcher.core.HomeSlots
import hu.otthon.launcher.kids.Kids
import hu.otthon.launcher.core.Lang
import hu.otthon.launcher.storage.NasSource
import hu.otthon.launcher.core.Schema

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
    /** The Windows share with the "Wallpapers (Network Storage)" picture set; null: none. */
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
    val metro: Boolean = false,
    val metroTiles: List<String> = emptyList(),
    val metroOwn: List<HaItem> = emptyList(),
    val metroPicture: Boolean = false,
    val metroOneColour: Boolean = false,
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
    /** How much the status bar says: one of [Schema.STATUS_STYLES]. */
    val statusStyle: String = "short",
    /** The film or series begun last, on a card on the home screen. */
    val continueCard: Boolean = true,
    val phoneCard: Boolean = true,
    /** The "Recommendations" mark at the bottom edge of the home screen. */
    val recoMarker: Boolean = true,
    /** Names under the corner buttons. */
    val buttonLabels: Boolean = false,
    /** Corner buttons that open into ovals with their names once the cursor is on their row. */
    val buttonExpand: Boolean = true,
    /** Names under the favourite tiles. */
    val appNames: Boolean = false,
    /** The "New in the library" row among the recommendations. */
    val recoLibrary: Boolean = true
) {
    val haEnabled: Boolean get() = haOn && !haUrl.isNullOrBlank() && !haToken.isNullOrBlank()

    /** A Home Assistant client, or null when Home Assistant is not set up or switched off. */
    fun client(): HaApi? = if (haEnabled) Ha.connect(haUrl!!, haToken!!) else null

    /** The live stream of a camera entity, or null when live video is off. */
    fun stream(camera: String): String? {
        if (!liveVideo) return null
        val host = try { android.net.Uri.parse(haUrl ?: "").host } catch (e: Exception) { null } ?: return null
        return liveUrl.replace("{host}", host).replace("{camera}", camera.substringAfter('.'))
    }

    companion object {
        /** Frigate's RTSP restream (port 8554 of the Frigate add-on). */
        const val DEFAULT_LIVE_URL = Schema.DEFAULT_LIVE_URL

        /** Where Home Assistant's "TV notification" script puts the latest notification. */
        const val DEFAULT_NOTIFY_ENTITY = Schema.DEFAULT_NOTIFY_ENTITY

        val DEFAULT_FAVORITES = listOf(
            "com.netflix.ninja",
            "com.google.android.youtube.tv",
            "com.skyshowtime.skyshowtime.google",
            "com.amazon.amazonvideo.livingroom",
            "com.wbd.stream",
            "org.videolan.vlc"
        )

        /** Christmas decorations on (the focus glow's lights, the winter scenes): read by the UI, set here. */
        @Volatile var festive = false

        fun load(ctx: Context): Config {
            ConfigStore.migrate(ctx)
            return parse(ConfigStore.read(ctx))
        }

        private class Kept(val cfg: Config, val stamp: List<Long>, val at: Long)
        @Volatile private var kept: Kept? = null

        /**
         * The settings for the services, which want them every few seconds: read again only when the
         * file changed, and once a minute whatever its times say.
         */
        fun current(ctx: Context): Config {
            val stamp = ConfigStore.stamp(ctx)
            val now = android.os.SystemClock.elapsedRealtime()
            kept?.let { if (stamp != null && it.stamp == stamp && now - it.at < 60_000L) return it.cfg }
            val cfg = load(ctx)
            // the time from before the reading: a change made meanwhile is seen next time
            kept = stamp?.let { Kept(cfg, it, now) }
            return cfg
        }

        /** The settings from the settings file's JSON (with its secrets merged back in). */
        fun parse(json: JSONObject): Config {
            val S = Schema
            val dash = json.optJSONObject(S.DASHBOARD) ?: JSONObject()
            val names = HashMap<String, String>()
            json.optJSONObject(S.INPUT_NAMES)?.let { o -> o.keys().forEach { k -> names[k] = o.optString(k) } }
            val animations = S.animations.get(json)
            Motion.level = when (animations) { "off" -> Motion.OFF; "reduced" -> Motion.REDUCED; else -> Motion.FULL }
            festive = S.christmas.get(json)
            Lang.set(S.language.get(json))
            return Config(
                haUrl = S.haUrl.get(json),
                haToken = S.haToken.get(json),
                haOn = S.haOn.get(json),
                lat = S.lat.get(json),
                lon = S.lon.get(json),
                favorites = strings(json.optJSONArray(S.FAVORITES)).ifEmpty { DEFAULT_FAVORITES },
                status = items(json.optJSONArray(S.STATUS)),
                scenes = items(json.optJSONArray(S.SCENES)),
                cameras = items(json.optJSONArray(S.CAMERAS)),
                nowPlaying = S.nowPlaying.get(json),
                nowPlayingLabel = S.nowPlayingLabel.get(json),
                background = S.background.get(json),
                dim = S.dim.get(json),
                weather = S.weather.get(json),
                sections = sections(dash.optJSONArray(S.SECTIONS)),
                inputsHidden = S.inputsHidden.get(json).toSet(),
                inputNames = names,
                animations = animations,
                adbEntity = S.adbEntity.get(json),
                popups = S.popups.get(json),
                popupSeconds = S.popupSeconds.get(json),
                popupTriggers = popupTriggers(json),
                notify = S.notify.get(json),
                notifySeconds = S.notifySeconds.get(json),
                notifyEntity = S.notifyEntity.get(json),
                reportState = S.reportState.get(json),
                stateEntity = S.stateEntity.get(json),
                weatherChip = S.weatherChip.get(json),
                todoLists = json.optJSONArray(S.TODO_LISTS)?.let { items(it) } ?: listOf(HaItem("todo.shopping_list", "")),
                liveVideo = S.liveVideo.get(json),
                liveUrl = S.liveUrl.get(json),
                recommendations = S.recommendations.get(json),
                recoHidden = S.recoHidden.get(json).toSet(),
                recoWatchNext = S.recoWatchNext.get(json),
                recoOrder = S.recoOrder.get(json),
                critters = S.critters.get(json),
                christmas = S.christmas.get(json),
                pixelShift = S.pixelShift.get(json),
                colorKeys = colorKeys(json.optJSONObject(S.COLOR_KEYS)),
                colorKeysEverywhere = S.colorKeysEverywhere.get(json),
                quickLights = items(json.optJSONArray(S.QUICK_LIGHTS)),
                nas = NasSource.from(json.optJSONObject(S.NAS)),
                amp = AmpRemote.from(json.optJSONObject(S.AMP)),
                design = S.design.get(json),
                settingsKey = S.settingsKey.get(json),
                kids = Kids.from(json.optJSONObject(S.KIDS)),
                slots = HomeSlots.from(json),
                metro = S.homeLook.get(json) == "metro",
                metroTiles = S.metroTiles.get(json),
                metroOwn = items(json.optJSONArray(S.METRO_OWN)),
                metroPicture = S.metroPicture.get(json),
                metroOneColour = S.metroOneColour.get(json),
                favoritesRow = S.favoritesRow.get(json),
                clockStyle = S.clock.get(json),
                clock24 = S.clock24.get(json),
                clockDate = S.clockDate.get(json),
                clockCenter = S.clockCenter.get(json),
                weatherByClock = S.weatherByClock.get(json),
                statusStyle = S.statusStyle.get(json),
                continueCard = S.continueCard.get(json),
                phoneCard = S.phoneCard.get(json),
                recoMarker = S.recoMarker.get(json),
                buttonLabels = S.buttonLabels.get(json),
                buttonExpand = S.buttonExpand.get(json),
                appNames = S.appNames.get(json),
                recoLibrary = S.recoLibrary.get(json)
            )
        }

        /**
         * What opens a camera pop-up. Until the list is edited in the settings, every camera on the
         * camera wall except indoor ones pops up when Frigate sees a person on it.
         */
        fun popupTriggers(json: JSONObject): List<PopupTrigger> {
            val arr = json.optJSONObject(Schema.POPUPS)?.optJSONArray(Schema.TRIGGERS)
            if (arr != null) {
                return (0 until arr.length()).mapNotNull { i ->
                    val o = arr.optJSONObject(i) ?: return@mapNotNull null
                    val e = o.optString("entity", "")
                    if (e.isBlank()) null else PopupTrigger(e, o.optString("camera", "").ifBlank { null } ?: PopupTrigger.cameraFor(e))
                }
            }
            return items(json.optJSONArray(Schema.CAMERAS))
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

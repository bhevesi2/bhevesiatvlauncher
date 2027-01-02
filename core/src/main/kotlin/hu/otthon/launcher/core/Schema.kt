package hu.otthon.launcher.core

import hu.otthon.launcher.core.Pref.Companion.choice
import hu.otthon.launcher.core.Pref.Companion.double
import hu.otthon.launcher.core.Pref.Companion.flag
import hu.otthon.launcher.core.Pref.Companion.fraction
import hu.otthon.launcher.core.Pref.Companion.int
import hu.otthon.launcher.core.Pref.Companion.named
import hu.otthon.launcher.core.Pref.Companion.optional
import hu.otthon.launcher.core.Pref.Companion.text
import hu.otthon.launcher.core.Pref.Companion.words

/**
 * Every key of the settings file, in one place: its type, its default and the words it is stored as.
 * The single settings ([Pref]) are read by [Config.parse] and written by the settings screen; the
 * lists and groups that have readers of their own are named here as keys.
 */
object Schema {
    // Home Assistant
    val haOn = flag("ha_on", true)
    val haUrl = optional("ha_url") { it.trim().trimEnd('/') }
    val haToken = optional("ha_token") { it.trim() }
    val adbEntity = optional("adb_entity")
    val reportState = flag("report_state", true)
    val stateEntity = optional("state_entity") { it.trim().takeIf { s -> s.startsWith("sensor.") } }
    val lat = double("lat", 47.63)
    val lon = double("lon", 17.73)

    // Look
    val language = text("language", "en")
    val background = text("background", "alpine") { backgroundKey(it) }

    /** The picture set's key, with the old Hungarian keys of the first builds. */
    fun backgroundKey(k: String): String = when (k) {
        "alpesi", "" -> "alpine"
        "domb" -> "hills"
        else -> k
    }
    val dim = fraction("dim", 0.7f)
    val animations = choice("animations", "full", listOf("full", "reduced", "off"))
    val design = choice("design", "standard", listOf("standard", "live"))
    val critters = int("critters", 0, 0..2)
    val christmas = flag("christmas", false)
    val pixelShift = flag("pixel_shift", true)
    val performance = choice("performance", "auto", listOf("auto", "high", "medium", "low"))

    // Home screen
    /** "metro": a wall of tiles in place of the cards, the favourites and the corner buttons ([Metro]). */
    val homeLook = choice("home_look", "standard", listOf("standard", "metro"))
    val metroTiles = words("metro_tiles")
    /** The tiles made by hand: what each shows of Home Assistant, as the lists below. */
    const val METRO_OWN = "metro_own"
    /** The background picture behind see-through tiles; off: coloured tiles on black. */
    val metroPicture = flag("metro_picture", false)
    val metroOneColour = flag("metro_one_colour", false)
    val favoritesRow = flag("favorites_row", true)
    val appNames = flag("app_names", false)
    val buttonLabels = flag("button_labels", false)
    val buttonExpand = flag("button_expand", true)
    val clock = choice("clock", "digital", listOf("digital", "analog"))
    val clock24 = named("clock_format", true, "24", "12")
    val clockDate = flag("clock_date", true)
    val clockCenter = named("clock_position", false, "center", "left")
    val weatherChip = flag("weather_chip", true)
    val weatherByClock = named("weather_place", false, "clock", "bar")
    /** "short": numbers without their name, words with it; "full": always both; "compact": icon and value. */
    val STATUS_STYLES = listOf("short", "full", "compact")
    val statusStyle = choice("status_style", "short", STATUS_STYLES)
    /** The film or series begun last, on a card on the home screen. */
    val continueCard = flag("continue_card", true)
    /** What was heard on the phone, on a card on the home screen (Magnus). */
    val phoneCard = flag("phone_card", true)
    val nowPlaying = optional("now_playing")
    val nowPlayingLabel = text("now_playing_label", "Now playing")

    // Recommendations
    val recommendations = flag("recommendations", true)
    val recoWatchNext = flag("reco_watch_next", true)
    val recoLibrary = flag("reco_library", true)
    val recoMarker = flag("reco_marker", true)
    val recoHidden = words("reco_hidden")
    val recoOrder = words("reco_order")

    // Games: how the DOS games run (a game's own choice comes first)
    val gamesEngine = choice("games_engine", GameEngine.AUTO, GameEngine.CHOICES)

    // Photos: the photo library on the home server (Immich). The key is kept with the other secrets.
    val photosUrl = optional("photos/url") { Immich.normalize(it).ifBlank { null } }
    /** Whose photos the screens show: "all", "mine" or a partner's id ([Immich.Whose]). */
    val photosWhose = text("photos/whose", Immich.Whose.ALL)
    val photosSeconds = int("photos/seconds", 8, 3..120)
    /** "kenburns": a slow drift into the photo; "fade": still photos, crossfaded. */
    val photosEffect = choice("photos/effect", "kenburns", listOf("kenburns", "fade"))
    val photosVideos = flag("photos/videos", true)
    val photosOrder = choice("photos/order", Immich.Order.SHUFFLE, Immich.Order.ALL)
    val photosCaption = flag("photos/caption", true)
    /** What the screensaver shows: "all", "today" (on this day) or "album:<id>". */
    val photosSaver = text("photos/saver", "all")
    /** The "On this day" row among the recommendations. */
    val photosHomeRow = flag("photos/home_row", true)
    /** The albums the kids profile may look at; none: no photos for it. */
    val photosKidsAlbums = words("photos/kids_albums")

    // Remote
    val SETTINGS_KEY_MODES = listOf("auto", "quick", "display_sound", "settings", "tv")
    val settingsKey = choice("settings_key", "auto", SETTINGS_KEY_MODES)
    val colorKeysEverywhere = flag("color_keys_everywhere", false)
    val inputsHidden = words("inputs_hidden")

    // Cameras, pop-ups, notifications
    const val DEFAULT_LIVE_URL = "rtsp://{host}:8554/{camera}"
    const val DEFAULT_NOTIFY_ENTITY = "input_text.tv_notification"
    val liveVideo = flag("live/enabled", false)
    val liveUrl = text("live/url", DEFAULT_LIVE_URL)
    val popups = flag("popups/enabled", true)
    val popupSeconds = int("popups/seconds", 20, 5..120)
    val notify = flag("notify/enabled", true)
    val notifySeconds = int("notify/seconds", 12, 5..60)
    val notifyEntity = text("notify/entity", DEFAULT_NOTIFY_ENTITY)
    val weather = optional("dashboard/weather")

    // Lists and groups with readers of their own
    const val FAVORITES = "favorites"
    const val STATUS = "status"
    const val SCENES = "scenes"
    const val CAMERAS = "cameras"
    const val QUICK_LIGHTS = "quick_lights"
    const val TODO_LISTS = "todo_lists"
    const val INPUT_NAMES = "input_names"
    const val COLOR_KEYS = "color_keys"
    const val POPUPS = "popups"
    const val TRIGGERS = "triggers"
    const val DASHBOARD = "dashboard"
    const val SECTIONS = "sections"
    const val NAS = "nas"
    const val AMP = "amp_volume"
    const val KIDS = "kids"
    const val HOME_BOTTOM = "home_bottom"
    const val HOME_TOP = "home_top"

    /** Inside the "kids" group (and the kids' own file, [KIDS] keys alike). */
    object Kids {
        val on = flag("enabled", false)
        val name = text("name", "Kids")
        val mainName = text("main_name", "Grown-ups")
        val pin = Pref("pin", "", { h, k -> h.optString(k, "") }) { it }
        val onWake = choice("on_wake", "ask", listOf("ask", "kids", "last"))
        val startKids = flag("start_kids", false)
        val limit = int("limit", 0, 0..600)
        val bedtime = optional("bedtime")
        val wake = optional("wake")
        val avatar = Pref("avatar", "", { h, k -> h.optString(k, "") }) { it }
        val mainAvatar = Pref("main_avatar", "", { h, k -> h.optString(k, "") }) { it }
        const val APPS = "apps"
        /** The library's folders (their ids) the kids may watch from; none: no films for them. */
        const val LIBRARY = "library"
    }
}

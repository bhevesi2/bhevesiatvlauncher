package hu.otthon.launcher.settings

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import hu.otthon.launcher.AllAppsActivity
import hu.otthon.launcher.apps.Apps
import hu.otthon.launcher.base.Bg
import hu.otthon.launcher.base.Config
import hu.otthon.launcher.base.ConfigStore
import hu.otthon.launcher.base.FavStore
import hu.otthon.launcher.apps.Folders
import hu.otthon.launcher.games.Games
import hu.otthon.launcher.home.HomeSlots
import hu.otthon.launcher.tv.Inputs
import hu.otthon.launcher.base.Lang
import hu.otthon.launcher.media.MediaLib
import hu.otthon.launcher.MusicActivity
import hu.otthon.launcher.ui.Popup
import hu.otthon.launcher.media.Reco
import hu.otthon.launcher.base.Schema
import hu.otthon.launcher.ui.SegmentRow
import hu.otthon.launcher.SettingsActivity
import hu.otthon.launcher.ui.label

/** Home screen: the corner buttons, favourites, clock and weather, status bar, quick actions, now playing, inputs, recommendations. */
class HomeSettings(ui: SettingsActivity) : SettingsPart(ui) {
    override fun root() = homeRoot()

    override fun sub(key: String): Pair<String, () -> Unit>? = when (key) {
        "buttons" -> "Buttons in the corners" to { slotsPart() }
        "favorites" -> "Favorites row" to { favoritesPage() }
        "status" -> "Status bar" to { statusPage() }
        "scenes" -> "Quick actions" to { scenesPage() }
        "nowplaying" -> "Now playing card" to { nowPlayingPage() }
        "inputs" -> "Inputs" to { inputsPage() }
        "reco" -> "Recommendations" to { recoPage() }
        "clock" -> "Clock and weather" to { clockPage() }
        else -> null
    }

    /** Apps that publish recommendations, read once when the Home screen page is first shown. */
    private var publishers: List<Pair<String, String>>? = null

    fun saveSlots(l: HomeSlots.Layout?, key: String?, full: String? = null) {
        with(ui) {
            if (l == null) {
                if (full != null) toast(full)
                return
            }
            edit(moveTo = key) { r -> l.write(r) }
    }
    }

    /** Why a placed button may not show on the home screen right now. */
    fun slotNote(id: String): String? = with(ui) {
        when (id) {
            HomeSlots.LIBRARY -> if (MediaLib.sources(this).isEmpty()) "Shows once the Library has a source" else null
            HomeSlots.GAMES -> if (!Games.found(this)) "Shows once the Games folder has games" else null
            HomeSlots.CAMERAS -> if (!cfg.haEnabled) "Needs Home Assistant" else if (cfg.cameras.isEmpty()) "Shows once cameras are chosen" else null
            HomeSlots.MUSIC, HomeSlots.DASHBOARD, HomeSlots.TODAY -> if (!cfg.haEnabled) "Needs Home Assistant" else null
            HomeSlots.STATUS -> if (!cfg.haEnabled) "Needs Home Assistant" else if (cfg.status.isEmpty() && !(cfg.weatherChip && cfg.weather != null)) "Empty: the dashboard button shows instead" else null
            else -> null
        }
    }

    fun slotsPart() {
        with(ui) {
            val l = cfg.slots
            add(SegmentRow(this, "Button names", listOf("Icon only", "Icon and name"), if (cfg.buttonLabels) 1 else 0) { i ->
                ConfigStore.edit(this) { Schema.buttonLabels.put(it, i == 1) }
                cfg = Config.load(this)
            })
            note("With names, each button in the corners has its short name under it, so it is clear what it opens.")
            fun corner(ids: List<String>, top: Boolean) {
                orderList(if (top) "slots-top" else "slots-bottom", ids.size, { HomeSlots.name(ids[it]) }, { slotNote(ids[it]) }, numbered = true,
                    commit = { from, to ->
                        val list = ids.toMutableList()
                        val x = list.removeAt(from)
                        list.add(to, x)
                        saveSlots(if (top) HomeSlots.normalize(l.bottom, list) else HomeSlots.normalize(list, l.top), null)
                    }) { i ->
                    val id = ids[i]
                    val acts = ArrayList<Pair<String, () -> Unit>>()
                    if (top && id !in HomeSlots.TOP_ONLY && l.bottom.size < HomeSlots.BOTTOM_MAX) acts.add("Move to the bottom left" to { saveSlots(HomeSlots.add(l, id, false), null) })
                    if (!top && l.top.size < HomeSlots.TOP_MAX) acts.add("Move to the top right" to { saveSlots(HomeSlots.add(l, id, true), null) })
                    if (id !in HomeSlots.ALWAYS) acts.add("Remove from the home screen" to { saveSlots(HomeSlots.remove(l, id), null) })
                    else acts.add("Can't be removed: the settings open from it" to { })
                    acts
                }
                if (ids.isEmpty()) row("Empty")
            }
            section("Bottom left  ·  up to ${HomeSlots.BOTTOM_MAX}")
            corner(l.bottom, false)
            section("Top right  ·  up to ${HomeSlots.TOP_MAX}")
            corner(l.top, true)
            val rest = l.unplaced()
            if (rest.isNotEmpty()) {
                section("Not on the home screen")
                for (id in rest) {
                    row("+  " + Lang.tr(HomeSlots.name(id)), slotNote(id)) {
                        val acts = ArrayList<Pair<String, () -> Unit>>()
                        if (id !in HomeSlots.TOP_ONLY && l.bottom.size < HomeSlots.BOTTOM_MAX) acts.add("Add to the bottom left" to { saveSlots(HomeSlots.add(l, id, false), null) })
                        if (l.top.size < HomeSlots.TOP_MAX) acts.add("Add to the top right" to { saveSlots(HomeSlots.add(l, id, true), null) })
                        if (acts.isEmpty()) toast("Both corners are full: move or remove a button first")
                        else Popup.menu(this, HomeSlots.name(id), acts.map { Lang.tr(it.first) }) { k -> acts[k].second() }
                    }
                }
            }
            section("More")
            action("Reset the buttons", l.custom) { edit(close = true) { r -> r.remove(Schema.HOME_BOTTOM); r.remove(Schema.HOME_TOP) } }
            note("Back to the corners as they came: all apps, library, games, cameras and music at the bottom; the status bar, Today and the quick settings at the top.")
            inlineNote("OK on a button: move it, put it in the other corner, or take it off. The status bar only fits at the top; the quick settings stay, as the settings open from them.")
    }
    }

    fun favoritesPage() {
        with(ui) {
            toggle("Show the favorites row", cfg.favoritesRow) { on -> edit { Schema.favoritesRow.put(it, on) } }
            note("Hidden: the home screen shows no row of apps; the apps are under All apps. The favorites are kept for when the row is switched on again.")
            if (cfg.favoritesRow) {
                toggle("App names under the tiles", cfg.appNames) { on -> edit { Schema.appNames.put(it, on) } }
                note("For apps whose banner has no name, or only a small one.")
            }
            section("Order")
            val favs = FavStore.get(this, cfg)
            orderList("fav", favs.size, { i ->
                val pkg = favs[i]
                Apps.one(this, pkg)?.label ?: Folders.get(this, Folders.idOf(pkg))?.let { "▣ " + it.name } ?: pkg
            }, { null }, numbered = true, commit = { from, to ->
                change {
                    val x = favs.removeAt(from)
                    favs.add(to, x)
                    FavStore.set(this, favs)
                }
            }) { i ->
                listOf("Remove" to {
                    change {
                        favs.removeAt(i)
                        FavStore.set(this, favs)
                    }
                })
            }
            if (favs.isNotEmpty()) note("OK on an app: move or remove it. On the home screen, hold OK on a tile for the same.")
            section("More")
            row("+  Add apps", "All apps") { open(Intent(this, AllAppsActivity::class.java)) }
            row("Reset to the default favorites") {
                change(close = true) { FavStore.reset(this) }
                toast("Favorites reset")
            }
    }
    }

    fun inputsPage() {
        with(ui) {
            val all = Inputs.all(this)
            note("The TV's HDMI inputs, at the bottom right of the home screen. OK shows or hides one, Hold OK renames it.")
            section("Show on the home screen")
            if (all.isEmpty()) row("This TV reports no HDMI inputs")
            for (inp in all) {
                val hidden = inp.id in cfg.inputsHidden
                val custom = cfg.inputNames[inp.id]
                toggle((custom ?: inp.name) + (inp.device?.let { "  ·  $it" } ?: ""), !hidden, onLong = {
                    Popup.text(this, "Input name", custom ?: inp.name, "Empty: use the TV's name (${inp.name})") { v ->
                        edit { r -> if (v.isBlank()) ConfigStore.obj(r, Schema.INPUT_NAMES).remove(inp.id) else ConfigStore.obj(r, Schema.INPUT_NAMES).put(inp.id, v) }
                    }
                }) { show ->
                    edit { r ->
                        val set = cfg.inputsHidden.toMutableSet()
                        if (show) set.remove(inp.id) else set.add(inp.id)
                        Schema.inputsHidden.put(r, set.toList())
                    }
                }
            }
    }
    }

    fun homeRoot() {
        with(ui) {
            val l = cfg.slots
            go("buttons", "Buttons in the corners", "Bottom ${l.bottom.size} · top ${l.top.size}")
            note("The launcher's own buttons: up to five in the bottom left corner, up to four in the top right one. On the home screen, hold OK on a button to move or remove it there.")
            val favs = FavStore.get(this, cfg).size
            go("favorites", "Favorites row", if (!cfg.favoritesRow) "Hidden" else if (favs == 1) "1 app" else "$favs apps")
            note("The row of apps in the middle of the home screen: shown or hidden, and in what order.")
            go("status", "Status bar", if (!cfg.haEnabled) "Needs Home Assistant" else if (cfg.status.size == 1) "1 item" else "${cfg.status.size} items")
            note("The Home Assistant statuses in one capsule at the top right, and the weather before them. OK on it opens the dashboard.")
            go("scenes", "Quick actions", if (!cfg.haEnabled) "Needs Home Assistant" else if (cfg.scenes.size == 1) "1 item" else "${cfg.scenes.size} items")
            note("The scenes, scripts and switches in the middle of the bottom row.")
            go("nowplaying", "Now playing card", if (!cfg.haEnabled) "Needs Home Assistant" else if (cfg.nowPlaying != null) cfg.nowPlayingLabel else "None")
            note("A card below the clock while music plays, with play and pause.")
            val inputs = Inputs.all(this)
            go("inputs", "Inputs", if (inputs.isEmpty()) "None" else "${inputs.count { it.id !in cfg.inputsHidden }} / ${inputs.size}")
            note("The TV's HDMI inputs at the bottom right: which are shown, and their names.")
            go("reco", "Recommendations", if (cfg.recommendations) "On" else "Off")
            note("The streaming apps' rows below the home screen, reached with Down on the bottom row.")
            section("Look")
            add(SegmentRow(this, "Tiles", listOf("Standard", "Live"), if (cfg.design == "live") 1 else 0) { i ->
                ConfigStore.edit(this) { Schema.design.put(it, if (i == 1) "live" else "standard") }
                cfg = Config.load(this)
            })
            note("Live: taller favourite tiles that show what each app recommends right now, with the app's badge in the corner. The tile under the cursor moves on to the next recommendation every few seconds. Standard: the apps' own banners.")
            val clockSum = listOf(
                if (cfg.clockStyle == "analog") "Analog" else if (cfg.clock24) "24 h" else "12 h",
                if (cfg.clockCenter) "Centre" else "Left",
                when {
                    !cfg.weatherChip -> "no weather"
                    cfg.weatherByClock -> "weather beside it"
                    else -> "weather in the status bar"
                }
            ).joinToString("  ·  ") { Lang.tr(it) }
            go("clock", "Clock and weather", clockSum)
            note("The clock's look and place, the date, and where the weather shows: beside the clock or in the status bar.")
    }
    }

    fun clockPage() {
        with(ui) {
            section("Clock")
            add(SegmentRow(this, "Style", listOf("Digital", "Analog"), if (cfg.clockStyle == "analog") 1 else 0) { i ->
                ConfigStore.edit(this) { Schema.clock.put(it, if (i == 1) "analog" else "digital") }
                cfg = Config.load(this)
            })
            note("Analog: a thin ring with two hands, drawn once a minute.")
            add(SegmentRow(this, "Time format", listOf("24 h", "12 h"), if (cfg.clock24) 0 else 1) { i ->
                ConfigStore.edit(this) { Schema.clock24.put(it, i != 1) }
                cfg = Config.load(this)
                render(focusedRow() ?: 0)
            })
            note("13:05 or 1:05. The kids screen's clock follows it too.")
            toggle("Date below the clock", cfg.clockDate) { on -> edit { Schema.clockDate.put(it, on) } }
            add(SegmentRow(this, "Position", listOf("Left", "Centre"), if (cfg.clockCenter) 1 else 0) { i ->
                ConfigStore.edit(this) { Schema.clockCenter.put(it, i == 1) }
                cfg = Config.load(this)
            })
            note("Centre: the clock in the middle of the top, the background framed around it. The buttons stay in the top right corner.")
            section("Weather")
            val place = if (!cfg.weatherChip) 0 else if (cfg.weatherByClock) 2 else 1
            add(SegmentRow(this, "Weather", listOf("Off", "Status bar", "Beside the clock"), place) { i ->
                ConfigStore.edit(this) { r ->
                    Schema.weatherChip.put(r, i != 0)
                    if (i != 0) Schema.weatherByClock.put(r, i == 2)
                }
                cfg = Config.load(this)
            })
            note("Status bar: small, first in the capsule at the top right. Beside the clock: the temperature large, with the sky's icon, which leaves the top right corner room.")
            if (cfg.weather == null) inlineNote("Choose a weather source first: Smart home › Dashboard › Weather source.")
    }
    }

    fun statusPage() {
        with(ui) {
            if (!cfg.haEnabled) inlineNote("Set up Home Assistant first (Smart home › Connection).")
            add(SegmentRow(this, "Style", listOf("Full", "Compact"), if (cfg.statusCompact) 1 else 0) { i ->
                ConfigStore.edit(this) { Schema.statusCompact.put(it, i == 1) }
                cfg = Config.load(this)
            })
            note("Full: the name and the value (“Living room 21.5°”). Compact: the icon and the value only. When the full ones do not fit beside the clock, the bar turns compact by itself, and if that is still too wide the last ones step aside.")
            val weatherWhere = if (!cfg.weatherChip) "Off" else if (cfg.weatherByClock) "Beside the clock" else "In the status bar"
            go("clock", "Weather", weatherWhere)
            note("Where the weather shows is set with the clock: Home screen › Clock and weather.")
            section("Statuses  ·  up to 4")
            entityList("status", { r -> ConfigStore.array(r, Schema.STATUS) }, cfg.status, "Add status", "", false, max = 4)
            note("Any Home Assistant entity: a temperature, the gate, the power use. OK on one moves, renames or removes it.")
    }
    }

    fun scenesPage() {
        with(ui) {
            if (!cfg.haEnabled) inlineNote("Set up Home Assistant first (Smart home › Connection).")
            section("Quick actions  ·  up to 6")
            entityList(
                "scenes", { r -> ConfigStore.array(r, Schema.SCENES) }, cfg.scenes, "Add quick action",
                "scene,script,light,switch,input_boolean,button,input_button,automation,fan", false, max = 6
            )
            note("A scene, a script, a light or switch to turn on or off, a button to press. OK on one moves, renames or removes it.")
    }
    }

    fun nowPlayingPage() {
        with(ui) {
            row("Media player", cfg.nowPlaying ?: "None") {
                pick("Choose media player", "media_player") { entity, name ->
                    edit { r -> Schema.nowPlaying.put(r, entity); if (r.optString(Schema.nowPlayingLabel.key).isBlank()) Schema.nowPlayingLabel.put(r, name) }
                }
            }
            note("The card only shows while this player is playing. On the card, OK plays or pauses and Hold OK opens Music zones.")
            if (cfg.nowPlaying != null) {
                row("Card label", cfg.nowPlayingLabel) {
                    Popup.text(this, "Card label", cfg.nowPlayingLabel) { v -> edit { Schema.nowPlayingLabel.put(it, v) } }
                }
                row("Remove the card") { edit { Schema.nowPlaying.clear(it) } }
            }
            row("Music zones", "Roon") { open(Intent(this, MusicActivity::class.java)) }
            note("Every Roon zone with playback buttons; OK on a zone puts it on the home screen.")
    }
    }

    fun recoPage() {
        with(ui) {
            toggle("Show recommendations", cfg.recommendations) { on -> edit { Schema.recommendations.put(it, on) } }
            note("The streaming apps' rows below the home screen; Down on the bottom row slides up to them.")
            if (!cfg.recommendations) return
            toggle("Continue watching", cfg.recoWatchNext) { on -> edit { Schema.recoWatchNext.put(it, on) } }
            note("What you started watching in the apps, as the first row.")
            toggle("New in the library", cfg.recoLibrary) { on -> edit { Schema.recoLibrary.put(it, on) } }
            note("The films and series added to the library in the last two months, as a row after Continue watching; OK opens the title in the library.")
            toggle("“Recommendations” mark at the bottom", cfg.recoMarker) { on -> edit { Schema.recoMarker.put(it, on) } }
            note("The small mark at the bottom edge of the home screen that shows there are rows below. Down on the bottom row reaches them either way.")
            section("Apps")
            val list = publishers
            when {
                !Reco.allowed(this) -> inlineNote("Press Down on the bottom row of the home screen and choose Allow; then the apps can be chosen here.")
                list == null -> {
                    row("Looking for apps…")
                    val app = applicationContext
                    Bg.run({ Reco.publishers(app) }) { found ->
                        publishers = found ?: emptyList()
                        change { }
                    }
                }
                list.isEmpty() -> row("No app has published recommendations yet")
                else -> for ((pkg, name) in list) {
                    toggle(name, pkg !in cfg.recoHidden) { on ->
                        edit { r ->
                            val set = cfg.recoHidden.toMutableSet()
                            if (on) set.remove(pkg) else set.add(pkg)
                            Schema.recoHidden.put(r, set.toList())
                        }
                    }
                }
            }
            section("Row order")
            action("Reset the row order", cfg.recoOrder.isNotEmpty()) { edit { Schema.recoOrder.clear(it) } }
            note("On the home screen, hold OK on a recommendation to move its row up or down.")
    }
    }
}

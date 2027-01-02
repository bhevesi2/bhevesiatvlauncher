package hu.otthon.launcher.settings

import android.content.Intent
import hu.otthon.launcher.music.MusicSystem
import hu.otthon.launcher.AllAppsActivity
import hu.otthon.launcher.apps.Apps
import hu.otthon.launcher.base.Bg
import hu.otthon.launcher.base.Config
import hu.otthon.launcher.base.ConfigStore
import hu.otthon.launcher.apps.FavStore
import hu.otthon.launcher.apps.Folders
import hu.otthon.launcher.games.Games
import hu.otthon.launcher.core.HomeSlots
import hu.otthon.launcher.tv.Inputs
import hu.otthon.launcher.core.Lang
import hu.otthon.launcher.media.MediaLib
import hu.otthon.launcher.MusicActivity
import hu.otthon.launcher.ui.Popup
import hu.otthon.launcher.media.Reco
import hu.otthon.launcher.core.Schema
import hu.otthon.launcher.ui.SegmentRow
import hu.otthon.launcher.SettingsActivity
import hu.otthon.launcher.ui.label

/** Home screen: the background, the corner buttons, favourites, clock and weather, status bar, quick actions, now playing, inputs, recommendations. */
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
        "metro" -> "Metro tiles" to { metroPage() }
        "clock" -> "Clock and weather" to { clockPage() }
        "rare" -> "Rarely needed" to { rarePage() }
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
            HomeSlots.PHOTOS -> if (!hu.otthon.launcher.photos.Photos.ready(this)) "Shows once the photo server is connected (Settings › Photos)" else null
            HomeSlots.GAMES -> if (!Games.found(this)) "Shows once the Games folder has games" else null
            HomeSlots.CAMERAS -> if (!cfg.haEnabled) "Needs Home Assistant" else if (cfg.cameras.isEmpty()) "Shows once cameras are chosen" else null
            HomeSlots.MUSIC -> if (MusicSystem.current(this, cfg) == null) "Needs Magnus or Music Assistant" else null
            HomeSlots.DASHBOARD, HomeSlots.TODAY -> if (!cfg.haEnabled) "Needs Home Assistant" else null
            HomeSlots.STATUS -> if (!cfg.haEnabled) "Needs Home Assistant" else if (cfg.status.isEmpty() && !(cfg.weatherChip && cfg.weather != null)) "Empty: the dashboard button shows instead" else null
            else -> null
        }
    }

    fun slotsPart() {
        with(ui) {
            val l = cfg.slots
            add(SegmentRow(this, "Button names", listOf("Icon only", "Icon and name", "Expanding"),
                if (cfg.buttonExpand) 2 else if (cfg.buttonLabels) 1 else 0) { i ->
                ConfigStore.edit(this) {
                    Schema.buttonLabels.put(it, i == 1)
                    Schema.buttonExpand.put(it, i == 2)
                }
                cfg = Config.load(this)
            })
            note("Icon and name: the name under each button. Expanding: the button under the cursor opens into an oval with its name beside the icon.")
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
            note("Puts the corner buttons back as they came.")
            inlineNote("OK on a button: move it or take it off.")
    }
    }

    fun metroPage() {
        with(ui) {
            toggle("Picture behind the tiles", cfg.metroPicture) { on -> edit { Schema.metroPicture.put(it, on) } }
            note("The background picture shines through the tiles. Off: full colours on black.")
            toggle("One colour", cfg.metroOneColour) { on -> edit { Schema.metroOneColour.put(it, on) } }
            note("Every tile in the colour of your Magnus theme, or blue.")
            action("Put the tiles back in order", cfg.metroTiles.isNotEmpty()) { edit { r -> Schema.metroTiles.put(r, emptyList()) } }
            note("Their places and sizes as they came, and the hidden ones back.")
            inlineNote("On the home screen hold OK on a tile to move, resize or remove it, or to change its group. New ones: the + tile.")
    }
    }

    fun favoritesPage() {
        with(ui) {
            toggle("Show the favorites row", cfg.favoritesRow) { on -> edit { Schema.favoritesRow.put(it, on) } }
            note("Hidden, the apps are still under All apps.")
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
            if (favs.isNotEmpty()) note("OK on an app: move or remove it.")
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
            note("OK: show or hide, hold OK: rename.")
            section("Show in the quick settings")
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
            // the look's own wall: without it the rows below still work
            look.build { look.background() }
            val l = cfg.slots
            val favs = FavStore.get(this, cfg).size
            val apps = if (favs == 1) "1 app" else "$favs apps"
            add(SegmentRow(this, "Layout", listOf("Cards", "Metro"), if (cfg.metro) 1 else 0) { i ->
                edit { Schema.homeLook.put(it, if (i == 1) "metro" else "standard") }
            })
            note("Cards: the clock, the cards and the row of favorites on the picture. Metro: a wall of live tiles that rolls sideways.")
            if (cfg.metro) {
                go("metro", "Metro tiles", if (cfg.metroOneColour) "One colour" else "Many colours")
                note("The picture behind them, their colour, and putting them back in order.")
                go("favorites", "Favorites", apps)
                note("The apps that have a tile of their own.")
            } else {
                go("favorites", "Favorites row", if (!cfg.favoritesRow) "Hidden" else apps)
                note("The row of apps in the middle of the home screen.")
                go("buttons", "Buttons in the corners", "Bottom ${l.bottom.size} · top ${l.top.size}")
                note("The launcher's buttons in the bottom left and top right corners.")
            }
            go("scenes", "Quick actions", if (!cfg.haEnabled) "Needs Home Assistant" else if (cfg.scenes.size == 1) "1 item" else "${cfg.scenes.size} items")
            note("Home Assistant scenes and switches in the bottom right corner.")
            go("status", "Status bar", if (!cfg.haEnabled) "Needs Home Assistant" else if (cfg.status.size == 1) "1 item" else "${cfg.status.size} items")
            note("Home Assistant values at the top right, such as a temperature.")
            go("clock", "Clock and weather", listOf(
                if (cfg.clockStyle == "analog") "Analog" else if (cfg.clock24) "24 h" else "12 h",
                if (cfg.clockCenter) "Centre" else "Left"
            ).joinToString("  ·  ") { Lang.tr(it) })
            note("The clock's look and place, and where the weather shows.")
            go("reco", "Recommendations", if (cfg.recommendations) "On" else "Off")
            note("The streaming apps' rows below the home screen.")
            go("rare", "Rarely needed", "cards, tiles, motion, animals")
            note("Now playing and Continue cards, inputs, live tiles, wallpapers from a network folder, animations, OLED, animals.")
    }
    }

    /** What is set once, if ever. */
    fun rarePage() {
        with(ui) {
            section("Cards and tiles")
            go("nowplaying", "Now playing card", if (cfg.haEnabled && cfg.nowPlaying != null) cfg.nowPlayingLabel else MusicSystem.current(this, cfg)?.title ?: if (!cfg.haEnabled) "Needs Home Assistant" else "None")
            note("A card below the clock while music plays, with play and pause.")
            toggle("Continue card", cfg.continueCard) { on -> edit { Schema.continueCard.put(it, on) } }
            note("The film or series you began last, beside the Now playing card. OK plays it on, hold OK opens its page.")
            if (MusicSystem.current(this, cfg) == MusicSystem.MAGNUS) {
                toggle("Music from your phone", cfg.phoneCard) { on -> edit { Schema.phoneCard.put(it, on) } }
                note("What you heard on your phone last, as a card. OK plays it on at the TV's player.")
            }
            add(SegmentRow(this, "Tiles", listOf("Standard", "Live"), if (cfg.design == "live") 1 else 0) { i ->
                ConfigStore.edit(this) { Schema.design.put(it, if (i == 1) "live" else "standard") }
                cfg = Config.load(this)
            })
            note("Live: the tiles show what the apps recommend. Standard: the apps' own banners.")
            val inputs = Inputs.all(this)
            go("inputs", "Inputs", if (inputs.isEmpty()) "None" else "${inputs.count { it.id !in cfg.inputsHidden }} / ${inputs.size}")
            note("The TV's HDMI inputs in the quick settings.")
            look.build { look.rare() }
    }
    }

    fun clockPage() {
        with(ui) {
            section("Clock")
            add(SegmentRow(this, "Style", listOf("Digital", "Analog"), if (cfg.clockStyle == "analog") 1 else 0) { i ->
                ConfigStore.edit(this) { Schema.clock.put(it, if (i == 1) "analog" else "digital") }
                cfg = Config.load(this)
            })
            note("Analog: a thin ring with two hands.")
            add(SegmentRow(this, "Time format", listOf("24 h", "12 h"), if (cfg.clock24) 0 else 1) { i ->
                ConfigStore.edit(this) { Schema.clock24.put(it, i != 1) }
                cfg = Config.load(this)
                refresh(0)
            })
            note("13:05 or 1:05. The kids screen's clock follows it too.")
            toggle("Date below the clock", cfg.clockDate) { on -> edit { Schema.clockDate.put(it, on) } }
            add(SegmentRow(this, "Position", listOf("Left", "Centre"), if (cfg.clockCenter) 1 else 0) { i ->
                ConfigStore.edit(this) { Schema.clockCenter.put(it, i == 1) }
                cfg = Config.load(this)
            })
            note("Centre: the clock in the middle at the top.")
            section("Weather")
            val place = if (!cfg.weatherChip) 0 else if (cfg.weatherByClock) 2 else 1
            add(SegmentRow(this, "Weather", listOf("Off", "Status bar", "Beside the clock"), place) { i ->
                ConfigStore.edit(this) { r ->
                    Schema.weatherChip.put(r, i != 0)
                    if (i != 0) Schema.weatherByClock.put(r, i == 2)
                }
                cfg = Config.load(this)
            })
            note("Status bar: small, at the top right. Beside the clock: large.")
            if (cfg.weather == null) inlineNote("Choose a weather source first: Smart home › Dashboard › Weather source.")
    }
    }

    fun statusPage() {
        with(ui) {
            if (!cfg.haEnabled) inlineNote("Set up Home Assistant first (Smart home › Home Assistant connection).")
            add(SegmentRow(this, "Style", listOf("Short", "Full", "Compact"), Schema.STATUS_STYLES.indexOf(cfg.statusStyle).coerceAtLeast(0)) { i ->
                ConfigStore.edit(this) { Schema.statusStyle.put(it, Schema.STATUS_STYLES[i]) }
                cfg = Config.load(this)
            })
            note("Short: numbers without a name, words with it. Full: always name and value. Compact: icon and value.")
            val weatherWhere = if (!cfg.weatherChip) "Off" else if (cfg.weatherByClock) "Beside the clock" else "In the status bar"
            go("clock", "Weather", weatherWhere)
            note("Where the weather shows is set with the clock: Home screen › Clock and weather.")
            section("Statuses  ·  up to 4")
            entityList("status", { r -> ConfigStore.array(r, Schema.STATUS) }, cfg.status, "Add status", "", false, max = 4)
            note("Any Home Assistant entity. OK on one: move, rename or remove.")
    }
    }

    fun scenesPage() {
        with(ui) {
            if (!cfg.haEnabled) inlineNote("Set up Home Assistant first (Smart home › Home Assistant connection).")
            section("Quick actions  ·  up to 6")
            entityList(
                "scenes", { r -> ConfigStore.array(r, Schema.SCENES) }, cfg.scenes, "Add quick action",
                "scene,script,light,switch,input_boolean,button,input_button,automation,fan", false, max = 6
            )
            note("A scene, script, light, switch or button. OK on one: move, rename or remove.")
    }
    }

    fun nowPlayingPage() {
        with(ui) {
            row("Media player", cfg.nowPlaying ?: "None") {
                pick("Choose media player", "media_player") { entity, name ->
                    edit { r -> Schema.nowPlaying.put(r, entity); if (r.optString(Schema.nowPlayingLabel.key).isBlank()) Schema.nowPlayingLabel.put(r, name) }
                }
            }
            note("The card shows while this player plays.")
            if (cfg.nowPlaying != null) {
                row("Card label", cfg.nowPlayingLabel) {
                    Popup.text(this, "Card label", cfg.nowPlayingLabel) { v -> edit { Schema.nowPlayingLabel.put(it, v) } }
                }
                row("Remove the card") { edit { Schema.nowPlaying.clear(it) } }
            }
            row("Music zones") { open(Intent(this, MusicActivity::class.java)) }
            note("Every music zone with playback buttons.")
    }
    }

    fun recoPage() {
        with(ui) {
            toggle("Show recommendations", cfg.recommendations) { on -> edit { Schema.recommendations.put(it, on) } }
            note("The streaming apps' rows below the home screen.")
            if (!cfg.recommendations) return
            toggle("Continue watching", cfg.recoWatchNext) { on -> edit { Schema.recoWatchNext.put(it, on) } }
            note("What you started watching in the apps, as the first row.")
            toggle("New in the library", cfg.recoLibrary) { on -> edit { Schema.recoLibrary.put(it, on) } }
            note("Films and series added to the library in the last two months.")
            toggle("“Recommendations” mark at the bottom", cfg.recoMarker) { on -> edit { Schema.recoMarker.put(it, on) } }
            note("A small mark at the bottom that shows there are rows below.")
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

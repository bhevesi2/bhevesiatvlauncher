package hu.otthon.launcher.settings

import android.content.Intent
import hu.otthon.launcher.base.Bg
import hu.otthon.launcher.base.Config
import hu.otthon.launcher.base.ConfigStore
import hu.otthon.launcher.tv.Controllers
import hu.otthon.launcher.ControllersActivity
import hu.otthon.launcher.core.GameEngine
import hu.otthon.launcher.games.Games
import hu.otthon.launcher.core.Lang
import hu.otthon.launcher.base.LowRam
import hu.otthon.launcher.MediaActivity
import hu.otthon.launcher.media.FrameJob
import hu.otthon.launcher.media.Frames
import hu.otthon.launcher.media.Levelling
import hu.otthon.launcher.media.MediaLib
import hu.otthon.launcher.media.MusicInfo
import hu.otthon.launcher.ui.Popup
import hu.otthon.launcher.base.Prefs
import hu.otthon.launcher.games.RetroArch
import hu.otthon.launcher.core.Schema
import hu.otthon.launcher.SettingsActivity
import hu.otthon.launcher.ui.label

/** Media: the film library, TMDB, the music, the player. */
class MediaSettings(ui: SettingsActivity) : SettingsPart(ui) {
    private val photos = PhotoSettings(ui)

    override fun root() = mediaPage()

    override fun sub(key: String): Pair<String, () -> Unit>? = when (key) {
        "photos" -> "Photos" to { photos.page() }
        else -> null
    }

    fun mediaPage() {
        with(ui) {
            note("Films and series from folders on the Network Storage and from USB drives, with pictures and stories from TMDB. Open it with the film button on the home screen.")
            section("Where the films are")
            val sources = MediaLib.sources(this)
            go("storage", "Folders", if (sources.isEmpty()) "None yet" else sources.joinToString(", ") { it.name.ifBlank { it.label } })
            note("The library's folders on the Network Storage and the USB drives, with the wallpapers' and the games' folders: all in Storage, where they can be added, checked, changed and looked into.")
            section("Film data")
            val key = MediaLib.tmdbKey(this)
            row("TMDB key", if (key.isBlank()) "Not set: no pictures or stories" else "Set (…" + key.takeLast(4) + ")") {
                Popup.text(this, "TMDB key", "", "The API key or the API Read Access Token from themoviedb.org › Settings › API") { v ->
                    if (v.isBlank()) return@text
                    MediaLib.setTmdbKey(this, v)
                    toast("Checking the key…")
                    val app = applicationContext
                    Bg.run({ MediaLib.checkKey(app) }) { r ->
                        toast(if (r == "OK") "The key works" else (r ?: "TMDB not reachable"))
                        render(focusedRow() ?: 0)
                    }
                }
            }
            section("Library")
            val scanned = Prefs.of(this).getLong("media_scanned_at", 0L)
            row("Look through the folders now", if (MediaLib.scanning) MediaLib.progress + "…" else if (scanned == 0L) "Never yet" else
                android.text.format.DateFormat.format("yyyy.MM.dd HH:mm", scanned).toString() + " · " +
                    Lang.tr(Prefs.of(this).getString("media_scan_result", "") ?: "")) {
                if (MediaLib.scanning) return@row
                toast("Looking through the folders…")
                val app = applicationContext
                Bg.slow({ MediaLib.scan(app) }) { r -> toast(r ?: "Could not look through the folders"); render(focusedRow() ?: 0) }
            }
            // the turning posters and drifting backdrop: only where there is memory for them
            if (LowRam.on) row("3D effects", "Not on this TV: it needs more memory") { }
            else toggle("3D effects", MediaActivity.threeD(this)) { on -> Prefs.of(this).edit().putBoolean("media_3d", on).apply() }
            row("Open the library") { MediaActivity.open(this) }
            // the titles no film database knows: pictures from their own frames, made in the background
            toggle("Pictures from the films' frames", Frames.on(this)) { on ->
                Frames.setOn(this, on)
                if (on) FrameJob.schedule(this)
                MediaLib.trim()
            }
            val (made, bytes) = Frames.usage(this)
            val going = if (Frames.lookingThrough(this)) "  ·  " + Lang.tr("the whole library is being looked through") else ""
            row("Delete the pictures made from frames", (if (made == 0) Lang.tr("None yet") else
                "$made " + Lang.tr("titles") + "  ·  " + (if (bytes >= 1048576) "${(bytes + 524288) / 1048576} MB" else "${(bytes + 512) / 1024} KB")) + going) {
                if (made == 0) return@row
                Popup.menu(this, Lang.tr("Delete the pictures made from frames") + "?", listOf(Lang.tr("Yes"), Lang.tr("Cancel"))) { k ->
                    if (k != 0) return@menu
                    Frames.clear(this)
                    FrameJob.soon(this)
                    toast("Deleted: made again in the background, if they are on")
                    render(focusedRow() ?: 0)
                }
            }
            // volume levelling between films
            val level = Levelling.mode(this)
            row("Volume levelling", Lang.tr(Levelling.name(level))) {
                val names = Levelling.NAMES
                choose("Volume levelling", listOf(
                    "Off" to "The films as they are; Dolby and DTS sound passed on as it is",
                    "Between films" to "Every film as loud as the others",
                    "Between films + night mode" to "And the loud parts of a film brought down: quiet listening, clear talk"),
                    names.indexOfFirst { it.first == level }) { i ->
                    Levelling.setMode(this, names[i].first)
                    if (names[i].first != hu.otthon.launcher.core.Loudness.OFF) FrameJob.soon(this)
                }
            }.forward()
            note("How loud each film is, measured as broadcasting measures it: a few short parts of each film in the background (the same way as the pictures from frames), and what the player hears. With it on, the TV decodes Dolby and DTS sound itself instead of passing it on to an amplifier; ▲ in the player switches it during a film.")
            if (Frames.on(this)) row("Make the pictures now", if (Frames.running) Lang.tr("Making them…") else Lang.tr("Not waiting for the background run")) {
                if (Frames.running) return@row
                toast("Making the pictures from frames…")
                Frames.makeNow(this) { n -> toast(Lang.tr("Pictures made: ") + n); render(focusedRow() ?: 0) }
                render(focusedRow() ?: 0)
            }
            note("For the films and series TMDB, TVmaze and Wikipedia do not know: a backdrop and a poster from a frame of the film itself. The first time the whole library is looked through, after that only the new films, every few hours; only on the home network and never while something plays. Once the title is found, its real pictures take their place.")
            if (cfg.haEnabled && Prefs.of(this).getBoolean("ma_present", true)) {
                section("Music")
                // the music library's stories and pictures: fetched in the background once a day
                row("Music stories", if (MusicInfo.prefetching) Lang.tr("Fetching…") + " " + MusicInfo.progress
                    else Prefs.of(this).getString("music_info_result", "")?.ifBlank { null } ?: Lang.tr("Fetched in the background once a day")) {
                    MusicInfo.prefetch(this, cfg.client(), force = true)
                    toast("Fetching the stories in the background…")
                    render(focusedRow() ?: 0)
                }
            }
            section("Photos")
            go("photos", "Photos", photos.summary())
            note("The photos on the home server (Immich): browsing, slideshows, the TV's screensaver and \"On this day\".")
            section("Games")
            go("storage", "Games folder", Games.placeLabel(this))
            row("Controllers", Controllers.connected().size.let { if (it == 0) "None connected" else if (it == 1) "1 connected" else "$it connected" }) {
                open(Intent(this, ControllersActivity::class.java))
            }.forward()
            note("The connected game controllers, their batteries, pairing a new one, and a test of every button.")
            row("Look for games now", if (Games.found(this)) Lang.tr("Games found: ") + Games.list(this).size else Lang.tr("None found yet")) { storage.lookForGames() }
            if (RetroArch.installed(this)) {
                val ways = listOf(
                    GameEngine.AUTO to ("Automatic" to "RetroArch for the heavy games (GTA, Quake, Tomb Raider…), built-in DOS for the rest"),
                    GameEngine.RETROARCH to ("RetroArch" to "Every game in RetroArch: fast, its own saves"),
                    GameEngine.BUILTIN to ("Built-in DOS" to "Every game in the launcher: no other app, slower for the heavy ones")
                )
                val now = RetroArch.allEngine(this)
                row("DOS games run with", Lang.tr(ways.firstOrNull { it.first == now }?.second?.first ?: "Automatic")) {
                    choose("DOS games run with", ways.map { it.second }, ways.indexOfFirst { it.first == now }) { i ->
                        ConfigStore.edit(this) { Schema.gamesEngine.put(it, ways[i].first) }
                        cfg = Config.load(this)
                    }
                }.forward()
                note("A game's own choice (hold OK on its cover in Games) comes before this. Built-in DOS and RetroArch keep their saves apart.")
            }
            note("DOS games, one folder or .zip file per game, a picture beside it as its cover. They are played with the Games button on the home screen.")
    }
    }
}

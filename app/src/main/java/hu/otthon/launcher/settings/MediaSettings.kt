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
import hu.otthon.launcher.base.Bg
import hu.otthon.launcher.tv.Controllers
import hu.otthon.launcher.ControllersActivity
import hu.otthon.launcher.games.Games
import hu.otthon.launcher.base.Lang
import hu.otthon.launcher.base.LowRam
import hu.otthon.launcher.MediaActivity
import hu.otthon.launcher.media.MediaLib
import hu.otthon.launcher.media.MusicInfo
import hu.otthon.launcher.ui.Popup
import hu.otthon.launcher.base.Prefs
import hu.otthon.launcher.SettingsActivity
import hu.otthon.launcher.ui.label

/** Media: the film library, TMDB, the music, the player. */
class MediaSettings(ui: SettingsActivity) : SettingsPart(ui) {
    override fun root() = mediaPage()

    fun mediaPage() {
        with(ui) {
            note("Films and series from folders on the NAS and from USB drives, with pictures and stories from TMDB. Open it with the film button on the home screen.")
            section("Where the films are")
            val sources = MediaLib.sources(this)
            go("storage", "Folders", if (sources.isEmpty()) "None yet" else sources.joinToString(", ") { it.name.ifBlank { it.label } })
            note("The library's folders on the NAS and the USB drives, with the wallpapers' and the games' folders: all in Storage, where they can be added, checked, changed and looked into.")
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
            section("Games")
            go("storage", "Games folder", Games.placeLabel(this))
            row("Controllers", Controllers.connected().size.let { if (it == 0) "None connected" else if (it == 1) "1 connected" else "$it connected" }) {
                open(Intent(this, ControllersActivity::class.java))
            }.forward()
            note("The connected game controllers, their batteries, pairing a new one, and a test of every button.")
            row("Look for games now", if (Games.found(this)) Lang.tr("Games found: ") + Games.list(this).size else Lang.tr("None found yet")) { storage.lookForGames() }
            note("DOS games, one folder or .zip file per game, a picture beside it as its cover. They are played with the Games button on the home screen.")
    }
    }
}

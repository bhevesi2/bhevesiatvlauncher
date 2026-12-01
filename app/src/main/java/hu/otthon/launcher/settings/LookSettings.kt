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
import hu.otthon.launcher.base.Backgrounds
import hu.otthon.launcher.base.Config
import hu.otthon.launcher.base.ConfigStore
import hu.otthon.launcher.base.Lang
import hu.otthon.launcher.storage.NasWallpapers
import hu.otthon.launcher.base.Phase
import hu.otthon.launcher.base.Prefs
import hu.otthon.launcher.base.Schema
import hu.otthon.launcher.ui.SegmentRow
import hu.otthon.launcher.SettingsActivity
import hu.otthon.launcher.ui.SliderRow
import hu.otthon.launcher.ui.label

/** Appearance: the background and its darkening, the NAS wallpapers, animations, critters, language. */
class LookSettings(ui: SettingsActivity) : SettingsPart(ui) {
    override fun root() = backgroundPage()

    fun backgroundPage() {
        with(ui) {
            section("Background")
            val options = Backgrounds.options(this)
            row("Picture set", options.firstOrNull { it.key == cfg.background }?.title ?: cfg.background) {
                choose("Picture set", options.map { it.title to it.subtitle }, options.indexOfFirst { it.key == cfg.background }) { i ->
                    ConfigStore.edit(this) { Schema.background.put(it, options[i].key) }
                    cfg = Config.load(this)
                }
            }.forward()
            note("Each picture set has four pictures. The launcher switches between them at dawn, during the day, at dusk and at night, following the real sunrise and sunset. The picture behind this panel is a live preview.")
            if (Backgrounds.isPhoto(cfg.background)) {
                row("Next wallpaper") {
                    Backgrounds.next(this)
                    backdrop.show(cfg.background, Backgrounds.phase(this, cfg), true)
                }
            }
            nasSection()
            add(SliderRow(this, "Darkening", cfg.dim, 0f, 0.9f, 0.05f, { "${Math.round(it * 100)}%" }) { v ->
                backdrop.setDim(v)
                ConfigStore.edit(this) { Schema.dim.put(it, v) }
            })
            val phases = listOf(Phase.HAJNAL, Phase.NAPPAL, Phase.ALKONY, Phase.EJSZAKA)
            val previewed = Prefs.phaseOverride(this)
            add(SegmentRow(this, "Preview", listOf("Auto", "Dawn", "Day", "Dusk", "Night"), if (previewed == null) 0 else phases.indexOf(previewed) + 1) { i ->
                Prefs.setPhaseOverride(this, if (i == 0) null else phases[i - 1])
                backdrop.show(cfg.background, Backgrounds.phase(this, cfg), true)
            })
            note("A preview lasts 10 minutes, then the picture follows the sun again.")
            section("Motion")
            val levels = listOf("full", "reduced", "off")
            add(SegmentRow(this, "Animations", listOf("Full", "Reduced", "Off"), levels.indexOf(cfg.animations).coerceAtLeast(0)) { i ->
                ConfigStore.edit(this) { Schema.animations.put(it, levels[i]) }
                cfg = Config.load(this)
            })
            note("Reduced keeps only short fades. Off also stops the gliding cursor and the smooth scrolling.")
            toggle("OLED pixel shift", cfg.pixelShift) { on -> edit { Schema.pixelShift.put(it, on) } }
            note("For OLED screens: the home screen moves by a pixel or two every minute, so nothing stays in one place long enough to burn in. LCD screens (the TCL) don't need it.")
            section("Little visitors")
            add(SegmentRow(this, "Bears and bunnies", listOf("Off", "A few", "Lots"), cfg.critters) { i ->
                ConfigStore.edit(this) { Schema.critters.put(it, i) }
                cfg = Config.load(this)
            })
            note("They walk along the tops of the tiles and buttons on the home screen, sit down now and then, and hop from one to the next.")
            toggle("Christmas", cfg.christmas) { on -> edit { Schema.christmas.put(it, on) } }
            note("Reindeer take the place of the bears and bunnies, Santa's sleigh flies across the screen now and then, and the app tiles light up with a string of fairy lights instead of the glow.")
            section("Language")
            add(SegmentRow(this, "Language", listOf("English", "Magyar"), if (Lang.hu) 1 else 0) { i ->
                val code = if (i == 1) "hu" else "en"
                if ((code == "hu") != Lang.hu) {
                    ConfigStore.edit(this) { Schema.language.put(it, code) }
                    cfg = Config.load(this)
                    recreate()
                }
            })
            note("The launcher's language. The TV's own menus follow the TV's language.")
    }
    }

    fun nasSection() {
        with(ui) {
            val nas = cfg.nas
            go("storage", "Wallpapers from a network folder", nas?.label ?: "Not set")
            if (nas != null && cfg.background != NasWallpapers.KEY) row("Use these wallpapers") {
                edit { Schema.background.put(it, NasWallpapers.KEY) }
            }
            note("Pictures for a part of the day have a word for it in their name or folder: hajnal / dawn, nappal / day, alkony / dusk, éjszaka / night (others suit any time). Pictures with karácsony / christmas in their name or folder are for Christmas mode. Whatever is in the folder is used; the launcher looks again every half hour.")
    }
    }
}

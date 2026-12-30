package hu.otthon.launcher.settings

import hu.otthon.launcher.scenery.Backgrounds
import hu.otthon.launcher.base.Config
import hu.otthon.launcher.base.ConfigStore
import hu.otthon.launcher.core.Lang
import hu.otthon.launcher.storage.NasWallpapers
import hu.otthon.launcher.core.Phase
import hu.otthon.launcher.base.Prefs
import hu.otthon.launcher.core.Schema
import hu.otthon.launcher.ui.Tone
import hu.otthon.launcher.ui.SegmentRow
import hu.otthon.launcher.SettingsActivity
import hu.otthon.launcher.ui.SliderRow
import hu.otthon.launcher.ui.label

/**
 * What the screen looks like: the background and its darkening (the first rows of the home screen's
 * page), and what is seldom needed: the NAS wallpapers, animations, critters. The language is
 * among the system's rows.
 */
class LookSettings(ui: SettingsActivity) : SettingsPart(ui) {
    override fun root() = background()

    fun background() {
        with(ui) {
            val options = Backgrounds.options(this)
            row("Wallpapers", options.firstOrNull { it.key == cfg.background }?.title ?: cfg.background) {
                choose("Wallpapers", options.map { it.title to it.subtitle }, options.indexOfFirst { it.key == cfg.background }) { i ->
                    ConfigStore.edit(this) { Schema.background.put(it, options[i].key) }
                    cfg = Config.load(this)
                }
            }.forward()
            note("Four pictures for dawn, day, dusk and night, following the sun.")
            if (Backgrounds.isPhoto(cfg.background)) {
                row("Next wallpaper") {
                    Backgrounds.next(this)
                    backdrop.show(cfg.background, Backgrounds.phase(this, cfg), true)
                    peek()
                }
            }
            add(SliderRow(this, "Darkening", cfg.dim, 0f, 0.9f, 0.05f, { "${Math.round(it * 100)}%" }) { v ->
                backdrop.setDim(v)
                peek()
                ConfigStore.edit(this) { Schema.dim.put(it, v) }
            })
    }
    }

    fun rare() {
        with(ui) {
            section("Background")
            nasSection()
            val phases = listOf(Phase.HAJNAL, Phase.NAPPAL, Phase.ALKONY, Phase.EJSZAKA)
            val previewed = Prefs.phaseOverride(this)
            add(SegmentRow(this, "Preview", listOf("Auto", "Dawn", "Day", "Dusk", "Night"), if (previewed == null) 0 else phases.indexOf(previewed) + 1) { i ->
                Prefs.setPhaseOverride(this, if (i == 0) null else phases[i - 1])
                backdrop.show(cfg.background, Backgrounds.phase(this, cfg), true)
                Tone.follow(this, cfg)
                peek()
            })
            note("A preview lasts 10 minutes, then the picture follows the sun again.")
            section("Motion")
            val levels = listOf("full", "reduced", "off")
            add(SegmentRow(this, "Animations", listOf("Full", "Reduced", "Off"), levels.indexOf(cfg.animations).coerceAtLeast(0)) { i ->
                ConfigStore.edit(this) { Schema.animations.put(it, levels[i]) }
                cfg = Config.load(this)
            })
            note("Reduced: short fades only. Off: no motion at all.")
            toggle("OLED pixel shift", cfg.pixelShift) { on -> edit { Schema.pixelShift.put(it, on) } }
            note("For OLED screens, against burn-in. LCD screens don't need it.")
            section("Animals")
            add(SegmentRow(this, "Animals on the home screen", listOf("Off", "A few", "Lots"), cfg.critters) { i ->
                ConfigStore.edit(this) { Schema.critters.put(it, i) }
                cfg = Config.load(this)
            })
            note("Bears and bunnies walking on the tiles.")
            toggle("Christmas", cfg.christmas) { on -> edit { Schema.christmas.put(it, on) } }
            note("Reindeer, Santa's sleigh and fairy lights on the tiles.")
    }
    }

    fun language() {
        with(ui) {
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
            note("Pictures with dawn, day, dusk or night (hajnal, nappal, alkony, éjszaka) in their name or folder show at that time; christmas (karácsony) ones at Christmas.")
    }
    }
}

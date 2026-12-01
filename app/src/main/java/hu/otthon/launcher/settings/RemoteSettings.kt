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
import hu.otthon.launcher.tv.Adb
import hu.otthon.launcher.tv.AmpRemote
import hu.otthon.launcher.tv.AmpVolume
import hu.otthon.launcher.base.Bg
import hu.otthon.launcher.tv.ColorKeys
import hu.otthon.launcher.base.Config
import hu.otthon.launcher.base.ConfigStore
import hu.otthon.launcher.KeyService
import hu.otthon.launcher.ui.Popup
import hu.otthon.launcher.home.QuickPanel
import hu.otthon.launcher.base.Schema
import hu.otthon.launcher.ui.SegmentRow
import hu.otthon.launcher.SettingsActivity
import hu.otthon.launcher.tv.SettingsKey
import hu.otthon.launcher.ui.label

/** The remote: colour buttons, the gear button, the amplifier's volume. */
class RemoteSettings(ui: SettingsActivity) : SettingsPart(ui) {
    override fun root() = remotePage()

    fun remotePage() {
        with(ui) {
            note("The red, green, yellow and blue buttons of the remote, each with a Home Assistant action: a scene, a script, a light or switch to turn on or off, a button to press, or a camera to pop up.")
            section("Colour buttons")
            for ((key, title, _) in ColorKeys.KEYS) {
                val item = cfg.colorKeys[key]
                expand("color_$key", title, item?.title ?: "Nothing") {
                    row(if (item == null) "Choose an action" else "Choose another action") {
                        pick(title, ColorKeys.DOMAINS) { entity, name ->
                            edit { r -> ConfigStore.obj(r, Schema.COLOR_KEYS).put(key, JSONObject().put("entity", entity).put("label", name)) }
                        }
                    }
                    if (item?.entity != ColorKeys.QUICK) row("Open the quick settings") {
                        // for remotes without a gear button
                        edit { r -> ConfigStore.obj(r, Schema.COLOR_KEYS).put(key, JSONObject().put("entity", ColorKeys.QUICK).put("label", "Quick settings")) }
                        if (!KeyService.isOn(this) && cfg.haEnabled) {
                            Adb.run(this, cfg, ColorKeys.enableCommand(this)) { r -> if (r != Adb.Result.OK) toast(Adb.explain(r)) }
                        }
                    }
                    if (item != null) {
                        row("Name", item.title) {
                            Popup.text(this, "Name", item.label, "Shown when the button is pressed") { v ->
                                edit { r -> ConfigStore.obj(r, Schema.COLOR_KEYS).optJSONObject(key)?.put("label", v) }
                            }
                        }
                        row("Nothing") { edit { r -> ConfigStore.obj(r, Schema.COLOR_KEYS).remove(key) } }
                    }
                }
            }
            section("Where they work")
            val everywhere = cfg.colorKeysEverywhere
            add(SegmentRow(this, "Colour buttons work", listOf("On the home screen", "In every app"), if (everywhere) 1 else 0) { i ->
                setColorKeysEverywhere(i == 1)
            })
            if (everywhere && !KeyService.isOn(this)) note("Waiting for the TV to start the button service. If this stays, choose “In every app” again.")
            note("In every app, the launcher watches the colour buttons through an accessibility service, switched on over ADB by Home Assistant's Android TV integration. Only buttons that have an action are taken over; the others keep working as before in the apps, for example for teletext or the programme guide.")
            section("Gear button")
            val modes = SettingsKey.MODES
            val names = listOf("Automatic", "Quick settings", "Display & sound", "All settings", "TV decides")
            val cur = modes.indexOf(cfg.settingsKey).coerceAtLeast(0)
            row("Gear button opens", names[cur]) {
                choose("Gear button opens", names.map { it to null }, cur) { i ->
                    ConfigStore.edit(this) { Schema.settingsKey.put(it, modes[i]) }
                    cfg = Config.load(this)
                    if (modes[i] != "tv" && !KeyService.isOn(this) && cfg.haEnabled) {
                        Adb.run(this, cfg, ColorKeys.enableCommand(this)) { r -> if (r != Adb.Result.OK) toast(Adb.explain(r)) }
                    }
                }
            }.forward()
            row("Try the quick settings") { QuickPanel.show(this) }
            note("Google TV home answers the gear button with its settings panel. Automatic: while Google TV home is switched off, the button opens the launcher's own quick settings instead, in every app (through the same accessibility service as the colour buttons). Quick settings: always the launcher's panel, even with Google TV home on. The gear in the home screen's top right corner opens it too.")
            if (cfg.haEnabled) {
                ampSection()
            }
    }
    }

    /** The volume buttons working an infrared-only amplifier through a Home Assistant IR remote. */
    fun ampSection() {
        with(ui) {
            section("Volume buttons")
            val amp = cfg.amp
            row("Volume buttons work", if (amp == null) "The TV" else "The amplifier · ${amp.remote}") {
                pick("Infrared remote that reaches the amplifier", "remote") { entity, _ ->
                    edit { r -> ConfigStore.obj(r, Schema.AMP).put("remote", entity) }
                    if (!KeyService.isOn(this)) {
                        Adb.run(this, cfg, ColorKeys.enableCommand(this)) { r -> if (r != Adb.Result.OK) toast(Adb.explain(r)) }
                    }
                }
            }
            if (amp == null) {
                note("For an amplifier that only listens to infrared: the TV remote's volume and mute buttons are sent to it through an infrared remote in Home Assistant (a Broadlink), in every app.")
                return
            }
            fun learn(title: String, command: String) {
                toast("Point the amplifier's remote at the Broadlink and press $title")
                val c = cfg
                Bg.run({
                    try {
                        c.client()!!.call("remote", "learn_command", JSONObject()
                            .put("entity_id", amp.remote).put("device", amp.device).put("command", command).put("timeout", 15), 25000)
                        true
                    } catch (e: Exception) { false }
                }) { ok -> toast(if (ok == true) "Done: try it with “Try” below" else "Nothing was learnt, try again") }
            }
            fun test(title: String, command: String) {
                AmpVolume.test(this, cfg, command) { ok -> if (!ok) toast("Couldn't send $title") }
            }
            row("Try: volume up") { test("volume up", amp.up) }
            row("Try: volume down") { test("volume down", amp.down) }
            row("Try: mute") { test("mute", amp.mute) }
            expand("amp_learn", "Teach the Broadlink the amplifier's buttons", "Commands of “${amp.device}”") {
                row("Learn volume up") { learn("Volume +", amp.up) }
                row("Learn volume down") { learn("Volume −", amp.down) }
                row("Learn mute") { learn("Mute", amp.mute) }
                row("Commands saved as", amp.device) {
                    Popup.text(this, "Commands saved as", amp.device, "The device name in the Broadlink, e.g. ${AmpRemote.DEVICE}") { v ->
                        if (v.isNotBlank()) edit { r -> ConfigStore.obj(r, Schema.AMP).put("device", v.trim()) }
                    }
                }
            }
            row("Give the volume buttons back to the TV") { edit { r -> r.remove(Schema.AMP) } }
            note("The volume and mute buttons go to the amplifier in every app; holding a button keeps stepping. The amplifier tells nothing back, so the corner sign shows the direction, not the level. Set the TV's optical output to a fixed level, so the TV does not turn the sound down before the amplifier.")
    }
    }

    fun setColorKeysEverywhere(on: Boolean) {
        with(ui) {
            if (on == cfg.colorKeysEverywhere && on == KeyService.isOn(this)) return
            if (!cfg.haEnabled) {
                toast("Set up or switch on Home Assistant first: the TV only lets this be switched on over ADB")
                change { }
                return
            }
            if (!on && cfg.kids.on) {
                // the service stays: the kids profile's app lock needs it
                edit { Schema.colorKeysEverywhere.put(it, false) }
                return
            }
            toast(if (on) "Switching on…" else "Switching off…")
            Adb.run(this, cfg, if (on) ColorKeys.enableCommand(this) else ColorKeys.disableCommand()) { r ->
                Bg.main.postDelayed({
                    when {
                        r != Adb.Result.OK -> toast(Adb.explain(r))
                        on && !KeyService.isOn(this) -> toast("The TV did not start the button service")
                        on -> toast("The colour buttons now work in every app")
                        else -> toast("The colour buttons now work on the home screen only")
                    }
                    edit { Schema.colorKeysEverywhere.put(it, on && (r == Adb.Result.OK)) }
                }, 1500)
            }
    }
    }
}

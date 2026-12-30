package hu.otthon.launcher.settings

import hu.otthon.launcher.tv.Adb
import hu.otthon.launcher.apps.Apps
import hu.otthon.launcher.base.Bg
import hu.otthon.launcher.base.ConfigStore
import hu.otthon.launcher.base.CrashLog
import hu.otthon.launcher.core.Lang
import hu.otthon.launcher.tv.LocalAdb
import hu.otthon.launcher.base.LowRam
import hu.otthon.launcher.core.Schema
import hu.otthon.launcher.ui.SegmentRow
import hu.otthon.launcher.SettingsActivity
import hu.otthon.launcher.ui.label

/** System and about: default home app, performance tier, the TV's own player in Home Assistant. */
class SystemSettings(ui: SettingsActivity) : SettingsPart(ui) {
    override fun root() = systemPage()

    /** The tier's reason in Hungarian (LowRam.reason is English, for logs and Home Assistant). */
    fun tierReasonHu(): String = with(ui) {
        LowRam.reason
            .replace("set in the settings", "kézzel beállítva")
            .replace("Android calls it a low-RAM TV", "az Android kevés RAM-os TV-nek jelöli")
            .replace(" GB RAM", " GB RAM").replace(Regex("(\\d)\\.(\\d) GB"), "$1,$2 GB")
            .replace(Regex(" · (\\d) steps? lower after "), " · $1 szinttel lejjebb ezért: ")
            .replace("running out of memory", "elfogyott a memória")
            .replace("the graphics memory running out", "elfogyott a grafikus memória")
    }

    /** Hands the Home button to this launcher or back to Google TV home, through Home Assistant's ADB connection. */
    fun setDefaultHome(ours: Boolean) {
        with(ui) {
            val client = cfg.client()
            if (client == null) {
                toast("Set up or switch on Home Assistant first: the TV only lets this be changed over ADB")
                return
            }
            if (!ours && !Apps.stockInstalled(this)) {
                toast("Google TV home is not installed on this TV")
                return
            }
            val want = if (ours) packageName else Apps.stock(this)
            if (Apps.defaultHome(this) == want) {
                change(close = true) { }
                return
            }
            toast("Switching…")
            Adb.run(this, cfg, Apps.homeCommand(this, ours)) { r ->
                Bg.main.postDelayed({
                    when {
                        r != Adb.Result.OK -> toast(Adb.explain(r))
                        Apps.defaultHome(this) == want -> toast(if (ours) "The Home button now opens this launcher" else "The Home button now opens Google TV home")
                        else -> toast("The TV did not switch")
                    }
                    change(close = true) { }
                }, 700)
            }
    }
    }

    fun systemPage() {
        with(ui) {
            val version = try { packageManager.getPackageInfo(packageName, 0).versionName } catch (e: Exception) { "?" }
            LocalAdb.init(this)
            summary("$version  ·  " + Lang.tr("memory: " + LowRam.name()) + "  ·  ADB: " + Lang.tr(if (LocalAdb.ready()) "own" else "Home Assistant's"))
            section("Updates")
            about.updateRow()
            section("Home button")
            val current = Apps.defaultHome(this)
            val opens = when (current) {
                packageName -> "This launcher"
                Apps.STOCK_ATV, Apps.STOCK_GTV -> "Google TV home"
                null, "android" -> "The TV asks"
                else -> Apps.one(this, current)?.label ?: current
            }
            row("Home button", opens) {
                choose("Home button", listOf("This launcher" to null, "Google TV home" to null),
                    if (current == packageName) 0 else if (current == Apps.stock(this)) 1 else -1) { i -> setDefaultHome(i == 0) }
            }.forward()
            note("Changed over ADB; nothing is uninstalled.")
            section("ADB")
            row("Network ADB on this TV", if (LocalAdb.ready()) "Allowed" else "Not allowed yet · OK to ask") {
                toast("Answer on the TV: tick Always allow, then Allow")
                Bg.slow({ LocalAdb.shell("echo ok", askMs = 90_000) != null }) { ok ->
                    toast(if (ok == true) "Allowed: the launcher no longer needs Home Assistant for this" else "Not allowed")
                    refresh()
                }
            }
            note("Once allowed, ADB tasks need no Home Assistant.")
            row("This TV in Home Assistant (ADB)", cfg.adbEntity ?: "Automatic") {
                pick("Choose this TV's Android TV (ADB) player", "media_player") { entity, _ -> edit { Schema.adbEntity.put(it, entity) } }
            }
            note("The Android TV (ADB) player Home Assistant reaches this TV with.")
            section("Performance")
            val perf = listOf("auto", "high", "medium", "low")
            val chosen = perf.indexOf(Schema.performance.get(ConfigStore.read(this))).coerceAtLeast(0)
            add(SegmentRow(this, "Effects level", listOf("Auto", "Full", "Medium", "Saving"), chosen) { i ->
                if (i == chosen) return@SegmentRow
                ConfigStore.edit(this) { Schema.performance.put(it, perf[i]) }
                // the tier is read when the launcher starts: it starts again
                Bg.main.postDelayed({ CrashLog.restartNow(this) }, 300)
            })
            note(if (Lang.hu) "Most: ${mapOf("high" to "teljes", "medium" to "közepes", "low" to "takarékos")[LowRam.name()]} (${tierReasonHu()}). Az Automatikus a TV memóriájához igazodik. Váltáskor a launcher újraindul."
                else "Now: ${mapOf("high" to "full", "medium" to "medium", "low" to "saving")[LowRam.name()]} (${LowRam.reason}). Automatic follows the TV's memory. The launcher restarts when this is changed.")
            look.build { look.language() }
            section("Troubleshooting")
            row("Error log") { CrashLog.showLog(this) }
            note("The last crashes, if any.")
            row("Settings file", "Android/data/$packageName/files/config.json")
            section("Shortcuts")
            if (Apps.stockHomeIntent(this) != null) row("Open Google TV home", "stock launcher") { Apps.openStockHome(this) }
            row("Open Android TV settings") {
                if (!Apps.openSystemSettings(this)) toast("Android settings are not available")
            }
            about.build { about.aboutPage() }
    }
    }
}

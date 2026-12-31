package hu.otthon.launcher.settings

import android.content.Intent
import hu.otthon.launcher.tv.Adb
import hu.otthon.launcher.base.Bg
import hu.otthon.launcher.BunnyGameActivity
import hu.otthon.launcher.base.CrashLog
import hu.otthon.launcher.tv.LocalAdb
import hu.otthon.launcher.base.Prefs
import hu.otthon.launcher.core.Release
import hu.otthon.launcher.SettingsActivity
import hu.otthon.launcher.tv.Updates

/** About: the version and the updates, the last rows of the system's page. */
class AboutSettings(ui: SettingsActivity) : SettingsPart(ui) {
    override fun root() = aboutPage()

    fun aboutPage() {
        with(ui) {
            val version = try { packageManager.getPackageInfo(packageName, 0).versionName } catch (e: Exception) { "?" }
            section("Magnus Atrium")
            inlineNote("A clean home screen for this TV. No ads, no tracking.")
            // seven presses on the version: Répakaland, the bunny's game
            var presses = 0
            row("Version", version) {
                presses++
                when {
                    presses >= 7 -> { presses = 0; startActivity(Intent(this, BunnyGameActivity::class.java)) }
                    presses >= 4 -> toast("${7 - presses} more…")
                }
            }
            row("Source", "github.com/bhevesi2/bhevesiatvlauncher")
            row("Built-in wallpapers", "Unsplash")
            section("Film data")
            inlineNote("This product uses the TMDB API but is not endorsed or certified by TMDB.")
            inlineNote("Without a key, or where TMDB has nothing: series from TVmaze, films from Wikipedia (CC BY-SA), no key needed.")
    }
    }

    private var release: Release? = null

    private var updating = false

    /** Checks GitHub for a newer build; OK on a found one downloads it and has Home Assistant install it. */
    fun updateRow() {
        with(ui) {
            val r = release
            val newer = r != null && Updates.isNewer(this, r)
            val status = when {
                updating -> "Installing…"
                r == null -> "OK: check now"
                newer -> "${r.name} is ready  ·  OK: install"
                else -> "Up to date  ·  ${r.name}"
            }
            row(if (newer) "New version available" else "Check for updates", status) {
                when {
                    updating -> {}
                    newer -> install(r!!)
                    else -> {
                        toast("Checking…")
                        Bg.slow({ Updates.latest() }) { found ->
                            Updates.remember(this, found)
                            if (found == null) toast("Couldn't reach GitHub")
                            release = found
                            change { }
                        }
                    }
                }
            }
            if (newer) note("The launcher closes for a few seconds while it updates, then opens again.")
    }
    }

    fun install(r: Release) {
        with(ui) {
            if (!cfg.haEnabled && !LocalAdb.ready() && !LocalAdb.hasKey(this)) {
                toast("Set up or switch on Home Assistant first, or run update.bat on the PC")
                return
            }
            updating = true
            change { }
            toast("Downloading ${r.name}…")
            Bg.slow({
                Updates.download(this, r).also {
                    // the TV's own ADB not marked as allowed (a stored mark, which can go; the TV may
                    // still know the key): asked now, while someone is there to answer the TV's question
                    LocalAdb.init(this)
                    if (it != null && !LocalAdb.ready()) LocalAdb.shell("echo ok", askMs = 60_000)
                }
            }) { apk ->
                if (apk == null) {
                    updating = false
                    toast("The download did not work")
                    change { }
                    return@slow
                }
                toast("Installing…")
                // the install ends this process on purpose: not a crash to recover from
                Prefs.of(this).edit().putBoolean("front", false).commit()
                Adb.run(this, cfg, Updates.installCommand(this, apk), 90000) { res ->
                    // if this runs at all, the install did not replace the running launcher
                    CrashLog.stillFront(this)
                    updating = false
                    if (res != Adb.Result.OK) toast(Adb.explain(res))
                    change { }
                }
            }
    }
    }
}

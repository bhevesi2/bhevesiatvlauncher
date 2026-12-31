package hu.otthon.launcher.settings

import org.json.JSONObject
import hu.otthon.launcher.tv.Adb
import hu.otthon.launcher.apps.Apps
import hu.otthon.launcher.kids.Avatars
import hu.otthon.launcher.base.Bg
import hu.otthon.launcher.tv.ColorKeys
import hu.otthon.launcher.base.Config
import hu.otthon.launcher.base.ConfigStore
import hu.otthon.launcher.KeyService
import hu.otthon.launcher.kids.Kids
import hu.otthon.launcher.kids.KidsLibrary
import hu.otthon.launcher.kids.KidsStore
import hu.otthon.launcher.media.MediaLib
import hu.otthon.launcher.core.Lang
import hu.otthon.launcher.core.Listener
import hu.otthon.launcher.kids.MagnusPeople
import hu.otthon.launcher.music.MusicTrouble
import hu.otthon.launcher.kids.KidsTime
import hu.otthon.launcher.kids.PinPad
import hu.otthon.launcher.ui.Popup
import hu.otthon.launcher.kids.Profile
import hu.otthon.launcher.core.Schema
import hu.otthon.launcher.ui.SegmentRow
import hu.otthon.launcher.SettingsActivity
import hu.otthon.launcher.ui.label

/** The kids profile: on or off, names and pictures, PIN, time limits, allowed apps, the guard. */
class KidsSettings(ui: SettingsActivity) : SettingsPart(ui) {
    override fun root() = kidsPage()

    override fun sub(key: String): Pair<String, () -> Unit>? = when (key) {
        "kidsapps" -> "Allowed apps" to { kidsAppsPage() }
        "kidslib" -> "Films and cartoons" to { kidsLibraryPage() }
        else -> null
    }

    private var kidsChecked = false

    private fun kidsEdit(block: (JSONObject) -> Unit) = ui.edit { r -> block(ConfigStore.obj(r, Schema.KIDS)) }

    fun kidsPage() {
        with(ui) {
            val k = cfg.kids
            toggle("Kids profile", k.on) { on ->
                kidsEdit { Schema.Kids.on.put(it, on) }
                if (on && KidsTime.pin(this, cfg).isBlank()) askPin()
            }
            note("Only the apps you choose; leaving it needs your PIN.")
            if (!k.on) return
            row("Switch to the kids profile") {
                Profile.set(this, true)
                finish()
            }
            note("Back to the grown-ups' profile with the PIN.")

            section("Profiles")
            row("Name", k.name) {
                Popup.text(this, "Name", k.name, "The kids screen says: Hi, …!") { v -> if (v.isNotBlank()) { kidsEdit { Schema.Kids.name.put(it, v) }; MagnusPeople.kidsChanged(this) } }
            }
            row("Kids' picture", avatarName(k.avatar)) { chooseAvatar(true) }
            val who = MagnusPeople.current(this, k)
            val mainName = MagnusPeople.name(who, k)
            row("Grown-ups' profile name", mainName) {
                Popup.text(this, "Grown-ups' profile name", mainName, "Shown on the profile picker") { v ->
                    if (v.isBlank()) return@text
                    if (who != null) onServer(v, null) else kidsEdit { Schema.Kids.mainName.put(it, v) }
                }
            }
            row("Grown-ups' picture", avatarName(who?.avatar ?: k.mainAvatar)) { chooseAvatar(false) }
            if (who != null) note("The profiles are shared with Magnus: Settings › Music › Magnus.")
            val pin = KidsTime.pin(this, cfg)
            row("PIN", if (pin.isBlank()) "Not set" else if (KidsTime.haPinHelper) "•••• · Home Assistant" else "••••") { askPin() }
            note(when {
                KidsTime.haPinHelper -> "The PIN is kept in Home Assistant, the same on every TV."
                pin.isBlank() -> "Without a PIN anyone can open the grown-ups' profile."
                else -> "The PIN opens the grown-ups' profile."
            })
            val wakes = listOf("ask", "kids", "last")
            add(SegmentRow(this, "When the TV wakes up", listOf("Who's watching?", "Kids profile", "Last profile"), wakes.indexOf(k.onWake).coerceAtLeast(0)) { i ->
                KidsStore.edit(this) { Schema.Kids.onWake.put(it, wakes[i]); Schema.Kids.startKids.clear(it) }
                cfg = Config.load(this)
            })
            note("Who's watching?: the profiles to choose from whenever the TV wakes up.")

            section("Apps")
            val count = k.apps.count { Apps.one(this, it) != null }
            go("kidsapps", "Allowed apps", if (count == 1) "1 app" else "$count apps")
            note("The apps the kids profile shows and may open, in this order.")
            val folders = k.library.count { id -> MediaLib.sources(this).any { it.id == id } }
            go("kidslib", "Films and cartoons", if (folders == 0) Lang.tr("Off") else if (folders == 1) Lang.tr("1 folder") else "$folders " + Lang.tr("folders"))
            note("Library folders the kids may watch.")
            val guard = KeyService.isOn(this)
            row("Close apps that aren't allowed", if (guard) "On" else "Off") { enableGuard() }
            note(if (guard) "Closes every app the kids may not use, the TV settings too."
                 else "Off, the other apps are only hidden. Switching on needs Home Assistant.")

            section("Time")
            if (!kidsChecked && cfg.haEnabled) {
                kidsChecked = true
                val c = cfg
                Bg.run({ KidsTime.refresh(c, true) }) { change { } }
            }
            if (KidsTime.haReady) {
                val st = KidsTime.status(this, cfg)
                row("Time left today", st.left?.let { "$it min" } ?: "No limit")
                row("Bedtime", st.bedtime ?: "None")
                row("Wake-up", st.wake ?: "None")
                inlineNote("Set in Home Assistant, for every TV together.")
            } else {
                val limits = listOf(0, 30, 45, 60, 90, 120)
                add(SegmentRow(this, "Daily time", listOf("No limit", "30 min", "45 min", "1 h", "1½ h", "2 h"), limits.indexOf(k.limit).coerceAtLeast(0)) { i ->
                    KidsStore.edit(this) { Schema.Kids.limit.put(it, limits[i]) }
                    cfg = Config.load(this)
                })
                note("When it's used up, the apps sleep and the TV turns off ten minutes later.")
                val beds = listOf("", "19:00", "19:30", "20:00", "20:30", "21:00")
                add(SegmentRow(this, "Bedtime", listOf("None") + beds.drop(1), beds.indexOf(k.bedtime ?: "").coerceAtLeast(0)) { i ->
                    KidsStore.edit(this) { Schema.Kids.bedtime.put(it, beds[i]) }
                    cfg = Config.load(this)
                })
                note("After bedtime the apps sleep and the TV turns off ten minutes later.")
                val wakeTimes = listOf("", "06:30", "07:00", "07:30", "08:00")
                add(SegmentRow(this, "Wake-up", listOf("None", "6:30", "7:00", "7:30", "8:00"), wakeTimes.indexOf(k.wake ?: "").coerceAtLeast(0)) { i ->
                    KidsStore.edit(this) { Schema.Kids.wake.put(it, wakeTimes[i]) }
                    cfg = Config.load(this)
                })
                note("Before wake-up the apps stay asleep.")
            }
    }
    }

    fun avatarName(choice: String): String = with(ui) {
        when {
            choice.startsWith("emoji:") -> choice.removePrefix("emoji:")
            choice.startsWith("photo:") -> "Photo"
            choice.startsWith(Listener.MARK) -> "From Magnus"
            else -> "Letter"
        }
    }

    /** The name or the picture of the Magnus profile in front of the TV, changed where it lives. */
    private fun onServer(name: String?, avatar: String?) {
        with(ui) {
            val app = applicationContext
            Bg.slow({
                try { MagnusPeople.change(app, name, avatar); "" } catch (e: MusicTrouble) { e.message } catch (e: java.io.IOException) { "The Magnus server does not answer." }
            }) { r ->
                if (isFinishing) return@slow
                if (r != "") toast(r ?: "This did not work.")
                change { }
            }
        }
    }

    /** The profile picture: the letter, a built-in picture or a Home Assistant person's photo. */
    fun chooseAvatar(kids: Boolean) {
        with(ui) {
            val c = cfg
            val pref = if (kids) Schema.Kids.avatar else Schema.Kids.mainAvatar
            val there = !kids && MagnusPeople.current(this, c.kids) != null
            fun keep(choice: String) {
                if (there) return onServer(null, choice)
                kidsEdit { pref.put(it, choice) }
                if (kids) MagnusPeople.kidsChanged(this)
            }
            Avatars.choose(this, c, kids) { choice, person ->
                if (person == null) {
                    if (!choice.startsWith("photo:")) Avatars.forget(this, kids)
                    keep(choice)
                    return@choose
                }
                toast("Fetching the picture…")
                Bg.run({ Avatars.savePhoto(this, c, person, kids) }) { ok ->
                    if (ok == true) keep(choice) else toast("Couldn't fetch the picture")
                }
            }
    }
    }

    fun askPin() {
        with(ui) {
            PinPad.ask(this, "New PIN", "Opens the grown-ups' profile") { a ->
                PinPad.ask(this, "The same PIN again", null) { b ->
                    if (a != b) {
                        toast("The two PINs were different, try again")
                        return@ask
                    }
                    val c = cfg
                    Bg.run({ KidsTime.savePin(this, c, a) }) { ok ->
                        toast(if (ok == true) "PIN saved" else "Couldn't save the PIN")
                        change { }
                    }
                }
            }
    }
    }

    fun kidsAppsPage() {
        with(ui) {
            inlineNote("In apps with profiles (Netflix, Disney+) choose the kids profile inside the app too.")
            val chosen = cfg.kids.apps.toMutableList()
            // the films tile is put in order like the apps (it is added with the films' folders)
            val all = Apps.all(this) + listOfNotNull(KidsLibrary.entry(this, cfg), KidsLibrary.photos(this))
            section("Allowed")
            val shown = chosen.mapNotNull { p -> all.firstOrNull { it.pkg == p } }
            if (shown.isEmpty()) row("None yet")
            orderList("kid", shown.size, { shown[it].label }, { null }, numbered = true, commit = { from, to ->
                change {
                    val list = shown.map { it.pkg }.toMutableList()
                    val x = list.removeAt(from)
                    list.add(to, x)
                    // apps not installed now keep their place at the end
                    KidsStore.setApps(this, list + chosen.filter { it !in list })
                }
            }) { i ->
                listOf("Remove" to { change { chosen.remove(shown[i].pkg); KidsStore.setApps(this, chosen) } })
            }
            section("Add")
            for (app in all) {
                if (app.pkg in chosen) continue
                row("+  ${app.label}") {
                    change {
                        chosen.add(app.pkg)
                        KidsStore.setApps(this, chosen)
                    }
                }
            }
    }
    }

    /** Which of the library's folders the kids may watch from: each one on or off. */
    fun kidsLibraryPage() {
        with(ui) {
            inlineNote("The films tile shows only these folders' films and series. Everything else in the library stays with the grown-ups.")
            val sources = MediaLib.sources(this)
            if (sources.isEmpty()) {
                row("No library folders yet", "Settings › Storage") { }
                return
            }
            section("Folders")
            for (src in sources) {
                val on = src.id in cfg.kids.library
                toggle(src.name.ifBlank { src.path.ifBlank { src.share } }, on) { now ->
                    change {
                        val list = cfg.kids.library.filter { it != src.id && sources.any { s -> s.id == it } }.toMutableList()
                        if (now) list.add(src.id)
                        KidsStore.setLibrary(this, list, cfg.kids.apps)
                        cfg = Config.load(this)
                    }
                }
            }
            note("Its place among the apps is set in Allowed apps.")
        }
    }

    fun enableGuard() {
        with(ui) {
            if (!cfg.haEnabled) {
                toast("Set up or switch on Home Assistant first: the TV only lets this be switched on over ADB")
                return
            }
            toast("Switching on…")
            Adb.run(this, cfg, ColorKeys.enableCommand(this)) { r ->
                Bg.main.postDelayed({
                    toast(when {
                        r != Adb.Result.OK -> Adb.explain(r)
                        !KeyService.isOn(this) -> "The TV did not start closing apps that aren't allowed"
                        else -> "Closing apps that aren't allowed is on"
                    })
                    change { }
                }, 1500)
            }
    }
    }
}

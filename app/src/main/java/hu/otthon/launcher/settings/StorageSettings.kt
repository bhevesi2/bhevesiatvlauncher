package hu.otthon.launcher.settings

import hu.otthon.launcher.scenery.Backgrounds
import hu.otthon.launcher.base.Bg
import hu.otthon.launcher.base.Config
import hu.otthon.launcher.FilesActivity
import hu.otthon.launcher.games.Games
import hu.otthon.launcher.core.Lang
import hu.otthon.launcher.media.MediaLib
import hu.otthon.launcher.media.NasStore
import hu.otthon.launcher.media.OldFiles
import hu.otthon.launcher.storage.NasWallpapers
import hu.otthon.launcher.ui.Popup
import hu.otthon.launcher.base.Secrets
import hu.otthon.launcher.SettingsActivity
import hu.otthon.launcher.storage.Storage
import hu.otthon.launcher.ui.label

/** Storage: every place the launcher reads files from (libraries, wallpapers, games, USB), their logins. */
class StorageSettings(ui: SettingsActivity) : SettingsPart(ui) {
    override fun root() = storagePage()

    override fun sub(key: String): Pair<String, () -> Unit>? = if (key == "storage") "Storage" to { storagePage() } else null

    fun storagePage() {
        with(ui) {
            val all = Storage.all(this)
            val servers = all.groupBy { it.server }
            summary(if (all.isEmpty()) Lang.tr("No folders yet") else
                Lang.tr(if (all.size == 1) "1 folder" else "${all.size} folders") + "  ·  " +
                    servers.keys.count { it != "usb" }.let { "$it " + Lang.tr(if (it == 1) "Network Storage" else "Network Storages") })
            row("Open the file manager") { FilesActivity.open(this) }.forward()
            note("Browse the folders; nothing is changed or deleted.")
            for ((server, places) in servers) {
                section(if (server == "usb") "USB drives" else "\\\\" + places.first().src.host)
                for (pl in places) {
                    val name = if (pl.smb) pl.src.share + (if (pl.src.path.isBlank()) "" else "\\" + pl.src.path.replace('/', '\\')) else "USB"
                    row(name, Lang.tr(pl.use.word) + (if (pl.smb && pl.src.user.isNotBlank()) "  ·  " + pl.src.user else "")) { placeMenu(pl) }
                    note(when (pl.use) {
                        Storage.Use.LIBRARY -> "A folder of the film library."
                        Storage.Use.WALLPAPERS -> "The wallpapers' folder (Home screen and look › Rarely needed)."
                        Storage.Use.GAMES -> "The games' folder."
                    })
                }
            }
            section("On this TV")
            val (kept, games) = room ?: (-1L to 0L)
            row("The launcher's data", if (kept < 0) "…" else mb(kept) + (if (games > 1048576) "  ·  " + Lang.tr("of it copies of games") + " " + mb(games) else ""))
            row("Pictures and texts are kept on", if (kept < 0) "…" else where ?: Lang.tr("Nowhere: no Network Storage that can be written"))
            note("Only what the launcher cannot start without stays on the TV: its settings, the list of the films and installed games. Everything else goes to the Network Storage, the TV's own storage wears out with writing.")
            look()
            section("Add")
            row("+  A folder for the library", "Films and series") { addSmbSource() }
            if (MediaLib.sources(this).none { it.kind == "usb" }) row("+  USB drives for the library", "Every drive plugged into the TV") {
                if (MediaLib.saveSources(this, MediaLib.sources(this) + MediaLib.Source("usb", "USB", "usb", "", "", "", "")))
                    toast("Added. The TV must allow the launcher to read all files (done over ADB).")
                else toast("Could not save it: the TV's storage may be full")
                refresh(0)
            }
            if (cfg.nas == null) row("+  A folder for wallpapers") { askPlacePath(Storage.Place(Storage.NAS, Storage.Use.WALLPAPERS,
                MediaLib.Source(Storage.NAS, "Wallpapers", "smb", "", "", "", "")), "\\\\NAS\\Wallpapers", fresh = true) }
            if (Games.place(this) == null) row("+  A folder for games", "Now: found by itself") { setGamesFolder("\\\\NAS\\Games") }
    }
    }

    private var room: Pair<Long, Long>? = null
    private var where: String? = null
    private var lookedAt = 0L

    private fun mb(b: Long) = "%.1f MB".format(Lang.locale, b / 1048576.0)

    /** Counts the files and asks the Network Storage, off the main thread; then the page is shown again. */
    private fun look() {
        val now = System.currentTimeMillis()
        if (now - lookedAt < 30_000) return
        lookedAt = now
        val app = ui.applicationContext
        Bg.slow({ OldFiles.onTv(app) to NasStore.where(app) }) { r ->
            if (r == null) return@slow
            room = r.first
            where = r.second
            if (!ui.isFinishing && ui.showing("Storage")) ui.refresh()
        }
    }

    /** OK on a folder: what can be done with it. */
    fun placeMenu(pl: Storage.Place) {
        with(ui) {
            val acts = ArrayList<Pair<String, () -> Unit>>()
            acts.add("Look inside" to { FilesActivity.open(this, pl.key) })
            acts.add("Check it" to {
                toast("Checking…")
                val app = applicationContext
                Bg.slow({ Storage.check(app, pl) ?: "" }) { r -> toast(if (r.isNullOrEmpty()) "It works" else r) }
            })
            if (pl.smb) {
                acts.add("Change the path" to { askPlacePath(pl, pl.label, fresh = false) })
                acts.add("Change the user and password" to { askLogin(pl) })
            }
            when (pl.use) {
                Storage.Use.LIBRARY -> {
                    if (pl.smb) acts.add("Rename" to {
                        Popup.text(this, "Name", pl.src.name) { v ->
                            if (!MediaLib.saveSources(this, MediaLib.sources(this).map { if (it.id == pl.src.id) it.copy(name = v) else it })) toast("Could not save it: the TV's storage may be full")
                            refresh(0)
                        }
                    })
                    acts.add("Remove from the library" to { if (!Storage.remove(this, pl)) toast("Could not save it: the TV's storage may be full"); render(0) })
                }
                Storage.Use.WALLPAPERS -> {
                    acts.add("Read the folder again" to {
                        toast("Reading ${pl.label}…")
                        Bg.slow({ NasWallpapers.refresh(applicationContext, cfg) }) { ok ->
                            toast(if (ok == true) NasWallpapers.describe(this) else (NasWallpapers.lastError(this) ?: "Couldn't read the folder"))
                            if (cfg.background == NasWallpapers.KEY) backdrop.show(cfg.background, Backgrounds.phase(this, cfg), true)
                        }
                    })
                    acts.add("Forget this folder" to { Storage.remove(this, pl); Secrets.put(this, "nas_password", ""); render(0) })
                }
                Storage.Use.GAMES -> {
                    acts.add("Look for games now" to { lookForGames() })
                    acts.add("Find the games by itself instead" to { Storage.remove(this, pl); lookForGames(); render(0) })
                }
            }
            Popup.menu(this, pl.label, acts.map { Lang.tr(it.first) }) { k -> acts[k].second() }
    }
    }

    /** A folder's network path; the folder is tried with its sign-in before it is kept. */
    fun askPlacePath(pl: Storage.Place, now: String, fresh: Boolean) {
        with(ui) {
            Popup.text(this, "Network path", now, "As in Windows, e.g. \\\\NAS\\Filmek or \\\\192.168.2.2\\Media\\4K") { input ->
                if (input.isBlank()) return@text
                val parsed = MediaLib.parsePath(input)
                if (parsed == null) {
                    toast("Write the Network Storage and the share too, e.g. \\\\NAS\\Filmek")
                    askPlacePath(pl, input, fresh)
                    return@text
                }
                val (host, share, folder) = parsed
                fun tryIt(user: String, pw: String?) {
                    val src = pl.src.copy(host = host, share = share, path = folder, user = user)
                    val password = pw ?: Storage.password(this, pl)
                    toast("Trying the folder…")
                    val app = applicationContext
                    Bg.slow({ MediaLib.test(app, src, password) ?: "" }) { problem ->
                        if (!problem.isNullOrEmpty()) {
                            toast(problem)
                            askPlacePath(pl, input, fresh)
                            return@slow
                        }
                        toast(if (Storage.save(this, pl, host, share, folder, user, pw)) "Saved" else "Could not save it: the TV's storage may be full")
                        refresh(0)
                        if (pl.use == Storage.Use.WALLPAPERS) Bg.slow({ NasWallpapers.refresh(app, Config.load(app)) }) { }
                    }
                }
                if (!fresh) tryIt(pl.src.user, null)
                else Popup.text(this, "User name", Storage.all(this).firstOrNull { it.smb && it.src.host.equals(host, true) }?.src?.user ?: "", "Empty: guest") { user ->
                    Popup.text(this, "Password", "", "Kept on this TV only") { pw -> tryIt(user.trim(), pw) }
                }
            }
    }
    }

    /**
     * A folder's user and password. When other folders on the same NAS were reached with the same
     * user, the new password can be given to them too, in one go.
     */
    fun askLogin(pl: Storage.Place) {
        with(ui) {
            val others = Storage.sameLogin(this, pl)
            Popup.text(this, "User name", pl.src.user, "Empty: guest") { user0 ->
                val user = user0.trim()
                Popup.text(this, "Password", "", "Empty: keep the one kept now") { pw0 ->
                    val pw = pw0.ifEmpty { null }
                    toast("Trying the folder…")
                    val app = applicationContext
                    Bg.slow({ MediaLib.test(app, pl.src.copy(user = user), pw ?: Storage.password(app, pl)) ?: "" }) { problem ->
                        if (!problem.isNullOrEmpty()) {
                            toast(problem)
                            return@slow
                        }
                        if (!Storage.save(this, pl, pl.src.host, pl.src.share, pl.src.path, user, pw)) {
                            toast("Could not save it: the TV's storage may be full")
                            return@slow
                        }
                        refresh(0)
                        if (others.isEmpty()) {
                            toast("Saved")
                            return@slow
                        }
                        val q = Lang.tr("The same for the other folders on this Network Storage?") + " (" + others.size + ")"
                        Popup.menu(this, q, listOf(Lang.tr("Yes, for all of them"), Lang.tr("No, only this one"))) { k ->
                            if (k == 0) for (o in others) Storage.save(this, o, o.src.host, o.src.share, o.src.path, user, pw)
                            toast("Saved")
                            refresh(0)
                        }
                    }
                }
            }
    }
    }

    /**
     * A new NAS folder: its network path in one field (as in Windows: \\\\NAS\\Filmek), then the user
     * name and the password. The share is tried before it is kept; when it cannot be read, the
     * questions come again with the answers given.
     */
    fun addSmbSource(path0: String = "", user0: String? = null) {
        with(ui) {
            Popup.text(this, "Network path", path0, "As in Windows, e.g. \\\\192.168.2.2\\Filmek or \\\\NAS\\Media\\Sorozatok") { input ->
                if (input.isBlank()) return@text
                val parsed = MediaLib.parsePath(input)
                if (parsed == null) {
                    toast("Write the Network Storage and the share too, e.g. \\\\NAS\\Filmek")
                    addSmbSource(input, user0)
                    return@text
                }
                val (host, share, folder) = parsed
                Popup.text(this, "User name", user0 ?: cfg.nas?.user ?: "", "Empty: guest") { user ->
                    Popup.text(this, "Password", "", "Kept on this TV only") { pw ->
                        val id = "s" + java.lang.Long.toString(System.currentTimeMillis(), 36)
                        val name = (listOf(share) + folder.split('/').filter { it.isNotBlank() }).last()
                        val src = MediaLib.Source(id, name, "smb", host, share, folder, user.trim())
                        toast("Trying the folder…")
                        val app = applicationContext
                        Bg.slow({ MediaLib.test(app, src, pw) ?: "" }) { problem ->
                            if (!problem.isNullOrEmpty()) {
                                toast(problem)
                                addSmbSource(input, user)
                                return@slow
                            }
                            if (!MediaLib.saveSources(this, MediaLib.sources(this) + src)) {
                                toast("Could not save it: the TV's storage may be full")
                                return@slow
                            }
                            if (pw.isNotEmpty()) MediaLib.setPassword(this, id, pw)
                            toast("Added. Looking through it…")
                            refresh(0)
                            Bg.slow({ MediaLib.scan(app) }) { r -> toast(r ?: "Could not read the folder"); refresh(0) }
                        }
                    }
                }
            }
    }
    }

    fun lookForGames() {
        with(ui) {
            toast("Looking for games…")
            val app = applicationContext
            Bg.slow({ Games.scan(app) }) { list ->
                toast(if (list.isNullOrEmpty()) Lang.tr("No games found") else Lang.tr("Games found: ") + list.size)
                refresh(0)
            }
    }
    }

    /** The games folder by hand: its network path, then the sign-in (the library's, when it is the same NAS). */
    fun setGamesFolder(path0: String) {
        with(ui) {
            Popup.text(this, "Network path", path0, "As in Windows, e.g. \\\\NAS\\Games or \\\\192.168.2.2\\Media\\Games") { input ->
                if (input.isBlank()) return@text
                val parsed = MediaLib.parsePath(input)
                if (parsed == null) {
                    toast("Write the Network Storage and the share too, e.g. \\\\NAS\\Games")
                    setGamesFolder(input)
                    return@text
                }
                val (host, share, folder) = parsed
                val same = MediaLib.sources(this).firstOrNull { it.kind == "smb" && it.host.equals(host, true) }
                Popup.text(this, "User name", same?.user ?: cfg.nas?.user ?: "", "Empty: guest") { user ->
                    Popup.text(this, "Password", "", if (same != null && same.user == user.trim()) "Empty: the same as the film library's" else "Kept on this TV only") { pw0 ->
                        val pw = if (pw0.isEmpty() && same != null && same.user == user.trim()) MediaLib.password(this, same.id) else pw0
                        val src = MediaLib.Source(Games.SOURCE_ID, "Games", "smb", host, share, folder, user.trim())
                        toast("Trying the folder…")
                        val app = applicationContext
                        Bg.slow({ MediaLib.test(app, src, pw) ?: "" }) { problem ->
                            if (!problem.isNullOrEmpty()) {
                                toast(problem)
                                setGamesFolder(input)
                                return@slow
                            }
                            Games.setPlace(this, src, pw)
                            lookForGames()
                        }
                    }
                }
            }
    }
    }
}

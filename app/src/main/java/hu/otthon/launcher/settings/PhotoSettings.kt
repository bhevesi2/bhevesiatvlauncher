package hu.otthon.launcher.settings

import hu.otthon.launcher.PhotoDream
import hu.otthon.launcher.PhotosActivity
import hu.otthon.launcher.SettingsActivity
import hu.otthon.launcher.base.Bg
import hu.otthon.launcher.base.Config
import hu.otthon.launcher.base.ConfigStore
import hu.otthon.launcher.base.Prefs
import hu.otthon.launcher.core.HomeSlots
import hu.otthon.launcher.core.Immich
import hu.otthon.launcher.core.Lang
import hu.otthon.launcher.core.Schema
import hu.otthon.launcher.photos.Photos
import hu.otthon.launcher.tv.Adb
import hu.otthon.launcher.ui.Popup

/**
 * Settings › Media › Photos: the photo server (Immich), whose photos, the slideshow, the
 * screensaver, the home screen's "On this day" row and the kids' albums.
 */
class PhotoSettings(private val ui: SettingsActivity) {
    /** The albums, read once when the page is first shown (for the screensaver and the kids). */
    private var albums: List<Immich.Album>? = null
    private var albumsAsked = false

    fun summary(): String = with(ui) {
        if (!Photos.ready(this)) Lang.tr("Not connected")
        else Photos.me(this)?.name?.let { Lang.tr("Signed in: ") + it } ?: Lang.tr("Connected")
    }

    fun page() {
        with(ui) {
            val json = ConfigStore.read(this)
            note("Your photos from the home server (Immich), with the ones your partner shares with you: to look through, as a slideshow, as the TV's screensaver, and \"On this day\" on the home screen. Open them with the photo button on the home screen.")
            section("Connection")
            val url = Photos.url(this)
            row("Server address", url ?: (Immich.suggest(cfg.haUrl).ifBlank { null }?.let { Lang.tr("Not set: maybe ") + it } ?: Lang.tr("Not set"))) {
                Popup.text(this, "Server address", url ?: Immich.suggest(cfg.haUrl), "e.g. http://192.168.2.2:8181") { v ->
                    if (v.isBlank()) return@text
                    edit { Schema.photosUrl.put(it, Immich.normalize(v)) }
                }
            }
            if (!Photos.ready(this)) {
                row("Sign in", Lang.tr("With your Immich e-mail and password")) { signIn() }
                note("The password is not kept: the server gives this TV a key of its own that may only look at the photos, never change or delete them. It shows in Immich under Account settings › API keys, where it can be taken back.")
                advanced("photos-key") {
                    row("Use an API key instead") {
                        withAddress { address ->
                            Popup.text(this, "API key", "", "Immich › Account settings › API keys › New API key") { k ->
                                if (k.isBlank()) return@text
                                connect({ Photos.useKey(applicationContext, address, k) })
                            }
                        }
                    }
                }
            } else {
                val me = Photos.me(this)
                val partners = Photos.partners(this)
                row("Signed in as", me?.let { if (it.email.isNotBlank() && it.email != it.name) "${it.name} · ${it.email}" else it.name } ?: Lang.tr("Not read yet"))
                row("Shared with this account", if (partners.isEmpty()) Lang.tr("Nobody yet") else partners.joinToString(", ") { it.name })
                row("Check the connection") { connect({ Photos.refreshAccount(applicationContext) }) }
                row("Sign out") {
                    Popup.menu(this, Lang.tr("Sign out") + "?", listOf(Lang.tr("Yes"), Lang.tr("Cancel"))) { k ->
                        if (k != 0) return@menu
                        Photos.signOut(this)
                        albums = null; albumsAsked = false
                        refresh()
                    }
                }
                note("A partner's photos show once they share them with this account: in Immich, Account settings › Partner sharing, and on this account the partner's \"Show in timeline\" switched on.")
            }

            if (Photos.ready(this)) {
                section("Whose photos")
                val partners = Photos.partners(this)
                val whose = Photos.whose(this)
                val ids = listOf(Immich.Whose.ALL, Immich.Whose.MINE) + partners.map { it.id }
                row("Show", Lang.tr(Immich.whoseName(whose, partners))) {
                    choose("Whose photos", ids.map { Lang.tr(Immich.whoseName(it, partners)) to null }, ids.indexOf(whose)) { i ->
                        Photos.setWhose(this, ids[i])
                    }
                }.forward()
                note("The photos screen can switch this too, with the pill at its top. The faces (People) are this account's.")
            }

            section("Slideshow")
            val secs = listOf(5, 8, 12, 20, 30, 60)
            val now = Schema.photosSeconds.get(json)
            row("Each photo for", Lang.tr("$now seconds")) {
                choose("Each photo for", secs.map { Lang.tr("$it seconds") to null }, secs.indexOf(now)) { i ->
                    ConfigStore.edit(this) { Schema.photosSeconds.put(it, secs[i]) }
                }
            }.forward()
            val effects = listOf("kenburns" to ("Slow drift" to "The photo moves slowly into the picture while it is shown"), "fade" to ("Crossfade" to "Still photos, one fading into the next"))
            val eff = Schema.photosEffect.get(json)
            row("Effect", Lang.tr(effects.firstOrNull { it.first == eff }?.second?.first ?: "Slow drift")) {
                choose("Effect", effects.map { it.second }, effects.indexOfFirst { it.first == eff }) { i ->
                    ConfigStore.edit(this) { Schema.photosEffect.put(it, effects[i].first) }
                }
            }.forward()
            val orders = listOf(Immich.Order.SHUFFLE to "Shuffled", Immich.Order.NEWEST to "Newest first", Immich.Order.OLDEST to "Oldest first")
            val ord = Schema.photosOrder.get(json)
            row("Order", Lang.tr(orders.firstOrNull { it.first == ord }?.second ?: "Shuffled")) {
                choose("Order", orders.map { it.second to null }, orders.indexOfFirst { it.first == ord }) { i ->
                    ConfigStore.edit(this) { Schema.photosOrder.put(it, orders[i].first) }
                }
            }.forward()
            toggle("Videos too", Schema.photosVideos.get(json)) { on -> edit { Schema.photosVideos.put(it, on) } }
            toggle("Date and place on the photos", Schema.photosCaption.get(json)) { on -> edit { Schema.photosCaption.put(it, on) } }

            section("Screensaver")
            val saver = Schema.photosSaver.get(json)
            loadAlbums()
            val list = albums.orEmpty()
            val saverName = when {
                saver == "today" -> Lang.tr("On this day")
                saver.startsWith("album:") -> list.firstOrNull { it.id == saver.removePrefix("album:") }?.name ?: Lang.tr("An album")
                else -> Lang.tr("All the photos")
            }
            row("Shows", saverName) {
                val keys = listOf("all", "today") + list.map { "album:" + it.id }
                val shown = listOf(Lang.tr("All the photos") to Lang.tr("A mix from the whole library"), Lang.tr("On this day") to Lang.tr("The photos taken on this day in earlier years; on a day without any, all the photos")) +
                    list.map { it.name to Lang.tr("${it.count} photos") }
                choose("The screensaver shows", shown, keys.indexOf(saver)) { i -> ConfigStore.edit(this) { Schema.photosSaver.put(it, keys[i]) } }
            }.forward()
            val mine = Prefs.of(this).getBoolean("photos_saver_set", false)
            row(if (mine) "This TV's screensaver: the photos" else "Use as this TV's screensaver") { setSaver(true) }
            if (mine) row("Back to the TV's own screensaver") { setSaver(false) }
            note("Android TV starts its screensaver after the time set under the TV's Settings › Device preferences › Screen saver. Setting it goes through ADB, like the Home button.")

            section("Home screen")
            toggle("\"On this day\" among the recommendations", Schema.photosHomeRow.get(json)) { on -> edit { Schema.photosHomeRow.put(it, on) } }
            if (!cfg.slots.placed(HomeSlots.PHOTOS)) row("Put the Photos button on the home screen") {
                addButton(quiet = false)
                cfg = Config.load(this)
                refresh()
            }

            section("Kids profile")
            val kidsAlbums = Schema.photosKidsAlbums.get(json)
            row("Albums the kids may see", if (kidsAlbums.isEmpty()) Lang.tr("None: no photos for them") else Lang.tr("${kidsAlbums.size} albums")) { kidsPage() }.forward()

            section("On this TV")
            val bytes = Photos.cacheBytes(this)
            row("Pictures kept on this TV", "${(bytes + 524288) / 1048576L} MB") {
                Photos.clearCache(this)
                toast("Deleted: fetched again when they are needed")
                refresh()
            }
            if (Photos.ready(this)) row("Open the photos") { PhotosActivity.open(this) }
        }
    }

    private fun loadAlbums() {
        if (albumsAsked || !Photos.ready(ui)) return
        albumsAsked = true
        val app = ui.applicationContext
        Bg.slow({ Photos.albums(app) }) { a ->
            if (a != null) { albums = a; if (!ui.isFinishing) ui.refresh() }
        }
    }

    private fun kidsPage() {
        with(ui) {
            open(SettingsActivity.Page("Albums the kids may see") {
                val chosen = Schema.photosKidsAlbums.get(ConfigStore.read(this)).toSet()
                note("Only these albums show in the kids profile, on a Photos tile among their apps, and nothing else of the photos. Make an album for them in Immich with the photos they may see.")
                val list = albums
                when {
                    list == null -> { row("Reading the albums…"); loadAlbums() }
                    list.isEmpty() -> row("No albums yet")
                    else -> for (a in list) toggle(a.name, a.id in chosen) { on ->
                        val now = if (on) chosen + a.id else chosen - a.id
                        edit { r -> Schema.photosKidsAlbums.put(r, now.toList()) }
                        // the kids' Photos tile comes with the first album and goes with the last
                        hu.otthon.launcher.kids.KidsLibrary.syncPhotos(this, now.isNotEmpty())
                    }
                }
            })
        }
    }

    /**
     * The server's address, then the e-mail and the password. An address not set yet is asked
     * first (the guess from Home Assistant's address is only offered, never used unasked: that
     * may be a public name, not the server on the home network).
     */
    private fun signIn() {
        withAddress { address ->
            with(ui) {
                Popup.text(this, "E-mail", "", "The e-mail you sign in to Immich with") { email ->
                    if (email.isBlank()) return@text
                    Popup.text(this, "Password", "", "", secret = true) { pass ->
                        if (pass.isEmpty()) return@text
                        connect({ Photos.signIn(applicationContext, address, email, pass) })
                    }
                }
            }
        }
    }

    private fun withAddress(then: (String) -> Unit) {
        with(ui) {
            Photos.url(this)?.let { then(it); return }
            Popup.text(this, "Server address", Immich.suggest(cfg.haUrl), "e.g. http://192.168.2.2:8181") { v ->
                val address = Immich.normalize(v)
                if (address.isEmpty()) { toast("Write the photo server's address first"); return@text }
                ConfigStore.edit(this) { Schema.photosUrl.put(it, address) }
                then(address)
            }
        }
    }

    /** Runs [work] (null: it worked, else why not), says how it went and shows the page again. */
    private fun connect(work: () -> String?) {
        with(ui) {
            toast("Connecting…")
            Bg.slow({ work() ?: "" }) { r ->
                if (r == "") {
                    toast("Connected")
                    albums = null; albumsAsked = false
                    addButton(quiet = true)
                    cfg = Config.load(this)
                } else toast(r ?: "The photo server can't be reached")
                refresh()
            }
        }
    }

    /** The Photos button on the home screen, in the first corner with room. */
    private fun addButton(quiet: Boolean) {
        with(ui) {
            val l = Config.load(this).slots
            if (l.placed(HomeSlots.PHOTOS)) return
            val placed = HomeSlots.add(l, HomeSlots.PHOTOS, top = false) ?: HomeSlots.add(l, HomeSlots.PHOTOS, top = true)
            if (placed == null) {
                if (!quiet) toast("Both corners are full: remove a button first (Home screen › Buttons in the corners)")
                return
            }
            ConfigStore.edit(this) { placed.write(it) }
            if (!quiet) toast("The Photos button is on the home screen")
        }
    }

    /** This TV's screensaver: the photos, or back to the one it had before. */
    private fun setSaver(on: Boolean) {
        with(ui) {
            val p = Prefs.of(this)
            val c = cfg
            if (on) {
                Bg.slow({
                    // what it was, to go back to
                    val before = try { Adb.output(c, "settings get secure screensaver_components")?.trim() } catch (e: Exception) { null }
                    before?.takeIf { it.isNotBlank() && it != "null" && !it.contains("PhotoDream") }?.let { p.edit().putString("photos_saver_before", it).apply() }
                    Adb.runHere(c, "settings put secure screensaver_components ${PhotoDream.COMPONENT}; settings put secure screensaver_enabled 1")
                }) { r ->
                    if (r == Adb.Result.OK) {
                        p.edit().putBoolean("photos_saver_set", true).apply()
                        toast("The screensaver is now the photos")
                    } else toast(Adb.explain(r ?: Adb.Result.FAILED))
                    refresh()
                }
            } else {
                val before = p.getString("photos_saver_before", null) ?: "com.google.android.backdrop/.Backdrop"
                Bg.slow({ Adb.runHere(c, "settings put secure screensaver_components $before") }) { r ->
                    if (r == Adb.Result.OK) {
                        p.edit().putBoolean("photos_saver_set", false).apply()
                        toast("The TV's own screensaver is back")
                    } else toast(Adb.explain(r ?: Adb.Result.FAILED))
                    refresh()
                }
            }
        }
    }
}

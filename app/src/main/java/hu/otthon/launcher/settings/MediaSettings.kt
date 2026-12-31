package hu.otthon.launcher.settings

import android.content.Intent
import java.io.IOException
import org.json.JSONObject
import hu.otthon.launcher.kids.PinPad
import hu.otthon.launcher.kids.MagnusPeople
import hu.otthon.launcher.music.MagnusServer
import hu.otthon.launcher.music.MusicSystem
import hu.otthon.launcher.music.MusicTrouble
import hu.otthon.launcher.audio.BuiltIn
import hu.otthon.launcher.audio.UsbOut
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
import hu.otthon.launcher.media.FilmSound
import hu.otthon.launcher.media.FilmPreviews
import hu.otthon.launcher.media.WatchShare
import hu.otthon.launcher.media.OpenSubtitles
import hu.otthon.launcher.music.FilmMusic
import hu.otthon.launcher.media.SoundOut
import hu.otthon.launcher.media.MediaLib
import hu.otthon.launcher.media.MusicInfo
import hu.otthon.launcher.ui.Popup
import hu.otthon.launcher.base.Prefs
import hu.otthon.launcher.games.RetroArch
import hu.otthon.launcher.core.Schema
import hu.otthon.launcher.SettingsActivity
import hu.otthon.launcher.ui.label

/** Films: the film library, TMDB, the films' sound. */
class MediaSettings(ui: SettingsActivity) : SettingsPart(ui) {
    override fun root() = mediaPage()

    private var previews: FilmPreviews.Standing? = null
    private var previewsAt = 0L

    /** How the small pictures stand, asked of the Network Storage off the main thread; the page is shown again when it changed. */
    private fun lookAtPreviews() {
        val now = System.currentTimeMillis()
        if (now - previewsAt < 15_000) return
        previewsAt = now
        val app = ui.applicationContext
        Bg.slow({ FilmPreviews.standing(app) }) { st ->
            if (st == null || ui.isFinishing) return@slow
            fun key(s: FilmPreviews.Standing?) = s?.let { listOf(it.of, it.ready, it.partly, it.failed, it.state) }
            val new = key(st) != key(previews)
            previews = st
            if (new && ui.showing("Films")) ui.refresh()
            // while they are made the numbers go on
            if (FilmPreviews.making) Bg.main.postDelayed({ if (!ui.isFinishing && ui.showing("Films")) lookAtPreviews() }, 20_000)
        }
    }

    fun mediaPage() {
        with(ui) {
            note("Films and series from the Network Storage and USB, with covers and stories.")
            section("Where the films are")
            val sources = MediaLib.sources(this)
            go("storage", "Folders", if (sources.isEmpty()) "None yet" else sources.joinToString(", ") { it.name.ifBlank { it.label } })
            note("Added and changed in Storage.")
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
                        refresh(0)
                    }
                }
            }
            section("Library")
            val scanned = Prefs.of(this).getLong("media_scanned_at", 0L)
            row("Update the library now", if (MediaLib.scanning) MediaLib.progress + "…" else if (scanned == 0L) "Never yet" else
                android.text.format.DateFormat.format("yyyy.MM.dd HH:mm", scanned).toString() + " · " +
                    Lang.tr(Prefs.of(this).getString("media_scan_result", "") ?: "")) {
                if (MediaLib.scanning) return@row
                toast("Looking through the folders…")
                val app = applicationContext
                Bg.slow({ MediaLib.scan(app) }) { r -> toast(r ?: "Could not look through the folders"); refresh(0) }
            }
            // the turning posters and drifting backdrop: only where there is memory for them
            if (LowRam.on) row("3D effects", "Not on this TV: it needs more memory") { }
            else toggle("3D effects", MediaActivity.threeD(this)) { on -> Prefs.of(this).edit().putBoolean("media_3d", on).apply() }
            row("Open the library") { MediaActivity.open(this) }
            // the titles no film database knows: pictures from their own frames, made in the background
            toggle("Missing covers from the film", Frames.on(this)) { on ->
                Frames.setOn(this, on)
                if (on) FrameJob.schedule(this)
                MediaLib.trim()
            }
            val (made, bytes) = Frames.usage(this)
            val going = if (Frames.lookingThrough(this)) "  ·  " + Lang.tr("the whole library is being looked through") else ""
            row("Delete own covers", (if (made == 0) Lang.tr("None yet") else
                "$made " + Lang.tr("titles") + "  ·  " + (if (bytes >= 1048576) "${(bytes + 524288) / 1048576} MB" else "${(bytes + 512) / 1024} KB")) + going) {
                if (made == 0) return@row
                Popup.menu(this, Lang.tr("Delete own covers") + "?", listOf(Lang.tr("Yes"), Lang.tr("Cancel"))) { k ->
                    if (k != 0) return@menu
                    val app = applicationContext
                    Bg.slow({ Frames.clear(app) }) {
                        FrameJob.soon(app)
                        toast("Deleted: made again in the background, if they are on")
                        if (!isFinishing) refresh(0)
                    }
                }
            }
            // volume levelling between films
            val level = Levelling.mode(this)
            row("Volume levelling", Lang.tr(Levelling.name(level))) {
                val names = Levelling.NAMES
                choose("Volume levelling", listOf(
                    "Off" to "The films as they are",
                    "Between films" to "Every film as loud as the others",
                    "Between films + night mode" to "And the loud parts of a film brought down: quiet listening, clear talk"),
                    names.indexOfFirst { it.first == level }) { i ->
                    Levelling.setMode(this, names[i].first)
                    if (names[i].first != hu.otthon.launcher.core.Loudness.OFF) FrameJob.soon(this)
                }
            }.forward()
            // where Dolby and DTS sound is decoded
            val out = SoundOut.mode(this)
            row("Dolby and DTS sound", Lang.tr(SoundOut.name(out))) {
                choose("Dolby and DTS sound", listOf(
                    "Automatic" to "Passed on to an amplifier on HDMI that knows it, else decoded on the TV",
                    "Always decoded on the TV" to "Plain sound to the speakers, the optical output and any amplifier",
                    "Always passed on" to "As it is, for the TV or the amplifier to unpack"),
                    SoundOut.NAMES.indexOfFirst { it.first == out }) { i -> SoundOut.setMode(this, SoundOut.NAMES[i].first) }
            }.forward()
            row("Surround in stereo", Lang.tr(FilmSound.name(FilmSound.mode(this)))) {
                choose("Surround in stereo", listOf(
                    "Natural" to "Every channel in its usual measure",
                    "Clearer dialogue" to "The voices a little louder than the effects and the music",
                    "Even clearer dialogue" to "The voices well above the rest, less of the rear and the bass",
                    "Left to the TV" to "The TV mixes the channels itself"),
                    FilmSound.NAMES.indexOfFirst { it.first == FilmSound.mode(this) }) { i -> FilmSound.setMode(this, FilmSound.NAMES[i].first) }
            }.forward()
            note("How 5.1 and 7.1 sound reaches two speakers when it is decoded on the TV.")
            note("Decoded on the TV: plays on every output, without Atmos height. Passed on: an HDMI amplifier decodes it, Atmos too.")
            note("Volume levelling measures each film in the background and always decodes the sound on the TV.")
            section("While watching")
            toggle("Preview pictures when skipping", FilmPreviews.on(this)) { on -> FilmPreviews.setOn(this, on); if (on) FrameJob.soon(this) }
            note("Made in the background and kept on the Network Storage, for the films likely to be watched next.")
            if (LowRam.lite) row("Films with preview pictures", "Not on this TV: it needs more memory")
            else if (FilmPreviews.on(this)) {
                val st = previews
                row("Films with preview pictures", if (st == null) "…" else Lang.tr("${st.ready} of ${st.of}") + (if (st.partly > 0) "  ·  " + Lang.tr("${st.partly} partly") else "") +
                    (if (st.failed.isNotEmpty()) "  ·  " + Lang.tr("${st.failed.size} not possible") else ""))
                if (st != null) row("Now", Lang.tr(st.state) + (FilmPreviews.at?.let { "  ·  $it" } ?: ""))
                if (st != null && st.failed.isNotEmpty()) note(st.failed.take(3).joinToString("\n") { f -> f.substringBeforeLast(": ") + ": " + Lang.tr(f.substringAfterLast(": ")) })
                row("Make the preview pictures now") {
                    val waits = Frames.busyWhy(this)
                    if (waits != null) { toast("Waiting: $waits"); return@row }
                    if (!FilmPreviews.making) FilmPreviews.makeNow(this) { previewsAt = 0L; if (!isFinishing && showing("Films")) refresh() }
                    toast("Being made: the films played last come first")
                    previewsAt = 0L
                    Bg.main.postDelayed({ if (!isFinishing && showing("Films")) refresh() }, 1500)
                }
                lookAtPreviews()
            }
            toggle("Continue on any TV", WatchShare.on(this)) { on -> WatchShare.setOn(this, on) }
            note("Where a film was left and what has been seen, shared through the Network Storage.")
            if (MagnusServer.paired(this)) {
                row("Pause the music for films", if (FilmMusic.on(this)) FilmMusic.zoneName(this) else "Off") { pauseMusic() }.forward()
                note("The Magnus player that waits while a film plays on this TV.")
            }
            section("Subtitles from OpenSubtitles")
            row("Key", if (OpenSubtitles.key(this).isBlank()) "Not set" else "Set (…" + OpenSubtitles.key(this).takeLast(4) + ")") {
                Popup.text(this, "OpenSubtitles key", "", "From opensubtitles.com › Consumers") { v -> if (v.isNotBlank()) { OpenSubtitles.setKey(this, v); checkSubtitles() } }
            }
            row("User name", OpenSubtitles.user(this).ifBlank { "Not set" }) {
                Popup.text(this, "User name", OpenSubtitles.user(this)) { v -> OpenSubtitles.setUser(this, v); checkSubtitles() }
            }
            row("Password", if (OpenSubtitles.hasPassword(this)) "Set" else "Not set") {
                Popup.text(this, "Password", "", secret = true) { v -> if (v.isNotBlank()) { OpenSubtitles.setPassword(this, v); checkSubtitles() } }
            }
            note("Your own free account. Subtitles are downloaded from the player: ▲ › Subtitles.")
            section("Own covers")
            if (Frames.on(this)) row("Make own covers now", if (Frames.running) Lang.tr("Making them…") else Lang.tr("Not waiting for the background run")) {
                if (Frames.running) return@row
                toast("Making the pictures from frames…")
                Frames.makeNow(this) { n -> toast(Lang.tr("Pictures made: ") + n); refresh(0) }
                refresh(0)
            }
            note("For titles TMDB, TVmaze and Wikipedia don't know: a cover from a frame of the film.")
    }
    }
}

/** The settings that need an answer from elsewhere first. */
private fun SettingsActivity.pauseMusic() {
    val app = applicationContext
    val cfg = Config.load(this)
    Bg.run({ MusicSystem.MAGNUS.source(app, cfg)?.players() }) { list ->
        if (isFinishing) return@run
        if (list == null) { toast("The Magnus server does not answer."); return@run }
        val now = if (FilmMusic.on(this)) list.indexOfFirst { it.id == FilmMusic.zone(this) } + 1 else 0
        Popup.menu(this, "Pause the music for films", listOf(Lang.tr("Off")) + list.map { it.name }, now) { i ->
            FilmMusic.setZone(this, if (i == 0) null else list[i - 1])
            refresh(0)
        }
    }
}

/** The key and the account tried as soon as all of them are there. */
private fun SettingsActivity.checkSubtitles() {
    refresh(0)
    if (!OpenSubtitles.ready(this)) return
    val app = applicationContext
    toast("Checking the account…")
    Bg.slow({ OpenSubtitles.check(app) ?: "The account works" }) { r -> if (!isFinishing) toast(r ?: "OpenSubtitles does not answer.") }
}

/** Music: which system the music screen steers, the Magnus server, and this TV as a Music Assistant player. */
class MusicSettings(ui: SettingsActivity) : SettingsPart(ui) {
    override fun root() = musicPage()

    override fun sub(key: String): Pair<String, () -> Unit>? = when (key) {
        "music" -> "Built-in music player" to { builtInPage() }
        "magnus" -> "Magnus" to { magnusPage() }
        else -> null
    }

    fun musicPage() {
        with(ui) {
            val there = MusicSystem.available(this, cfg)
            val now = MusicSystem.current(this, cfg)
            if (there.size > 1) {
                row("Music system", now?.title) {
                    choose("Music system", there.map { it.title to null }, there.indexOf(now)) { i -> MusicSystem.choose(this, there[i]) }
                }.forward()
                note("What the music screen plays from. Also at the end of its list of players.")
            }
            go("magnus", "Magnus", if (MagnusServer.paired(this)) MagnusServer.name(this) else "Not connected")
            note("The library, players and radio of a Magnus server.")
            if (MusicSystem.ASSISTANT !in there) {
                inlineNote("For Music Assistant: Home Assistant with Music Assistant is needed.")
                return
            }
            section("Music Assistant")
            // the music library's stories and pictures: fetched in the background once a day
            row("Update artist and album info", if (MusicInfo.prefetching) Lang.tr("Fetching…") + " " + MusicInfo.progress
                else Prefs.of(this).getString("music_info_result", "")?.ifBlank { null } ?: Lang.tr("Fetched in the background once a day")) {
                MusicInfo.prefetch(this, cfg.client(), force = true)
                toast("Fetching the stories in the background…")
                refresh(0)
            }
            go("music", "Built-in music player", if (BuiltIn.on(this)) BuiltIn.name(this) else Lang.tr("Off"))
            note("This TV as a Music Assistant player.")
        }
    }

    // ---------- Magnus ----------

    /** The servers found on the network; null: not looked for yet. */
    private var found: List<MagnusServer.Found>? = null
    private var looking = false

    /** What the server said about its profiles, and why it said nothing. */
    private var people: JSONObject? = null
    private var trouble: String? = null
    private var asking = false

    /** The connection to a Magnus server: found on the network or by its address, let in with the server's code. */
    fun magnusPage() {
        if (MagnusServer.paired(ui)) connectedPage() else connectPage()
    }

    private fun connectPage() {
        with(ui) {
            inlineNote("On the server's web page, choose Add a device. Then pick the server here and enter the code.")
            val list = found
            if (list == null && !looking) look()
            section("Servers on the network")
            for (f in list.orEmpty()) row(f.name, f.url.removePrefix("http://")) { pair(f) }.forward()
            row(if (looking) "Looking for servers…" else "Look again", if (!looking && list?.isEmpty() == true) "None found" else null) {
                if (!looking) { look(); refresh(0) }
            }
            row("Enter an address") {
                Popup.text(this, "Address of the Magnus server", "", "For example 192.168.1.20") { typed ->
                    if (typed.isBlank()) return@text
                    ask({ MagnusServer.at(typed) }) { pair(it) }
                }
            }.forward()
        }
    }

    private fun look() {
        looking = true
        Bg.slow({ MagnusServer.find() }) { r ->
            looking = false
            found = r.orEmpty()
            again()
        }
    }

    private fun pair(to: MagnusServer.Found) {
        PinPad.ask(ui, to.name, "The code on the server's web page", count = 6, open = true) { code ->
            val app = ui.applicationContext
            ask({ MagnusServer.pair(app, to, code, BuiltIn.name(app).removeSuffix(" hi-fi")) }) {
                people = null
                ui.toast("Connected")
                again()
            }
        }
    }

    private fun connectedPage() {
        with(ui) {
            if (people == null && trouble == null && !asking) askPeople()
            row("Server", MagnusServer.name(this) + " · " + MagnusServer.address(this))
            row("State", trouble ?: if (people == null) "Connecting…" else "Connected") { askPeople(); refresh(0) }
            val list = people?.optJSONArray("profiles")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } }.orEmpty()
            if (list.size > 1) {
                val mine = list.indexOfFirst { it.optInt("id") == people?.optInt("mine") }
                fun called(o: JSONObject?) = o?.optString("name")?.ifBlank { null } ?: cfg.kids.mainName
                row("Listener", called(list.getOrNull(mine))) {
                    Popup.menu(this, "Listener", list.map { called(it) }, mine) { i ->
                        val p = list[i]
                        if (i == mine) return@menu
                        if (p.optBoolean("locked")) Popup.text(this, p.optString("name"), "", "PIN", secret = true) { pin -> listen(p.optInt("id"), pin) }
                        else listen(p.optInt("id"), "")
                    }
                }.forward()
                note("Whose favourites and history this TV uses.")
            }
            toggle("Shared profiles", MagnusPeople.wanted(this)) { now ->
                MagnusPeople.setWanted(this, now)
                if (now) MagnusPeople.refresh(this, force = true)
                refresh(0)
            }
            note("Names and pictures are the same here and in Magnus, and the profile picker shows everyone. Without the server the last known ones stay.")
            if (MagnusPeople.on(this) && cfg.kids.on && list.isNotEmpty()) kidRow()
            row("Disconnect") {
                Popup.menu(this, "Disconnect from Magnus?", listOf("Yes", "Cancel")) { k ->
                    if (k != 0) return@menu
                    MagnusServer.forget(this)
                    people = null
                    trouble = null
                    found = null
                    refresh(0)
                }
            }
            note("To connect again, a new code is needed.")
        }
    }

    /** Which profile of the server is the kids profile of this TV. */
    private fun kidRow() {
        with(ui) {
            val h = MagnusPeople.known(this)
            val people = h.people
            row("Kids profile in Magnus", h.kidProfile?.name ?: "None") {
                val names = people.map { MagnusPeople.name(it, cfg.kids) } + listOf(Lang.tr("New profile:") + " " + cfg.kids.name, Lang.tr("None"))
                Popup.menu(this, "Kids profile in Magnus", names, people.indexOfFirst { it.id == h.kid }.takeIf { it >= 0 } ?: names.lastIndex) { i ->
                    when (i) {
                        in people.indices -> { MagnusPeople.setKid(this, people[i]); refresh(0) }
                        people.size -> ask({ MagnusPeople.addKid(applicationContext) }) { askPeople() }
                        else -> { MagnusPeople.setKid(this, null); refresh(0) }
                    }
                }
            }.forward()
            note(if (h.push) "The last change has not reached Magnus yet. A locked profile holds it up."
                 else "Allowed apps, time and PIN stay on this TV.")
        }
    }

    private fun listen(id: Int, pin: String) {
        val server = MagnusServer.client(ui) ?: return
        ask({ server.ask("profile-use", "id" to id, "pin" to pin) }) { askPeople() }
    }

    private fun askPeople() {
        val server = MagnusServer.client(ui) ?: return
        asking = true
        trouble = null
        Bg.run({
            try { server.ask("profiles", readMs = 8000) to null } catch (e: MusicTrouble) { null to e.message } catch (e: IOException) { null to "The Magnus server does not answer." }
        }) { r ->
            asking = false
            people = r?.first
            if (r?.first != null) MagnusPeople.refresh(ui, force = true)
            trouble = if (r?.first != null) null else r?.second ?: "The Magnus server does not answer."
            again()
        }
    }

    /** Asks the server for something; its "no" is shown, a good answer goes to [then]. */
    private fun <T : Any> ask(what: () -> T, then: (T) -> Unit) {
        Bg.slow({
            try { what() to null } catch (e: MusicTrouble) { null to e.message } catch (e: IOException) { null to "The Magnus server does not answer." }
        }) { r ->
            if (ui.isFinishing) return@slow
            val got = r?.first
            if (got != null) then(got) else ui.toast(r?.second ?: "This did not work.")
        }
    }

    /** The page with what came in, if it is still the one on the screen. */
    private fun again() {
        if (!ui.isFinishing && ui.showing("Magnus")) ui.refresh(0)
    }

    /** The built-in music player: this TV as a Music Assistant player, bit-perfect to a USB DAC where Android allows it. */
    fun builtInPage() {
        with(ui) {
            note("Music Assistant plays through this TV's sound output or a USB DAC.")
            toggle("Built-in player", BuiltIn.on(this)) { on -> BuiltIn.set(this, on = on); refresh(0) }
            if (!BuiltIn.on(this)) return
            val st = BuiltIn.status(this)
            row("State", builtInState(st)) { refresh(0) }
            row("Name in Music Assistant", BuiltIn.name(this)) {
                Popup.text(this, "Name in Music Assistant", BuiltIn.name(this)) { v ->
                    if (v.isNotBlank()) { BuiltIn.set(this, name = v); refresh(0) }
                }
            }
            row("Music Assistant address", BuiltIn.serverSet(this).ifBlank { (BuiltIn.server(this) ?: "?") + " · " + Lang.tr("Home Assistant's") }) {
                Popup.text(this, "Music Assistant address", BuiltIn.serverSet(this), "Empty: the same as Home Assistant's (the add-on)") { v ->
                    BuiltIn.set(this, server = v); refresh(0)
                }
            }
            toggle("Music plays on this TV first", BuiltIn.defaultHere(this)) { on -> BuiltIn.set(this, defaultHere = on); refresh(0) }
            note("Off: the music screen starts with the player chosen last.")
            section("Sound output")
            toggle("Bit-perfect sound to a USB DAC", BuiltIn.bitPerfect(this)) { on -> BuiltIn.set(this, bitPerfect = on); refresh(0) }
            val am = getSystemService(android.media.AudioManager::class.java)
            val dac = UsbOut.device(am)
            row("USB DAC", dac?.productName?.toString()?.ifBlank { null } ?: Lang.tr(if (dac == null) "None plugged in" else "Plugged in"))
            if (android.os.Build.VERSION.SDK_INT < 34) {
                note(Lang.tr("Bit-perfect needs Android 14; this TV has Android ") + android.os.Build.VERSION.RELEASE + Lang.tr(": the music goes through Android's mixer, resampled to its rate."))
            } else if (dac != null) {
                row("Formats the DAC takes", UsbOut.describe(am, dac) ?: Lang.tr("None: this TV does not offer bit-perfect for this DAC"))
                note("Bit-perfect: set the volume on the DAC or the amplifier.")
            } else {
                note("Plug in a USB DAC for unchanged sound.")
            }
            note("In Music Assistant, turn off this player's normalisation, DSP and limiter, and keep FLAC.")
        }
    }

    private fun builtInState(st: org.json.JSONObject): String {
        val err = st.optString("error")
        val fmt = st.optString("format")
        val path = st.optString("path")
        val s = when (st.optString("state")) {
            "playing" -> Lang.tr("Playing")
            "paused" -> Lang.tr("Paused")
            "idle" -> Lang.tr("Ready, connected to Music Assistant")
            "connecting" -> if (err.isNotBlank()) Lang.tr(err) else Lang.tr("Connecting…")
            else -> Lang.tr("Starting…")
        }
        val dac = st.optString("dac")
        val how = when {
            path.isBlank() -> ""
            st.optBoolean("bitperfect") -> Lang.tr("Bit-perfect") + if (dac.isNotBlank()) " · $dac" else ""
            else -> (if (dac.isNotBlank()) "$dac · " else "") + Lang.tr("through Android's mixer (resampled)")
        }
        val trouble = if (err.isNotBlank() && st.optString("state") != "connecting") Lang.tr(err) else ""
        return listOf(s, fmt, how, trouble).filter { it.isNotBlank() }.joinToString(" · ")
    }
}

/** Photos: the photo server (Immich) and everything shown from it. */
class PhotosPart(ui: SettingsActivity) : SettingsPart(ui) {
    private val photos = PhotoSettings(ui)

    override fun root() = photos.page()
}

/** Games: the games' folder, the controllers, which DOS player runs them. */
class GamesSettings(ui: SettingsActivity) : SettingsPart(ui) {
    override fun root() = gamesPage()

    fun gamesPage() {
        with(ui) {
            go("storage", "Games folder", Games.placeLabel(this))
            note("One folder or .zip per game, with a picture beside it as its cover.")
            row("Controllers", Controllers.connected().size.let { if (it == 0) "None connected" else if (it == 1) "1 connected" else "$it connected" }) {
                open(Intent(this, ControllersActivity::class.java))
            }.forward()
            note("Connected controllers, pairing and a button test.")
            row("Look for games now", if (Games.found(this)) Lang.tr("Games found: ") + Games.list(this).size else Lang.tr("None found yet")) { storage.lookForGames() }
            if (RetroArch.installed(this)) {
                val ways = listOf(
                    GameEngine.AUTO to ("Automatic" to "RetroArch for the heavy games (GTA, Quake, Tomb Raider…), built-in DOS for the rest"),
                    GameEngine.RETROARCH to ("RetroArch" to "Every game in RetroArch: fast, its own saves"),
                    GameEngine.BUILTIN to ("Built-in DOS" to "Every game in the launcher: no other app, slower for the heavy ones")
                )
                val now = RetroArch.allEngine(this)
                row("DOS game player", Lang.tr(ways.firstOrNull { it.first == now }?.second?.first ?: "Automatic")) {
                    choose("DOS game player", ways.map { it.second }, ways.indexOfFirst { it.first == now }) { i ->
                        ConfigStore.edit(this) { Schema.gamesEngine.put(it, ways[i].first) }
                        cfg = Config.load(this)
                    }
                }.forward()
                note("A game's own choice (hold OK on its cover) comes first.")
            }
        }
    }
}

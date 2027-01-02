package hu.otthon.launcher.home

import android.app.Dialog
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Rect
import android.view.FocusFinder
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import hu.otthon.launcher.AllAppsActivity
import hu.otthon.launcher.CamerasActivity
import hu.otthon.launcher.GamesActivity
import hu.otthon.launcher.HomeActivity
import hu.otthon.launcher.MaActivity
import hu.otthon.launcher.MediaActivity
import hu.otthon.launcher.PhotosActivity
import hu.otthon.launcher.PickEntityActivity
import hu.otthon.launcher.PopupService
import hu.otthon.launcher.R
import hu.otthon.launcher.TodayActivity
import hu.otthon.launcher.apps.AppColors
import hu.otthon.launcher.apps.Apps
import hu.otthon.launcher.apps.FavStore
import hu.otthon.launcher.apps.Folders
import hu.otthon.launcher.base.Bg
import hu.otthon.launcher.base.ConfigStore
import hu.otthon.launcher.base.Fmt
import hu.otthon.launcher.base.HaItem
import hu.otthon.launcher.base.LowRam
import hu.otthon.launcher.base.Motion
import hu.otthon.launcher.core.HomeSlots
import hu.otthon.launcher.core.Lang
import hu.otthon.launcher.core.Metro
import hu.otthon.launcher.core.Schema
import hu.otthon.launcher.core.Vivid
import hu.otthon.launcher.games.Games
import hu.otthon.launcher.ha.Actions
import hu.otthon.launcher.ha.HaApi
import hu.otthon.launcher.media.MediaLib
import hu.otthon.launcher.media.Reco
import hu.otthon.launcher.music.MusicCommand
import hu.otthon.launcher.music.MusicSystem
import hu.otthon.launcher.photos.Photos
import hu.otthon.launcher.ui.C
import hu.otthon.launcher.ui.Edge
import hu.otthon.launcher.ui.FocusGlide
import hu.otthon.launcher.ui.Glow
import hu.otthon.launcher.ui.Look
import hu.otthon.launcher.ui.Popup
import hu.otthon.launcher.ui.RowScroller
import hu.otthon.launcher.ui.RowView
import hu.otthon.launcher.ui.Skin
import hu.otthon.launcher.ui.dp
import hu.otthon.launcher.ui.label
import hu.otthon.launcher.ui.rounded
import hu.otthon.launcher.ui.weatherIcon
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * The home screen's "Metro" layout: everything as a tile on one wall that rolls sideways, in
 * groups, in place of the cards, the favourites' row and the corner buttons. The tiles are live:
 * they show what the apps recommend, what plays, the lamps, the cameras, the day; one of them
 * turns at a time. The places and sizes are worked out in [Metro].
 */
class MetroHome(h: HomeActivity) : HomePart(h) {
    /** This layout is chosen (the kids' screen has its own). */
    val on: Boolean get() = h.cfg.metro && !h.kidsCtl.kidsOn
    /** The wall; null until the screen is built, or when it could not be. */
    var box: RowScroller? = null
        private set
    private lateinit var wall: FrameLayout
    private var groups: List<Metro.Group> = emptyList()
    private var offers: List<Metro.Offer> = emptyList()
    private var places: List<Metro.Place> = emptyList()
    private val tiles = LinkedHashMap<String, MetroTile>()
    private var last: String? = null
    private var playing: NowPlayingCard.Shown? = null
    private var begun: MediaLib.Title? = null
    private var carried: String? = null
    val arranging: Boolean get() = carried != null

    companion object {
        const val UNIT = 84f
        const val GAP = 8f
        private const val STEP = UNIT + GAP
        /** The groups' names over the wall. */
        private const val HEAD = 31f
        private const val HEIGHT = HEAD + Metro.ROWS * STEP - GAP
        const val BLACK = 0xFF0B0C0F.toInt()
        private const val BLUE = 0xFF1747C9.toInt()
        /** What stays at the top right: everything else has a tile. */
        val SLOTS = HomeSlots.Layout(emptyList(), listOf(HomeSlots.STATUS, HomeSlots.QUICK), true)

        private const val PLAYS = "np"
        private const val BEGUN = "continue"
        private const val LAMPS = "lamps"
        private const val CAMERAS = "cameras"
        private const val TODAY = "today"
        private const val WEATHER = "weather"
        private const val LIBRARY = TileContent.LIBRARY
        private const val MUSIC = TileContent.MUSIC
        private const val PHOTOS = TileContent.PHOTOS
        private const val GAMES = TileContent.GAMES
        private const val ALL_APPS = "apps"
        private const val DASHBOARD = "dashboard"
        private const val APP = "app:"
        private const val STATE = "stat:"
        private const val ACTION = "act:"
        /** A tile made by hand, of anything in Home Assistant. */
        private const val OWN = "own:"
        private const val PLUS = "add"
        /** The screen that chooses it answers with this. */
        const val PICK = 21
        private const val TO_PRESS = "light,switch,input_boolean,fan,automation,scene,script,button,input_button"
        private const val TO_READ = "sensor,binary_sensor,climate,cover,lock,weather,person,device_tracker,media_player,number,input_number,select,input_select,vacuum,sun,update,counter,timer,input_text,input_datetime"

        private val COLOURS = mapOf(PLAYS to 0xFF14506B, BEGUN to 0xFF31465C, LAMPS to 0xFF8A5A00, CAMERAS to 0xFF0B6E4F, TODAY to 0xFF1747C9,
            WEATHER to 0xFF0A6C98, LIBRARY to 0xFF9A2340, MUSIC to 0xFF6A2FA0, PHOTOS to 0xFF006D70, GAMES to 0xFFA34700)
        private val NAMES = mapOf(PLAYS to "Now playing", BEGUN to "Continue", LAMPS to "Lights", CAMERAS to "Cameras", TODAY to "Today", WEATHER to "Weather",
            LIBRARY to "Library", MUSIC to "Music", PHOTOS to "Photos", GAMES to "Games", ALL_APPS to "All apps", DASHBOARD to "Dashboard", PLUS to "New tile")
        private val ICONS = mapOf(PLAYS to R.drawable.ic_music, BEGUN to R.drawable.ic_film, LAMPS to R.drawable.ic_bulb, CAMERAS to R.drawable.ic_camera,
            TODAY to R.drawable.ic_today, WEATHER to R.drawable.ic_cloud, LIBRARY to R.drawable.ic_clapper, MUSIC to R.drawable.ic_music,
            PHOTOS to R.drawable.ic_picture, GAMES to R.drawable.ic_gamepad, ALL_APPS to R.drawable.ic_grid, DASHBOARD to R.drawable.ic_dashboard, PLUS to R.drawable.ic_plus)
        /** The page of the settings that belongs to a tile, by the corner button it stands for. */
        private val SLOT = mapOf(CAMERAS to HomeSlots.CAMERAS, TODAY to HomeSlots.TODAY, LIBRARY to HomeSlots.LIBRARY, MUSIC to HomeSlots.MUSIC,
            PHOTOS to HomeSlots.PHOTOS, GAMES to HomeSlots.GAMES, DASHBOARD to HomeSlots.DASHBOARD, LAMPS to HomeSlots.QUICK)
        private val OK = setOf(KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER)

        private fun way(key: Int) = when (key) {
            KeyEvent.KEYCODE_DPAD_LEFT -> Metro.Way.LEFT
            KeyEvent.KEYCODE_DPAD_RIGHT -> Metro.Way.RIGHT
            KeyEvent.KEYCODE_DPAD_UP -> Metro.Way.UP
            KeyEvent.KEYCODE_DPAD_DOWN -> Metro.Way.DOWN
            else -> null
        }
    }

    // ---------- the wall ----------

    fun build() = guard {
        wall = FrameLayout(h).apply { clipChildren = false }
        val b = RowScroller(h).apply {
            visibility = View.GONE
            isFocusable = false
            val side = h.dp(Edge.SIDE)
            setPadding(side, 0, side, 0)
            addView(wall, FrameLayout.LayoutParams(-2, h.dp(HEIGHT)))
        }
        h.content.addView(b, LinearLayout.LayoutParams(-1, h.dp(HEIGHT)).apply { topMargin = h.dp(29f) })
        box = b
    }

    /** The screen is built again for other settings: the tiles too. */
    fun rebuild() = guard {
        val b = box ?: return@guard
        stopTurning()
        carried = null
        tiles.clear()
        wall.removeAllViews()
        b.visibility = if (on) View.VISIBLE else View.GONE
        if (!on) return@guard
        // what there was under this name may be something else now
        cameraAt = 0L; lampsAt = 0L; dayAt = 0L
        offers = offers()
        groups = Metro.read(h.cfg.metroTiles, offers)
        place(false)
        h.recos.lastRows?.let { recommended(it) }
        if (h.resumed) startTurning()
    }

    private fun here() = offers.mapTo(HashSet()) { it.id }

    /** The tiles there can be now, in the order they come in. */
    private fun offers(): List<Metro.Offer> = with(h) {
        val out = ArrayList<Metro.Offer>()
        fun add(id: String, group: String, size: Metro.Size, yes: Boolean = true) { if (yes) out.add(Metro.Offer(id, group, size)) }
        var n = 0
        for (token in FavStore.get(this, cfg)) {
            if (if (Folders.isToken(token)) Folders.get(this, Folders.idOf(token)) == null else Apps.one(this, token) == null) continue
            add(APP + token, Metro.APPS, if (n++ < 2) Metro.Size.MEDIUM else Metro.Size.BANNER)
        }
        val home = cfg.haEnabled
        val music = MusicSystem.current(this, cfg) != null
        val films = MediaLib.sources(this).isNotEmpty()
        add(PLAYS, Metro.NOW, Metro.Size.WIDE, music || home && cfg.nowPlaying != null)
        add(BEGUN, Metro.NOW, Metro.Size.WIDE, films && cfg.continueCard)
        add(LAMPS, Metro.HOME, Metro.Size.MEDIUM, home && (cfg.adbEntity != null || cfg.quickLights.isNotEmpty()))
        add(CAMERAS, Metro.HOME, Metro.Size.MEDIUM, home && cfg.cameras.isNotEmpty())
        add(TODAY, Metro.HOME, Metro.Size.MEDIUM, home)
        add(WEATHER, Metro.HOME, Metro.Size.MEDIUM, home && cfg.weather != null)
        if (home) {
            for (s in cfg.status) add(STATE + s.entity, Metro.HOME, Metro.Size.SMALL)
            for (s in cfg.scenes) add(ACTION + s.entity, Metro.HOME, Metro.Size.SMALL)
            for (s in cfg.metroOwn) add(OWN + s.entity, Metro.HOME, if (s.domain == "camera") Metro.Size.MEDIUM else Metro.Size.SMALL)
        }
        add(LIBRARY, Metro.CONTENT, Metro.Size.MEDIUM, films)
        add(MUSIC, Metro.CONTENT, Metro.Size.MEDIUM, music)
        add(PHOTOS, Metro.CONTENT, Metro.Size.MEDIUM, Photos.ready(this))
        add(GAMES, Metro.CONTENT, Metro.Size.MEDIUM, Games.found(this))
        add(ALL_APPS, Metro.CONTENT, Metro.Size.SMALL)
        add(DASHBOARD, Metro.CONTENT, Metro.Size.SMALL, home)
        add(PLUS, Metro.CONTENT, Metro.Size.SMALL)
        out.distinctBy { it.id }
    }

    /** Puts every tile where it belongs; [glide]: the ones that were elsewhere move there. */
    private fun place(glide: Boolean) {
        places = Metro.places(groups, here())
        val there = places.mapTo(HashSet()) { it.id }
        for (id in tiles.keys.toList()) if (id !in there) wall.removeView(tiles.remove(id))
        for (i in wall.childCount - 1 downTo 0) if (wall.getChildAt(i) !is MetroTile) wall.removeViewAt(i)
        var group = -1
        val shown = groups.filter { g -> g.tiles.any { it.id in there } }
        for (p in places) {
            val x = Math.round(h.dp(1000f) / 1000f * p.x * STEP)
            val y = h.dp(HEAD + p.row * STEP)
            val w = h.dp(p.size.w * STEP - GAP)
            val high = h.dp(p.size.h * STEP - GAP)
            if (p.group != group) {
                group = p.group
                wall.addView(h.label(shown[group].title, 20f, C.TEXT, light = true), 0,
                    FrameLayout.LayoutParams(-2, -2).apply { leftMargin = Math.round(h.dp(1000f) / 1000f * (p.x - p.col) * STEP) })
            }
            val before = tiles[p.id]
            val t = before ?: make(p.id, p.size).also { tiles[p.id] = it; wall.addView(it) }
            val lp = t.layoutParams as? FrameLayout.LayoutParams ?: FrameLayout.LayoutParams(w, high)
            val dx = lp.leftMargin - x
            val dy = lp.topMargin - y
            lp.width = w; lp.height = high; lp.leftMargin = x; lp.topMargin = y
            t.layoutParams = lp
            if (t.size != p.size) { t.size = p.size; t.again(false) }
            if (glide && before != null && (dx != 0 || dy != 0) && Motion.level != Motion.OFF) {
                t.translationX = dx.toFloat(); t.translationY = dy.toFloat()
                t.animate().translationX(0f).translationY(0f).setDuration(200).setInterpolator(Motion.EASE).start()
            }
        }
    }

    private fun make(id: String, size: Metro.Size): MetroTile {
        val app = if (id.startsWith(APP) && !Folders.isToken(id.removePrefix(APP))) Apps.one(h, id.removePrefix(APP)) else null
        val t = MetroTile(h, id, size, colour(id), h.cfg.metroPicture)
        t.app = app
        t.tag = "tile:$id"
        t.setOnClickListener { guard { press(id) } }
        t.setOnLongClickListener { guard { menu(id) }; true }
        t.onFocusChangeListener.let { own ->
            t.setOnFocusChangeListener { v, f -> own.onFocusChange(v, f); if (f) last = id }
        }
        tiles[id] = t
        faces(id)
        return t
    }

    private fun colour(id: String): Int {
        if (h.cfg.metroOneColour) return Skin.now.let { if (it === Skin.of("")) BLUE else Metro.shade(it.accent) }
        COLOURS[id]?.let { return it.toInt() }
        if (id.startsWith(APP)) {
            val token = id.removePrefix(APP)
            val app = if (Folders.isToken(token)) null else Apps.one(h, token)
            return Metro.shade(app?.let { AppColors.of(it) } ?: 0xFF4A5361.toInt())
        }
        val item = item(id) ?: return 0xFF4A5361.toInt()
        val e = item.entity
        return when {
            item.domain == "camera" -> COLOURS.getValue(CAMERAS)
            pressed(id) && item.domain == "scene" -> 0xFF3A3F8F
            e.contains("gate") || e.contains("garage") || e.contains("door") || item.domain == "lock" || item.domain == "cover" -> 0xFF7A2F5C
            e.contains("temp") || item.domain == "climate" -> 0xFFA8380C
            e.contains("power") || e.contains("energy") || e.contains("electric") -> 0xFF3C6B12
            pressed(id) -> 0xFF3A3F8F
            else -> 0xFF4A5361
        }.toInt()
    }

    private fun item(id: String): HaItem? = when {
        id.startsWith(STATE) -> h.cfg.status.firstOrNull { it.entity == id.removePrefix(STATE) }
        id.startsWith(ACTION) -> h.cfg.scenes.firstOrNull { it.entity == id.removePrefix(ACTION) }
        id.startsWith(OWN) -> h.cfg.metroOwn.firstOrNull { it.entity == id.removePrefix(OWN) }
        else -> null
    }

    /** OK does something at home with it; the others only show. */
    private fun pressed(id: String) = id.startsWith(ACTION) ||
        id.startsWith(OWN) && item(id)?.let { Actions.kind(it) in listOf(Actions.Kind.TOGGLE, Actions.Kind.RUN) } == true
    private fun camera(id: String) = id.startsWith(OWN) && item(id)?.domain == "camera"
    /** The entity whose state the tile [id] shows; null: none. */
    private fun shows(id: String): String? = item(id)?.takeIf { !id.startsWith(ACTION) && !camera(id) && (!pressed(id) || Actions.kind(it) == Actions.Kind.TOGGLE) }?.entity

    private fun name(id: String): String {
        NAMES[id]?.let { return it }
        item(id)?.let { return it.title }
        val token = id.removePrefix(APP)
        return (if (Folders.isToken(token)) Folders.get(h, Folders.idOf(token))?.name else Apps.one(h, token)?.label) ?: token
    }

    // ---------- what the tiles show ----------

    private var rows: List<Reco.Row> = emptyList()
    private val programs = HashMap<String, List<Reco.Program>>()
    private var day: Face? = null
    private var weather: Face? = null

    /** Gives the tile [id] its sides, from what is known now. */
    private fun faces(id: String) {
        val t = tiles[id] ?: return
        val n = name(id)
        val plain = Face(n, ICONS[id] ?: 0)
        t.show(when {
            id == PLAYS -> listOf(playing?.let { p ->
                Face(if (p.playing) n else "Paused", R.drawable.ic_disc, title = p.title, sub = p.line, progress = p.progress.toFloat(), beside = true, key = p.picture.orEmpty(),
                    load = p.picture?.let { url -> { w, done -> Bg.run({ p.load(url, w) }) { done(it) } } })
            } ?: plain)
            id == BEGUN -> listOf(begun?.let { b ->
                val picture = b.backdrop ?: b.poster
                Face(n, R.drawable.ic_film, title = b.title, sub = if (b.left > 0) "${b.left} min left" else "",
                    progress = if (b.duration > 0) b.position.toFloat() / b.duration else -1f, key = picture.orEmpty(),
                    load = picture?.let { p -> { w, done -> MediaLib.load(h, p, "w780", w) { done(it) } } })
            } ?: plain)
            id == LAMPS -> listOf(LampRows.last?.takeIf { it.total > 0 }?.let { r ->
                Face(n, ICONS.getValue(id), big = r.on.size.toString(), sub = if (r.on.isEmpty()) "All off" else "${r.on.size} of ${r.total} on")
            } ?: plain)
            id == CAMERAS -> h.cfg.cameras.map { picture(it) }.ifEmpty { listOf(plain) }
            camera(id) -> listOf(picture(item(id)!!))
            id == TODAY -> listOf(day ?: today(null))
            id == WEATHER -> listOf(weather ?: plain)
            // what is in it, from the first look on; only its sign until there is something
            id in TileContent.ALL -> TileContent.of(id).map { p ->
                Face(n, ICONS.getValue(id), title = p.title, sub = p.sub, beside = p.square, key = p.key, load = p.load)
            }.ifEmpty { listOf(plain) }
            pressed(id) -> listOf(Face(n, h.corners.sceneIcon(item(id)!!), sub = shows(id)?.let { e -> h.topBar.chipStates[e]?.let { Fmt.value(e, it) } }.orEmpty()))
            id.startsWith(STATE) || id.startsWith(OWN) -> listOf(item(id)!!.let { s ->
                Face(n, h.topBar.statusIcon(s), big = h.topBar.chipStates[s.entity]?.let { Fmt.value(s.entity, it) } ?: "–")
            })
            id.startsWith(APP) -> {
                val token = id.removePrefix(APP)
                val app = t.app
                if (app != null) listOf(Face(n, banner = app.banner, icons = if (app.banner == null) listOfNotNull(app.icon) else emptyList())) +
                    pictures(n, programs[app.pkg].orEmpty())
                else listOf(Face(n, icons = Folders.get(h, Folders.idOf(token))?.let { f -> Folders.apps(h, f).mapNotNull { it.icon } } ?: emptyList()))
            }
            else -> listOf(plain)
        })
    }

    private fun picture(c: HaItem) = Face(c.title, ICONS.getValue(CAMERAS), key = c.entity,
        load = h.ha?.let { a -> { w, done -> Bg.run({ a.bitmap("/api/camera_proxy/" + c.entity, w) }) { done(it) } } })

    private fun pictures(name: String, list: List<Reco.Program>): List<Face> =
        list.filter { !it.image.isNullOrBlank() }.distinctBy { it.image }.take(6).map { p ->
            Face(name, title = p.title, sub = p.subtitle, key = p.image!!, load = { w, done -> Reco.loadPicture(h, p.image, w, p.pkg) { done(it) } })
        }

    /** The rows under the screen were read: the apps' tiles show the same. */
    fun recommended(list: List<Reco.Row>) = guard {
        if (!on) return@guard
        rows = list
        for (t in tiles.values.toList()) {
            val pkg = t.app?.pkg ?: continue
            programs[pkg] = rows.flatMap { r -> r.programs.filter { it.pkg == pkg || (r.pkg == pkg && it.pkg.isBlank()) } }
            faces(t.id)
        }
    }

    internal fun plays(s: NowPlayingCard.Shown?) = guard {
        playing = s
        if (on) faces(PLAYS)
        onPlays?.invoke(s)
    }

    fun goesOn(t: MediaLib.Title?) = guard {
        begun = t
        if (on) faces(BEGUN)
    }

    private var lampsAt = 0L
    private var cameraAt = 0L
    private var dayAt = 0L

    /** Every 20 seconds while the screen is in front: what Home Assistant knows. */
    fun refresh() = guard {
        val client = h.ha
        if (!on || client == null) return@guard
        val now = android.os.SystemClock.elapsedRealtime()
        for (id in tiles.keys.toList()) {
            val e = shows(id) ?: continue
            Bg.run({ h.look(client, e) }) { s -> if (s != null && h.resumed) guard { h.topBar.chipStates[e] = s; faces(id) } }
        }
        h.cfg.weather?.takeIf { WEATHER in tiles }?.let { e ->
            Bg.run({ h.look(client, e) }) { s ->
                if (s != null && h.resumed) guard {
                    val t = s.optJSONObject("attributes")?.optDouble("temperature", Double.NaN) ?: Double.NaN
                    weather = Face(name(WEATHER), weatherIcon(s.optString("state")), big = if (t.isNaN()) "–" else Fmt.num(Math.round(t).toDouble(), "°"),
                        sub = s.optString("state").replace("partlycloudy", "partly cloudy").replace('-', ' ').replaceFirstChar { it.uppercase() })
                    faces(WEATHER)
                }
            }
        }
        if (LAMPS in tiles && (lampsAt == 0L || now - lampsAt > 60_000L)) { lampsAt = now; askLamps(client) }
        // a single camera does not turn: its picture is fetched again here
        if (cameraAt == 0L || now - cameraAt > 60_000L) {
            if (cameraAt != 0L && !h.recos.expanded)
                for (t in tiles.values.toList()) if ((camera(t.id) || t.id == CAMERAS && h.cfg.cameras.size == 1) && seen(t)) t.again()
            cameraAt = now
        }
        if (TODAY in tiles && (dayAt == 0L || now - dayAt > 15 * 60_000L)) { dayAt = now; askDay(client) }
    }

    private fun askLamps(client: HaApi) {
        val cfg = h.cfg
        Bg.run({ LampRows.ask(cfg, client) }) { r -> if (r != null) guard { LampRows.remember(r); faces(LAMPS) } }
    }

    private fun today(next: HaApi.Event?): Face {
        val d = LocalDate.now()
        val title = d.format(Lang.dtf("EEEE")).replaceFirstChar { it.uppercase() }
        return Face(NAMES.getValue(TODAY), ICONS.getValue(TODAY), big = d.dayOfMonth.toString(), title = title,
            sub = next?.let { (if (it.allDay) "" else it.start.format(Lang.dtf("HH:mm")) + "  ") + it.summary } ?: "")
    }

    private fun askDay(client: HaApi) {
        day = today(null)
        faces(TODAY)
        Bg.slow({
            val zone = ZoneId.systemDefault()
            val from = LocalDate.now().atStartOfDay(zone).toInstant()
            val now = LocalDateTime.now()
            val end = LocalDate.now().plusDays(1).atStartOfDay()
            client.calendars().flatMap { (id, name) -> try { client.events(id, name, from, from.plusSeconds(86400L)) } catch (e: Exception) { emptyList() } }
                .filter { it.start < end && (it.allDay || it.start >= now) }.sortedWith(compareBy({ it.allDay }, { it.start })).firstOrNull()
        }) { e -> if (!h.isFinishing) guard { day = today(e); faces(TODAY) } }
    }

    // ---------- turning, one tile at a time ----------

    private val pace get() = if (LowRam.tier == LowRam.LOW) 10_000L else 5_000L
    private var turned = -1
    private val turner = object : Runnable {
        override fun run() {
            Bg.main.postDelayed(this, pace)
            guard {
                // nothing moves under a menu, under the recommendations or while the tiles are arranged
                if (!on || arranging || h.recos.expanded || !h.hasWindowFocus()) return@guard
                askContent()
                val all = places.mapNotNull { tiles[it.id] }
                for (i in 1..all.size) {
                    val k = (turned + i) % all.size
                    if (all[k].turns && seen(all[k])) { turned = k; all[k].turn(); break }
                }
            }
        }
    }

    private fun startTurning() { stopTurning(); if (on) Bg.main.postDelayed(turner, pace) }
    private fun stopTurning() = Bg.main.removeCallbacks(turner)

    private val sight = Rect()
    /** At least half of it is on the screen. */
    private fun seen(t: View) = t.getGlobalVisibleRect(sight) && sight.width() * 2 >= t.width

    fun inSight(): List<View> = tiles.values.filter { it.getGlobalVisibleRect(sight) && sight.width() >= it.width }

    fun resume() = guard {
        if (!on) return@guard
        startTurning()
        TileContent.settings(h, h.cfg)
        for (id in TileContent.ALL) faces(id)
        askContent()
    }

    /** What the tiles of the library, the music, the photos and the games show, when it is time to look again. */
    private fun askContent() {
        for (id in TileContent.ALL) if (id in tiles) TileContent.ask(h, h.cfg, id) { if (!h.isFinishing) guard { faces(id) } }
    }

    fun pause() = guard {
        stopTurning()
        drop()
        panel?.dismiss()
    }

    /** The smaller clock with the date beside it, and back to the usual one. */
    fun dressClock() = guard {
        with(h) {
            val m = on
            clock.textSize = if (m) 42f else 62f
            date.setPadding(dp(if (m) 14f else 2f), dp(if (m) 3f else 6f), 0, 0)
            clockCol.orientation = if (m) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
            if (m) clockCol.gravity = Gravity.CENTER_VERTICAL
            val size = dp(if (m) 44f else 84f)
            analog.layoutParams = (analog.layoutParams as LinearLayout.LayoutParams).apply { width = size; height = size; topMargin = if (m) 0 else dp(4f); bottomMargin = if (m) 0 else dp(2f) }
            (clockCol.layoutParams as ViewGroup.MarginLayoutParams).topMargin = if (m) -dp(5f) else 0
        }
    }

    // ---------- the remote ----------

    fun first(): View? = tiles[last] ?: places.firstOrNull()?.let { tiles[it.id] }

    /** The arrows on the wall and between it and the top row. True: done with. */
    fun key(e: KeyEvent): Boolean {
        val way = way(e.keyCode) ?: return false
        val now = h.currentFocus
        val tile = now as? MetroTile
        if (tile == null) {
            if (now == null || !h.isInside(now, h.topButtons)) return false
            if (e.action == KeyEvent.ACTION_DOWN) when (way) {
                Metro.Way.DOWN -> first()?.requestFocus()
                Metro.Way.UP -> { }
                // the row's own neighbours only, never a tile of the wall
                else -> FocusFinder.getInstance().findNextFocus(h.topButtons, now, if (way == Metro.Way.LEFT) View.FOCUS_LEFT else View.FOCUS_RIGHT)?.requestFocus()
            }
            return true
        }
        if (e.action != KeyEvent.ACTION_DOWN) return true
        val to = Metro.next(places, tile.id, way)
        when {
            to != null -> tiles[to]?.requestFocus()
            way == Metro.Way.UP -> above(tile)?.requestFocus()
            way == Metro.Way.DOWN && h.cfg.recommendations && h.reco.firstFocusable != null && e.repeatCount == 0 -> {
                h.lastBottomFocus = tile
                h.recos.expand()
            }
            else -> { }
        }
        return true
    }

    /** What stands over [tile] in the top row, or nearest to that. */
    private fun above(tile: View): View? {
        fun middle(v: View) = IntArray(2).also { v.getLocationInWindow(it) }[0] + v.width / 2
        return (0 until h.topButtons.childCount).map { h.topButtons.getChildAt(it) }
            .flatMap { if (it.isFocusable) listOf(it) else it.getFocusables(View.FOCUS_UP) }
            .filter { it.isShown }.minByOrNull { Math.abs(middle(it) - middle(tile)) }
    }

    /** The remote's menu button: the same as holding OK. */
    fun menu(): Boolean {
        val t = h.currentFocus as? MetroTile ?: return false
        guard { menu(t.id) }
        return true
    }

    private fun press(id: String) {
        with(h) {
            when {
                id == PLAYS -> if (playing != null || phone.shown != null) musicPanel(id) else if (MusicSystem.current(this, cfg) != null) open(MaActivity::class.java) else np.openPlayer()
                id == BEGUN -> begun?.let { MediaActivity.playOn(this, it) } ?: open(MediaActivity::class.java)
                id == LAMPS -> lampPanel(id)
                id == CAMERAS -> open(CamerasActivity::class.java)
                id == TODAY || id == WEATHER -> open(TodayActivity::class.java)
                id == LIBRARY -> open(MediaActivity::class.java)
                id == MUSIC -> open(MaActivity::class.java)
                id == PHOTOS -> open(PhotosActivity::class.java)
                id == GAMES -> open(GamesActivity::class.java)
                id == ALL_APPS -> open(AllAppsActivity::class.java)
                id == PLUS -> newTile()
                camera(id) -> cfg.cameras.indexOfFirst { it.entity == item(id)?.entity }.let { k ->
                    if (k >= 0) startActivity(Intent(this, CamerasActivity::class.java).putExtra("index", k))
                    else PopupService.showCamera(this, id.removePrefix(OWN), name(id))
                }
                pressed(id) -> item(id)?.let { s ->
                    corners.runScene(s)
                    // what it is now, once the lamp has had time to change
                    if (shows(id) != null) Bg.main.postDelayed({ ha?.let { a ->
                        Bg.run({ a.state(s.entity) }) { now -> if (now != null) guard { topBar.chipStates[s.entity] = now; faces(id) } }
                    } }, 1200L)
                }
                id == DASHBOARD || id.startsWith(STATE) || id.startsWith(OWN) -> topBar.openDashboard()
                id.startsWith(APP) -> {
                    val token = id.removePrefix(APP)
                    if (!Folders.isToken(token)) {
                        if (!Apps.launch(this, token)) toast("Can't open ${name(id)}")
                    } else Folders.get(this, Folders.idOf(token))?.let { f ->
                        val apps = Folders.apps(this, f)
                        if (apps.isEmpty()) toast("Empty folder: add apps on the All apps screen (Hold OK on an app)")
                        else Popup.menu(this, f.name, apps.map { it.label }) { k -> Apps.launch(this, apps[k].pkg) }
                    }
                }
            }
            Unit
        }
    }

    private fun menu(id: String) {
        with(h) {
            val acts = ArrayList<Pair<String, () -> Unit>>()
            if (id == PLAYS && playing != null) acts.add("Open the player" to { np.openPlayer() })
            if (id == BEGUN && begun != null) acts.add("Details" to { goOn.openPage() })
            acts.add("Move or resize" to { carry(id) })
            val app = id.startsWith(APP)
            val own = id.startsWith(OWN)
            if (own) acts.add("Rename" to { Popup.text(this, "Rename", name(id)) { n -> if (n.isNotBlank()) { ownTiles { a -> a.find(id)?.put("label", n) }; save(id) } } })
            acts.add((if (app) "Remove from favorites" else if (own) "Delete the tile" else "Remove from the home screen") to {
                // the cursor goes to the tile beside it
                val beside = Metro.Way.values().firstNotNullOfOrNull { Metro.next(places, id, it) }
                if (app) FavStore.set(this, FavStore.get(this, cfg).apply { remove(id.removePrefix(APP)) })
                if (own) ownTiles { a -> for (i in a.length() - 1 downTo 0) if (a.optJSONObject(i)?.optString("entity") == id.removePrefix(OWN)) a.remove(i) }
                groups = if (own) groups.map { g -> g.copy(tiles = g.tiles.filter { it.id != id }) } else Metro.hide(groups, id, !app)
                save(beside)
            })
            if (id != PLUS) acts.add("New tile" to { newTile() })
            acts.add("Group" to { groupMenu(id) })
            val slot = SLOT[id] ?: if (id.startsWith(STATE)) HomeSlots.STATUS else null
            val page = if (id == PLAYS) null to "nowplaying" else if (id == WEATHER) null to "clock" else if (id.startsWith(ACTION)) null to "scenes" else if (id == PLUS || own) null else slot?.let { corners.settingsOf(it) }
            if (page != null) acts.add("Settings for this" to { corners.openSettings(page.first, page.second) })
            acts.add("Metro tiles" to { corners.openSettings(null, "metro") })
            Popup.menu(this, Lang.tr(name(id)), acts.map { it.first }) { k -> guard { acts[k].second() } }
        }
    }

    /** Anything that can stand on the wall: an app, something of the home, or what was taken off. */
    private fun newTile() = with(h) {
        val acts = ArrayList<Pair<String, () -> Unit>>()
        acts.add("An app" to {
            val have = FavStore.get(this, cfg)
            val apps = Apps.all(this).filter { it.pkg !in have }
            if (apps.isEmpty()) toast("Every app has a tile already")
            else Popup.menu(this, "An app", apps.map { it.label }) { k ->
                FavStore.set(this, have.apply { add(apps[k].pkg) })
                groups = Metro.hide(groups, APP + apps[k].pkg, false)
                save(APP + apps[k].pkg)
            }
        })
        if (cfg.haEnabled) for ((what, domains) in listOf("A light, switch or scene" to TO_PRESS, "A value: temperature, power, a door" to TO_READ, "A camera" to "camera"))
            acts.add(what to { startActivityForResult(Intent(this, PickEntityActivity::class.java).putExtra("title", what).putExtra("domains", domains), PICK) })
        val gone = groups.flatMap { it.tiles }.filter { it.hidden && it.id in here() }.map { it.id }
        if (gone.isNotEmpty()) acts.add("A tile taken off" to {
            Popup.menu(this, "A tile taken off", gone.map { Lang.tr(name(it)) }) { k ->
                groups = Metro.hide(groups, gone[k], false)
                save(gone[k])
            }
        })
        Popup.menu(this, "New tile", acts.map { it.first }) { k -> guard { acts[k].second() } }
    }

    /** It was chosen for a new tile. Something that has one already only gets the cursor. */
    fun picked(entity: String, label: String) = guard {
        val id = OWN + entity
        if (h.cfg.metroOwn.none { it.entity == entity }) ownTiles { it.put(JSONObject().put("entity", entity).put("label", label)) }
        groups = Metro.hide(groups, id, false)
        save(id)
    }

    private fun ownTiles(how: (JSONArray) -> Unit) = ConfigStore.edit(h) { r -> how(ConfigStore.array(r, Schema.METRO_OWN)) }
    private fun JSONArray.find(id: String): JSONObject? = (0 until length()).mapNotNull { optJSONObject(it) }.firstOrNull { it.optString("entity") == id.removePrefix(OWN) }

    /** What can be done with the group the tile [id] is in. */
    private fun groupMenu(id: String) = with(h) {
        val g = Metro.of(groups, id) ?: return@with
        val there = here()
        val acts = ArrayList<Pair<String, () -> Unit>>()
        acts.add("Rename" to { Popup.text(this, "Rename", Lang.tr(g.title)) { n ->
            // the word it came with, in the chosen language, is not a name of its own
            groups = Metro.rename(groups, g.key, if (n == Lang.tr(Metro.title(g.key))) "" else n)
            save(id)
        } })
        if (Metro.beside(groups, there, g.key, -1) != null) acts.add("Move the group left" to { groups = Metro.shift(groups, there, g.key, -1); save(id) })
        if (Metro.beside(groups, there, g.key, 1) != null) acts.add("Move the group right" to { groups = Metro.shift(groups, there, g.key, 1); save(id) })
        acts.add("New group with this tile" to { Popup.text(this, "New group", "") { n -> groups = Metro.split(groups, id, n); save(id) } })
        if (Metro.beside(groups, there, g.key, -1) != null || Metro.beside(groups, there, g.key, 1) != null)
            acts.add("Delete the group, keep its tiles" to { groups = Metro.delete(groups, there, g.key); save(id) })
        Popup.menu(this, Lang.tr(g.title), acts.map { it.first }) { k -> guard { acts[k].second() } }
    }

    /** Keeps the wall as it is now, and builds it again with the cursor on [focus]. */
    private fun save(focus: String?) {
        ConfigStore.edit(h) { r -> Schema.metroTiles.put(r, Metro.write(groups)) }
        h.focusMem.focusTag = focus?.let { "tile:$it" }
        last = focus
        h.signature = ""
        h.reload()
        h.recos.loadReco()
        refresh()
    }

    // ---------- arranging ----------

    private fun carry(id: String) {
        val t = tiles[id] ?: return
        carried = id
        t.requestFocus()
        t.carried = true
        h.toast("Arrows: move. OK: size. Back: done.")
    }

    /** Every button while a tile is carried. */
    fun arrange(e: KeyEvent): Boolean {
        val id = carried ?: return false
        val k = e.keyCode
        val way = way(k)
        if (way == null && k !in OK && k != KeyEvent.KEYCODE_BACK) return false
        if (e.action == KeyEvent.ACTION_DOWN) guard {
            when {
                way != null -> { groups = Metro.move(groups, here(), id, way); place(true); follow(id) }
                e.repeatCount > 0 -> { }
                k in OK -> { groups = Metro.resize(groups, id); place(true); follow(id) }
                else -> { h.swallowUp = k; drop() }
            }
        }
        return true
    }

    private fun follow(id: String) {
        val t = tiles[id] ?: return
        t.post { t.requestRectangleOnScreen(Rect(0, 0, t.width, t.height)) }
    }

    /** The tile is put down and the wall kept: written once, whatever was moved. */
    private fun drop() {
        val id = carried ?: return
        carried = null
        tiles[id]?.carried = false
        val now = Metro.write(groups)
        if (now == h.cfg.metroTiles) return
        ConfigStore.edit(h) { r -> Schema.metroTiles.put(r, now) }
        // the screen shows it already: nothing to build again when it is looked at next
        h.cfg = h.cfg.copy(metroTiles = now)
        h.signature = h.signed()
    }

    // ---------- a tile opened in its place ----------

    private var panel: Dialog? = null
    private var onPlays: ((NowPlayingCard.Shown?) -> Unit)? = null

    /** A panel in the tile's colour over its place; Back closes it. */
    private fun openPanel(id: String, fill: (LinearLayout, Dialog) -> Unit) {
        val t = tiles[id] ?: return
        val d = Dialog(h, android.R.style.Theme_Translucent_NoTitleBar)
        val root = FrameLayout(h).apply { setBackgroundColor(Popup.SHADE) }
        val at = IntArray(2)
        t.getLocationInWindow(at)
        val edge = h.dp(Edge.TOP)
        val wide = h.dp(Metro.Size.WIDE.w * STEP - GAP)
        val col = LinearLayout(h).apply {
            orientation = LinearLayout.VERTICAL
            // darker than the tile: the sliders have a colour of their own
            setBackgroundColor(Vivid.dim(colour(id), 0.3f).takeIf { id == LAMPS } ?: colour(id))
            val p = h.dp(16f)
            setPadding(p, p, p, p)
            addView(h.label(name(id), 18f, MetroTile.WHITE, light = true))
            // as low as the tile, and up again when it would leave the screen
            addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ -> v.translationY = minOf(0, root.height - edge - v.bottom).toFloat() }
        }
        FocusGlide.install(col)
        root.addView(col, FrameLayout.LayoutParams(wide, -2).apply {
            leftMargin = at[0].coerceIn(h.dp(Edge.SIDE), h.resources.displayMetrics.widthPixels - wide - h.dp(Edge.SIDE))
            topMargin = at[1]
        })
        fill(col, d)
        d.setContentView(root)
        d.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        d.window?.setWindowAnimations(0)
        d.setOnDismissListener { panel = null; onPlays = null; lampsAt = 0L; if (on) guard { faces(LAMPS) } }
        panel = d
        d.show()
        if (Motion.level != Motion.OFF) { col.alpha = 0f; col.animate().alpha(1f).setDuration(140).start() }
    }

    private fun lampPanel(id: String) {
        val client = h.ha ?: return
        QuickLook.glass = true
        openPanel(id) { col, d ->
            val rows = LampRows(h, h.cfg, client) { null }
            fun cursor() { if (d.currentFocus !is LampSlider) (0 until rows.childCount).map { rows.getChildAt(it) }.firstOrNull { it.isFocusable }?.requestFocus() }
            rows.onRows = { cursor() }
            col.addView(rows, LinearLayout.LayoutParams(-1, -2))
            d.setOnShowListener { rows.start(); cursor() }
        }
    }

    private fun musicPanel(id: String) = openPanel(id) { col, d ->
        fun gap(v: View, by: Float) = col.addView(v, LinearLayout.LayoutParams(-1, -2).apply { topMargin = h.dp(by) })
        val title = h.label("", 16f, MetroTile.WHITE, bold = true).apply { maxLines = 2 }
        val line = h.label("", 13f, MetroTile.WHITE).apply { maxLines = 1 }
        gap(title, 10f); gap(line, 3f)
        val buttons = LinearLayout(h).apply { clipChildren = false; gravity = Gravity.CENTER_VERTICAL }
        fun button(icon: Int, name: String, what: MusicCommand) = ImageView(h).apply {
            val r = Look.pillRadius(h)
            setImageResource(icon)
            setColorFilter(MetroTile.WHITE)
            background = rounded(0x33FFFFFF, r)
            val p = h.dp(11f)
            setPadding(p, p, p, p)
            isFocusable = true
            isClickable = true
            contentDescription = Lang.tr(name)
            Glow.on(this, r)
            setOnFocusChangeListener { v, f ->
                background = if (f) Glow.lit(r) else rounded(0x33FFFFFF, r)
                setColorFilter(if (f) C.DARK else MetroTile.WHITE)
                Look.grow(v, f)
            }
            setOnClickListener { h.np.command(what) }
            buttons.addView(this, LinearLayout.LayoutParams(h.dp(44f), h.dp(44f)).apply { rightMargin = h.dp(14f) })
        }
        button(R.drawable.ic_prev, "Previous", MusicCommand.PREVIOUS)
        val play = button(R.drawable.ic_pause, "Play / pause", MusicCommand.TOGGLE)
        button(R.drawable.ic_next, "Next", MusicCommand.NEXT)
        gap(buttons, 14f)
        fun row(name: String, value: String?, act: () -> Unit) = RowView(h, name, value).also { it.setOnClickListener { d.dismiss(); act() } }
        val player = row("Open the player", null) { h.np.openPlayer() }
        gap(player, 14f)
        h.phone.shown?.let { e -> gap(row(e.said(), e.title) { h.phone.bring() }, 4f) }
        fun show(s: NowPlayingCard.Shown?) {
            val yes = if (s != null) View.VISIBLE else View.GONE
            for (v in listOf<View>(title, line, buttons, player)) v.visibility = yes
            title.text = s?.title.orEmpty()
            line.text = s?.line.orEmpty()
            play.setImageResource(if (s?.playing == true) R.drawable.ic_pause else R.drawable.ic_play)
            if (s == null && h.phone.shown == null) d.dismiss()
        }
        show(playing)
        onPlays = { show(it) }
        d.setOnShowListener { if (play.isShown) play.requestFocus() else col.getChildAt(col.childCount - 1).requestFocus() }
    }
}

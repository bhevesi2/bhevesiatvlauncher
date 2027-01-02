package hu.otthon.launcher

import hu.otthon.launcher.base.MemoryGuard
import hu.otthon.launcher.base.BlackBox
import hu.otthon.launcher.ui.Edge
import hu.otthon.launcher.audio.BuiltIn
import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import java.time.ZonedDateTime
import hu.otthon.launcher.home.AmbientController
import hu.otthon.launcher.photos.Photos
import hu.otthon.launcher.home.AnalogClock
import hu.otthon.launcher.apps.AppTile
import hu.otthon.launcher.apps.Apps
import hu.otthon.launcher.scenery.Backdrop
import hu.otthon.launcher.scenery.Backgrounds
import hu.otthon.launcher.base.Bg
import hu.otthon.launcher.ui.BrandMark
import hu.otthon.launcher.ui.C
import hu.otthon.launcher.ui.ColScroller
import hu.otthon.launcher.tv.ColorKeys
import hu.otthon.launcher.base.Config
import hu.otthon.launcher.home.ContinueCard
import hu.otthon.launcher.home.PhoneCard
import hu.otthon.launcher.home.CornerButtons
import hu.otthon.launcher.base.CrashLog
import hu.otthon.launcher.scenery.CritterLayer
import hu.otthon.launcher.apps.FavStore
import hu.otthon.launcher.home.FavoritesRow
import hu.otthon.launcher.ui.FocusGlide
import hu.otthon.launcher.home.FocusMemory
import hu.otthon.launcher.apps.FolderTile
import hu.otthon.launcher.apps.Folders
import hu.otthon.launcher.games.Games
import hu.otthon.launcher.ha.HaApi
import hu.otthon.launcher.ha.LiveStates
import hu.otthon.launcher.core.HomeSlots
import hu.otthon.launcher.tv.KeyLag
import hu.otthon.launcher.home.KidsController
import hu.otthon.launcher.kids.KidsHome
import hu.otthon.launcher.core.Lang
import hu.otthon.launcher.home.LiveTile
import hu.otthon.launcher.tv.LocalAdb
import hu.otthon.launcher.ui.Look
import hu.otthon.launcher.ui.OpenButton
import hu.otthon.launcher.base.LowRam
import hu.otthon.launcher.media.MediaLib
import hu.otthon.launcher.base.Motion
import hu.otthon.launcher.media.FrameJob
import hu.otthon.launcher.media.MusicInfo
import hu.otthon.launcher.home.MetroHome
import hu.otthon.launcher.home.NowPlayingCard
import hu.otthon.launcher.home.Opening
import hu.otthon.launcher.music.MusicSystem
import hu.otthon.launcher.base.Prefs
import hu.otthon.launcher.kids.MagnusPeople
import hu.otthon.launcher.kids.Profile
import hu.otthon.launcher.kids.ProfilePicker
import hu.otthon.launcher.home.QuickPanel
import hu.otthon.launcher.ui.HasPane
import hu.otthon.launcher.ui.Pane
import hu.otthon.launcher.ui.Skin
import hu.otthon.launcher.media.Reco
import hu.otthon.launcher.home.RecoController
import hu.otthon.launcher.media.RecoPanel
import hu.otthon.launcher.media.RecoWatch
import hu.otthon.launcher.ui.RowScroller
import hu.otthon.launcher.base.SafeMode
import hu.otthon.launcher.tv.ServiceKeeper
import hu.otthon.launcher.tv.SettingsKey
import hu.otthon.launcher.home.TopBar
import hu.otthon.launcher.home.UpdateDot
import hu.otthon.launcher.tv.Updates
import hu.otthon.launcher.ui.dp
import hu.otthon.launcher.ui.label
import hu.otthon.launcher.ui.pill
import hu.otthon.launcher.ui.rounded

class HomeActivity : Activity(), HasPane {
    /** The glass its cards and buttons are cut from. */
    override val pane = Pane({ backdrop.takeIf { it.visibility == View.VISIBLE } }, { backdrop.shown })

    /** The parts of the home screen's work, each with its own state. */
    internal val recos = RecoController(this)
    internal val topBar = TopBar(this)
    internal val np = NowPlayingCard(this)
    internal val goOn = ContinueCard(this)
    internal val phone = PhoneCard(this)
    internal val corners = CornerButtons(this)
    internal val kidsCtl = KidsController(this)
    /** The other layout of this screen: a wall of tiles. */
    internal val metro = MetroHome(this)

    internal companion object {
        /** Asks this screen for the profile picker (the picture in the quick settings). */
        const val SWITCH = "switch_profile"
        /** The home screen while it is in front. */
        var front: java.lang.ref.WeakReference<HomeActivity>? = null
            private set
    }
    internal val favs = FavoritesRow(this)
    internal val focusMem = FocusMemory(this)
    internal val ambient = AmbientController(this)

    internal lateinit var cfg: Config
    internal var ha: HaApi? = null
    /** What Home Assistant tells of by itself while this screen is in front. */
    @Volatile internal var live: LiveStates? = null

    /** Background thread: an entity's state, from the live line when it has it, else asked for. */
    internal fun look(client: HaApi, entity: String): org.json.JSONObject = live?.of(entity) ?: client.state(entity)

    /** The entities of the home screen, for the live line. */
    internal fun watchStates() {
        val l = live ?: return
        l.watch((if (metro.on) cfg.status + cfg.metroOwn.filter { it.domain != "camera" } else cfg.status).map { it.entity }.distinct() + listOfNotNull(cfg.weather, np.npEntity()) + np.ownMa)
    }
    internal var signature = ""

    internal lateinit var backdrop: Backdrop
    internal lateinit var content: LinearLayout
    internal lateinit var clock: TextView
    internal lateinit var analog: AnalogClock
    internal lateinit var clockCol: LinearLayout
    internal lateinit var timeRow: LinearLayout
    internal lateinit var topFrame: FrameLayout
    internal lateinit var topRow: LinearLayout
    /** The weather beside the clock (Settings › Home screen › Clock and weather). */
    internal lateinit var clockWeather: LinearLayout
    internal lateinit var clockWeatherIcon: ImageView
    internal lateinit var clockWeatherTemp: TextView
    /** The favourites' names under the tiles. */
    internal lateinit var favNames: LinearLayout
    internal lateinit var date: TextView
    internal lateinit var chipsRow: LinearLayout
    internal lateinit var favScroll: RowScroller
    internal lateinit var favRow: LinearLayout
    /** A folder from the favourites, opened: its apps in a row just above the favourites. */
    internal lateinit var folderBox: LinearLayout
    internal lateinit var folderTitle: android.widget.TextView
    internal lateinit var folderRow: LinearLayout
    internal var swallowUp = -1
    internal lateinit var bottom: LinearLayout
    /** What the usual layout has under the clock and the Metro one has not. */
    internal lateinit var usual: List<View>
    /** From here Down leads to the recommendations. */
    internal val lowest: View get() = metro.box?.takeIf { metro.on } ?: bottom
    internal lateinit var rootView: FrameLayout
    /** The start screen, while it is in front. */
    private var opening: Opening? = null

    // the recommendation rows below the home screen, and the page that slides up to them
    internal lateinit var page: FrameLayout
    internal lateinit var recoBox: LinearLayout
    internal lateinit var recoScroll: ColScroller
    internal lateinit var reco: RecoPanel
    internal lateinit var recoDim: View
    internal lateinit var moreHint: LinearLayout
    internal var critters: CritterLayer? = null
    internal var lastBottomFocus: View? = null
    internal lateinit var topButtons: LinearLayout
    internal var gearButton: View? = null
    internal var weatherChipView: TextView? = null
    internal lateinit var hint: TextView
    internal lateinit var npCard: LinearLayout
    internal lateinit var npCover: ImageView
    internal lateinit var npLabel: TextView
    internal lateinit var npTitle: TextView
    internal lateinit var npArtist: TextView
    internal lateinit var npProgress: View
    internal lateinit var npProgressTrack: FrameLayout
    internal lateinit var npButton: ImageView
    internal var resumed = false
    internal var awayOnOwnScreen = false
    internal var shiftIndex = 0

    // the kids profile: its own screen in place of the usual one
    internal lateinit var kidsHome: KidsHome
    internal lateinit var picker: ProfilePicker
    internal val timeFmt24 = Lang.dtf("HH:mm")
    internal val timeFmt12 = Lang.dtf("h:mm")
    internal val timeFmt get() = if (::cfg.isInitialized && !cfg.clock24) timeFmt12 else timeFmt24
    internal val dateFmt = Lang.dtf("EEEE, MMMM d")

    internal val tick = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, i: Intent?) = topBar.onMinute()
    }

    internal val statusLoop = object : Runnable {
        override fun run() {
            topBar.refreshStatus()
            Bg.main.postDelayed(this, 20_000)
        }
    }
    private var npRound = 0
    internal val npLoop = object : Runnable {
        override fun run() {
            np.refreshNowPlaying()
            // the phone's music at once and then every minute
            if (npRound++ % 12 == 0) phone.refresh()
            Bg.main.postDelayed(this, 5_000)
        }
    }

    /** In safe mode this screen only hands over to [SafeActivity] and goes. */
    private var handedOver = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        CrashLog.install(this)
        if (SafeMode.on(this)) {
            handedOver = true
            startActivity(Intent(this, SafeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            finish()
            return
        }
        // a crash from here until the screen is in front counts as one with the screen in front
        CrashLog.starting = true
        CrashLog.checkMemoryCrash(this)
        LowRam.init(this)
        MemoryGuard.start(this)
        LocalAdb.init(this)
        hu.otthon.launcher.media.MediaReport.install()
        hu.otthon.launcher.tv.ColorKeys.openQuick = { hu.otthon.launcher.home.QuickPanel.toggle(it) }
        // the settings from the very start: Android may hand over a Home press (onNewIntent)
        // before the screen first comes to the front (onResume), which used to load them first
        cfg = Config.load(this)
        builtHu = Lang.hu
        Skin.follow(this, cfg)
        builtSkin = Skin.now
        buildUi()
        Profile.listeners.add(kidsCtl.onProfile)
        MagnusPeople.listeners.add(kidsCtl.onPeople)
        RecoWatch.onSettled = recos.onRecoChanged
        try {
            registerReceiver(screen, IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_SCREEN_ON)
            })
        } catch (e: Exception) { CrashLog.note(e) }
    }

    override fun onDestroy() {
        if (handedOver) {
            super.onDestroy()
            return
        }
        Profile.listeners.remove(kidsCtl.onProfile)
        MagnusPeople.listeners.remove(kidsCtl.onPeople)
        if (RecoWatch.onSettled === recos.onRecoChanged) RecoWatch.onSettled = null
        try { unregisterReceiver(screen) } catch (e: Exception) { }
        super.onDestroy()
    }

    // ---------- memory: the pictures let go of while nobody sees them ----------

    /**
     * The photos, the recommendations' pictures and the kept banners go, on a low-tier TV: at
     * once when it sleeps or the home screen goes behind another app. On the high and medium
     * tiers they stay (loading them again is what would make the home screen slow), unless
     * Android is about to stop the launcher. They come back as the home screen shows again,
     * the photo fading in.
     */
    internal fun releaseImages() {
        backdrop.release()
        reco.release()
        if (kidsCtl.kidsOn) kidsHome.reco.release()
        Reco.trim()
        Backgrounds.trim()
        Apps.trim()
        FocusGlide.trim()
    }

    internal val screen = object : android.content.BroadcastReceiver() {
        override fun onReceive(ctx: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_SCREEN_OFF) {
                if (LowRam.releasesUnseen) releaseImages()
            } else if (resumed && LowRam.releasesUnseen) {
                // the screen back on with the home screen in front: the photo and the rows return
                showBackdrop()
                recos.loadReco()
            }
        }
    }

    /** The background picture of this time of day; the Metro wall may stand on black instead. */
    internal fun showBackdrop() {
        val none = metro.on && !cfg.metroPicture
        if (none == (backdrop.visibility == View.VISIBLE)) {
            backdrop.visibility = if (none) View.GONE else View.VISIBLE
            rootView.setBackgroundColor(if (none) MetroHome.BLACK else Color.BLACK)
            if (none) { backdrop.release(); pane.clear() }
        }
        if (!none) backdrop.show(cfg.background, Backgrounds.phase(this, cfg), true)
    }

    // ---------- UI ----------

    internal fun buildUi() {
        val side = dp(Edge.SIDE)
        val root = FrameLayout(this)
        // the recommendations sit below the screen inside the page that slides up; the screen
        // must not cut the page to its own first screenful, or the rows stay invisible
        root.clipChildren = false
        rootView = root
        root.setBackgroundColor(Color.BLACK)
        backdrop = Backdrop(this)
        backdrop.onSettled = { pane.refresh() }
        root.addView(backdrop, FrameLayout.LayoutParams(-1, -1))

        recoDim = View(this).apply { setBackgroundColor(0xCC07080B.toInt()); alpha = 0f }
        root.addView(recoDim, FrameLayout.LayoutParams(-1, -1))
        page = FrameLayout(this).apply { clipChildren = false }
        root.addView(page, FrameLayout.LayoutParams(-1, -1))

        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(Edge.TOP), 0, dp(Edge.BOTTOM))
            clipChildren = false
            clipToPadding = false
        }
        page.addView(content, FrameLayout.LayoutParams(-1, -1))
        FocusGlide.install(content)
        kidsHome = KidsHome(this, onBonus = { kidsCtl.moreKidsTime() }) { kidsCtl.leaveKids() }
        kidsHome.visibility = View.GONE
        page.addView(kidsHome, FrameLayout.LayoutParams(-1, -1))
        FocusGlide.install(kidsHome)
        recos.buildReco()

        // top row
        // nothing cut: the corner buttons grow, and step aside for each other
        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.TOP; clipChildren = false }
        topRow = top
        clockCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; clipChildren = false }
        timeRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; clipChildren = false }
        clock = label("--:--", 62f, C.TEXT, light = true).apply { letterSpacing = -0.02f }
        date = label("", 15f, C.TEXT2).apply { setPadding(dp(2f), dp(6f), 0, 0) }
        analog = AnalogClock(this).apply { visibility = View.GONE }
        timeRow.addView(clock)
        timeRow.addView(analog, LinearLayout.LayoutParams(dp(84f), dp(84f)).apply { topMargin = dp(4f); bottomMargin = dp(2f) })
        clockWeatherIcon = ImageView(this).apply { setColorFilter(C.TEXT); setImageResource(R.drawable.ic_cloud) }
        clockWeatherTemp = label("–", 34f, C.TEXT, light = true)
        clockWeather = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
            addView(View(this@HomeActivity).apply { setBackgroundColor(Look.DIVIDER) }, LinearLayout.LayoutParams(dp(1f), dp(40f)).apply { rightMargin = dp(20f) })
            addView(clockWeatherIcon, LinearLayout.LayoutParams(dp(30f), dp(30f)))
            addView(clockWeatherTemp, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(8f) })
        }
        timeRow.addView(clockWeather, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(20f) })
        clockCol.addView(timeRow)
        clockCol.addView(date)
        top.addView(clockCol)
        top.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        // the status capsule and the launcher's buttons, in the order chosen in the settings
        chipsRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        topButtons = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; clipChildren = false }
        top.addView(topButtons, LinearLayout.LayoutParams(-2, -2))
        // the clock sits in the row on the left, or over it in the middle
        topFrame = FrameLayout(this).apply { clipChildren = false }
        topFrame.addView(top, FrameLayout.LayoutParams(-1, -2))
        content.addView(topFrame, LinearLayout.LayoutParams(-1, -2).apply { leftMargin = side; rightMargin = side })
        // the corner must not run into the clock: it gets compact, then the last statuses step aside
        topButtons.addOnLayoutChangeListener { _, l, _, r, _, ol, _, or, _ -> if (r - l != or - ol) topButtons.post { topBar.fitTop() } }
        top.addOnLayoutChangeListener { _, l, _, r, _, ol, _, or, _ -> if (r - l != or - ol) top.post { topBar.fitTop() } }

        np.buildNowPlaying()
        // what plays and what was begun, side by side; as high as the higher one
        val cards = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; clipChildren = false }
        cards.addView(npCard, LinearLayout.LayoutParams(-2, -1).apply { rightMargin = dp(12f) })
        phone.addTo(cards, LinearLayout.LayoutParams(-2, -1).apply { rightMargin = dp(12f) })
        goOn.addTo(cards, LinearLayout.LayoutParams(-2, -1))
        content.addView(cards, LinearLayout.LayoutParams(-1, -2).apply { leftMargin = side; topMargin = dp(24f) })

        val room = View(this)
        content.addView(room, LinearLayout.LayoutParams(1, 0, 1f))

        folderBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            visibility = View.GONE
            // the panel behind the row, its point over the folder's tile
            setPadding(0, dp(14f), 0, dp(12f))
            addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> favs.placeCallout() }
        }
        folderBox.background = favs.folderCallout
        folderTitle = label("", 12f, C.TEXT, bold = true)
        folderBox.addView(folderTitle, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = side; topMargin = dp(4f) })
        val folderScroll = RowScroller(this)
        folderScroll.setPadding(side, dp(9f), side, dp(4f))
        folderRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; clipChildren = false }
        folderScroll.addView(folderRow, FrameLayout.LayoutParams(-2, dp(76f)))
        folderBox.addView(folderScroll, LinearLayout.LayoutParams(-1, -2))
        content.addView(folderBox, LinearLayout.LayoutParams(-1, -2))

        favScroll = RowScroller(this)
        favScroll.setPadding(side, dp(9f), side, dp(9f))
        favRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; clipChildren = false }
        favNames = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; visibility = View.GONE }
        val favCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; clipChildren = false }
        favCol.addView(favRow, LinearLayout.LayoutParams(-2, dp(76f)))
        favCol.addView(favNames, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(7f) })
        favScroll.addView(favCol, FrameLayout.LayoutParams(-2, -2))
        content.addView(favScroll, LinearLayout.LayoutParams(-1, -2))

        bottom = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            clipChildren = false
        }
        content.addView(bottom, LinearLayout.LayoutParams(-1, -2).apply {
            leftMargin = side
            rightMargin = side
            topMargin = dp(18f)
        })
        usual = listOf(cards, room, favScroll, bottom)
        metro.build()

        // name of the focused icon button
        hint = label("", 10f, C.DARK, bold = true).apply {
            background = rounded(C.FOCUS_FILL, dp(6f).toFloat())
            setPadding(dp(8f), dp(4f), dp(8f), dp(4f))
            visibility = View.INVISIBLE
        }
        // the bears and bunnies walk on top of everything, but under the button names
        val layer = CritterLayer(this) { critterPlaces() }
        critters = layer
        root.addView(layer, FrameLayout.LayoutParams(-1, -1))
        root.addView(hint, FrameLayout.LayoutParams(-2, -2))
        // "Who's watching?" over everything, when the TV wakes up
        picker = ProfilePicker(this) { kids, person -> kidsCtl.pick(kids, person) }
        picker.visibility = View.GONE
        root.addView(picker, FrameLayout.LayoutParams(-1, -1))
        opening = Opening.ifDue(this)?.also { root.addView(it, FrameLayout.LayoutParams(-1, -1)) }

        setContentView(root)
        // only now: the background, the rows and the kids' screen it looks at are all there
        ambient.install(root)
        // the background always covers the window: no need to paint the window's black under it
        window.setBackgroundDrawable(null)
    }

    /** Everything on the home screen the critters may stand on. */
    internal fun critterPlaces(): List<View> {
        if (kidsCtl.kidsOn) return kidsHome.places()
        val out = ArrayList<View>()
        if (metro.on) out.addAll(metro.inSight())
        val rows = if (cfg.favoritesRow && !metro.on) listOf(favRow, chipsRow, topButtons) else listOf(chipsRow, topButtons)
        for (row in rows) for (i in 0 until row.childCount) row.getChildAt(i).takeIf { it !== chipsRow && it.visibility == View.VISIBLE }?.let { out.add(it) }
        fun walk(v: View) {
            if (v.isFocusable && v !is android.widget.HorizontalScrollView) out.add(v)
            else if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
        }
        if (metro.on) return out
        walk(bottom)
        if (npCard.visibility == View.VISIBLE) out.add(npCard)
        for (c in listOf(phone.card, goOn.card)) c?.takeIf { it.visibility == View.VISIBLE }?.let { out.add(it) }
        return out
    }

    internal fun isInside(v: View, parent: View): Boolean {
        var p: View? = v
        while (p != null) {
            if (p === parent) return true
            p = p.parent as? View
        }
        return false
    }

    @Deprecated("Deprecated in Java")
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 11) recos.loadReco()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (handedOver || requestCode != MetroHome.PICK || resultCode != RESULT_OK) return
        data?.getStringExtra("entity")?.let { metro.picked(it, data.getStringExtra("name").orEmpty()) }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (handedOver) return super.dispatchKeyEvent(event)
        // nothing under the start screen takes a button: the first one only ends it
        if (event.action == KeyEvent.ACTION_DOWN) opening?.let { o ->
            opening = null
            if (o.skip()) return true
        }
        if (KeyLag.swallow(this, event)) return true
        if (picker.visibility == View.VISIBLE) {
            // a profile has to be chosen; Back only leaves a picker that a grown-up opened
            if (event.keyCode == KeyEvent.KEYCODE_BACK) {
                if (event.action == KeyEvent.ACTION_UP) kidsCtl.leavePicker()
                return true
            }
            // nothing under the picker takes a key: the cursor is put back on a profile first
            if (!picker.owns(currentFocus)) {
                if (event.action == KeyEvent.ACTION_DOWN) picker.focusFirst()
                return true
            }
            return super.dispatchKeyEvent(event)
        }
        if (kidsCtl.kidsOn) {
            // the kids screen: no colour buttons, no recommendations page, Back does nothing
            return super.dispatchKeyEvent(event)
        }
        // the release of the button that put a favourite down: not a click on it
        if (swallowUp >= 0 && event.keyCode == swallowUp) {
            if (event.action == KeyEvent.ACTION_UP) swallowUp = -1
            return true
        }
        // moving a favourite: ◀ ▶ move it, OK / Back put it down, nothing else
        if (favs.moving != null) {
            val k = event.keyCode
            if (k == KeyEvent.KEYCODE_DPAD_LEFT || k == KeyEvent.KEYCODE_DPAD_RIGHT || k == KeyEvent.KEYCODE_DPAD_UP ||
                k == KeyEvent.KEYCODE_DPAD_DOWN || k == KeyEvent.KEYCODE_DPAD_CENTER || k == KeyEvent.KEYCODE_ENTER ||
                k == KeyEvent.KEYCODE_BACK || k == KeyEvent.KEYCODE_NUMPAD_ENTER
            ) {
                if (event.action == KeyEvent.ACTION_DOWN) when (k) {
                    KeyEvent.KEYCODE_DPAD_LEFT -> favs.shift(-1)
                    KeyEvent.KEYCODE_DPAD_RIGHT -> favs.shift(1)
                    KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> { }
                    else -> if (event.repeatCount == 0) { favs.endMove(); swallowUp = k }
                }
                return true
            }
        }
        // carrying a corner button or a quick action: ◀ ▶ move it, OK / Back put it down
        corners.homeMoving?.let { m ->
            val k = event.keyCode
            if (k == KeyEvent.KEYCODE_DPAD_LEFT || k == KeyEvent.KEYCODE_DPAD_RIGHT || k == KeyEvent.KEYCODE_DPAD_UP ||
                k == KeyEvent.KEYCODE_DPAD_DOWN || k == KeyEvent.KEYCODE_DPAD_CENTER || k == KeyEvent.KEYCODE_ENTER ||
                k == KeyEvent.KEYCODE_BACK || k == KeyEvent.KEYCODE_NUMPAD_ENTER
            ) {
                if (event.action == KeyEvent.ACTION_DOWN) when (k) {
                    KeyEvent.KEYCODE_DPAD_LEFT -> corners.homeShift(m, -1)
                    KeyEvent.KEYCODE_DPAD_RIGHT -> corners.homeShift(m, 1)
                    KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> { }
                    else -> if (event.repeatCount == 0) {
                        corners.homeMoving = null
                        swallowUp = k
                        currentFocus?.let { corners.hideHint(it) }
                    }
                }
                return true
            }
        }
        // an open folder: Back closes it
        if (favs.folderOpen != null && event.keyCode == KeyEvent.KEYCODE_BACK) {
            if (event.action == KeyEvent.ACTION_UP) favs.closeFolder(true)
            return true
        }
        // arranging the Metro wall: every button belongs to the tile
        if (metro.arranging && metro.arrange(event)) return true
        // the remote's colour buttons; when they work everywhere, KeyService has them already
        if (!(cfg.colorKeysEverywhere && KeyService.isOn(this)) && ColorKeys.handle(this, cfg, event)) return true
        // the gear button; KeyService has it when it runs
        if (!KeyService.isOn(this) && SettingsKey.handle(this, cfg, event)) return true
        val down = event.action == KeyEvent.ACTION_DOWN
        val focus = currentFocus
        if (!recos.expanded && metro.on && metro.key(event)) return true
        if (!recos.expanded && !metro.on && down && event.keyCode == KeyEvent.KEYCODE_DPAD_DOWN && focus != null && isInside(focus, bottom) &&
            cfg.recommendations && reco.firstFocusable != null
        ) {
            lastBottomFocus = focus
            recos.expand()
            return true
        }
        if (recos.expanded && event.keyCode == KeyEvent.KEYCODE_BACK) {
            if (!down) recos.collapse(true)
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    /** Opens one of the launcher's own screens with a cross-fade. */
    internal fun open(screen: Class<*>) {
        startActivity(Intent(this, screen))
        overridePendingTransition(0, 0)
        awayOnOwnScreen = true
    }

    internal fun rebuildDynamic(focusFav: Int = 0) {
        // favourites: fixed-size tiles in a scrolling row
        favRow.removeAllViews()
        recos.liveTiles.clear()
        val live = cfg.design == "live" && !kidsCtl.kidsOn
        val tileW = (resources.displayMetrics.widthPixels - 2 * dp(Edge.SIDE) - 5 * dp(12f)) / 6
        // Live: taller tiles (about 4:3), so a recommendation's picture has room
        favRow.layoutParams = favRow.layoutParams.apply { height = if (live) tileW * 3 / 4 else dp(76f) }
        favs.closeFolder(false)
        favs.moving = null
        // apps and folders, in the favourites' order; an app no longer installed is left out
        metro.rebuild()
        val entries: List<View> = if (metro.on) emptyList() else FavStore.get(this, cfg).mapNotNull { token ->
            if (Folders.isToken(token)) {
                val f = Folders.get(this, Folders.idOf(token)) ?: return@mapNotNull null
                FolderTile(this, f, Folders.apps(this, f)).apply {
                    setOnClickListener { favs.openFolder(this) }
                }
            } else {
                val app = Apps.one(this, token) ?: return@mapNotNull null
                val tile: View = if (live) LiveTile(this, app).also { recos.liveTiles.add(it) } else AppTile(this, app)
                tile.setOnClickListener { if (!Apps.launch(this, app.pkg)) toast("Can't open ${app.label}") }
                tile
            }.also { it.tag = token }
        }
        entries.forEachIndexed { i, tile ->
            tile.setOnLongClickListener { favs.favMenu(tile); true }
            val lp = LinearLayout.LayoutParams(tileW, ViewGroup.LayoutParams.MATCH_PARENT)
            if (i > 0) lp.leftMargin = dp(12f)
            favRow.addView(tile, lp)
        }
        recos.lastRows?.let { recos.feedLive(it) }
        topBar.syncNames()
        if (entries.isEmpty() && !metro.on) {
            favRow.addView(pill("Add favorites", R.drawable.ic_plus, glow = true) {
                open(AllAppsActivity::class.java)
            }, LinearLayout.LayoutParams(-2, -2).apply { gravity = Gravity.CENTER_VERTICAL })
        }

        if (kidsCtl.kidsOn) {
            kidsCtl.bindKids()
            return
        }

        // the launcher's buttons: the bottom left and top right corners, as chosen in the settings
        topButtons.removeAllViews()
        (chipsRow.parent as? ViewGroup)?.removeView(chipsRow)
        gearButton = null
        bottom.removeAllViews()
        val icons = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; clipChildren = false }
        Games.refreshDaily(this)
        val slots = if (metro.on) MetroHome.SLOTS else cfg.slots
        topBar.chipsCompact = cfg.statusStyle == "compact"
        topBar.chipsShort = cfg.statusStyle == "short"
        // the statuses are only read while their capsule is on the screen
        val hasChips = if (slots.placed(HomeSlots.STATUS)) topBar.fillChips() else {
            chipsRow.removeAllViews()
            topBar.chipViews.clear()
            weatherChipView = null
            false
        }
        // a corner button in the chosen style: round, or opening with its short name on its row
        fun ib(icon: Int, name: String, top: Boolean, id: String, onClick: () -> Unit): View =
            if (cfg.buttonExpand) corners.expandButton(icon, HomeSlots.short(id), onClick)
            else corners.iconButton(icon, name, !top, onClick)
        fun button(id: String, top: Boolean): View? = when (id) {
            HomeSlots.APPS -> ib(R.drawable.ic_grid, "All apps", top, id) { open(AllAppsActivity::class.java) }
            // the film and series library, once it has somewhere to look
            HomeSlots.LIBRARY -> if (MediaLib.sources(this).isEmpty()) null
                else ib(R.drawable.ic_clapper, "Library", top, id) { open(MediaActivity::class.java) }
            // the photo server's photos, once it is connected
            HomeSlots.PHOTOS -> if (!Photos.ready(this)) null
                else ib(R.drawable.ic_picture, "Photos", top, id) { open(PhotosActivity::class.java) }
            // DOS games, once the games folder has something in it
            HomeSlots.GAMES -> if (!Games.found(this)) null
                else ib(R.drawable.ic_gamepad, "Games", top, id) { open(GamesActivity::class.java) }
            HomeSlots.CAMERAS -> if (!cfg.haEnabled || cfg.cameras.isEmpty()) null
                else ib(R.drawable.ic_camera, "Cameras", top, id) { open(CamerasActivity::class.java) }
            // Magnus or Music Assistant: hidden when there is neither
            HomeSlots.MUSIC -> if (MusicSystem.current(this, cfg) == null) null
                else ib(R.drawable.ic_music, "Music", top, id) { open(MaActivity::class.java) }
            HomeSlots.DASHBOARD -> if (!cfg.haEnabled) null
                else ib(R.drawable.ic_dashboard, "Home Assistant dashboard", top, id) { topBar.openDashboard() }
            HomeSlots.TODAY -> if (!cfg.haEnabled) null
                else ib(R.drawable.ic_today, "Today", top, id) { open(TodayActivity::class.java) }
            // the quick settings (the launcher's settings are one row inside them)
            HomeSlots.QUICK -> ib(R.drawable.ic_atrium, "Quick settings", top, id) { QuickPanel.show(this) }.also { g ->
                gearButton = g
                when (g) {
                    is ImageView -> g.setImageDrawable(BrandMark(this))
                    is OpenButton -> g.icon(BrandMark(this))
                }
            }
            // the status capsule; with nothing in it, the dashboard's way in takes its place
            HomeSlots.STATUS -> when {
                hasChips -> chipsRow
                // (as it always was: at the bottom, until the corners are set in the settings)
                cfg.haEnabled && !slots.placed(HomeSlots.DASHBOARD) && slots.custom -> button(HomeSlots.DASHBOARD, top)
                else -> null
            }
            else -> null
        }
        // Hold OK on a button: move it, take it off, add another, or its settings
        fun placed(id: String, top: Boolean): View? = button(id, top)?.let { v ->
            val real = if (v === chipsRow || id != HomeSlots.STATUS) id else HomeSlots.DASHBOARD
            v.tag = "slot:$id"
            if (!metro.on) v.setOnLongClickListener { corners.slotMenu(id, v, real); true }
            if (cfg.buttonLabels && !cfg.buttonExpand && v !== chipsRow) topBar.named(v, HomeSlots.short(real)) else v
        }
        topButtons.gravity = if (cfg.buttonLabels && !cfg.buttonExpand) Gravity.TOP else Gravity.CENTER_VERTICAL
        for (id in slots.top) {
            val v = placed(id, true) ?: continue
            val lp = if (v is ImageView) LinearLayout.LayoutParams(dp(40f), dp(40f)) else LinearLayout.LayoutParams(-2, -2)
            if (topButtons.childCount > 0) lp.leftMargin = dp(if (v === chipsRow || topButtons.getChildAt(topButtons.childCount - 1) === chipsRow) 10f else 8f)
            topButtons.addView(v, lp)
        }
        for (id in slots.bottom) placed(id, false)?.let { corners.addIcon(icons, it) }
        if (!slots.custom && !hasChips && cfg.haEnabled) button(HomeSlots.DASHBOARD, false)?.let { corners.addIcon(icons, it) }
        markUpdate()
        bottom.addView(icons)

        // the quick actions (Home Assistant's scenes and switches) in the bottom right corner, in the
        // same style as the launcher's buttons in the left one; the free room is between the two, so
        // an oval opening on the right grows towards the middle and the corner's edge stays put
        bottom.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f).apply { leftMargin = dp(16f) })
        val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; clipChildren = false }
        if (cfg.haEnabled && !metro.on) {
            cfg.scenes.take(6).forEachIndexed { i, sc -> corners.addIcon(actions, corners.sceneButton(i, sc)) }
        }
        bottom.addView(actions)

        for (v in usual) v.visibility = if (metro.on || v === favScroll && !cfg.favoritesRow) View.GONE else View.VISIBLE
        topBar.placeClock()
        val digital = cfg.clockStyle != "analog"
        clock.visibility = if (digital) View.VISIBLE else View.GONE
        analog.visibility = if (digital) View.GONE else View.VISIBLE
        analog.set(ZonedDateTime.now())
        if (!np.shows()) npCard.visibility = View.GONE

        focusMem.focusHome(focusFav)
        topButtons.post { topBar.fitTop() }
    }

    internal fun reload(focusFav: Int = 0) {
        cfg = Config.load(this)
        Profile.checkBoot(this, cfg)
        ha = cfg.client()
        backdrop.setDim(cfg.dim)
        val kids = Profile.kids(this, cfg)
        if (kids != kidsCtl.kidsOn) {
            kidsCtl.kidsOn = kids
            content.visibility = if (kids) View.GONE else View.VISIBLE
            kidsHome.visibility = if (kids) View.VISIBLE else View.GONE
            if (kids) recos.collapse(false)
            // the grown-ups' rows and their mark stay off the kids screen (it has rows of its own);
            // they come back with the grown-ups' screen ([loadReco])
            if (kids) {
                recoBox.visibility = View.GONE
                moreHint.animate().cancel()
                moreHint.visibility = View.GONE
            }
            hint.visibility = View.INVISIBLE
        }
        val sig = signed()
        if (sig != signature) {
            signature = sig
            rebuildDynamic(focusFav)
        }
    }

    /** What the screen is built from: when this changes it is built again. */
    internal fun signed(): String = kidsCtl.kidsOn.toString() + cfg.toString() + FavStore.get(this, cfg).joinToString() +
        (Prefs.of(this).getString("folders", "") ?: "")

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (handedOver) return
        LowRam.trim(level)
        // about to be stopped (or, on a low-tier TV, in the background and Android wants memory)
        if (!resumed && (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_COMPLETE ||
                (LowRam.releasesUnseen && level >= android.content.ComponentCallbacks2.TRIM_MEMORY_BACKGROUND))) releaseImages()
    }

    /** The language the screen was built in: a change in Settings builds it again. */
    internal var builtHu = Lang.hu
    /** The colours it was built in ([Skin]): another theme or profile builds it again too. */
    private var builtSkin = Skin.now

    /** True when the profile's theme is another one now: the screen is on its way to being built again. */
    internal fun reskin(): Boolean {
        Skin.follow(this, cfg)
        if (builtSkin === Skin.now) return false
        builtSkin = Skin.now
        recreate()
        return true
    }

    override fun onResume() {
        super.onResume()
        if (handedOver) return
        CrashLog.entered(this)
        CrashLog.starting = false
        if (builtHu != Lang.hu) {
            builtHu = Lang.hu
            recreate()
            return
        }
        cfg = Config.load(this)
        if (reskin()) return
        resumed = true
        front = java.lang.ref.WeakReference(this)
        reload()
        ServiceKeeper.ensure(this, cfg)
        hu.otthon.launcher.tv.ButtonWatch.start(this)
        if (BuiltIn.on(this)) BuiltIn.apply(this)
        LocalAdb.askOnce(this) { resumed && !isFinishing }
        CrashLog.showIfAny(this)
        critters?.setCount(cfg.critters, cfg.christmas)
        critters?.paused = recos.expanded
        if (awayOnOwnScreen) {
            // back from one of our own screens: let the tiles fade back instead of popping in
            awayOnOwnScreen = false
            if (Motion.level == Motion.FULL) {
                // its own animator: content.animate() is shared with the slow OLED pixel shift
                content.setLayerType(View.LAYER_TYPE_HARDWARE, null)
                android.animation.ObjectAnimator.ofFloat(content, View.ALPHA, 0.3f, 1f).apply {
                    duration = 200
                    addListener(object : android.animation.AnimatorListenerAdapter() {
                        override fun onAnimationEnd(animation: android.animation.Animator) {
                            content.setLayerType(View.LAYER_TYPE_NONE, null)
                        }
                    })
                    start()
                }
            }
        }
        registerReceiver(tick, IntentFilter(Intent.ACTION_TIME_TICK))
        focusMem.returnTo?.let { t ->
            focusMem.returnTo = null
            if (!kidsCtl.kidsOn && picker.visibility != View.VISIBLE && (currentFocus?.tag as? String) != t) rootView.findViewWithTag<View>(t)?.requestFocus()
        }
        topBar.onMinute()
        if (intent?.getBooleanExtra(SWITCH, false) == true) {
            intent.removeExtra(SWITCH)
            kidsCtl.switchPerson()
        }
        kidsCtl.askProfile()
        MagnusPeople.refresh(this)
        PopupService.sync(this)
        markUpdate()
        checkUpdates()
        BlackBox.look(this)
        recos.loadReco()
        goOn.refresh()
        metro.resume()
        // the library's work in the background (pictures from frames): asked for once, kept by the system
        FrameJob.schedule(this)
        hu.otthon.launcher.media.OldFiles.soon(this)
        // after the focus is put back: the background follows it
        Bg.main.post { ambient.resume() }
        if (ha != null) {
            live?.stop()
            live = LiveStates.open(cfg)
            watchStates()
            Bg.main.post(statusLoop)
            // the music library's stories, fetched in the background once a day
            MusicInfo.prefetch(this, ha)
        }
        // what plays: from Home Assistant, or from Magnus, which needs none
        npRound = 0
        if (ha != null || MusicSystem.current(this, cfg) != null) Bg.main.post(npLoop) else phone.refresh()
    }

    override fun onStop() {
        super.onStop()
        if (handedOver) return
        // another screen in front: a low-tier TV makes room at once; the others keep everything
        if (LowRam.releasesUnseen) releaseImages()
    }

    override fun onPause() {
        super.onPause()
        if (handedOver) return
        ambient.pause()
        // where the cursor was, to put it back there when the TV comes back from an app
        focusMem.returnTo = (currentFocus?.tag as? String)?.takeIf { !kidsCtl.kidsOn }
        // another app in front: a favourite being moved is put down where it is, a folder closes
        favs.endMove()
        favs.closeFolder(false)
        metro.pause()
        CrashLog.left(this)
        resumed = false
        if (front?.get() === this) front = null
        critters?.paused = true
        try { unregisterReceiver(tick) } catch (e: Exception) { }
        Bg.main.removeCallbacks(statusLoop)
        Bg.main.removeCallbacks(npLoop)
        live?.stop()
        live = null
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        if (handedOver) return
        // Home pressed on the home screen itself: back to the first favourite, as always
        if (resumed) focusMem.returnTo = null
        recos.collapse(false)
        if (intent?.getBooleanExtra(SWITCH, false) == true) return kidsCtl.switchPerson()
        if (intent?.getBooleanExtra("wake", false) == true) {
            signature = ""
            if (resumed) {
                reload()
                kidsCtl.askProfile()
            }
            return
        }
        if (kidsCtl.kidsOn) {
            // sent back here by the kids profile's guard: say why, kindly
            val blocked = intent?.getStringExtra("kids_blocked")
            val reason = intent?.getStringExtra("kids_reason").orEmpty()
            if (blocked != null && reason.isEmpty()) kidsHome.say(if (blocked.isBlank()) "That one is not for now 🙈" else "$blocked is not for now 🙈")
            if (reason.isNotEmpty()) kidsCtl.updateKids(force = true)
            if (!kidsHome.asleep) kidsHome.firstTile()?.requestFocus()
            return
        }
        focusMem.focusHome()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        // Launcher: Back does nothing on the home screen.
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (handedOver) return super.onKeyDown(keyCode, event)
        if (keyCode == KeyEvent.KEYCODE_MENU && !kidsCtl.kidsOn) {
            if (metro.menu()) return true
            currentFocus?.takeIf { it.parent === favRow && it.tag is String }?.let { favs.favMenu(it); return true }
        }
        return super.onKeyDown(keyCode, event)
    }

    // ---------- clock, background, OLED care ----------

    /** A small dot on the settings button while a newer version waits on GitHub. */
    internal fun markUpdate() {
        val g = gearButton ?: return
        g.foreground = if (Updates.pending(this) != null) UpdateDot(dp(4f).toFloat(), dp(3f).toFloat()) else null
    }

    /** Looks for a newer version at most every six hours. */
    internal fun checkUpdates() {
        if (Updates.checkedAgo(this) < 6 * 3600_000L) return
        Bg.slow({ Updates.latest() }) { r ->
            Updates.remember(this, r)
            markUpdate()
        }
    }

    internal fun toast(msg: String) = Toast.makeText(this, Lang.tr(msg), Toast.LENGTH_SHORT).show()
}

package hu.otthon.launcher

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
import java.time.OffsetDateTime
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import hu.otthon.launcher.ha.Actions
import hu.otthon.launcher.tv.Adb
import hu.otthon.launcher.home.AnalogClock
import hu.otthon.launcher.apps.AppColors
import hu.otthon.launcher.apps.AppTile
import hu.otthon.launcher.apps.Apps
import hu.otthon.launcher.ui.Backdrop
import hu.otthon.launcher.base.Backgrounds
import hu.otthon.launcher.base.Bg
import hu.otthon.launcher.ui.C
import hu.otthon.launcher.ui.ColScroller
import hu.otthon.launcher.tv.ColorKeys
import hu.otthon.launcher.base.Config
import hu.otthon.launcher.base.ConfigStore
import hu.otthon.launcher.base.CrashLog
import hu.otthon.launcher.scenery.CritterLayer
import hu.otthon.launcher.base.FavStore
import hu.otthon.launcher.base.Fmt
import hu.otthon.launcher.ui.FocusGlide
import hu.otthon.launcher.apps.FolderCallout
import hu.otthon.launcher.apps.FolderTile
import hu.otthon.launcher.apps.Folders
import hu.otthon.launcher.base.Follow
import hu.otthon.launcher.games.Games
import hu.otthon.launcher.ui.Glow
import hu.otthon.launcher.ha.HaClient
import hu.otthon.launcher.base.HaItem
import hu.otthon.launcher.home.HomeSlots
import hu.otthon.launcher.tv.Inputs
import hu.otthon.launcher.tv.KeyLag
import hu.otthon.launcher.kids.KidsHome
import hu.otthon.launcher.kids.KidsTime
import hu.otthon.launcher.base.Lang
import hu.otthon.launcher.home.LiveTile
import hu.otthon.launcher.tv.LocalAdb
import hu.otthon.launcher.ui.Look
import hu.otthon.launcher.lovelace.Lovelace
import hu.otthon.launcher.base.LowRam
import hu.otthon.launcher.media.MediaLib
import hu.otthon.launcher.base.Motion
import hu.otthon.launcher.apps.MoveArrows
import hu.otthon.launcher.media.MusicInfo
import hu.otthon.launcher.kids.PinGuard
import hu.otthon.launcher.kids.PinPad
import hu.otthon.launcher.ui.Popup
import hu.otthon.launcher.base.Prefs
import hu.otthon.launcher.kids.Profile
import hu.otthon.launcher.kids.ProfilePicker
import hu.otthon.launcher.home.QuickPanel
import hu.otthon.launcher.media.Reco
import hu.otthon.launcher.media.RecoCard
import hu.otthon.launcher.media.RecoPanel
import hu.otthon.launcher.media.RecoWatch
import hu.otthon.launcher.ui.RowScroller
import hu.otthon.launcher.base.Schema
import hu.otthon.launcher.tv.ServiceKeeper
import hu.otthon.launcher.tv.SettingsKey
import hu.otthon.launcher.tv.TvState
import hu.otthon.launcher.home.UpdateDot
import hu.otthon.launcher.base.Updates
import hu.otthon.launcher.ui.chip
import hu.otthon.launcher.ui.dp
import hu.otthon.launcher.ui.label
import hu.otthon.launcher.ui.pill
import hu.otthon.launcher.ui.rounded
import hu.otthon.launcher.ui.weatherIcon

class HomeActivity : Activity() {

    private lateinit var cfg: Config
    private var ha: HaClient? = null
    private var signature = ""

    private lateinit var backdrop: Backdrop
    private lateinit var content: LinearLayout
    private lateinit var clock: TextView
    private lateinit var analog: AnalogClock
    private lateinit var clockCol: LinearLayout
    private lateinit var timeRow: LinearLayout
    private lateinit var topFrame: FrameLayout
    private lateinit var topRow: LinearLayout
    /** The weather beside the clock (Settings › Home screen › Clock and weather). */
    private lateinit var clockWeather: LinearLayout
    private lateinit var clockWeatherIcon: ImageView
    private lateinit var clockWeatherTemp: TextView
    /** The favourites' names under the tiles. */
    private lateinit var favNames: LinearLayout
    private lateinit var date: TextView
    private lateinit var chipsRow: LinearLayout
    private lateinit var favScroll: RowScroller
    private lateinit var favRow: LinearLayout
    /** A folder from the favourites, opened: its apps in a row just above the favourites. */
    private lateinit var folderBox: LinearLayout
    private lateinit var folderTitle: android.widget.TextView
    private lateinit var folderRow: LinearLayout
    private var folderOpen: View? = null
    /** The favourite being moved (Hold OK › Move), as on Google TV home: ◀ ▶ moves it, OK puts it down. */
    private var moving: View? = null
    private var swallowUp = -1
    private lateinit var bottom: LinearLayout
    private lateinit var rootView: FrameLayout

    // the recommendation rows below the home screen, and the page that slides up to them
    private lateinit var page: FrameLayout
    private lateinit var recoBox: LinearLayout
    private lateinit var recoScroll: ColScroller
    private lateinit var reco: RecoPanel
    private lateinit var recoDim: View
    private lateinit var moreHint: LinearLayout
    private var expanded = false
    /** Where the sliding page ends up: 0 on the home screen, negative while the rows are up. */
    private var pageTarget = 0f
    /** Where the slide to the recommendations is, 0 (home screen) to the full shift; one spring drives it all. */
    private var slideShift = 1f
    private val slide = Follow(11f) { y -> applySlide(y) }
    private var critters: CritterLayer? = null
    private var lastBottomFocus: View? = null
    private var recoLoading = false
    private lateinit var topButtons: LinearLayout
    private var gearButton: ImageView? = null
    private var weatherChipView: TextView? = null
    private lateinit var hint: TextView
    private var hintFor: View? = null

    private lateinit var npCard: LinearLayout
    private lateinit var npCover: ImageView
    private lateinit var npLabel: TextView
    private lateinit var npTitle: TextView
    private lateinit var npArtist: TextView
    private lateinit var npProgress: View
    private lateinit var npProgressTrack: FrameLayout
    private lateinit var npButton: ImageView
    private var npPicture: String? = null

    private val chipViews = mutableListOf<Pair<HaItem, TextView>>()
    private var resumed = false
    private var awayOnOwnScreen = false
    private var shiftIndex = 0

    // the kids profile: its own screen in place of the usual one
    private lateinit var kidsHome: KidsHome
    private lateinit var picker: ProfilePicker
    private var kidsOn = false
    private var kidsAsleepSince = 0L
    private var kidsSentToSleep = ""
    private val onProfile: () -> Unit = {
        signature = ""
        if (resumed) {
            reload()
            critters?.setCount(cfg.critters, cfg.christmas)
            loadReco()
            onMinute()
        }
    }

    private val timeFmt24 = Lang.dtf("HH:mm")
    private val timeFmt12 = Lang.dtf("h:mm")
    private val timeFmt get() = if (::cfg.isInitialized && !cfg.clock24) timeFmt12 else timeFmt24
    private val dateFmt = Lang.dtf("EEEE, MMMM d")

    private val tick = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, i: Intent?) = onMinute()
    }

    private val statusLoop = object : Runnable {
        override fun run() {
            refreshStatus()
            Bg.main.postDelayed(this, 20_000)
        }
    }
    private val npLoop = object : Runnable {
        override fun run() {
            refreshNowPlaying()
            Bg.main.postDelayed(this, 5_000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        CrashLog.install(this)
        CrashLog.checkMemoryCrash(this)
        LowRam.init(this)
        LocalAdb.init(this)
        // the settings from the very start: Android may hand over a Home press (onNewIntent)
        // before the screen first comes to the front (onResume), which used to load them first
        cfg = Config.load(this)
        builtHu = Lang.hu
        buildUi()
        Profile.listeners.add(onProfile)
        RecoWatch.onSettled = onRecoChanged
        try {
            registerReceiver(screen, IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_SCREEN_ON)
            })
        } catch (e: Exception) { CrashLog.note(e) }
    }

    override fun onDestroy() {
        Profile.listeners.remove(onProfile)
        if (RecoWatch.onSettled === onRecoChanged) RecoWatch.onSettled = null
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
    private fun releaseImages() {
        backdrop.release()
        reco.release()
        if (kidsOn) kidsHome.reco.release()
        Reco.trim()
        Backgrounds.trim()
        Apps.trim()
        FocusGlide.trim()
    }

    private val screen = object : android.content.BroadcastReceiver() {
        override fun onReceive(ctx: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_SCREEN_OFF) {
                if (LowRam.releasesUnseen) releaseImages()
            } else if (resumed && LowRam.releasesUnseen) {
                // the screen back on with the home screen in front: the photo and the rows return
                backdrop.show(cfg.background, Backgrounds.phase(this@HomeActivity, cfg), true)
                loadReco()
            }
        }
    }

    // ---------- UI ----------

    private fun buildUi() {
        val side = dp(48f)
        val root = FrameLayout(this)
        // the recommendations sit below the screen inside the page that slides up; the screen
        // must not cut the page to its own first screenful, or the rows stay invisible
        root.clipChildren = false
        rootView = root
        root.setBackgroundColor(Color.BLACK)
        backdrop = Backdrop(this)
        root.addView(backdrop, FrameLayout.LayoutParams(-1, -1))

        recoDim = View(this).apply { setBackgroundColor(0xCC07080B.toInt()); alpha = 0f }
        root.addView(recoDim, FrameLayout.LayoutParams(-1, -1))
        page = FrameLayout(this).apply { clipChildren = false }
        root.addView(page, FrameLayout.LayoutParams(-1, -1))

        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(34f), 0, dp(30f))
            clipChildren = false
            clipToPadding = false
        }
        page.addView(content, FrameLayout.LayoutParams(-1, -1))
        FocusGlide.install(content)
        kidsHome = KidsHome(this, onBonus = { moreKidsTime() }) { leaveKids() }
        kidsHome.visibility = View.GONE
        page.addView(kidsHome, FrameLayout.LayoutParams(-1, -1))
        FocusGlide.install(kidsHome)
        buildReco()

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
        top.addView(topButtons, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(12f) })
        // the clock sits in the row on the left, or over it in the middle
        topFrame = FrameLayout(this).apply { clipChildren = false }
        topFrame.addView(top, FrameLayout.LayoutParams(-1, -2))
        content.addView(topFrame, LinearLayout.LayoutParams(-1, -2).apply { leftMargin = side; rightMargin = side })
        // the corner must not run into the clock: it gets compact, then the last statuses step aside
        topButtons.addOnLayoutChangeListener { _, l, _, r, _, ol, _, or, _ -> if (r - l != or - ol) topButtons.post { fitTop() } }
        top.addOnLayoutChangeListener { _, l, _, r, _, ol, _, or, _ -> if (r - l != or - ol) top.post { fitTop() } }

        buildNowPlaying()
        content.addView(npCard, LinearLayout.LayoutParams(dp(320f), -2).apply { leftMargin = side; topMargin = dp(24f) })

        content.addView(View(this), LinearLayout.LayoutParams(1, 0, 1f))

        folderBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            visibility = View.GONE
            // the panel behind the row, its point over the folder's tile
            background = folderCallout
            setPadding(0, dp(14f), 0, dp(12f))
            addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> placeCallout() }
        }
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
        picker = ProfilePicker(this) { kids -> pick(kids) }
        picker.visibility = View.GONE
        root.addView(picker, FrameLayout.LayoutParams(-1, -1))

        setContentView(root)
        // the background always covers the window: no need to paint the window's black under it
        window.setBackgroundDrawable(null)
    }

    /**
     * The recommendations live just below the bottom row, outside the screen. Down on the bottom
     * row slides the page up so the bottom row sits at the top and the rows fill the rest.
     */
    private fun buildReco() {
        recoBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
            // hidden until the page slides up, so nothing of it peeks in at the bottom edge
            alpha = 0f
        }
        recoScroll = ColScroller(this).apply {
            clipToPadding = false
            clipChildren = false
            // room above the first and below the last row for the enlarged card and its glow
            setPadding(0, dp(12f), 0, dp(44f))
        }
        reco = RecoPanel(this)
        recoScroll.addView(reco, FrameLayout.LayoutParams(-1, -2))
        // the focused row always comes to the top of the list, so each step moves by one row
        recoScroll.anchor = { v -> reco.scrollFor(v) }
        recoBox.addView(recoScroll, LinearLayout.LayoutParams(-1, 0, 1f))
        page.addView(recoBox, FrameLayout.LayoutParams(-1, 0))
        FocusGlide.install(recoBox)

        // a small mark at the bottom edge: there is more below
        moreHint = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10f), dp(3f), dp(12f), dp(4f))
            // a dark pill, so it reads on a bright photo too
            background = rounded(0x99000000.toInt(), dp(12f).toFloat())
            alpha = 0f
            visibility = View.GONE
        }
        moreHint.addView(ImageView(this).apply {
            setImageResource(R.drawable.ic_chevron)
            setColorFilter(C.TEXT)
        }, LinearLayout.LayoutParams(dp(15f), dp(15f)))
        moreHint.addView(label("Recommendations", 11f, C.TEXT, bold = true).apply { setPadding(dp(5f), 0, 0, 0) })
        page.addView(moreHint, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = dp(4f) })

        reco.onAllow = {
            if (android.os.Build.VERSION.SDK_INT >= 23) requestPermissions(arrayOf(Reco.PERMISSION), 11)
        }
        reco.onHold = { card -> moveRowMenu(card) }
        // keep the rows right under the bottom row, as tall as the screen minus the bottom row
        page.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> placeReco() }
        window.decorView.viewTreeObserver.addOnGlobalFocusChangeListener { _, now ->
            if (now == null) return@addOnGlobalFocusChangeListener
            // an open folder closes when the focus leaves its row (Down to the favourites, Up)
            if (folderOpen != null && !isInside(now, folderBox)) closeFolder(false)
            if (expanded && isInside(now, content)) collapse(false)
            if (!expanded && isInside(now, bottom)) lastBottomFocus = now
            if (!expanded) showMoreHint()
            critters?.onFocus(now)
        }
    }

    /** Hold OK on a recommendation: move its row. The new order is kept in the settings. */
    private fun moveRowMenu(card: RecoCard) {
        val keys = reco.rows.map { it.key }
        val i = keys.indexOf(card.row.key)
        if (i < 0) return
        val options = ArrayList<Pair<String, Int>>()
        if (i > 0) {
            options.add("Move row up" to i - 1)
            if (i > 1) options.add("Move row to the top" to 0)
        }
        if (i < keys.size - 1) {
            options.add("Move row down" to i + 1)
            if (i < keys.size - 2) options.add("Move row to the bottom" to keys.size - 1)
        }
        if (options.isEmpty()) return
        Popup.menu(this, card.row.title, options.map { it.first }) { which ->
            val to = options[which].second
            val order = keys.toMutableList()
            order.removeAt(i)
            order.add(to, card.row.key)
            ConfigStore.edit(this) { r -> Schema.recoOrder.put(r, order.toList()) }
            cfg = Config.load(this)
            loadReco()
        }
    }

    /** Everything on the home screen the critters may stand on. */
    private fun critterPlaces(): List<View> {
        if (kidsOn) return kidsHome.places()
        val out = ArrayList<View>()
        val rows = if (cfg.favoritesRow) listOf(favRow, chipsRow, topButtons) else listOf(chipsRow, topButtons)
        for (row in rows) for (i in 0 until row.childCount) row.getChildAt(i).takeIf { it !== chipsRow && it.visibility == View.VISIBLE }?.let { out.add(it) }
        fun walk(v: View) {
            if (v.isFocusable && v !is android.widget.HorizontalScrollView) out.add(v)
            else if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
        }
        walk(bottom)
        if (npCard.visibility == View.VISIBLE) out.add(npCard)
        return out
    }

    private fun isInside(v: View, parent: View): Boolean {
        var p: View? = v
        while (p != null) {
            if (p === parent) return true
            p = p.parent as? View
        }
        return false
    }

    private fun placeReco() {
        if (bottom.height == 0) return
        val top = bottom.bottom + content.top + dp(24f)
        val height = page.height - (bottom.height + dp(46f))
        val lp = recoBox.layoutParams as FrameLayout.LayoutParams
        if (lp.topMargin != top || lp.height != height) {
            lp.topMargin = top
            lp.height = height
            recoBox.layoutParams = lp
        }
    }

    /** Shows the mark when there is something below; brighter while the cursor is on the bottom row. */
    private fun showMoreHint() {
        val there = cfg.recommendations && cfg.recoMarker && reco.firstFocusable != null && !expanded && !kidsOn
        val onBottom = currentFocus?.let { isInside(it, bottom) } == true
        val target = if (!there) 0f else if (onBottom) 1f else 0.75f
        if (there) moreHint.visibility = View.VISIBLE
        moreHint.animate().alpha(target).setDuration(220).withEndAction { if (!there) moreHint.visibility = View.GONE }.start()
    }

    private fun expand() {
        if (expanded || reco.firstFocusable == null) return
        expanded = true
        moreHint.animate().alpha(0f).setDuration(120).start()
        recoBox.descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
        val shift = -(bottom.top + content.top - dp(22f)).toFloat()
        pageTarget = shift
        slideShift = shift
        critters?.paused = true
        recoScroll.reset()
        reco.firstFocusable?.let { f ->
            f.requestFocus()
            reco.emphasize(f)
        }
        startSlide()
        slide.onRest = {
            endSlide()
            // fresh rows only once the page has settled, never in the middle of the motion
            if (expanded) loadReco()
        }
        slide.to(shift)
    }

    private fun collapse(moveFocus: Boolean) {
        if (!expanded) return
        expanded = false
        pageTarget = 0f
        critters?.paused = false
        if (moveFocus) (lastBottomFocus?.takeIf { it.isAttachedToWindow && isInside(it, bottom) } ?: bottom.getChildAt(0))?.requestFocus()
        recoBox.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
        startSlide()
        slide.onRest = {
            endSlide()
            if (!expanded) {
                recoScroll.reset()
                reco.emphasize(null)
            }
        }
        slide.to(0f)
        showMoreHint()
    }

    /**
     * One frame of the slide: the page moves up, the rows rise and fade in a little behind it,
     * the screen darkens, and the photo behind drifts and zooms slightly, for depth.
     */
    private fun applySlide(y: Float) {
        page.translationY = y
        val k = if (slideShift == 0f) 0f else (y / slideShift).coerceIn(0f, 1f)
        recoDim.alpha = k
        recoBox.alpha = k * k
        reco.translationY = (1f - k) * dp(40f)
        if (Motion.level == Motion.FULL) {
            backdrop.pivotY = 0f
            backdrop.pivotX = backdrop.width / 2f
            backdrop.scaleX = 1f + 0.06f * k
            backdrop.scaleY = 1f + 0.06f * k
            backdrop.translationY = slideShift * 0.05f * k
        }
    }

    /**
     * The photo is drawn once into a ready-made layer while it drifts, so moving and zooming it
     * costs next to nothing. (The page itself changes during the slide, the cursor moves on it,
     * so a layer would have to be redrawn every frame and would only cost.)
     */
    private fun startSlide() {
        if (slide.running) return
        backdrop.setLayerType(View.LAYER_TYPE_HARDWARE, null)
    }

    private fun endSlide() {
        backdrop.setLayerType(View.LAYER_TYPE_NONE, null)
    }

    private val liveTiles = ArrayList<LiveTile>()
    private var lastRows: List<Reco.Row>? = null

    /** Gives each live tile the pictures its app recommends now. */
    private fun feedLive(rows: List<Reco.Row>) {
        lastRows = rows
        for (t in liveTiles) {
            t.setPrograms(rows.flatMap { r -> r.programs.filter { it.pkg == t.app.pkg || (r.pkg == t.app.pkg && it.pkg.isBlank()) } })
        }
    }

    /**
     * An app published new recommendations: in front, the rows are read again; behind a menu or
     * the screensaver, they are read and their pictures fetched ahead (never while watching).
     */
    private val onRecoChanged: () -> Unit = {
        if (resumed) {
            // not while someone is looking through the rows (they would be built again under them):
            // the next time the rows are opened they are read again anyway
            if (!expanded) loadReco()
        } else if (cfg.recommendations && !kidsOn && Reco.allowed(this) && TvState.state(this) != "watching") {
            val app = applicationContext
            val order = FavStore.apps(this, cfg)
            val hidden = cfg.recoHidden
            val watchNext = cfg.recoWatchNext
            val custom = cfg.recoOrder
            Bg.run({ Reco.prefetch(app, Reco.load(app, order, hidden, watchNext, custom)) }) { }
        }
    }

    /** Reads the apps' rows in the background; the first rows are the favorites' apps. */
    private fun loadReco() {
        if (kidsOn) {
            loadKidsReco()
            return
        }
        if (!cfg.recommendations) {
            recoBox.visibility = View.GONE
            showMoreHint()
            // the live tiles still want their pictures, without the rows below
            if (liveTiles.isNotEmpty() && Reco.allowed(this) && !recoLoading) {
                recoLoading = true
                val app = applicationContext
                val order = FavStore.apps(this, cfg)
                Bg.run({ Reco.load(app, order, cfg.recoHidden, true, emptyList()) }) { rows ->
                    recoLoading = false
                    if (!rows.isNullOrEmpty()) feedLive(rows)
                }
            }
            return
        }
        recoBox.visibility = View.VISIBLE
        if (!Reco.allowed(this)) {
            reco.showAsk()
            showMoreHint()
            return
        }
        if (recoLoading) return
        recoLoading = true
        val app = applicationContext
        val order = FavStore.apps(this, cfg)
        val hidden = cfg.recoHidden
        val watchNext = cfg.recoWatchNext
        val custom = cfg.recoOrder
        val library = cfg.recoLibrary && packageName !in hidden
        Bg.run({ withLibrary(app, Reco.load(app, order, hidden, watchNext, custom), library, custom) }) { rows ->
            recoLoading = false
            // the kids profile came up meanwhile: these rows are not for its screen, it loads its own
            if (kidsOn) {
                loadKidsReco()
                return@run
            }
            if (!rows.isNullOrEmpty()) feedLive(rows)
            if (rows.isNullOrEmpty()) reco.showEmpty()
            else reco.show(rows) { pkg -> AppColors.known(pkg) ?: Apps.one(this, pkg)?.let { AppColors.of(it) } ?: 0xFFE9E7E2.toInt() }
            showMoreHint()
            if (expanded && currentFocus?.let { isInside(it, recoBox) } != true) reco.firstFocusable?.requestFocus()
        }
    }

    /**
     * The recommendations with the "New in the library" row: after "Continue watching", or where
     * it was moved to on the home screen. Background thread.
     */
    private fun withLibrary(ctx: Context, rows: List<Reco.Row>, on: Boolean, custom: List<String>): List<Reco.Row> {
        if (!on) return rows
        val lib = try { MediaLib.newRow(ctx) } catch (e: Exception) { null } ?: return rows
        val out = rows.toMutableList()
        out.add(if (out.firstOrNull()?.key == "watchnext") 1 else 0, lib)
        if (custom.isEmpty()) return out
        return out.withIndex().sortedWith(compareBy({ custom.indexOf(it.value.key).let { i -> if (i < 0) Int.MAX_VALUE else i } }, { it.index })).map { it.value }
    }

    @Deprecated("Deprecated in Java")
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 11) loadReco()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (KeyLag.swallow(this, event)) return true
        if (picker.visibility == View.VISIBLE) {
            // a profile has to be chosen; Back does nothing here
            if (event.keyCode == KeyEvent.KEYCODE_BACK) return true
            // nothing under the picker takes a key: the cursor is put back on a profile first
            if (!picker.owns(currentFocus)) {
                if (event.action == KeyEvent.ACTION_DOWN) picker.focusFirst()
                return true
            }
            return super.dispatchKeyEvent(event)
        }
        if (kidsOn) {
            // the kids screen: no colour buttons, no recommendations page, Back does nothing
            return super.dispatchKeyEvent(event)
        }
        // the release of the button that put a favourite down: not a click on it
        if (swallowUp >= 0 && event.keyCode == swallowUp) {
            if (event.action == KeyEvent.ACTION_UP) swallowUp = -1
            return true
        }
        // moving a favourite: ◀ ▶ move it, OK / Back put it down, nothing else
        if (moving != null) {
            val k = event.keyCode
            if (k == KeyEvent.KEYCODE_DPAD_LEFT || k == KeyEvent.KEYCODE_DPAD_RIGHT || k == KeyEvent.KEYCODE_DPAD_UP ||
                k == KeyEvent.KEYCODE_DPAD_DOWN || k == KeyEvent.KEYCODE_DPAD_CENTER || k == KeyEvent.KEYCODE_ENTER ||
                k == KeyEvent.KEYCODE_BACK || k == KeyEvent.KEYCODE_NUMPAD_ENTER
            ) {
                if (event.action == KeyEvent.ACTION_DOWN) when (k) {
                    KeyEvent.KEYCODE_DPAD_LEFT -> shift(-1)
                    KeyEvent.KEYCODE_DPAD_RIGHT -> shift(1)
                    KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> { }
                    else -> if (event.repeatCount == 0) { endMove(); swallowUp = k }
                }
                return true
            }
        }
        // carrying a corner button or a quick action: ◀ ▶ move it, OK / Back put it down
        homeMoving?.let { m ->
            val k = event.keyCode
            if (k == KeyEvent.KEYCODE_DPAD_LEFT || k == KeyEvent.KEYCODE_DPAD_RIGHT || k == KeyEvent.KEYCODE_DPAD_UP ||
                k == KeyEvent.KEYCODE_DPAD_DOWN || k == KeyEvent.KEYCODE_DPAD_CENTER || k == KeyEvent.KEYCODE_ENTER ||
                k == KeyEvent.KEYCODE_BACK || k == KeyEvent.KEYCODE_NUMPAD_ENTER
            ) {
                if (event.action == KeyEvent.ACTION_DOWN) when (k) {
                    KeyEvent.KEYCODE_DPAD_LEFT -> homeShift(m, -1)
                    KeyEvent.KEYCODE_DPAD_RIGHT -> homeShift(m, 1)
                    KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> { }
                    else -> if (event.repeatCount == 0) {
                        homeMoving = null
                        swallowUp = k
                        currentFocus?.let { hideHint(it) }
                    }
                }
                return true
            }
        }
        // an open folder: Back closes it
        if (folderOpen != null && event.keyCode == KeyEvent.KEYCODE_BACK) {
            if (event.action == KeyEvent.ACTION_UP) closeFolder(true)
            return true
        }
        // the remote's colour buttons; when they work everywhere, KeyService has them already
        if (!(cfg.colorKeysEverywhere && KeyService.isOn(this)) && ColorKeys.handle(this, cfg, event)) return true
        // the gear button; KeyService has it when it runs
        if (!KeyService.isOn(this) && SettingsKey.handle(this, cfg, event)) return true
        val down = event.action == KeyEvent.ACTION_DOWN
        val focus = currentFocus
        if (!expanded && down && event.keyCode == KeyEvent.KEYCODE_DPAD_DOWN && focus != null && isInside(focus, bottom) &&
            cfg.recommendations && reco.firstFocusable != null
        ) {
            lastBottomFocus = focus
            expand()
            return true
        }
        if (expanded && event.keyCode == KeyEvent.KEYCODE_BACK) {
            if (!down) collapse(true)
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    private fun buildNowPlaying() {
        npCard = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(9f), dp(9f), dp(11f), dp(9f))
            background = Look.surface(this@HomeActivity, dp(Look.R_TILE).toFloat())
            visibility = View.GONE
            // OK plays or pauses; holding OK opens the Music panel with every zone
            isFocusable = true
            isClickable = true
            isLongClickable = true
            contentDescription = "Play / pause. Hold for music zones"
            Glow.on(this, dp(Look.R_TILE).toFloat())
            setOnFocusChangeListener { v, f ->
                paintNowPlaying(f)
                Glow.move(v, f, 1.04f)
            }
            setOnClickListener { togglePlay() }
            setOnLongClickListener {
                val shown = npShown
                if (cfg.nowPlaying == null || (shown != null && shown != cfg.nowPlaying && shown in ownMa)) {
                    // Music Assistant: straight to its Now playing page, on the player the card shows
                    if (shown != null) Prefs.of(this@HomeActivity).edit().putString("ma_player", shown).apply()
                    startActivity(Intent(this@HomeActivity, MaActivity::class.java).putExtra("now", true))
                    overridePendingTransition(0, 0)
                    awayOnOwnScreen = true
                } else open(MusicActivity::class.java)
                true
            }
        }
        npCover = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = rounded(0xFF3C3489.toInt(), dp(5f).toFloat())
            clipToOutline = true
            outlineProvider = android.view.ViewOutlineProvider.BACKGROUND
        }
        npCard.addView(npCover, LinearLayout.LayoutParams(dp(48f), dp(48f)))
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(11f), 0, dp(11f), 0) }
        npLabel = label("", 10f, C.TEXT3)
        npTitle = label("", 14f, C.TEXT, bold = true).apply { maxLines = 1; setPadding(0, dp(2f), 0, 0) }
        npArtist = label("", 11f, C.TEXT2).apply { maxLines = 1; setPadding(0, dp(1f), 0, 0) }
        col.addView(npLabel); col.addView(npTitle); col.addView(npArtist)
        npProgressTrack = FrameLayout(this).apply { background = rounded(0x2EFFFFFF, dp(1f).toFloat()) }
        npProgress = View(this).apply { background = rounded(C.TEXT, dp(1f).toFloat()) }
        npProgressTrack.addView(npProgress, FrameLayout.LayoutParams(0, dp(2f)))
        col.addView(npProgressTrack, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(2f)).apply { topMargin = dp(6f) })
        npCard.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        npButton = ImageView(this).apply {
            // only shows the state now: the whole card is the button
            setImageResource(R.drawable.ic_pause)
            setPadding(dp(8f), dp(8f), dp(8f), dp(8f))
            isFocusable = false
            background = rounded(0x33FFFFFF, dp(16f).toFloat())
            setColorFilter(C.TEXT)
        }
        npCard.addView(npButton, LinearLayout.LayoutParams(dp(32f), dp(32f)))
    }

    private fun paintNowPlaying(f: Boolean) {
        npCard.background = if (f) Glow.lit(npCard, dp(Look.R_TILE).toFloat()) else Look.surface(this, dp(Look.R_TILE).toFloat())
        val dark = f && !Glow.glows(npCard)
        npLabel.setTextColor(if (dark) C.DARK2 else C.TEXT3)
        npTitle.setTextColor(if (dark) C.DARK else C.TEXT)
        npArtist.setTextColor(if (dark) C.DARK2 else C.TEXT2)
        npProgress.background = rounded(if (dark) C.DARK else C.TEXT, dp(1f).toFloat())
        npButton.background = rounded(if (dark) 0x26141413 else 0x33FFFFFF, dp(16f).toFloat())
        npButton.setColorFilter(if (dark) C.DARK else C.TEXT)
    }

    /** Round icon-only button; no name label (the icons speak for themselves). */
    private fun iconButton(icon: Int, name: String, above: Boolean, onClick: () -> Unit): ImageView {
        val v = ImageView(this)
        v.setImageResource(icon)
        v.setPadding(dp(10f), dp(10f), dp(10f), dp(10f))
        v.isFocusable = true
        v.isClickable = true
        v.contentDescription = name
        val normal = Look.surface(this, dp(Look.R_TILE).toFloat())
        v.background = normal
        v.setColorFilter(C.TEXT)
        Glow.on(v, dp(Look.R_TILE).toFloat())
        v.setOnFocusChangeListener { _, f ->
            v.background = if (f) Glow.lit(v, dp(Look.R_TILE).toFloat()) else normal
            v.setColorFilter(if (f && !Glow.glows(v)) C.DARK else C.TEXT)
            Glow.move(v, f)
        }
        v.setOnClickListener { onClick() }
        return v
    }

    /** Opens one of the launcher's own screens with a cross-fade. */
    private fun open(screen: Class<*>) {
        startActivity(Intent(this, screen))
        overridePendingTransition(0, 0)
        awayOnOwnScreen = true
    }

    private fun addIcon(row: LinearLayout, v: View) {
        val lp = if (v is ImageView) LinearLayout.LayoutParams(dp(40f), dp(40f)) else LinearLayout.LayoutParams(-2, -2)
        if (row.childCount > 0) lp.leftMargin = dp(8f)
        row.addView(v, lp)
    }

    private fun showHint(v: View, text: String, above: Boolean) {
        hintFor = v
        hint.animate().cancel()
        hint.text = text
        hint.alpha = 0f
        hint.visibility = View.VISIBLE
        hint.post {
            if (hintFor !== v) return@post
            hint.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
            val w = hint.measuredWidth
            val h = hint.measuredHeight
            val loc = IntArray(2)
            v.getLocationInWindow(loc)
            // the page may still be sliding back: place the label where the button will rest
            if (isInside(v, page)) loc[1] += (pageTarget - page.translationY).toInt()
            val maxX = maxOf(dp(8f), rootView.width - w - dp(8f))
            val x = (loc[0] + v.width / 2 - w / 2).coerceIn(dp(8f), maxX)
            val y = if (above) loc[1] - h - dp(5f) else loc[1] + v.height + dp(5f)
            hint.translationX = x.toFloat()
            hint.translationY = y.toFloat()
            hint.animate().alpha(1f).setDuration(120).start()
        }
    }

    private fun hideHint(v: View) {
        if (hintFor === v) {
            hintFor = null
            hint.animate().cancel()
            hint.visibility = View.INVISIBLE
        }
    }

    private fun rebuildDynamic(focusFav: Int = 0) {
        // favourites: fixed-size tiles in a scrolling row
        favRow.removeAllViews()
        liveTiles.clear()
        val live = cfg.design == "live" && !kidsOn
        val tileW = (resources.displayMetrics.widthPixels - 2 * dp(48f) - 5 * dp(12f)) / 6
        // Live: taller tiles (about 4:3), so a recommendation's picture has room
        favRow.layoutParams = favRow.layoutParams.apply { height = if (live) tileW * 3 / 4 else dp(76f) }
        closeFolder(false)
        moving = null
        // apps and folders, in the favourites' order; an app no longer installed is left out
        val entries: List<View> = FavStore.get(this, cfg).mapNotNull { token ->
            if (Folders.isToken(token)) {
                val f = Folders.get(this, Folders.idOf(token)) ?: return@mapNotNull null
                FolderTile(this, f, Folders.apps(this, f)).apply {
                    setOnClickListener { openFolder(this) }
                }
            } else {
                val app = Apps.one(this, token) ?: return@mapNotNull null
                val tile: View = if (live) LiveTile(this, app).also { liveTiles.add(it) } else AppTile(this, app)
                tile.setOnClickListener { if (!Apps.launch(this, app.pkg)) toast("Can't open ${app.label}") }
                tile
            }.also { it.tag = token }
        }
        entries.forEachIndexed { i, tile ->
            tile.setOnLongClickListener { favMenu(tile); true }
            val lp = LinearLayout.LayoutParams(tileW, ViewGroup.LayoutParams.MATCH_PARENT)
            if (i > 0) lp.leftMargin = dp(12f)
            favRow.addView(tile, lp)
        }
        lastRows?.let { feedLive(it) }
        syncNames()
        if (entries.isEmpty()) {
            favRow.addView(pill("Add favorites", R.drawable.ic_plus, glow = true) {
                open(AllAppsActivity::class.java)
            }, LinearLayout.LayoutParams(-2, -2).apply { gravity = Gravity.CENTER_VERTICAL })
        }

        if (kidsOn) {
            bindKids()
            return
        }

        // the launcher's buttons: the bottom left and top right corners, as chosen in the settings
        topButtons.removeAllViews()
        (chipsRow.parent as? ViewGroup)?.removeView(chipsRow)
        gearButton = null
        bottom.removeAllViews()
        val icons = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; clipChildren = false }
        Games.refreshDaily(this)
        val slots = cfg.slots
        chipsCompact = cfg.statusCompact
        // the statuses are only read while their capsule is on the screen
        val hasChips = if (slots.placed(HomeSlots.STATUS)) fillChips() else {
            chipsRow.removeAllViews()
            chipViews.clear()
            weatherChipView = null
            false
        }
        fun button(id: String, top: Boolean): View? = when (id) {
            HomeSlots.APPS -> iconButton(R.drawable.ic_grid, "All apps", !top) { open(AllAppsActivity::class.java) }
            // the film and series library, once it has somewhere to look
            HomeSlots.LIBRARY -> if (MediaLib.sources(this).isEmpty()) null
                else iconButton(R.drawable.ic_clapper, "Library", !top) { open(MediaActivity::class.java) }
            // DOS games, once the games folder has something in it
            HomeSlots.GAMES -> if (!Games.found(this)) null
                else iconButton(R.drawable.ic_gamepad, "Games", !top) { open(GamesActivity::class.java) }
            HomeSlots.CAMERAS -> if (!cfg.haEnabled || cfg.cameras.isEmpty()) null
                else iconButton(R.drawable.ic_camera, "Cameras", !top) { open(CamerasActivity::class.java) }
            // Music Assistant: hidden once the screen found that Home Assistant has none
            HomeSlots.MUSIC -> if (!cfg.haEnabled || !Prefs.of(this).getBoolean("ma_present", true)) null
                else iconButton(R.drawable.ic_music, "Music", !top) { open(MaActivity::class.java) }
            HomeSlots.DASHBOARD -> if (!cfg.haEnabled) null
                else iconButton(R.drawable.ic_dashboard, "Home Assistant dashboard", !top) { openDashboard() }
            HomeSlots.TODAY -> if (!cfg.haEnabled) null
                else iconButton(R.drawable.ic_today, "Today", !top) { open(TodayActivity::class.java) }
            // the quick settings (the launcher's settings are one row inside them)
            HomeSlots.QUICK -> iconButton(R.drawable.ic_gear, "Quick settings", !top) { QuickPanel.show(this) }.also { g ->
                gearButton = g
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
            v.setOnLongClickListener { slotMenu(id, v, real); true }
            if (cfg.buttonLabels && v !== chipsRow) named(v, HomeSlots.short(real)) else v
        }
        topButtons.gravity = if (cfg.buttonLabels) Gravity.TOP else Gravity.CENTER_VERTICAL
        for (id in slots.top) {
            val v = placed(id, true) ?: continue
            val lp = if (v is ImageView) LinearLayout.LayoutParams(dp(40f), dp(40f)) else LinearLayout.LayoutParams(-2, -2)
            if (topButtons.childCount > 0) lp.leftMargin = dp(if (v === chipsRow || topButtons.getChildAt(topButtons.childCount - 1) === chipsRow) 10f else 8f)
            topButtons.addView(v, lp)
        }
        for (id in slots.bottom) placed(id, false)?.let { addIcon(icons, it) }
        if (!slots.custom && !hasChips && cfg.haEnabled) button(HomeSlots.DASHBOARD, false)?.let { addIcon(icons, it) }
        markUpdate()
        bottom.addView(icons)

        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_HORIZONTAL
        }
        if (cfg.haEnabled) {
            cfg.scenes.take(6).forEachIndexed { i, sc ->
                val lp = LinearLayout.LayoutParams(-2, -2)
                if (i > 0) lp.leftMargin = dp(8f)
                val p = pill(sc.title, sceneIcon(sc), glow = true) { runScene(sc) }
                p.tag = "scene:$i"
                p.setOnLongClickListener { sceneMenu(i, p); true }
                actions.addView(p, lp)
            }
        }
        // nothing cut: a pill grows and glows like an app tile (the row seldom scrolls at all)
        actions.clipChildren = false
        val actionScroll = RowScroller(this)
        actionScroll.clipToPadding = false
        actionScroll.clipChildren = false
        actionScroll.isFocusable = false
        actionScroll.isFillViewport = true      // stretches the row, so its pills sit centred
        actionScroll.addView(actions)
        bottom.addView(actionScroll, LinearLayout.LayoutParams(0, -2, 1f).apply {
            leftMargin = dp(16f)
            rightMargin = dp(16f)
        })

        // the TV and the inputs: one "Inputs" pill with a list, so the row never runs out of room
        val inputs = Inputs.visible(this, cfg)
        val inputRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; clipChildren = false }
        val choices = ArrayList<Pair<String, () -> Unit>>()
        if (Inputs.hasTv(this)) choices.add("TV" to { if (!Inputs.openTv(this)) toast("TV is not available") })
        inputs.forEach { inp ->
            val text = if (inp.device != null) "${inp.name} · ${inp.device}" else inp.name
            choices.add(text to { if (!Inputs.open(this, inp.id)) toast("Can't switch to ${inp.name}") })
        }
        when (choices.size) {
            0 -> {}
            1 -> inputRow.addView(pill(choices[0].first, if (choices[0].first == "TV") R.drawable.ic_tv else R.drawable.ic_input, glow = true) { choices[0].second() })
            else -> inputRow.addView(pill("Inputs", R.drawable.ic_input, glow = true) {
                Popup.menu(this, "Inputs", choices.map { it.first }) { i -> choices[i].second() }
            })
        }
        bottom.addView(inputRow)

        favScroll.visibility = if (cfg.favoritesRow) View.VISIBLE else View.GONE
        placeClock()
        val digital = cfg.clockStyle != "analog"
        clock.visibility = if (digital) View.VISIBLE else View.GONE
        analog.visibility = if (digital) View.GONE else View.VISIBLE
        analog.set(ZonedDateTime.now())
        if (!cfg.haEnabled || npShown == null) npCard.visibility = View.GONE

        focusHome(focusFav)
        topButtons.post { fitTop() }
    }

    /** The cursor's place on the home screen: a favourite, or with the row hidden the first button at the bottom. */
    /** The button ("slot:id", "scene:i") the cursor goes to after the screen is rebuilt for a change made on it. */
    private var focusTag: String? = null

    /** The cursor's place before an app came to the front ([onPause]); used once, when the TV comes back. */
    private var returnTo: String? = null

    private fun focusHome(fav: Int = 0) {
        focusTag?.let { t ->
            focusTag = null
            rootView.findViewWithTag<View>(t)?.let { if (it.requestFocus()) return }
        }
        returnTo?.let { t -> rootView.findViewWithTag<View>(t)?.let { if (it.requestFocus()) return } }
        if (cfg.favoritesRow && favRow.childCount > 0) {
            val v = favRow.getChildAt(fav.coerceIn(0, favRow.childCount - 1))
            if (v.isFocusable && v.requestFocus()) return
        }
        fun first(v: View): View? {
            if (v.visibility != View.VISIBLE) return null
            if (v.isFocusable) return v
            if (v is ViewGroup) for (i in 0 until v.childCount) first(v.getChildAt(i))?.let { return it }
            return null
        }
        (first(bottom) ?: first(topButtons))?.requestFocus()
    }

    /** The statuses, together in one glass capsule, with thin lines between them. True when it has any. */
    private fun fillChips(): Boolean {
        chipsRow.removeAllViews()
        chipViews.clear()
        weatherChipView = null
        fun divider() {
            if (chipsRow.childCount == 0) return
            chipsRow.addView(View(this).apply { setBackgroundColor(Look.DIVIDER) }, LinearLayout.LayoutParams(dp(1f), dp(14f)).apply {
                leftMargin = dp(11f)
                rightMargin = dp(11f)
            })
        }
        if (cfg.haEnabled) {
            if (cfg.weatherChip && cfg.weather != null && !cfg.weatherByClock) {
                val w = chip(R.drawable.ic_cloud, "–")
                weatherChipView = w
                chipsRow.addView(w, LinearLayout.LayoutParams(-2, -2))
            }
            cfg.status.take(4).forEach { s ->
                divider()
                val v = chip(statusIcon(s), chipText(s))
                chipsRow.addView(v, LinearLayout.LayoutParams(-2, -2))
                chipViews.add(s to v)
            }
        }
        if (chipsRow.childCount > 0) {
            chipsRow.setPadding(dp(15f), 0, dp(15f), 0)
            chipsRow.minimumHeight = dp(40f)
            chipsRow.visibility = View.VISIBLE
            // OK on the status capsule opens Home Assistant's dashboard
            chipsRow.isFocusable = cfg.haEnabled
            chipsRow.isClickable = cfg.haEnabled
            chipsRow.contentDescription = "Home Assistant dashboard"
            Glow.on(chipsRow, dp(Look.R_TILE).toFloat())
            paintChips(chipsRow.isFocused)
            chipsRow.setOnFocusChangeListener { v, f ->
                paintChips(f)
                // only grows: its neighbours are the clock and the corner buttons, which stay put
                Look.grow(v, f, 1.05f)
            }
            chipsRow.setOnClickListener { openDashboard() }
        } else {
            chipsRow.visibility = View.GONE
        }
        return chipsRow.childCount > 0
    }

    // ---------- changing the home screen in place ----------

    /** A corner button ("slot:id") or quick action ("scene:i") being carried with ◀ ▶. */
    private var homeMoving: String? = null

    private fun carryHint(v: View) {
        homeMoving ?: return
        showHint(v, "◀ ▶  ·  OK", isInside(v, bottom))
    }

    private fun homeShift(m: String, by: Int) {
        if (m.startsWith("slot:")) {
            val id = m.removePrefix("slot:")
            val l = HomeSlots.shift(cfg.slots, id, by)
            if (l.bottom == cfg.slots.bottom && l.top == cfg.slots.top) return
            ConfigStore.edit(this) { l.write(it) }
            focusTag = m
            reload()
            focusTag = null
            rootView.findViewWithTag<View>(m)?.let { it.requestFocus(); it.post { carryHint(it) } }
        } else {
            val i = m.removePrefix("scene:").toIntOrNull() ?: return
            val j = i + by
            if (j < 0 || j >= minOf(6, cfg.scenes.size)) return
            ConfigStore.edit(this) { r -> ConfigStore.swap(ConfigStore.array(r, Schema.SCENES), i, j) }
            homeMoving = "scene:$j"
            focusTag = "scene:$j"
            reload()
            focusTag = null
            rootView.findViewWithTag<View>("scene:$j")?.let { it.requestFocus(); it.post { carryHint(it) } }
        }
    }

    /** The settings page that belongs to a corner button, if it has one. */
    private fun settingsOf(id: String): Pair<String?, String?>? = when (id) {
        HomeSlots.STATUS -> null to "status"
        HomeSlots.CAMERAS -> null to "cameras"
        HomeSlots.DASHBOARD -> null to "dashboard"
        HomeSlots.TODAY -> null to "today"
        HomeSlots.QUICK -> null to "qlights"
        HomeSlots.LIBRARY, HomeSlots.GAMES, HomeSlots.MUSIC -> "media" to null
        HomeSlots.APPS -> null to "favorites"
        else -> null
    }

    private fun openSettings(page: String?, sub: String?) {
        val i = Intent(this, SettingsActivity::class.java)
        page?.let { i.putExtra("page", it) }
        sub?.let { i.putExtra("sub", it) }
        startActivity(i)
    }

    private fun saveSlots(l: HomeSlots.Layout?, focus: String?) {
        if (l == null) {
            toast("That corner is full: move or remove a button first")
            return
        }
        ConfigStore.edit(this) { l.write(it) }
        focusTag = focus?.let { "slot:$it" }
        reload()
        focusTag = null
        focus?.let { rootView.findViewWithTag<View>("slot:$it")?.requestFocus() }
    }

    /** Hold OK on a corner button (or the status bar): what can be done with it, here. */
    private fun slotMenu(id: String, v: View, settingsId: String) {
        val l = cfg.slots
        val top = id in l.top
        val corner = if (top) l.top else l.bottom
        val acts = ArrayList<Pair<String, () -> Unit>>()
        if (corner.size > 1) acts.add("Move" to {
            homeMoving = "slot:$id"
            v.requestFocus()
            carryHint(v)
        })
        if (top && id !in HomeSlots.TOP_ONLY && l.bottom.size < HomeSlots.BOTTOM_MAX) acts.add("Move to the bottom left" to { saveSlots(HomeSlots.add(l, id, false), id) })
        if (!top && l.top.size < HomeSlots.TOP_MAX) acts.add("Move to the top right" to { saveSlots(HomeSlots.add(l, id, true), id) })
        if (id !in HomeSlots.ALWAYS) acts.add("Remove from the home screen" to { saveSlots(HomeSlots.remove(l, id), null) })
        val room = if (top) l.top.size < HomeSlots.TOP_MAX else l.bottom.size < HomeSlots.BOTTOM_MAX
        val rest = l.unplaced().filter { room && (top || it !in HomeSlots.TOP_ONLY) }
        if (rest.isNotEmpty()) acts.add("Add a button here" to {
            Popup.menu(this, Lang.tr("Add a button here"), rest.map { Lang.tr(HomeSlots.name(it)) }) { k -> saveSlots(HomeSlots.add(l, rest[k], top), rest[k]) }
        })
        settingsOf(settingsId)?.let { (page, sub) -> acts.add("Settings for this" to { openSettings(page, sub) }) }
        acts.add("Arrange the buttons" to { openSettings(null, "buttons") })
        Popup.menu(this, Lang.tr(HomeSlots.name(id)), acts.map { Lang.tr(it.first) }) { k -> acts[k].second() }
    }

    /** Hold OK on a quick action: move it, take it off, or the quick actions' settings. */
    private fun sceneMenu(i: Int, v: View) {
        val sc = cfg.scenes.getOrNull(i) ?: return
        val acts = ArrayList<Pair<String, () -> Unit>>()
        if (minOf(6, cfg.scenes.size) > 1) acts.add("Move" to {
            homeMoving = "scene:$i"
            v.requestFocus()
            carryHint(v)
        })
        acts.add("Remove from the home screen" to {
            ConfigStore.edit(this) { r -> ConfigStore.array(r, Schema.SCENES).remove(i) }
            reload()
        })
        acts.add("Settings for this" to { openSettings(null, "scenes") })
        Popup.menu(this, sc.title, acts.map { Lang.tr(it.first) }) { k -> acts[k].second() }
    }

    // ---------- the top corner, the clock, names ----------

    /** Statuses with icons and values only: chosen in the settings, or when the full ones do not fit. */
    private var chipsCompact = false
    private val chipStates = HashMap<String, org.json.JSONObject>()
    private var fitting = false

    private fun chipText(item: HaItem): String {
        val s = chipStates[item.entity]
        return when {
            s == null -> if (chipsCompact || item.label.isBlank()) "–" else "${item.label} –"
            chipsCompact -> Fmt.value(item.entity, s)
            else -> Fmt.chip(item, s)
        }
    }

    /**
     * Keeps the top right corner clear of the clock: when its statuses and buttons need more room
     * than there is beside the clock, the statuses show only icons and values, and if that is not
     * enough the last ones step aside (until the screen is built again).
     */
    private fun fitTop() {
        if (fitting || kidsOn || topRow.width == 0) return
        fitting = true
        try {
            timeRow.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
            val clockW = timeRow.measuredWidth
            val w = topRow.width
            val room = if (cfg.clockCenter) w / 2 - clockW / 2 - dp(20f) else w - clockW - dp(20f)
            fun need(): Int {
                topButtons.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
                return topButtons.measuredWidth
            }
            if (need() <= room) return
            if (!chipsCompact) {
                chipsCompact = true
                for ((item, v) in chipViews) v.text = chipText(item)
            }
            var k = chipsRow.childCount - 1
            while (k > 0 && need() > room) {
                val v = chipsRow.getChildAt(k)
                if (v is TextView && v.visibility == View.VISIBLE) {
                    v.visibility = View.GONE
                    chipsRow.getChildAt(k - 1)?.takeIf { it !is TextView }?.visibility = View.GONE
                }
                k--
            }
        } finally {
            fitting = false
        }
    }

    /** The clock on the left in the top row, or over it in the middle; the date and the weather beside it as chosen. */
    private fun placeClock() {
        (clockCol.parent as? ViewGroup)?.removeView(clockCol)
        if (cfg.clockCenter) {
            clockCol.gravity = Gravity.CENTER_HORIZONTAL
            topFrame.addView(clockCol, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL))
        } else {
            clockCol.gravity = Gravity.START
            topRow.addView(clockCol, 0)
        }
        date.visibility = if (cfg.clockDate) View.VISIBLE else View.GONE
        clockWeather.visibility = if (cfg.haEnabled && cfg.weatherChip && cfg.weatherByClock && cfg.weather != null) View.VISIBLE else View.GONE
        clock.text = ZonedDateTime.now().format(timeFmt)
    }

    /** A corner button with its name under it; the name brightens with the button. */
    private fun named(v: View, name: String): View {
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            clipChildren = false
        }
        col.addView(v, LinearLayout.LayoutParams(dp(40f), dp(40f)))
        val t = label(name, 10f, C.TEXT2).apply {
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            maxWidth = dp(84f)
            gravity = Gravity.CENTER
        }
        col.addView(t, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(5f) })
        val before = v.onFocusChangeListener
        v.setOnFocusChangeListener { a, f ->
            before?.onFocusChange(a, f)
            t.setTextColor(if (f) C.TEXT else C.TEXT2)
        }
        return col
    }

    /** The favourites' names, each under its tile (Settings › Home screen › Favorites row). */
    private fun syncNames() {
        favNames.removeAllViews()
        if (!cfg.appNames || !cfg.favoritesRow || favRow.childCount == 0 || favRow.getChildAt(0).tag !is String) {
            favNames.visibility = View.GONE
            return
        }
        favNames.visibility = View.VISIBLE
        for (k in 0 until favRow.childCount) {
            val t = favRow.getChildAt(k)
            val token = t.tag as? String ?: continue
            val name = if (Folders.isToken(token)) Folders.get(this, Folders.idOf(token))?.name ?: "" else Apps.one(this, token)?.label ?: ""
            favNames.addView(label(name, 11f, C.TEXT2).apply {
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                gravity = Gravity.CENTER
            }, LinearLayout.LayoutParams(t.layoutParams.width, -2).apply { if (k > 0) leftMargin = dp(12f) })
        }
    }

    /** The dashboard this TV shows: one of Home Assistant's own, drawn natively, or the built-in one. */
    private fun openDashboard() {
        if (Lovelace.chosen(this) != Lovelace.BUILT_IN) open(LovelaceActivity::class.java) else open(DashboardActivity::class.java)
    }

    /** The status capsule lit by the cursor: dark text and icons on the light fill. */
    private fun paintChips(f: Boolean) {
        val r = dp(Look.R_TILE).toFloat()
        chipsRow.background = if (f) Glow.lit(chipsRow, r) else Look.surface(this, r)
        val dark = f && !Glow.glows(chipsRow)
        for (i in 0 until chipsRow.childCount) {
            val c = chipsRow.getChildAt(i)
            if (c is TextView) {
                // glowing: the text a step brighter
                c.setTextColor(if (dark) C.DARK else if (f) C.TEXT else C.TEXT2)
                c.compoundDrawables.forEach { it?.setTint(if (dark) C.DARK else if (f) C.TEXT else C.TEXT2) }
            } else if (c !is ViewGroup) {
                c.setBackgroundColor(if (dark) 0x40141413 else Look.DIVIDER)
            }
        }
    }

    private fun statusIcon(item: HaItem): Int {
        val e = item.entity
        return when {
            item.icon == "cloud" || item.domain == "weather" || e.contains("outdoor") || e.contains("garden") || e.contains("outside") -> R.drawable.ic_cloud
            item.icon == "lock" || item.domain == "lock" || e.contains("door") || e.contains("gate") || e.contains("security") -> R.drawable.ic_lock
            item.icon == "bolt" || e.contains("power") || e.contains("energy") || e.contains("electric") -> R.drawable.ic_bolt
            item.icon == "music" || item.domain == "media_player" -> R.drawable.ic_music
            else -> R.drawable.ic_home
        }
    }

    private fun sceneIcon(item: HaItem): Int {
        val e = item.entity + " " + item.label.lowercase()
        return when {
            item.icon == "film" || e.contains("movie") || e.contains("cinema") -> R.drawable.ic_film
            item.icon == "music" || e.contains("music") || e.contains("hifi") -> R.drawable.ic_music
            item.icon == "lock" || e.contains("lock") || e.contains("security") -> R.drawable.ic_lock
            item.icon == "bulb" || item.domain == "light" || item.domain == "scene" -> R.drawable.ic_bulb
            else -> R.drawable.ic_bolt
        }
    }

    // ---------- lifecycle ----------

    private fun reload(focusFav: Int = 0) {
        cfg = Config.load(this)
        Profile.checkBoot(this, cfg)
        ha = cfg.client()
        backdrop.setDim(cfg.dim)
        val kids = Profile.kids(this, cfg)
        if (kids != kidsOn) {
            kidsOn = kids
            content.visibility = if (kids) View.GONE else View.VISIBLE
            kidsHome.visibility = if (kids) View.VISIBLE else View.GONE
            if (kids) collapse(false)
            // the grown-ups' rows and their mark stay off the kids screen (it has rows of its own);
            // they come back with the grown-ups' screen ([loadReco])
            if (kids) {
                recoBox.visibility = View.GONE
                moreHint.animate().cancel()
                moreHint.visibility = View.GONE
            }
            hint.visibility = View.INVISIBLE
        }
        val sig = kids.toString() + cfg.toString() + FavStore.get(this, cfg).joinToString() + Inputs.all(this).size +
            (Prefs.of(this).getString("folders", "") ?: "")
        if (sig != signature) {
            signature = sig
            rebuildDynamic(focusFav)
        }
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        LowRam.trim(level)
        // about to be stopped (or, on a low-tier TV, in the background and Android wants memory)
        if (!resumed && (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_COMPLETE ||
                (LowRam.releasesUnseen && level >= android.content.ComponentCallbacks2.TRIM_MEMORY_BACKGROUND))) releaseImages()
    }

    /** The language the screen was built in: a change in Settings builds it again. */
    private var builtHu = Lang.hu

    override fun onResume() {
        super.onResume()
        CrashLog.entered(this)
        if (builtHu != Lang.hu) {
            builtHu = Lang.hu
            recreate()
            return
        }
        resumed = true
        reload()
        ServiceKeeper.ensure(this, cfg)
        LocalAdb.askOnce(this) { resumed && !isFinishing }
        CrashLog.showIfAny(this)
        critters?.setCount(cfg.critters, cfg.christmas)
        critters?.paused = expanded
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
        returnTo?.let { t ->
            returnTo = null
            if (!kidsOn && picker.visibility != View.VISIBLE && (currentFocus?.tag as? String) != t) rootView.findViewWithTag<View>(t)?.requestFocus()
        }
        onMinute()
        askProfile()
        PopupService.sync(this)
        markUpdate()
        checkUpdates()
        loadReco()
        if (ha != null) {
            Bg.main.post(statusLoop)
            Bg.main.post(npLoop)
            // the music library's stories, fetched in the background once a day
            MusicInfo.prefetch(this, ha)
        }
    }

    override fun onStop() {
        super.onStop()
        // another screen in front: a low-tier TV makes room at once; the others keep everything
        if (LowRam.releasesUnseen) releaseImages()
    }

    override fun onPause() {
        super.onPause()
        // where the cursor was, to put it back there when the TV comes back from an app
        returnTo = (currentFocus?.tag as? String)?.takeIf { !kidsOn }
        // another app in front: a favourite being moved is put down where it is, a folder closes
        endMove()
        closeFolder(false)
        CrashLog.left(this)
        resumed = false
        critters?.paused = true
        try { unregisterReceiver(tick) } catch (e: Exception) { }
        Bg.main.removeCallbacks(statusLoop)
        Bg.main.removeCallbacks(npLoop)
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        // Home pressed on the home screen itself: back to the first favourite, as always
        if (resumed) returnTo = null
        collapse(false)
        if (intent?.getBooleanExtra("wake", false) == true) {
            signature = ""
            if (resumed) {
                reload()
                askProfile()
            }
            return
        }
        if (kidsOn) {
            // sent back here by the kids profile's guard: say why, kindly
            val blocked = intent?.getStringExtra("kids_blocked")
            val reason = intent?.getStringExtra("kids_reason").orEmpty()
            if (blocked != null && reason.isEmpty()) kidsHome.say(if (blocked.isBlank()) "That one is not for now 🙈" else "$blocked is not for now 🙈")
            if (reason.isNotEmpty()) updateKids(force = true)
            if (!kidsHome.asleep) kidsHome.firstTile()?.requestFocus()
            return
        }
        focusHome()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        // Launcher: Back does nothing on the home screen.
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode == KeyEvent.KEYCODE_MENU && !kidsOn) {
            currentFocus?.takeIf { it.parent === favRow && it.tag is String }?.let { favMenu(it); return true }
        }
        return super.onKeyDown(keyCode, event)
    }

    // ---------- clock, background, OLED care ----------

    private fun onMinute() {
        val now = ZonedDateTime.now()
        clock.text = now.format(timeFmt)
        analog.set(now)
        date.text = now.format(dateFmt)
        if (kidsOn) {
            kidsHome.clock.text = now.format(timeFmt)
            updateKids(force = false)
        }
        backdrop.show(cfg.background, Backgrounds.phase(this, cfg), true)
        // OLED: shift static content by a few pixels every minute (an LCD needs none of it)
        val shifts = arrayOf(0 to 0, 2 to 1, -1 to 2, -2 to -1, 1 to -2, 2 to -1, -1 to -1)
        shiftIndex = if (cfg.pixelShift) (shiftIndex + 1) % shifts.size else 0
        val (sx, sy) = shifts[shiftIndex]
        if (!cfg.pixelShift && content.translationX == 0f && content.translationY == 0f) return
        content.animate().translationX(dp(sx.toFloat()).toFloat()).translationY(dp(sy.toFloat()).toFloat()).setDuration(1500).start()
    }

    // ---------- Home Assistant ----------

    private fun refreshStatus() {
        val client = ha ?: return
        for ((item, view) in chipViews.toList()) {
            Bg.run({ client.state(item.entity) }) { s ->
                if (s != null && resumed) {
                    chipStates[item.entity] = s
                    view.text = chipText(item)
                    topButtons.post { fitTop() }
                }
            }
        }
        val entity = cfg.weather
        if (entity != null && cfg.weatherChip && cfg.weatherByClock && clockWeather.visibility == View.VISIBLE) {
            Bg.run({ client.state(entity) }) { s ->
                if (s == null || !resumed) return@run
                val t = s.optJSONObject("attributes")?.optDouble("temperature", Double.NaN) ?: Double.NaN
                clockWeatherTemp.text = if (t.isNaN()) "–" else Fmt.num(Math.round(t).toDouble(), "°")
                clockWeatherIcon.setImageResource(weatherIcon(s.optString("state")))
                clockWeather.contentDescription = Fmt.value(entity, s)
            }
        }
        val w = weatherChipView
        if (w != null && entity != null) {
            Bg.run({ client.state(entity) }) { s ->
                if (s == null || !resumed || weatherChipView !== w) return@run
                val t = s.optJSONObject("attributes")?.optDouble("temperature", Double.NaN) ?: Double.NaN
                w.text = if (t.isNaN()) "–" else Fmt.num(Math.round(t).toDouble(), "°")
                val d = getDrawable(weatherIcon(s.optString("state")))!!.mutate()
                d.setBounds(0, 0, dp(13f), dp(13f))
                d.setTint(C.TEXT2)
                w.setCompoundDrawables(d, null, null, null)
            }
        }
    }

    /** A small dot on the settings button while a newer version waits on GitHub. */
    private fun markUpdate() {
        val g = gearButton ?: return
        g.foreground = if (Updates.pending(this) != null) UpdateDot(dp(4f).toFloat(), dp(3f).toFloat()) else null
    }

    /** Looks for a newer version at most every six hours. */
    private fun checkUpdates() {
        if (Updates.checkedAgo(this) < 6 * 3600_000L) return
        Bg.slow({ Updates.latest() }) { r ->
            Updates.remember(this, r)
            markUpdate()
        }
    }

    /**
     * The player on the now-playing card: the one chosen in the settings (a Roon zone), or else
     * the Music Assistant player last used on this TV's Music screen.
     */
    private fun npEntity(): String? {
        if (kidsOn) return null
        cfg.nowPlaying?.let { return it }
        val p = Prefs.of(this)
        return if (p.getBoolean("ma_present", true)) p.getString("ma_player", null) else null
    }

    /** The player the card shows (the set one, or this TV's own Music Assistant player). */
    @Volatile private var npShown: String? = null
    /** This TV's own Music Assistant players: by its address in the entity id, or in its room. */
    @Volatile private var ownMa: List<String> = emptyList()
    @Volatile private var ownMaAt = 0L

    /** Background thread. */
    private fun findOwnMa(client: HaClient): List<String> {
        val ip = Apps.localIp()?.replace('.', '_') ?: ""
        val adb = cfg.adbEntity ?: ""
        val t = "{% set ma = integration_entities('music_assistant') | select('match', 'media_player') | list %}" +
            "{% set a = area_id('$adb') if '$adb' else none %}" +
            "{% set byIp = (ma | select('search', '$ip') | list) if '$ip' else [] %}" +
            "{% set byRoom = (ma | select('in', area_entities(a)) | list) if a else [] %}" +
            "{{ (byIp + byRoom) | unique | list | tojson }}"
        return try {
            val arr = org.json.JSONArray(client.template(t).trim())
            (0 until arr.length()).map { arr.getString(it) }
        } catch (e: Exception) { emptyList() }
    }

    private fun refreshNowPlaying() {
        val client = ha ?: return
        if (kidsOn || !cfg.haEnabled) return
        val base = npEntity()
        Bg.run({
            val now = System.currentTimeMillis()
            if (now - ownMaAt > 600_000L) { ownMa = findOwnMa(client); ownMaAt = now }
            // music played on this TV shows too, whichever player the card is set to
            val wanted = (listOfNotNull(base) + ownMa).distinct()
            var failed = 0
            val states = wanted.mapNotNull { e -> try { e to client.state(e) } catch (x: Exception) { failed++; null } }
            // Home Assistant not answering at all: no answer (the card stays as it is), not "nothing plays"
            if (wanted.isNotEmpty() && failed == wanted.size) throw java.io.IOException("no answer")
            // in a list of one: an empty answer (nothing to show) is told apart from no answer (Home Assistant away)
            listOf(states.firstOrNull { it.second.optString("state") == "playing" }
                ?: states.firstOrNull { it.second.optString("state") == "paused" && it.first == base }
                ?: states.firstOrNull { it.first == base })
        }) { answer ->
            if (answer == null || !resumed) return@run
            val picked = answer[0]
            if (picked == null) {
                // nothing to follow any more (this TV's player stopped and none is set): no card
                npShown = null
                if (npCard.hasFocus()) focusHome()
                npCard.visibility = View.GONE
                return@run
            }
            npShown = picked.first
            val s = picked.second
            val state = s.optString("state")
            val a = s.optJSONObject("attributes")
            val active = (state == "playing" || state == "paused") && a != null
            if (!active) {
                // nothing playing: no card. The Music panel is then reached from Settings › Home screen.
                if (npCard.hasFocus()) focusHome()
                npCard.visibility = View.GONE
                return@run
            }
            npCard.visibility = View.VISIBLE
            npLabel.text = if (cfg.nowPlaying != null && npShown == cfg.nowPlaying) cfg.nowPlayingLabel
                else "Now playing · " + s.optJSONObject("attributes")?.optString("friendly_name", "").orEmpty().trim()
            npTitle.text = a!!.optString("media_title", "")
            val artist = a.optString("media_artist", "")
            val album = a.optString("media_album_name", "")
            npArtist.text = listOf(artist, album).filter { it.isNotBlank() }.joinToString(" — ")
            npButton.setImageResource(if (state == "playing") R.drawable.ic_pause else R.drawable.ic_play)
            val dur = a.optDouble("media_duration", 0.0)
            var pos = a.optDouble("media_position", 0.0)
            val upd = a.optString("media_position_updated_at", "")
            if (state == "playing" && upd.isNotBlank()) {
                try {
                    pos += (System.currentTimeMillis() - OffsetDateTime.parse(upd).toInstant().toEpochMilli()) / 1000.0
                } catch (e: Exception) { }
            }
            val frac = if (dur > 0) (pos / dur).coerceIn(0.0, 1.0) else 0.0
            npProgressTrack.post {
                npProgress.layoutParams = npProgress.layoutParams.apply { width = (npProgressTrack.width * frac).toInt() }
            }
            val pic = a.optString("entity_picture", "")
            if (pic.isNotBlank() && pic != npPicture) {
                npPicture = pic
                // a cover of a few thousand pixels for a 48 dp square: made small as it is read
                val size = dp(96f)
                Bg.run({ client.bitmap(pic, size) }) { b ->
                    if (npPicture != pic) return@run          // a newer song's cover is on its way
                    if (b != null) npCover.setImageBitmap(b) else npPicture = null   // tried again next time
                }
            } else if (pic.isBlank()) {
                npPicture = null
                npCover.setImageResource(R.drawable.ic_disc)
                npCover.setPadding(dp(12f), dp(12f), dp(12f), dp(12f))
            }
            if (pic.isNotBlank()) npCover.setPadding(0, 0, 0, 0)
        }
    }

    private fun togglePlay() {
        val client = ha ?: return
        val entity = npShown ?: npEntity() ?: return
        Bg.run({ client.call("media_player", "media_play_pause", entity) }) {
            Bg.main.postDelayed({ refreshNowPlaying() }, 600)
        }
    }

    private fun runScene(s: HaItem) {
        val client = ha ?: return
        Bg.run({ Actions.fire(client, s); true }) { ok ->
            toast(if (ok == true) "${s.title} ✓" else "Couldn't run ${s.title}")
        }
    }

    // ---------- the kids profile ----------

    private fun bindKids() {
        val apps = cfg.kids.apps.mapNotNull { Apps.one(this, it) }
        kidsHome.bind(cfg, apps) { app ->
            if (!Apps.launch(this, app.pkg)) kidsHome.say("${app.label} does not open 🙈")
        }
        kidsHome.reco.onHold = null
        kidsHome.firstTile()?.requestFocus() ?: kidsHome.avatar.requestFocus()
        updateKids(force = true)
    }

    /** Time left and the sleep screen; Home Assistant's helpers are read at most once a minute. */
    private fun updateKids(force: Boolean) {
        val c = cfg
        val app = applicationContext
        Bg.run({
            KidsTime.refresh(c, force)
            KidsTime.status(app, c)
        }) { st ->
            if (st == null || !kidsOn) return@run
            kidsHome.showStatus(st)
            sleepTvLater(st)
        }
    }

    /**
     * Ten minutes after the sleep screen came up for bedtime or the end of the day's time, the TV
     * goes to sleep too (once a day, through Home Assistant's ADB connection).
     */
    private fun sleepTvLater(st: KidsTime.Status) {
        val r = st.blocked
        if (r != KidsTime.Reason.BEDTIME && r != KidsTime.Reason.USED_UP) {
            kidsAsleepSince = 0L
            return
        }
        val now = System.currentTimeMillis()
        if (kidsAsleepSince == 0L) kidsAsleepSince = now
        val today = java.time.LocalDate.now().toString() + r.name
        if (now - kidsAsleepSince >= 10 * 60_000L && kidsSentToSleep != today && cfg.haEnabled) {
            kidsSentToSleep = today
            Adb.run(this, cfg, "input keyevent KEYCODE_SLEEP") { }
        }
    }

    /** The avatar on the kids screen: back to the grown-ups' profile, with the PIN. */
    private fun leaveKids() {
        withPin({ kidsHome.say("That's not the PIN 🔒") }) { Profile.set(this, false) }
    }

    /**
     * Asks for the PIN (Home Assistant's newest one, read first) and runs [ok] when it is right.
     * Without a PIN [ok] runs straight away.
     */
    /** The sleep screen's "More time": a grown-up's PIN, then how much. Only on this TV. */
    private fun moreKidsTime() {
        withPin({ kidsHome.say("That's not the PIN") }, Lang.tr("More time")) {
            val minutes = listOf(15, 30, 60)
            Popup.menu(this, Lang.tr("More time"), listOf("+15 min", "+30 min", "+1 h")) { i ->
                KidsTime.grant(this, minutes[i])
                updateKids(force = false)
                kidsHome.say("🎁 +" + (if (minutes[i] == 60) "1 h" else "${minutes[i]} min"))
            }
        }
    }

    private fun withPin(wrong: () -> Unit, ok: () -> Unit) = withPin(wrong, null, ok)

    private fun withPin(wrong: () -> Unit, title: String?, ok: () -> Unit) {
        // one PIN question at a time; one left open by a failure does not block the next for long
        val now = android.os.SystemClock.uptimeMillis()
        if (pinAsked && now - pinAskedAt < 20_000L) return
        // too many wrong tries: a while before the next one (a 4-digit PIN is not to be guessed)
        val wait = PinGuard.waitSeconds(this)
        if (wait > 0) {
            val text = Lang.tr("Too many wrong tries: try again in") + " " + (if (wait >= 60) "${(wait + 59) / 60} min" else "$wait s")
            if (kidsOn) kidsHome.say(text) else picker.say(text)
            return
        }
        pinAsked = true
        pinAskedAt = now
        val c = cfg
        val app = applicationContext
        val kept = try { KidsTime.pin(this, c) } catch (e: Exception) { CrashLog.note(e); "" }
        val head = title ?: "${c.kids.mainName}'s profile"
        // The PIN Home Assistant has now: asked in the background while the PIN is typed (a slow
        // Home Assistant must not keep the question from coming up).
        fun fresh(then: (String?) -> Unit) = Bg.run({ KidsTime.refresh(c, true); KidsTime.pin(app, c) }) { p -> then(p) }
        fun ask(pin: String) {
            try {
                var latest: String? = null
                fresh { p -> latest = p?.takeIf { it.isNotBlank() } }
                PinPad.ask(this, head, "Enter the PIN", closed = { pinAsked = false }) { entered ->
                    fun right() { PinGuard.right(this); ok() }
                    fun bad() { PinGuard.wrong(this); wrong() }
                    when {
                        // the PIN kept on this TV counts until Home Assistant's newest is in
                        entered == latest || (latest == null && entered == pin) -> right()
                        // changed in Home Assistant this moment: asked once more before it counts as wrong
                        else -> fresh { p -> if (p != null && p.isNotBlank() && entered == p) right() else bad() }
                    }
                }
            } catch (e: Exception) {
                // the question could not come up: nothing is left waiting for it
                pinAsked = false
                CrashLog.note(e)
            }
        }
        if (kept.isNotBlank()) {
            ask(kept)
            return
        }
        // no PIN kept on this TV yet: Home Assistant may have one, so it is asked first
        fresh { p ->
            val pin = p ?: ""
            if (pin.isBlank() || isFinishing) {
                pinAsked = false
                if (pin.isBlank() && !isFinishing) ok()
                return@fresh
            }
            ask(pin)
        }
    }

    private var pinAsked = false
    private var pinAskedAt = 0L

    /** Shows "Who's watching?" when the TV has just woken up or started. */
    private fun askProfile() {
        if (!Profile.askPending(this, cfg)) {
            if (picker.visibility == View.VISIBLE && !cfg.kids.on) picker.visibility = View.GONE
            return
        }
        if (picker.visibility == View.VISIBLE) return
        critters?.paused = true
        picker.show(cfg.kids, kidsOn)
    }

    private fun pick(kids: Boolean) {
        fun done() {
            Profile.clearAsk(this)
            picker.hide()
            critters?.paused = expanded
            if (kids != kidsOn) Profile.set(this, kids)
        }
        if (kids) done() else withPin({ picker.say("That's not the PIN") }) { done() }
    }

    /** What the allowed apps recommend, at most two rows. */
    private fun loadKidsReco() {
        if (!cfg.recommendations || !Reco.allowed(this) || recoLoading) {
            if (!cfg.recommendations) kidsHome.reco.visibility = View.GONE
            return
        }
        recoLoading = true
        val app = applicationContext
        val allowed = cfg.kids.apps.toSet()
        val hidden = cfg.recoHidden
        Bg.run({
            Reco.load(app, cfg.kids.apps, hidden, true, emptyList()).mapNotNull { row ->
                when {
                    row.pkg.isEmpty() -> row.copy(programs = row.programs.filter { it.pkg in allowed }).takeIf { it.programs.isNotEmpty() }
                    row.pkg in allowed -> row
                    else -> null
                }
            }.take(2)
        }) { rows ->
            recoLoading = false
            if (!kidsOn) return@run
            kidsHome.reco.visibility = if (rows.isNullOrEmpty()) View.GONE else View.VISIBLE
            if (!rows.isNullOrEmpty()) kidsHome.reco.show(rows) { pkg -> AppColors.known(pkg) ?: Apps.one(this, pkg)?.let { AppColors.of(it) } ?: 0xFFE9E7E2.toInt() }
        }
    }

    // ---------- favourites ----------

    private fun favMenu(tile: View) {
        val token = tile.tag as? String ?: return
        val folder = (tile as? FolderTile)?.folder
        val title = folder?.name ?: Apps.one(this, token)?.label ?: token
        val items = if (folder != null) listOf("Move", "Rename", "Remove from favorites")
            else listOf("Move", "Remove from favorites")
        Popup.menu(this, title, items) { which ->
            when (items[which]) {
                "Open" -> tile.performClick()
                "Move" -> startMove(tile)
                "Rename" -> Popup.text(this, "Rename", folder!!.name, "Name of the folder") { name ->
                    Folders.rename(this, folder.id, name)
                    signature = ""
                    reload(favRow.indexOfChild(tile).coerceAtLeast(0))
                }
                "Remove from favorites" -> {
                    val favs = FavStore.get(this, cfg)
                    val at = favRow.indexOfChild(tile)
                    favs.remove(token)
                    FavStore.set(this, favs)
                    signature = ""
                    reload((at - 1).coerceAtLeast(0))
                }
            }
        }
    }

    // ---------- moving a favourite (as on Google TV home) ----------

    private val moveArrows by lazy { MoveArrows(dp(10f).toFloat()) }

    private fun startMove(tile: View) {
        if (favRow.childCount < 2) return
        moving = tile
        tile.requestFocus()
        tile.foreground = moveArrows
        tile.animate().translationY(-dp(6f).toFloat()).setDuration(150).start()
        toast("◀ ▶ to move, OK when done")
    }

    /** One step to the left or the right: the neighbour slides over to the other side. */
    private fun shift(dir: Int) {
        val tile = moving ?: return
        val i = favRow.indexOfChild(tile)
        val j = i + dir
        if (i < 0 || j < 0 || j >= favRow.childCount) return
        val other = favRow.getChildAt(j)
        if (other.tag !is String) return
        // the tile that has the focus stays where it is in the hierarchy; the neighbour moves
        favRow.removeViewAt(j)
        favRow.addView(other, i)
        for (k in 0 until favRow.childCount) {
            val lp = favRow.getChildAt(k).layoutParams as LinearLayout.LayoutParams
            lp.leftMargin = if (k == 0) 0 else dp(12f)
        }
        favRow.requestLayout()
        syncNames()
        val step = (tile.width + dp(12f)).toFloat()
        if (Motion.level != Motion.OFF) {
            other.translationX = dir * step
            other.animate().translationX(0f).setDuration(180).setInterpolator(android.view.animation.DecelerateInterpolator(2f)).start()
            tile.translationX = -dir * step
            tile.animate().translationX(0f).setDuration(180).setInterpolator(android.view.animation.DecelerateInterpolator(2f)).start()
        }
        tile.post { tile.requestRectangleOnScreen(android.graphics.Rect(0, 0, tile.width, tile.height)) }
    }

    /** OK or Back: the favourite is put down and the new order kept. */
    private fun endMove() {
        val tile = moving ?: return
        moving = null
        tile.foreground = null
        tile.animate().translationY(0f).setDuration(150).start()
        val shown = (0 until favRow.childCount).mapNotNull { favRow.getChildAt(it).tag as? String }
        // what is not on the row (an app not installed now) keeps its place at the end
        val rest = FavStore.get(this, cfg).filter { it !in shown }
        FavStore.set(this, shown + rest)
    }

    // ---------- a folder on the favourites row ----------

    private fun openFolder(tile: FolderTile) {
        if (folderOpen === tile) { closeFolder(true); return }
        val f = Folders.get(this, tile.folder.id) ?: return
        val apps = Folders.apps(this, f)
        folderRow.removeAllViews()
        folderTitle.text = f.name
        val tileW = favRow.getChildAt(0)?.width?.takeIf { it > 0 } ?: dp(140f)
        apps.forEachIndexed { i, app ->
            val t = AppTile(this, app)
            t.setOnClickListener { if (!Apps.launch(this, app.pkg)) toast("Can't open ${app.label}") }
            t.setOnLongClickListener {
                Popup.menu(this, app.label, listOf("Open", "Take out of the folder")) { which ->
                    if (which == 0) Apps.launch(this, app.pkg) else {
                        Folders.remove(this, app.pkg)
                        signature = ""
                        reload(favRow.indexOfChild(tile).coerceAtLeast(0))
                    }
                }
                true
            }
            folderRow.addView(t, LinearLayout.LayoutParams(tileW, dp(76f)).apply { if (i > 0) leftMargin = dp(12f) })
        }
        if (apps.isEmpty()) {
            folderRow.addView(label("Empty folder: add apps on the All apps screen (Hold OK on an app)", 11f, C.TEXT2),
                LinearLayout.LayoutParams(-2, -2).apply { gravity = Gravity.CENTER_VERTICAL })
        }
        folderOpen = tile
        folderBox.visibility = View.VISIBLE
        folderBox.post { placeCallout() }
        if (Motion.level != Motion.OFF) {
            folderBox.alpha = 0f
            folderBox.translationY = dp(12f).toFloat()
            folderBox.animate().alpha(1f).translationY(0f).setDuration(200)
                .setInterpolator(android.view.animation.DecelerateInterpolator(2f)).start()
        }
        folderRow.getChildAt(0)?.takeIf { it.isFocusable }?.requestFocus()
    }

    private val folderCallout by lazy { FolderCallout(0f, dp(9f).toFloat(), dp(5f).toFloat()) }

    /** A band across the whole screen, its point over the folder's tile. */
    private fun placeCallout() {
        val tile = folderOpen ?: return
        val c = folderCallout
        c.left = 0f
        c.right = folderBox.width.toFloat()
        val at = IntArray(2)
        val box = IntArray(2)
        tile.getLocationInWindow(at)
        folderBox.getLocationInWindow(box)
        c.tipX = (at[0] - box[0]) + tile.width / 2f
        folderBox.invalidate()
    }

    /** The folder's row goes; with [refocus] the folder's own tile gets the focus back. */
    private fun closeFolder(refocus: Boolean) {
        val tile = folderOpen ?: return
        folderOpen = null
        folderBox.animate().cancel()
        folderBox.visibility = View.GONE
        folderRow.removeAllViews()
        if (refocus && tile.parent === favRow) tile.requestFocus()
    }

    private fun toast(msg: String) = Toast.makeText(this, Lang.tr(msg), Toast.LENGTH_SHORT).show()
}

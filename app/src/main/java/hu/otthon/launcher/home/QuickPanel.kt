package hu.otthon.launcher.home

import hu.otthon.launcher.ui.Edge
import android.accessibilityservice.AccessibilityService
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import java.util.Date
import org.json.JSONArray
import org.json.JSONObject
import hu.otthon.launcher.tv.Adb
import hu.otthon.launcher.apps.Apps
import hu.otthon.launcher.base.Bg
import hu.otthon.launcher.ui.C
import hu.otthon.launcher.CamerasActivity
import hu.otthon.launcher.ui.ColScroller
import hu.otthon.launcher.base.Config
import hu.otthon.launcher.base.ConfigStore
import hu.otthon.launcher.ui.FocusGlide
import hu.otthon.launcher.ha.HaApi
import hu.otthon.launcher.HomeActivity
import hu.otthon.launcher.ha.Inbox
import hu.otthon.launcher.tv.Inputs
import hu.otthon.launcher.kids.KidsLook
import hu.otthon.launcher.kids.MagnusPeople
import hu.otthon.launcher.scenery.LandscapeView
import hu.otthon.launcher.core.Lang
import hu.otthon.launcher.ui.Look
import hu.otthon.launcher.ui.OpenButton
import hu.otthon.launcher.base.LowRam
import hu.otthon.launcher.base.Motion
import hu.otthon.launcher.PopupService
import hu.otthon.launcher.kids.Profile
import hu.otthon.launcher.R
import hu.otthon.launcher.ui.RowView
import hu.otthon.launcher.ui.Glass
import hu.otthon.launcher.ui.GlassDrawable
import hu.otthon.launcher.ui.Skin
import hu.otthon.launcher.tv.RunningApps
import hu.otthon.launcher.core.RoomLights
import hu.otthon.launcher.core.Schema
import hu.otthon.launcher.SettingsActivity
import hu.otthon.launcher.tv.SettingsKey
import hu.otthon.launcher.tv.SleepTimer
import hu.otthon.launcher.ui.dp
import hu.otthon.launcher.ui.label
import hu.otthon.launcher.ui.rounded

/**
 * Quick settings, in the manner of Google TV's panel: it slides in from the right over whatever
 * is on screen (a film keeps playing under it), with the time and the power button, the TV's own
 * things as round buttons, the room's lamps as sliders, a camera and the notifications. The remote's gear button opens and
 * closes it; Back closes it; it closes itself after half a minute without a key.
 *
 * From the button service it is an accessibility overlay (no extra permission needed); from the
 * launcher it is an overlay over other apps, or a panel of the home screen's own window.
 */
object QuickPanel {
    private val main = Handler(Looper.getMainLooper())
    /** How many of the last day's notifications show in the panel itself; the rest on their own page. */
    private const val INLINE = 4
    /** The row of all the room's lamps, beside the lamps' own names. */
    private const val ALL = ""
    /** Room beside the panel for its shadow. */
    private const val SHADE = 24f
    private var root: View? = null
    private var wm: WindowManager? = null
    private var shownAt = 0L

    val showing get() = root != null

    /** Opens the panel, or closes it when it is already open (the gear button toggles it). */
    fun toggle(ctx: Context) {
        if (root != null) hide() else show(ctx)
    }

    fun show(ctx: Context) {
        if (root != null) return
        // a camera pop-up goes first on a 2 GB TV: both at once are too much for its graphics memory
        if (LowRam.on) try { PopupService.closePopup?.invoke() } catch (e: Exception) { }
        try {
            build(ctx)
            LandscapeView.hold(true)
        } catch (e: Exception) {
            android.util.Log.w("OtthonQuick", "quick settings failed", e)
            root = null
            Apps.openSystemSettings(ctx)
        }
    }

    private fun build(ctx: Context) {
        val cfg = Config.load(ctx)
        val type = when {
            ctx is AccessibilityService && Build.VERSION.SDK_INT >= 22 -> WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
            PopupService.allowed(ctx) && Build.VERSION.SDK_INT >= 26 -> WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            ctx is Activity -> WindowManager.LayoutParams.TYPE_APPLICATION
            else -> {
                // nowhere to draw: the TV's own settings instead
                Apps.openSystemSettings(ctx)
                return
            }
        }
        val manager = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        Skin.follow(ctx, cfg)
        // what shows through is only known while the home screen is in front; over a film or
        // another app the panel is solid
        val home = HomeActivity.front?.get()?.takeIf { LowRam.tier > LowRam.LOW }
        QuickLook.glass = home != null
        val view = Panel(ctx, cfg)
        home?.let { Glass.behind(view.glass, it, it.backdrop, it.backdrop.shown) }
        val lp = WindowManager.LayoutParams(
            ctx.dp(QuickLook.WIDTH + Edge.SIDE + SHADE), WindowManager.LayoutParams.MATCH_PARENT, type,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_DIM_BEHIND,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.END or Gravity.TOP
            dimAmount = 0.4f
        }
        try {
            manager.addView(view, lp)
        } catch (e: Exception) {
            android.util.Log.w("OtthonQuick", "no window for quick settings (type $type)", e)
            Apps.openSystemSettings(ctx)
            return
        }
        android.util.Log.i("OtthonQuick", "shown (type $type)")
        root = view
        wm = manager
        // in an activity's own window (no overlay allowed): closed with that activity, or its window
        // and the activity itself would be kept by this object
        if (ctx is Activity && type == WindowManager.LayoutParams.TYPE_APPLICATION) watch(ctx)
        shownAt = System.currentTimeMillis()
        view.enter()
        poke()
    }

    private var owner: java.lang.ref.WeakReference<Activity>? = null
    private var watching = false

    private fun watch(act: Activity) {
        owner = java.lang.ref.WeakReference(act)
        if (watching) return
        watching = true
        act.application.registerActivityLifecycleCallbacks(object : android.app.Application.ActivityLifecycleCallbacks {
            override fun onActivityDestroyed(a: Activity) { if (owner?.get() === a) hide() }
            override fun onActivityCreated(a: Activity, b: android.os.Bundle?) {}
            override fun onActivityStarted(a: Activity) {}
            override fun onActivityResumed(a: Activity) {}
            override fun onActivityPaused(a: Activity) {}
            override fun onActivityStopped(a: Activity) {}
            override fun onActivitySaveInstanceState(a: Activity, b: android.os.Bundle) {}
        })
    }

    fun hide() {
        owner = null
        val v = root ?: return
        root = null
        LandscapeView.hold(false)
        main.removeCallbacks(timeout)
        val m = wm
        wm = null
        val d = v.resources.displayMetrics.density
        v.animate().translationX(40 * d).alpha(0f).setDuration(160).withEndAction {
            try { m?.removeView(v) } catch (e: Exception) { }
        }.start()
    }

    /** Another app came to the front (Home, an app the panel opened): the panel goes. */
    fun onAppChanged(pkg: String?, ownPkg: String) {
        if (root == null || pkg == null || pkg == ownPkg) return
        // the system's own windows (volume bar, toasts, TV overlays) come and go: only an app counts
        if (pkg == "android" || pkg.contains("systemui") || pkg.startsWith("com.tcl.") || pkg.startsWith("com.mediatek.")) return
        if (System.currentTimeMillis() - shownAt < 1500) return
        android.util.Log.i("OtthonQuick", "closed: $pkg came to the front")
        hide()
    }

    private val timeout = Runnable { hide() }

    private fun poke() {
        main.removeCallbacks(timeout)
        main.postDelayed(timeout, 30_000L)
    }

    /** Starts [intents] in order until one opens; closes the panel when one did. */
    private fun open(ctx: Context, vararg intents: Intent): Boolean {
        for (i in intents) {
            try {
                ctx.startActivity(Intent(i).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                hide()
                return true
            } catch (e: Exception) { }
        }
        return false
    }

    private fun cls(pkg: String, name: String) = Intent().setClassName(pkg, name)

    // ---------- the panel ----------

    /** The room's lamps as they were last seen: shown at once, until Home Assistant answers. */
    private var lastLights: RoomLights? = null

    /** The panel. Its lists (inputs, running apps, power…) open in its place, made of the settings' rows. */
    private class Panel(private val ctx: Context, private val cfg: Config) : FrameLayout(ctx) {
        private val content = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val glass = GlassDrawable(content, ctx.dp(18f).toFloat())
        private val list = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        private var inSub = false
        private var popupsOn = cfg.popups
        private val ha: HaApi? = cfg.client()
        private val power = OpenButton(ctx, R.drawable.ic_power, "Power").apply { setOnClickListener { showPower() } }
        /** Which of the round buttons opened the list that is shown: the cursor goes back to it. */
        private var openedBy = 0
        // above init, which already fills the panel
        private var lightsBox: LinearLayout? = null
        private val sliders = LinkedHashMap<String, LampSlider>()
        private var inboxBox: LinearLayout? = null
        private var inboxTitle: TextView? = null
        private var inboxAll = false

        init {
            isFocusable = false
            content.background = glass
            if (LowRam.tier == LowRam.HIGH) content.elevation = ctx.dp(18f).toFloat()
            val pad = ctx.dp(QuickLook.PAD)
            content.setPadding(pad, pad, pad, pad)
            clipChildren = false
            addView(content, LayoutParams(ctx.dp(QuickLook.WIDTH), -2, Gravity.END or Gravity.TOP).apply {
                topMargin = ctx.dp(Edge.TOP)
                bottomMargin = ctx.dp(Edge.TOP)
                rightMargin = ctx.dp(Edge.SIDE)
            })
            FocusGlide.install(content)

            val head = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            head.addView(ctx.label(Lang.sdf("HH:mm").format(Date()), 32f, C.TEXT).apply {
                typeface = android.graphics.Typeface.create("sans-serif-light", android.graphics.Typeface.NORMAL)
                includeFontPadding = false
            })
            head.addView(ctx.label(java.time.ZonedDateTime.now().format(Lang.dtf("EEEE, MMMM d")), 12f, C.TEXT2).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END },
                LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = ctx.dp(10f) })
            val round = ctx.dp(Edge.HEAD)
            head.addView(power, LinearLayout.LayoutParams(-2, round))
            val people = MagnusPeople.grown(ctx, cfg.kids)
            if (people.size > 1) head.addView(personBubble(), LinearLayout.LayoutParams(round, round).apply { leftMargin = ctx.dp(8f) })
            if (cfg.kids.on) head.addView(kidsBubble(), LinearLayout.LayoutParams(round, round).apply { leftMargin = ctx.dp(8f) })
            content.addView(head, LinearLayout.LayoutParams(-1, round).apply { bottomMargin = ctx.dp(11f) })
            // the list scrolls when it is taller than the screen (the notifications are at its bottom)
            val scroller = ColScroller(ctx)
            scroller.addView(list, LayoutParams(-1, -2))
            content.addView(scroller, LinearLayout.LayoutParams(-1, -2))
            showMain()
        }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            Inbox.onChange = { inboxChanged() }
        }

        override fun onDetachedFromWindow() {
            super.onDetachedFromWindow()
            if (Inbox.onChange != null) Inbox.onChange = null
        }

        /** The kids' picture in a bubble: one press, and the TV is theirs. Easy to spot for a child. */
        private fun kidsBubble(): View = ImageView(ctx).apply {
            setImageDrawable(KidsLook.kidAvatar(ctx, cfg.kids))
            isFocusable = true
            isClickable = true
            contentDescription = "${cfg.kids.name}'s profile"
            setPadding(ctx.dp(3f), ctx.dp(3f), ctx.dp(3f), ctx.dp(3f))
            FocusGlide.shape(this, -1f)
            FocusGlide.glow(this, KidsLook.CANDY[0], frame = false)
            setOnFocusChangeListener { v, f -> Look.grow(v, f, 1.1f) }
            setOnClickListener {
                Profile.set(ctx, true)
                open(ctx, Intent(ctx, HomeActivity::class.java))
            }
        }

        /** Who is in front of the TV, of the profiles of the Magnus server: opens the picker. */
        private fun personBubble(): View = ImageView(ctx).apply {
            val who = MagnusPeople.current(ctx, cfg.kids)
            setImageDrawable(MagnusPeople.avatar(ctx, who, cfg.kids))
            isFocusable = true
            isClickable = true
            contentDescription = "${MagnusPeople.name(who, cfg.kids)}'s profile"
            setPadding(ctx.dp(3f), ctx.dp(3f), ctx.dp(3f), ctx.dp(3f))
            FocusGlide.shape(this, -1f)
            setOnFocusChangeListener { v, f -> Look.grow(v, f, 1.1f) }
            setOnClickListener { open(ctx, Intent(ctx, HomeActivity::class.java).putExtra(HomeActivity.SWITCH, true)) }
        }

        fun enter() {
            val d = resources.displayMetrics.density
            if (Motion.level != Motion.OFF) {
                content.translationX = 40 * d
                content.alpha = 0f
                content.animate().translationX(0f).alpha(1f).setDuration(220).setInterpolator(DecelerateInterpolator(2f)).start()
            }
            post { firstInList()?.requestFocus() }
        }

        private fun firstInList(): View? {
            fun find(v: View): View? {
                if (v.isFocusable && v.visibility == View.VISIBLE) return v
                if (v is android.view.ViewGroup) for (i in 0 until v.childCount) find(v.getChildAt(i))?.let { return it }
                return null
            }
            return find(list)
        }

        override fun dispatchKeyEvent(event: KeyEvent): Boolean {
            poke()
            if (event.keyCode == KeyEvent.KEYCODE_BACK) {
                if (event.action == KeyEvent.ACTION_UP) {
                    if (inSub) showMain() else hide()
                }
                return true
            }
            if (SettingsKey.isKey(event.keyCode)) {
                if (event.action == KeyEvent.ACTION_UP) hide()
                return true
            }
            return super.dispatchKeyEvent(event)
        }

        /** The title of a list that took the panel's place. */
        private fun section(title: String) {
            list.addView(ctx.label(title, 17f, C.TEXT, bold = true), LinearLayout.LayoutParams(-2, -2).apply {
                bottomMargin = ctx.dp(6f)
                leftMargin = ctx.dp(2f)
            })
        }

        private fun row(title: String, value: String? = null, onClick: (RowView) -> Unit): RowView {
            val r = RowView(ctx, title, value)
            r.setOnClickListener { onClick(r) }
            list.addView(r, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ctx.dp(4f) })
            return r
        }

        /** A heading in the panel itself. */
        private fun heading(title: String): TextView = ctx.label(title, 12f, C.TEXT2, bold = true)

        private fun below(gap: Float) = LinearLayout.LayoutParams(-1, -2).apply { topMargin = ctx.dp(gap) }

        private fun showMain() {
            inSub = false
            inboxAll = false
            list.removeAllViews()

            val buttons = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
            fun button(icon: Int, name: String, onClick: (OpenButton) -> Unit): OpenButton {
                val i = buttons.childCount
                val b = OpenButton(ctx, icon, name)
                b.setOnClickListener { openedBy = i; onClick(b) }
                buttons.addView(b, LinearLayout.LayoutParams(-2, ctx.dp(Edge.HEAD)).apply { if (i > 0) leftMargin = ctx.dp(QuickLook.GAP) })
                return b
            }
            val inputs = Inputs.visible(ctx, cfg)
            button(R.drawable.ic_input, "Inputs") { showInputs() }.state(if (inputs.isEmpty()) "TV" else "TV + ${inputs.size} HDMI")
            fun sleep(b: OpenButton, v: String) = b.state(v, if (v == "Off") null else QuickLook.ACTIVE)
            sleep(button(R.drawable.ic_moon, "Sleep timer") { b -> sleep(b, SleepTimer.next(ctx)) }, SleepTimer.describe(ctx))
            button(R.drawable.ic_wifi, "Network") {
                open(ctx, Intent(android.provider.Settings.ACTION_WIFI_SETTINGS), Intent(android.provider.Settings.ACTION_WIRELESS_SETTINGS))
            }.state(network())
            val running = button(R.drawable.ic_grid, "Running apps") { showRunning() }
            button(R.drawable.ic_gear, "Settings") { showSettings() }
            list.addView(buttons, LinearLayout.LayoutParams(-1, -2))
            // how many are running: one question to the TV over Home Assistant
            val c = cfg
            Bg.slow({ RunningApps.list(ctx, c) }) { apps ->
                if (apps != null) running.state(if (apps.isEmpty()) "None" else if (apps.size == 1) "1 app" else "${apps.size} apps")
            }

            sliders.clear()
            if (ha != null) {
                val box = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
                list.addView(box, LinearLayout.LayoutParams(-1, -2))
                lightsBox = box
                lastLights?.let { showLights(it, 0L) }
                askLights()
                cameras(ha)
            }

            val items = Inbox.list(ctx)
            inboxTitle = heading("")
            list.addView(inboxTitle, below(11f))
            val box = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
            list.addView(box, LinearLayout.LayoutParams(-1, -2))
            inboxBox = box
            fillInbox(box, items, INLINE)
            post { (buttons.getChildAt(openedBy) ?: firstInList())?.requestFocus() }
        }

        /** Everything that is set on a page of its own: the launcher's and the TV's. */
        private fun showSettings() {
            inSub = true
            list.removeAllViews()
            section("Settings")
            row("Launcher settings") { open(ctx, Intent(ctx, SettingsActivity::class.java)) }
            row("All TV settings") { open(ctx, Intent(android.provider.Settings.ACTION_SETTINGS)) }
            post { firstInList()?.requestFocus() }
        }

        /** The first camera's picture, and beside it the switch of the camera pop-ups. */
        private fun cameras(client: HaApi) {
            val line = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
            cfg.cameras.firstOrNull()?.let { cam ->
                val n = cfg.cameras.size
                val tile = CameraTile(ctx, cam.label.ifBlank { "Cameras" }, if (n > 1) "$n cameras" else null)
                tile.setOnClickListener { open(ctx, Intent(ctx, CamerasActivity::class.java)) }
                line.addView(tile, LinearLayout.LayoutParams(0, ctx.dp(66f), 1.25f))
                Bg.run({ client.bitmap("/api/camera_proxy/${cam.entity}", 400) }) { b -> if (b != null) tile.show(b) }
            }
            // the pop-ups on or off; the alerts still go into the list below
            if (cfg.popupTriggers.isNotEmpty()) {
                val tile = SwitchTile(ctx, R.drawable.ic_bell, "Camera alerts")
                tile.show(popupsOn)
                tile.setOnClickListener {
                    popupsOn = !popupsOn
                    val on = popupsOn
                    ConfigStore.edit(ctx) { r -> Schema.popups.put(r, on) }
                    PopupService.sync(ctx)
                    tile.show(on)
                }
                line.addView(tile, LinearLayout.LayoutParams(0, ctx.dp(66f), 1f).apply { if (line.childCount > 0) leftMargin = ctx.dp(QuickLook.GAP) })
            }
            if (line.childCount > 0) list.addView(line, below(11f))
        }

        // ---------- notifications and camera alerts of the last day ----------

        /** The newest [limit] entries into [box]; below them "All" or "Clear all". Without any, nothing is shown. */
        private fun fillInbox(box: LinearLayout, items: List<Inbox.Item>, limit: Int) {
            box.removeAllViews()
            inboxTitle?.text = if (items.size > 1) "Notifications · ${items.size}" else "Notifications"
            inboxTitle?.visibility = if (items.isEmpty()) View.GONE else View.VISIBLE
            for (it in items.take(limit)) inboxRow(box, it)
            if (items.size > limit) {
                val r = RowView(ctx, "All notifications", "${items.size} items")
                r.setOnClickListener { showInbox() }
                box.addView(r, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ctx.dp(4f) })
            } else if (items.size > 1) {
                val r = RowView(ctx, "Clear all", "${items.size} items")
                r.setOnClickListener { Inbox.clear(ctx) }
                box.addView(r, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ctx.dp(4f) })
            }
        }

        /** All of the last day's, on a page of their own. */
        private fun showInbox() {
            inSub = true
            inboxAll = true
            list.removeAllViews()
            val items = Inbox.list(ctx)
            inboxTitle = ctx.label("Notifications · ${items.size}", 17f, C.TEXT, bold = true)
            list.addView(inboxTitle, LinearLayout.LayoutParams(-2, -2).apply { bottomMargin = ctx.dp(6f); leftMargin = ctx.dp(2f) })
            if (items.size > 1) row("Clear all", "${items.size} items") { Inbox.clear(ctx); showMain() }
            val box = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
            list.addView(box, LinearLayout.LayoutParams(-1, -2))
            inboxBox = box
            for (it in items) inboxRow(box, it)
            note("OK on a camera alert plays its recording; ▶ dismisses one that no longer matters.")
            post { firstInList()?.requestFocus() }
        }

        /** The list changed (a new alert came, one was dismissed): redrawn, the cursor kept near its place. */
        private fun inboxChanged() {
            val box = inboxBox ?: return
            if (!isAttachedToWindow || box.parent == null) return
            val focusAt = indexOfFocus(box)
            val items = Inbox.list(ctx)
            if (inboxAll) {
                if (items.isEmpty()) { showMain(); return }
                box.removeAllViews()
                for (it in items) inboxRow(box, it)
                inboxTitle?.text = "Notifications · ${items.size}"
            } else {
                fillInbox(box, items, INLINE)
            }
            if (focusAt >= 0) {
                val lines = (0 until box.childCount).map { box.getChildAt(it) }.filter { it.isFocusable }
                (lines.getOrNull(focusAt) ?: lines.lastOrNull() ?: firstInList())?.requestFocus()
            }
        }

        private fun indexOfFocus(box: LinearLayout): Int {
            val f = box.findFocus() ?: return -1
            for (i in 0 until box.childCount) {
                val c = box.getChildAt(i)
                if (c === f || (c is android.view.ViewGroup && f.parent === c)) return i
            }
            return -1
        }

        /** One entry: OK plays an alert's recording, ▶ dismisses it. */
        private fun inboxRow(box: LinearLayout, item: Inbox.Item) {
            val row = InboxRow(item)
            row.setOnClickListener {
                if (item.camera != null) {
                    val i = cfg.cameras.indexOfFirst { it.entity == item.camera }
                    val intent = Intent(ctx, CamerasActivity::class.java)
                    if (i >= 0) intent.putExtra("index", i).putExtra("at", item.at)
                    open(ctx, intent)
                } else {
                    Inbox.dismiss(ctx, item.id)
                }
            }
            box.addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ctx.dp(5f) })
        }

        /** An entry's row: its icon, title and time; the text under them, all of it while focused. */
        private inner class InboxRow(private val item: Inbox.Item) : LinearLayout(ctx) {
            private val accent = when (item.level) {
                "alert" -> 0xFFF09595.toInt()
                "warn" -> 0xFFFAC775.toInt()
                else -> C.ON
            }
            private val icon = ImageView(ctx)
            private val title = ctx.label(item.title.ifBlank { item.text }, 12f, C.TEXT).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
            private val time = ctx.label(whenText(item.at), 10f, C.TEXT3).apply { maxLines = 1 }
            private val text = ctx.label(if (item.title.isBlank()) "" else item.text, 10f, C.TEXT3).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END }
            private val r = ctx.dp(QuickLook.RADIUS).toFloat()

            init {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                isFocusable = true
                isClickable = true
                setPadding(ctx.dp(10f), ctx.dp(8f), ctx.dp(12f), ctx.dp(8f))
                val res = if (item.camera != null) R.drawable.ic_camera
                    else ctx.resources.getIdentifier("ic_" + item.icon.lowercase().replace(Regex("[^a-z0-9_]"), ""), "drawable", ctx.packageName)
                icon.setColorFilter(accent)
                background = rounded(QuickLook.PART, r)
                icon.setImageResource(if (res != 0) res else R.drawable.ic_bell)
                addView(icon, LayoutParams(ctx.dp(18f), ctx.dp(18f)).apply { rightMargin = ctx.dp(10f) })
                val texts = LinearLayout(ctx).apply { orientation = VERTICAL }
                val top = LinearLayout(ctx).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
                top.addView(title, LayoutParams(0, -2, 1f))
                top.addView(time, LayoutParams(-2, -2).apply { leftMargin = ctx.dp(8f) })
                texts.addView(top)
                if (text.text.isNotEmpty()) texts.addView(text, LayoutParams(-1, -2).apply { topMargin = ctx.dp(2f) })
                addView(texts, LayoutParams(0, -2, 1f))
                FocusGlide.shape(this, r)
                FocusGlide.glow(this, lights = false)
                setOnFocusChangeListener { _, f ->
                    time.text = if (f) "▶ Dismiss" else whenText(item.at)
                    text.maxLines = if (f) 6 else 2
                }
            }

            override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
                if (keyCode != KeyEvent.KEYCODE_DPAD_RIGHT) return super.onKeyDown(keyCode, event)
                // one press, one entry: a held button does not clear the list
                if (event.repeatCount == 0) Inbox.dismiss(ctx, item.id)
                return true
            }
        }

        /** "14:32" today, "Yesterday 21:10" before. */
        private fun whenText(at: Long): String {
            val t = Lang.sdf("HH:mm").format(Date(at))
            val day = java.util.Calendar.getInstance().apply {
                set(java.util.Calendar.HOUR_OF_DAY, 0); set(java.util.Calendar.MINUTE, 0)
                set(java.util.Calendar.SECOND, 0); set(java.util.Calendar.MILLISECOND, 0)
            }.timeInMillis
            return if (at >= day) t else "Yesterday $t"
        }

        // ---------- the room's lamps ----------

        private fun askLights() {
            val client = ha ?: return
            val question = RoomLights.question(cfg.adbEntity ?: "", cfg.quickLights.map { it.entity })
            val asked = android.os.SystemClock.elapsedRealtime()
            Bg.run({ try {
                RoomLights.parse(client.template(question))
            } catch (e: Exception) {
                android.util.Log.w("OtthonQuick", "lights: no answer from Home Assistant", e)
                null
            } }) { r ->
                if (!isAttachedToWindow || inSub) return@run
                if (r != null) { lastLights = r; showLights(r, asked) }
                else if (sliders.isEmpty()) lightsBox?.let { box ->
                    box.removeAllViews()
                    box.addView(ctx.label("Couldn't reach Home Assistant", 12f, C.TEXT3), below(11f))
                }
            }
        }

        /** The lamp is asked again when it has had time to get there. */
        private fun askLightsSoon() {
            postDelayed({ if (isAttachedToWindow && !inSub) askLights() }, 1700)
        }

        /** The rows: all lamps of the room, then the chosen ones. Rows that are there already only change. */
        private fun showLights(r: RoomLights, asked: Long) {
            val box = lightsBox ?: return
            val keys = (if (r.total > 0) listOf(ALL) else emptyList()) + r.lamps.map { it.entity }
            if (sliders.keys.toList() != keys) {
                val focused = sliders.entries.firstOrNull { it.value.isFocused }?.key
                box.removeAllViews()
                sliders.clear()
                if (keys.isEmpty()) return
                box.addView(heading(r.name.ifBlank { "Lights" }), below(11f))
                if (r.total > 0) add(box, ALL, "All lights", true) { slider -> switchAll(slider) }.onSet = { _, by -> dimAll(by) }
                for (l in r.lamps) {
                    val name = cfg.quickLights.firstOrNull { it.entity == l.entity }?.label?.takeIf { it.isNotBlank() } ?: l.name
                    add(box, l.entity, name, l.dims) { slider -> switchOne(l.entity, slider) }.onSet = { pct, _ -> dimOne(l.entity, pct, l.dims) }
                }
                if (focused != null) (sliders[focused] ?: firstInList())?.requestFocus()
            }
            sliders[ALL]?.show(r.pct, asked) { p -> if (p == 0) "Off" else if (r.on.isEmpty()) "$p%" else "${r.on.size} of ${r.total} on" }
            for (l in r.lamps) sliders[l.entity]?.show(l.pct, asked)
        }

        private fun add(box: LinearLayout, key: String, name: String, dims: Boolean, onClick: (LampSlider) -> Unit): LampSlider {
            val s = LampSlider(ctx, name, dims)
            s.setOnClickListener { onClick(s) }
            box.addView(s, LinearLayout.LayoutParams(-1, ctx.dp(33f)).apply { topMargin = ctx.dp(QuickLook.GAP) })
            sliders[key] = s
            return s
        }

        private fun light(service: String, data: JSONObject) {
            val client = ha ?: return
            Bg.run({ client.call("light", service, data) }) { askLightsSoon() }
        }

        private fun switchOne(entity: String, s: LampSlider) {
            val on = s.pct == 0
            // how bright it comes on is the lamp's own matter: full until it tells
            s.expect(if (on) 100 else 0)
            light(if (on) "turn_on" else "turn_off", JSONObject().put("entity_id", entity))
        }

        private fun dimOne(entity: String, pct: Int, dims: Boolean) {
            val data = JSONObject().put("entity_id", entity)
            if (pct == 0) light("turn_off", data) else light("turn_on", if (dims) data.put("brightness_pct", pct) else data)
        }

        private fun switchAll(s: LampSlider) {
            val r = lastLights ?: return
            val on = s.pct == 0
            s.expect(if (on) 100 else 0)
            light(if (on) "turn_on" else "turn_off", JSONObject().put("area_id", r.area))
        }

        /** Only the lit lamps get brighter or dimmer, each from where it is; with none lit, all come on. */
        private fun dimAll(by: Int) {
            val r = lastLights ?: return
            if (r.on.isEmpty()) { if (by > 0) light("turn_on", JSONObject().put("area_id", r.area).put("brightness_pct", by)) }
            else light("turn_on", JSONObject().put("entity_id", JSONArray(r.on)).put("brightness_step_pct", by))
        }

        /** The network: the Wi-Fi's name (needs location access, given over ADB), or Ethernet. */
        @Suppress("DEPRECATION")
        private fun network(): String = try {
            val cm = ctx.getSystemService(ConnectivityManager::class.java)
            val caps = cm?.getNetworkCapabilities(cm.activeNetwork)
            when {
                caps == null -> "Offline"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> {
                    val wm = ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as android.net.wifi.WifiManager
                    val ssid = wm.connectionInfo?.ssid?.trim('"')
                    android.util.Log.i("OtthonQuick", "Wi-Fi name as Android tells it: $ssid")
                    if (ssid.isNullOrBlank() || ssid == "<unknown ssid>") "Wi-Fi" else ssid
                }
                else -> "Connected"
            }
        } catch (e: Exception) {
            android.util.Log.w("OtthonQuick", "network state not readable", e)
            ""
        }

        /**
         * Power, in the panel. Turning off here shuts the TV down completely, not just to sleep:
         * a sleeping TV keeps its optical output alive, which holds a DAC that picks its input by
         * itself (the Holo Cyan 2) on the TV. The remote's power button starts it again.
         */
        private fun showPower() {
            inSub = true
            list.removeAllViews()
            section("Power")
            row("Turn off", "Completely: the optical output goes quiet too") {
                val c = cfg
                hide()
                Adb.run(ctx, c, "reboot -p") { res ->
                    if (res != Adb.Result.OK) Toast.makeText(ctx, Lang.tr("Couldn't turn the TV off: " + Adb.explain(res)), Toast.LENGTH_LONG).show()
                }
            }
            row("Restart") {
                val c = cfg
                hide()
                Adb.run(ctx, c, "reboot") { res ->
                    if (res != Adb.Result.OK) Toast.makeText(ctx, Lang.tr("Couldn't restart: " + Adb.explain(res)), Toast.LENGTH_LONG).show()
                }
            }
            post { firstInList()?.requestFocus() }
        }

        /** The running apps (the ones with a tile), the biggest first; OK closes one. */
        private fun showRunning() {
            inSub = true
            list.removeAllViews()
            section("Running apps")
            val wait = ctx.label("Asking the TV…", 11f, C.TEXT3).apply { setPadding(ctx.dp(2f), ctx.dp(6f), 0, 0) }
            list.addView(wait)
            val c = cfg
            Bg.slow({ RunningApps.list(ctx, c) }) { apps ->
                if (!inSub || wait.parent == null) return@slow
                list.removeView(wait)
                if (apps == null) {
                    list.addView(ctx.label("Couldn't ask the TV through Home Assistant.", 11f, C.TEXT3).apply { setPadding(ctx.dp(2f), ctx.dp(6f), 0, 0) })
                    return@slow
                }
                if (apps.isEmpty()) {
                    list.addView(ctx.label("No apps are running.", 11f, C.TEXT3).apply { setPadding(ctx.dp(2f), ctx.dp(6f), 0, 0) })
                    return@slow
                }
                if (apps.size > 1) {
                    row("Close all", "${apps.size} apps") { r ->
                        r.valueView.text = "Closing…"
                        Bg.slow({ RunningApps.close(c, apps.map { it.pkg }) }) { showRunning() }
                    }
                }
                for (a in apps) appRow(a, c)
                note("OK brings an app to the front; ▶ then OK, or holding OK, closes it.")
                post { firstInList()?.requestFocus() }
            }
        }

        /** A running app: the row brings it to the front, the round ✕ beside it closes it. */
        private fun appRow(a: RunningApps.App, c: Config) {
            val line = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            val r = RowView(ctx, a.label, if (a.mb > 0) "${a.mb} MB" else null)
            fun close() {
                r.valueView.text = "Closing…"
                Bg.slow({ RunningApps.close(c, listOf(a.pkg)) }) { ok ->
                    if (ok == true) showRunning() else r.valueView.text = "Couldn't close it"
                }
            }
            r.setOnClickListener {
                val pm = ctx.packageManager
                val i = pm.getLeanbackLaunchIntentForPackage(a.pkg) ?: pm.getLaunchIntentForPackage(a.pkg)
                if (i == null || !open(ctx, i)) r.valueView.text = "Couldn't open it"
            }
            r.setOnLongClickListener { close(); true }
            line.addView(r, LinearLayout.LayoutParams(0, -2, 1f))
            line.addView(closeButton("Close ${a.label}") { close() }, LinearLayout.LayoutParams(ctx.dp(36f), ctx.dp(36f)).apply { leftMargin = ctx.dp(8f) })
            list.addView(line, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ctx.dp(4f) })
        }

        /** The round ✕ beside a row: closes an app, dismisses a notification. */
        private fun closeButton(description: String, onClick: () -> Unit): View {
            val x = ctx.label("✕", 14f, C.TEXT, bold = true).apply {
                gravity = Gravity.CENTER
                isFocusable = true
                isClickable = true
                contentDescription = description
            }
            val round = android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.OVAL
                setColor(C.ROW)
            }
            x.background = round
            FocusGlide.shape(x, -1f)
            x.setOnFocusChangeListener { v, f ->
                (v as TextView).setTextColor(if (f) C.DARK else C.TEXT)
                round.setColor(if (f) C.TEXT else C.ROW)
            }
            x.setOnClickListener { onClick() }
            return x
        }

        private fun note(text: String) {
            list.addView(ctx.label(text, 10f, C.TEXT3).apply { setPadding(ctx.dp(2f), ctx.dp(8f), 0, 0) })
        }

        /** Inputs, in the panel: the TV, then the HDMI inputs with what is plugged in. */
        private fun showInputs() {
            inSub = true
            list.removeAllViews()
            section("Inputs")
            var any = false
            if (Inputs.hasTv(ctx)) {
                any = true
                row("TV") { if (Inputs.openTv(ctx)) hide() }
            }
            for (inp in Inputs.visible(ctx, cfg)) {
                any = true
                row(inp.name, inp.device) { if (Inputs.open(ctx, inp.id)) hide() }
            }
            if (!any) list.addView(ctx.label("This TV reports no inputs.", 11f, C.TEXT3).apply { setPadding(ctx.dp(2f), ctx.dp(6f), 0, 0) })
            post { firstInList()?.requestFocus() }
        }
    }
}

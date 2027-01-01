package hu.otthon.launcher

import android.content.Intent
import android.os.Looper
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config as Sdk
import hu.otthon.launcher.base.Config
import hu.otthon.launcher.base.ConfigStore
import hu.otthon.launcher.base.Guard
import hu.otthon.launcher.core.HomeSlots
import hu.otthon.launcher.kids.KidsStore
import hu.otthon.launcher.kids.KidsTime
import hu.otthon.launcher.media.MediaLib
import hu.otthon.launcher.kids.PinGuard
import hu.otthon.launcher.base.Prefs
import hu.otthon.launcher.kids.Profile
import hu.otthon.launcher.base.SafeMode
import hu.otthon.launcher.base.Secrets
import hu.otthon.launcher.storage.Storage

/**
 * The screens started the way the TV starts them: created, resumed, laid out, sent behind an
 * app and brought back. A crash on the way fails the build instead of reaching a TV.
 */
@RunWith(RobolectricTestRunner::class)
@Sdk(sdk = [28, 34], qualifiers = "w960dp-h540dp-land-television-xhdpi")
class StartTest {
    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    /** Measured, laid out and drawn at the TV's 1920×1080, the way the first frame is. */
    private fun frame(a: android.app.Activity) {
        val d = a.window.decorView
        val w = android.view.View.MeasureSpec.makeMeasureSpec(1920, android.view.View.MeasureSpec.EXACTLY)
        val h = android.view.View.MeasureSpec.makeMeasureSpec(1080, android.view.View.MeasureSpec.EXACTLY)
        d.measure(w, h)
        d.layout(0, 0, 1920, 1080)
        d.draw(android.graphics.Canvas(android.graphics.Bitmap.createBitmap(1920, 1080, android.graphics.Bitmap.Config.ARGB_8888)))
        idle()
    }

    private fun home() {
        val c = Robolectric.buildActivity(HomeActivity::class.java).setup()
        idle()
        frame(c.get())
        c.pause().stop()
        idle()
        c.restart().start().resume()
        idle()
        frame(c.get())
        c.newIntent(Intent(Intent.ACTION_MAIN))
        idle()
        c.pause().stop().destroy()
        idle()
    }

    @Test
    fun homeFresh() = home()

    /** A Home press handed over before the screen first comes to the front (after an update, a restart). */
    @Test
    fun homePressedBeforeFirstResume() {
        val c = Robolectric.buildActivity(HomeActivity::class.java).create().start()
        c.newIntent(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME))
        c.resume().visible()
        idle()
        frame(c.get())
        c.pause().stop().destroy()
    }

    @Test
    fun homeEverythingOn() {
        val ctx = RuntimeEnvironment.getApplication()
        ConfigStore.edit(ctx) { r ->
            r.put("button_labels", true)
            r.put("app_names", true)
            r.put("clock_position", "center")
            r.put("clock_format", "12")
            r.put("clock_date", false)
            r.put("status_style", "compact")
            r.put("weather_place", "clock")
            r.put("clock", "analog")
            r.put("favorites_row", false)
            r.put("reco_marker", false)
            HomeSlots.normalize(listOf("apps", "games", "music"), listOf("status", "quick", "today")).write(r)
        }
        home()
    }

    /** The expanding corner buttons and round pills, with the status capsule in the top corner. */
    @Test
    fun homeExpandingButtons() {
        val ctx = RuntimeEnvironment.getApplication()
        ConfigStore.edit(ctx) { r ->
            r.put("button_expand", true)
            HomeSlots.normalize(listOf("apps", "games", "music"), listOf("status", "quick", "today")).write(r)
        }
        home()
    }

    /** The quick actions: in the bottom right corner in each button style, clear of the left one, open or not. */
    @Test
    fun homeQuickActionsInTheCorner() {
        val ctx = RuntimeEnvironment.getApplication()
        Config.load(ctx)                        // the one-time change to the round buttons is behind us
        for (style in listOf("plain", "button_labels", "button_expand")) {
            ConfigStore.edit(ctx) { r ->
                r.put("ha_url", "http://127.0.0.1:1")
                r.put("ha_token", "test")
                r.put("button_labels", style == "button_labels")
                r.put("button_expand", style == "button_expand")
                r.put("scenes", org.json.JSONArray(listOf("Movie night", "Good night", "All the lights off", "Garage door",
                    "Christmas tree lights", "A quick action with a very long name").mapIndexed { i, n ->
                    org.json.JSONObject().put("entity", "script.action_$i").put("label", n)
                }))
                HomeSlots.normalize(listOf("apps", "music", "dashboard", "today", "quick"), listOf("status")).write(r)
            }
            androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
            val c = Robolectric.buildActivity(HomeActivity::class.java).setup()
            idle()
            val a = c.get()
            frame(a)
            fun box(tag: String): android.graphics.Rect {
                val v = a.window.decorView.findViewWithTag<android.view.View>(tag)
                org.junit.Assert.assertNotNull("$tag in $style", v)
                return android.graphics.Rect(0, 0, v.width, v.height).also {
                    (a.window.decorView as android.view.ViewGroup).offsetDescendantRectToMyCoords(v, it)
                }
            }
            val edge = a.bottom.right - a.bottom.paddingRight
            for (i in 0..5) {
                val v = a.window.decorView.findViewWithTag<android.view.View>("scene:$i")
                org.junit.Assert.assertTrue("$style: the cursor on $i", v.requestFocus())
                shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(1))
                frame(a)
                val last = box("scene:5")
                org.junit.Assert.assertTrue("$style: ${last.right} at $edge", last.right in edge - 60..edge)
                org.junit.Assert.assertTrue("$style, $i open", box("slot:quick").right < box("scene:0").left)
                if (style == "button_expand") org.junit.Assert.assertTrue("$i opens", box("scene:$i").width() > 80)
                org.junit.Assert.assertEquals("$style: one row", box("slot:quick").top, last.top)
            }
            c.pause().stop().destroy()
            idle()
        }
    }

    /** The header is at the same place on every page that has one, whatever its buttons. */
    @Test
    fun headersAtTheSameEdge() {
        val ctx = RuntimeEnvironment.getApplication()
        ConfigStore.edit(ctx) { r ->
            r.put("ha_url", "http://127.0.0.1:1")
            r.put("ha_token", "test")
            r.put("cameras", org.json.JSONArray().put(org.json.JSONObject().put("entity", "camera.door").put("name", "Door")))
        }
        val side = (hu.otthon.launcher.ui.Edge.SIDE * 2).toInt()
        val top = (hu.otthon.launcher.ui.Edge.TOP * 2).toInt()
        val high = (hu.otthon.launcher.ui.Edge.HEAD * 2).toInt()
        for (p in listOf(SettingsActivity::class.java, AllAppsActivity::class.java, FilesActivity::class.java, ControllersActivity::class.java,
            DashboardActivity::class.java, CamerasActivity::class.java, TodayActivity::class.java, GamesActivity::class.java,
            MediaActivity::class.java, MaActivity::class.java, PhotosActivity::class.java)) {
            val c = Robolectric.buildActivity(p).setup()
            idle()
            frame(c.get())
            val root = c.get().window.decorView as android.view.ViewGroup
            fun find(v: android.view.View): android.view.View? =
                if (v is hu.otthon.launcher.ui.PageHead) v
                else (v as? android.view.ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { find(g.getChildAt(it)) } }
            val head = find(root)
            org.junit.Assert.assertNotNull(p.simpleName, head)
            val r = android.graphics.Rect(0, 0, head!!.width, head.height)
            root.offsetDescendantRectToMyCoords(head, r)
            org.junit.Assert.assertEquals(p.simpleName, android.graphics.Rect(side, top, 1920 - side, top + high), r)
            c.pause().stop().destroy()
            idle()
        }
    }

    /** Round, opening buttons for everyone once; a choice made after that holds. */
    @Test
    fun roundButtonsOnce() {
        val ctx = RuntimeEnvironment.getApplication()
        ConfigStore.edit(ctx) { it.put("button_expand", false) }
        org.junit.Assert.assertTrue(Config.load(ctx).buttonExpand)
        ConfigStore.edit(ctx) { it.put("button_expand", false) }
        org.junit.Assert.assertFalse(Config.load(ctx).buttonExpand)
    }

    /** A card of the home screen: its picture alone, open under the cursor, closed again after it. */
    @Test
    fun openingCard() {
        val c = Robolectric.buildActivity(HomeActivity::class.java).setup()
        idle()
        val a = c.get()
        a.npCard.visibility = android.view.View.VISIBLE
        val card = a.npCard as hu.otthon.launcher.home.OpeningCard
        fun wide(open: Boolean): Int {
            card.open(open)
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(1))
            frame(a)
            return card.width
        }
        frame(a)
        val closed = card.width
        val high = card.height
        org.junit.Assert.assertTrue("closed $closed", closed in 100..200)
        org.junit.Assert.assertEquals(620, wide(true))
        org.junit.Assert.assertEquals(high, card.height)
        org.junit.Assert.assertEquals(closed, wide(false))
        c.pause().stop().destroy()
    }

    /** The cards stay glass under the cursor, and one copy of the background serves every control. */
    @Test
    fun glassCards() {
        val ctx = RuntimeEnvironment.getApplication()
        ConfigStore.edit(ctx) { it.put("performance", "high") }
        hu.otthon.launcher.base.LowRam.init(ctx)
        val c = Robolectric.buildActivity(HomeActivity::class.java).setup()
        val a = c.get()
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(1))
        frame(a)
        a.pane.refresh()
        val card = a.npCard as hu.otthon.launcher.home.OpeningCard
        card.visibility = android.view.View.VISIBLE
        val glass = card.background as hu.otthon.launcher.ui.GlassDrawable
        val end = System.currentTimeMillis() + 5000
        while (glass.picture == null && System.currentTimeMillis() < end) { Thread.sleep(20); shadowOf(Looper.getMainLooper()).idle() }
        org.junit.Assert.assertNotNull(glass.picture)
        org.junit.Assert.assertSame(glass.picture, (a.chipsRow.background as? hu.otthon.launcher.ui.GlassDrawable ?: glass).picture)
        val dull = card.button.background
        card.onFocusChangeListener.onFocusChange(card, true)
        org.junit.Assert.assertSame(glass, card.background)
        org.junit.Assert.assertNotSame(dull, card.button.background)
        ConfigStore.edit(ctx) { it.put("performance", "low") }
        hu.otthon.launcher.base.LowRam.init(ctx)
        val plain = hu.otthon.launcher.ui.Pane.of(android.view.View(a), 8f)
        org.junit.Assert.assertFalse("a weak TV has plain dark glass", plain is hu.otthon.launcher.ui.GlassDrawable)
        ConfigStore.edit(ctx) { it.remove("performance") }
        hu.otthon.launcher.base.LowRam.init(ctx)
        c.pause().stop().destroy()
    }

    /** Menus are of glass where the TV can do it, solid where not. */
    @Test
    fun glassMenus() {
        val ctx = RuntimeEnvironment.getApplication()
        for (tier in listOf("medium", "low")) {
            ConfigStore.edit(ctx) { it.put("performance", tier) }
            hu.otthon.launcher.base.LowRam.init(ctx)
            val c = Robolectric.buildActivity(SettingsActivity::class.java).setup()
            val a = c.get()
            fun wait(done: () -> Boolean) {
                val end = System.currentTimeMillis() + 5000
                while (!done() && System.currentTimeMillis() < end) { Thread.sleep(20); shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(50)) }
            }
            frame(a)
            hu.otthon.launcher.kids.PinPad.ask(a, "PIN", null) { }
            val d = org.robolectric.shadows.ShadowDialog.getLatestDialog()
            val panel = views(d.window!!.decorView).first { it.background is hu.otthon.launcher.ui.GlassDrawable }.background as hu.otthon.launcher.ui.GlassDrawable
            if (tier == "medium") wait { panel.picture != null }
            org.junit.Assert.assertEquals(tier, tier == "medium", panel.picture != null)
            d.dismiss()
            c.pause().stop().destroy()
        }
        ConfigStore.edit(ctx) { it.remove("performance") }
        hu.otthon.launcher.base.LowRam.init(ctx)
    }

    /** The glass is never cut from the picture before: a background counts as shown only once it is there. */
    @Test
    fun glassOfTheRightPicture() {
        val ctx = RuntimeEnvironment.getApplication()
        ConfigStore.edit(ctx) { it.put("performance", "high") }
        hu.otthon.launcher.base.LowRam.init(ctx)
        val a = Robolectric.buildActivity(SettingsActivity::class.java).setup().get()
        val b = hu.otthon.launcher.scenery.Backdrop(a)
        a.setContentView(b)
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(1))
        var told = 0
        b.onSettled = { told++ }
        val loop = shadowOf(Looper.getMainLooper())
        fun field(n: String) = b.javaClass.getDeclaredField(n).apply { isAccessible = true }.get(b)
        b.setDim(0.5f)
        // the picture is asked for, and its answer held back: only the time passes
        b.show("asset:landscapes", hu.otthon.launcher.core.Phase.NAPPAL, false)
        b.javaClass.getDeclaredField("gen").apply { isAccessible = true }.setInt(b, 99)
        loop.idleFor(java.time.Duration.ofSeconds(1))
        org.junit.Assert.assertNull("nothing there yet", b.shown)
        org.junit.Assert.assertEquals(0, told)
        b.javaClass.getDeclaredMethod("showPhoto", android.graphics.Bitmap::class.java, Boolean::class.javaPrimitiveType).apply { isAccessible = true }
            .invoke(b, android.graphics.Bitmap.createBitmap(16, 9, android.graphics.Bitmap.Config.ARGB_8888), false)
        loop.idleFor(java.time.Duration.ofSeconds(1))
        org.junit.Assert.assertNotNull(b.shown)
        org.junit.Assert.assertEquals(1, told)
        org.junit.Assert.assertNotNull(field("front"))
        ConfigStore.edit(ctx) { it.remove("performance") }
        hu.otthon.launcher.base.LowRam.init(ctx)
    }

    /** A background that is ready before the screen is laid out still gives its glass. */
    @Test
    fun glassBeforeTheLayout() {
        val v = android.view.View(RuntimeEnvironment.getApplication())
        var got: android.graphics.Bitmap? = null
        hu.otthon.launcher.ui.Glass.copy(v, null) { got = it }
        v.layout(0, 0, 1920, 1080)
        val end = System.currentTimeMillis() + 5000
        Robolectric.buildActivity(android.app.Activity::class.java).setup().get().setContentView(v)
        while (got == null && System.currentTimeMillis() < end) { Thread.sleep(20); shadowOf(Looper.getMainLooper()).idle() }
        org.junit.Assert.assertNotNull(got)
    }

    /** Each part of the home screen failing in turn: the home screen still starts, and goes on without it. */
    @Test
    fun homeWithAPartFailing() {
        val parts = listOf("RecoController", "TopBar", "NowPlayingCard", "CornerButtons", "KidsController",
            "FavoritesRow", "FocusMemory", "AmbientController", "LandscapeView", "Critters")
        try {
            for (p in parts) {
                hu.otthon.launcher.base.Guard.reset()
                hu.otthon.launcher.base.Guard.failing = setOf(p)
                home()
            }
            // and every page of the settings, with its part failing
            for (p in listOf("HomeSettings", "LookSettings", "SmartSettings", "AboutSettings")) {
                hu.otthon.launcher.base.Guard.reset()
                hu.otthon.launcher.base.Guard.failing = setOf(p)
                for (page in listOf("home", "look", "smart", "about")) {
                    val c = Robolectric.buildActivity(SettingsActivity::class.java, Intent().putExtra("page", page)).setup()
                    idle()
                    frame(c.get())
                    c.pause().stop().destroy()
                }
            }
        } finally {
            hu.otthon.launcher.base.Guard.reset()
        }
    }

    /** Safe mode: the home screen hands over to the plain one, which starts on its own. */
    @Test
    fun safeMode() {
        val ctx = RuntimeEnvironment.getApplication()
        hu.otthon.launcher.base.SafeMode.enter(ctx, "test")
        try {
            val c = Robolectric.buildActivity(HomeActivity::class.java).setup()
            idle()
            org.junit.Assert.assertTrue("the home screen goes", c.get().isFinishing)
            val next = shadowOf(c.get()).nextStartedActivity
            org.junit.Assert.assertEquals(SafeActivity::class.java.name, next?.component?.className)
            c.destroy()
            val s = Robolectric.buildActivity(SafeActivity::class.java).setup()
            idle()
            frame(s.get())
            org.junit.Assert.assertNotNull("something has the focus", s.get().window.decorView.findFocus())
            s.pause().stop().destroy()
        } finally {
            hu.otthon.launcher.base.SafeMode.leave(ctx)
        }
    }

    /** The button service failing: every button goes on to the TV. */
    @Test
    fun buttonsGoThroughWhenTheServiceFails() {
        hu.otthon.launcher.base.Guard.reset()
        hu.otthon.launcher.base.Guard.failing = setOf("KeyService")
        try {
            val svc = Robolectric.setupService(KeyService::class.java)
            for (code in listOf(android.view.KeyEvent.KEYCODE_PROG_RED, android.view.KeyEvent.KEYCODE_VOLUME_UP, android.view.KeyEvent.KEYCODE_SETTINGS)) {
                org.junit.Assert.assertFalse(svc.filter(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, code)))
            }
            org.junit.Assert.assertTrue(hu.otthon.launcher.base.Guard.off("KeyService"))
        } finally {
            hu.otthon.launcher.base.Guard.reset()
        }
    }

    /** The "Live recommendations" background: the home screen starts with it, and it follows the focus. */
    @Test
    fun homeLiveBackground() {
        val ctx = RuntimeEnvironment.getApplication()
        ConfigStore.edit(ctx) { r -> r.put("background", "live_reco") }
        val c = Robolectric.buildActivity(HomeActivity::class.java).setup()
        idle()
        frame(c.get())
        org.junit.Assert.assertNotNull("the live background is on the home screen", c.get().backdrop.live())
        // moving the focus round the screen: the background follows without trouble
        c.get().window.decorView.findFocus()?.let { f ->
            f.focusSearch(android.view.View.FOCUS_RIGHT)?.requestFocus()
            f.focusSearch(android.view.View.FOCUS_DOWN)?.requestFocus()
        }
        shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(20))
        frame(c.get())
        c.pause().stop().destroy()
        idle()
        ConfigStore.edit(ctx) { r -> r.remove("background") }
    }

    @Test
    fun homeKidsProfile() {
        val ctx = RuntimeEnvironment.getApplication()
        KidsStore.edit(ctx) { it.put("enabled", true); it.put("on_wake", "ask") }
        home()
    }

    @Test
    fun settingsEveryPage() {
        val pages = listOf("home", "look", "kids", "smart", "media", "music", "photos", "games", "storage", "remote", "system", "about")
        val subs = listOf("buttons", "favorites", "status", "scenes", "nowplaying", "inputs", "reco", "clock",
            "ha", "dashboard", "today", "notify", "cameras", "qlights", "kidsapps", "storage", "music", "magnus")
        for (p in pages) {
            val c = Robolectric.buildActivity(SettingsActivity::class.java, Intent().putExtra("page", p)).setup()
            idle()
            frame(c.get())
            c.pause().stop().destroy()
        }
        for (s in subs) {
            val c = Robolectric.buildActivity(SettingsActivity::class.java, Intent().putExtra("sub", s)).setup()
            idle()
            frame(c.get())
            c.pause().stop().destroy()
        }
    }

    /** The photos with no photo server set up: the screen says how to connect one, nothing breaks. */
    @Test
    fun photosNotSetUp() {
        val ctx = RuntimeEnvironment.getApplication()
        // the Photos button placed, but not shown until the server is connected
        ConfigStore.edit(ctx) { r -> HomeSlots.normalize(listOf("apps", "photos", "games"), listOf("status", "quick")).write(r) }
        home()
        val c = Robolectric.buildActivity(PhotosActivity::class.java).setup()
        idle()
        frame(c.get())
        c.pause().stop().destroy()
        // nothing to show: the viewer closes at once
        val v = Robolectric.buildActivity(PhotoViewerActivity::class.java).setup()
        idle()
        org.junit.Assert.assertTrue(v.get().isFinishing)
        v.pause().stop().destroy()
        org.junit.Assert.assertNull(hu.otthon.launcher.photos.PhotoReco.row(ctx))
    }

    @Test
    fun filesAndControllers() {
        val ctx = RuntimeEnvironment.getApplication()
        // a library folder on a NAS that is not there, and the wallpapers' folder
        MediaLib.saveSources(ctx, listOf(MediaLib.Source("s1", "Filmek", "smb", "nas.invalid", "Filmek", "4K", "tv")))
        ConfigStore.edit(ctx) { it.put("nas", org.json.JSONObject().put("host", "nas.invalid").put("share", "Photos").put("user", "tv")) }
        for (i in listOf(Intent(), Intent().putExtra("place", "lib:s1"), Intent().putExtra("place", "nas"))) {
            val c = Robolectric.buildActivity(FilesActivity::class.java, i).setup()
            idle()
            frame(c.get())
            c.get().onBackPressed()
            idle()
            c.pause().stop().destroy()
        }
        val k = Robolectric.buildActivity(ControllersActivity::class.java).setup()
        idle()
        frame(k.get())
        k.pause().stop().destroy()
        // the storage page lists both, grouped by their NAS
        val places = Storage.all(ctx)
        org.junit.Assert.assertEquals(listOf("lib:s1", "nas"), places.map { it.key })
        org.junit.Assert.assertEquals(1, places.map { it.server }.toSet().size)
    }

    @Test
    fun kidsExtraTime() {
        val ctx = RuntimeEnvironment.getApplication()
        KidsStore.edit(ctx) { it.put("enabled", true); it.put("limit", 30) }
        // the day's time used up
        Prefs.of(ctx).edit().putString("kids_day", java.time.LocalDate.now().toString()).putInt("kids_used", 45).apply()
        val cfg = Config.load(ctx)
        org.junit.Assert.assertEquals(KidsTime.Reason.USED_UP, KidsTime.status(ctx, cfg).blocked)
        KidsTime.grant(ctx, 15)
        val st = KidsTime.status(ctx, cfg)
        org.junit.Assert.assertNull(st.blocked)
        org.junit.Assert.assertTrue(st.bonusUntil!! > System.currentTimeMillis() + 14 * 60_000L)
        KidsTime.grant(ctx, 30)
        org.junit.Assert.assertTrue(KidsTime.status(ctx, cfg).bonusUntil!! > System.currentTimeMillis() + 44 * 60_000L)
        KidsTime.endBonus(ctx)
        org.junit.Assert.assertEquals(KidsTime.Reason.USED_UP, KidsTime.status(ctx, cfg).blocked)
        home()
    }

    private fun views(v: android.view.View): List<android.view.View> =
        listOf(v) + ((v as? android.view.ViewGroup)?.let { g -> (0 until g.childCount).flatMap { views(g.getChildAt(it)) } } ?: emptyList())

    /** The window out of touch mode, as a TV's always is (focus then goes to any focusable view). */
    private fun noTouch(a: android.app.Activity) {
        val f = android.view.View::class.java.getDeclaredField("mAttachInfo").apply { isAccessible = true }
        val info = f.get(a.window.decorView) ?: return
        info.javaClass.getDeclaredField("mInTouchMode").apply { isAccessible = true }.setBoolean(info, false)
    }

    private fun press(a: android.app.Activity, code: Int) {
        a.dispatchKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, code))
        a.dispatchKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, code))
        idle()
    }

    /** ▶ from the menu lands on the page's first row (also right after stepping onto the entry); ▲ there stays. */
    @Test
    fun settingsColumns() {
        val c = Robolectric.buildActivity(SettingsActivity::class.java).setup()
        idle()
        frame(c.get())
        val a = c.get()
        val entry = views(a.window.decorView).first { it is android.widget.TextView && it.text.toString() == "Smart home" }
        noTouch(a)
        org.junit.Assert.assertFalse("out of touch mode", entry.isInTouchMode)
        org.junit.Assert.assertTrue("the menu entry takes focus", entry.requestFocus())
        idle()
        org.junit.Assert.assertSame("the menu entry has focus", entry, a.window.decorView.findFocus())
        // straight away, before the page would have been built by itself
        press(a, android.view.KeyEvent.KEYCODE_DPAD_RIGHT)
        frame(a)
        val f = a.window.decorView.findFocus()
        org.junit.Assert.assertNotNull("something has focus after ▶ (touch mode: " + entry.isInTouchMode + ")", f)
        f!!
        val pane = f.parent as android.view.ViewGroup
        val rows = (0 until pane.childCount).map { pane.getChildAt(it) }.filter { it.isFocusable }
        org.junit.Assert.assertSame("the page's first row", rows.first(), f)
        org.junit.Assert.assertTrue("the chosen page", views(pane).any { it is android.widget.TextView && it.text.toString() == "Connection" })
        press(a, android.view.KeyEvent.KEYCODE_DPAD_UP)
        org.junit.Assert.assertSame("▲ on the first row stays", f, a.window.decorView.findFocus())
        rows.last().requestFocus()
        press(a, android.view.KeyEvent.KEYCODE_DPAD_DOWN)
        org.junit.Assert.assertSame("▼ on the last row stays", rows.last(), a.window.decorView.findFocus())
        c.pause().stop().destroy()
    }

    /** At bedtime the sleep screen's "More time" asks for the PIN at once, and again after Back. */
    @Test
    fun kidsSleepAsksPin() {
        val ctx = RuntimeEnvironment.getApplication()
        KidsStore.edit(ctx) { it.put("enabled", true); it.put("bedtime", "00:00"); it.put("on_wake", "kids") }
        Secrets.put(ctx, "kids_pin", "1234")
        Profile.set(ctx, true)
        val c = Robolectric.buildActivity(HomeActivity::class.java).setup()
        idle()
        frame(c.get())
        val more = views(c.get().window.decorView).first { it is android.widget.TextView && it.text.toString() == "More time (grown-up)" }
        org.junit.Assert.assertTrue("the sleep screen is up", more.isShown)
        repeat(2) {
            more.performClick()
            idle()
            val d = org.robolectric.shadows.ShadowDialog.getLatestDialog()
            org.junit.Assert.assertTrue("the PIN question is up", d != null && d.isShowing)
            d.dismiss()
            idle()
        }
        c.pause().stop().destroy()
    }

    /** Three wrong PINs and the next try waits, longer each time; a right one clears it. */
    @Test
    fun pinTriesLimited() {
        val ctx = RuntimeEnvironment.getApplication()
        org.junit.Assert.assertEquals(listOf(0, 30, 60, 120, 240, 480, 600, 600), listOf(2, 3, 4, 5, 6, 7, 8, 12).map { PinGuard.pause(it) })
        repeat(2) { PinGuard.wrong(ctx) }
        org.junit.Assert.assertEquals(0, PinGuard.waitSeconds(ctx))
        PinGuard.wrong(ctx)
        org.junit.Assert.assertTrue(PinGuard.waitSeconds(ctx) in 25..30)
        PinGuard.right(ctx)
        org.junit.Assert.assertEquals(0, PinGuard.waitSeconds(ctx))
    }
}

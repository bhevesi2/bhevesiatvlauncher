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

    @Test
    fun homeKidsProfile() {
        val ctx = RuntimeEnvironment.getApplication()
        KidsStore.edit(ctx) { it.put("enabled", true); it.put("on_wake", "ask") }
        home()
    }

    @Test
    fun settingsEveryPage() {
        val pages = listOf("home", "look", "kids", "smart", "media", "storage", "remote", "system", "about")
        val subs = listOf("buttons", "favorites", "status", "scenes", "nowplaying", "inputs", "reco", "clock",
            "ha", "dashboard", "today", "notify", "cameras", "qlights", "kidsapps", "storage")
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
}

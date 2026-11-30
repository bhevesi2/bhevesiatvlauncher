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
        val pages = listOf("home", "look", "kids", "smart", "media", "remote", "system", "about")
        val subs = listOf("buttons", "favorites", "status", "scenes", "nowplaying", "inputs", "reco", "clock",
            "ha", "dashboard", "today", "notify", "cameras", "qlights", "kidsapps")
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
}

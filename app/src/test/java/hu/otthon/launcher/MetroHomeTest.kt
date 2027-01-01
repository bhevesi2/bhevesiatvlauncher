package hu.otthon.launcher

import android.os.Looper
import android.view.KeyEvent
import android.view.View
import hu.otthon.launcher.base.Config
import hu.otthon.launcher.base.ConfigStore
import hu.otthon.launcher.home.MetroTile
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config as Sdk
import java.time.Duration

/** The home screen's Metro layout: steered with the remote, arranged, switched on and off. */
@RunWith(RobolectricTestRunner::class)
@Sdk(sdk = [28], qualifiers = "w960dp-h540dp-land-television-xhdpi")
class MetroHomeTest {
    private val ctx get() = RuntimeEnvironment.getApplication()
    private fun idle(ms: Long = 400) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))

    @Before fun settings() {
        ConfigStore.edit(ctx) { r ->
            fun item(e: String, l: String) = JSONObject().put("entity", e).put("label", l)
            r.put("home_look", "metro")
            r.put("ha_url", "http://127.0.0.1:1"); r.put("ha_token", "x")
            r.put("cameras", JSONArray(listOf(item("camera.door", "Door"))))
            r.put("scenes", JSONArray(listOf(item("scene.film", "Film"), item("scene.night", "Night"))))
        }
    }

    private fun home(): ActivityController<HomeActivity> = Robolectric.buildActivity(HomeActivity::class.java).setup().also {
        idle()
        // a remote's cursor, not a finger: Robolectric starts its windows in touch mode
        val info = View::class.java.getDeclaredField("mAttachInfo").apply { isAccessible = true }.get(it.get().window.decorView)!!
        info.javaClass.getDeclaredField("mInTouchMode").apply { isAccessible = true }.setBoolean(info, false)
        lay(it.get())
        it.get().focusMem.focusHome()
    }
    private fun lay(a: HomeActivity) {
        val d = a.window.decorView
        d.measure(View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY))
        d.layout(0, 0, 1920, 1080)
        idle()
    }
    private fun HomeActivity.key(vararg keys: Int) = keys.forEach { k ->
        now()
        for (act in listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) dispatchKeyEvent(KeyEvent(act, k))
        // the buttons are let through one by one, as slowly as a hand presses them
        idle()
    }
    /** Robolectric's activities do not know by themselves where the focus is. */
    private fun HomeActivity.now(): View? = window.decorView.findFocus().also { shadowOf(this).setCurrentFocus(it) }
    private val HomeActivity.at get() = (now() as? MetroTile)?.id
    private fun HomeActivity.tile(id: String) = rootView.findViewWithTag<MetroTile>("tile:$id")
    private fun HomeActivity.arrange(id: String) {
        tile(id).requestFocus()
        metro.javaClass.getDeclaredMethod("carry", String::class.java).apply { isAccessible = true }.invoke(metro, id)
        idle()
    }

    @Test fun steered() {
        val a = home().get()
        assertEquals(View.VISIBLE, a.metro.box!!.visibility)
        assertEquals(View.GONE, a.bottom.visibility)
        assertEquals(View.GONE, a.backdrop.visibility)
        assertEquals("np", a.at)
        a.key(KeyEvent.KEYCODE_DPAD_RIGHT)
        assertEquals("cameras", a.at)
        a.key(KeyEvent.KEYCODE_DPAD_DOWN)
        assertEquals("today", a.at)
        a.key(KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_RIGHT)
        assertEquals("act:scene.film", a.at)
        a.key(KeyEvent.KEYCODE_DPAD_UP)
        assertTrue(a.isInside(a.now()!!, a.topButtons))
        // along the top row the cursor does not fall onto the wall, and Down goes back where it was
        a.key(KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_DOWN)
        assertEquals("act:scene.film", a.at)
    }

    @Test fun arrangedAndKept() {
        val c = home()
        val a = c.get()
        a.arrange("act:scene.film")
        a.key(KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_DPAD_LEFT)
        assertTrue(a.metro.arranging)
        a.key(KeyEvent.KEYCODE_BACK)
        assertFalse(a.metro.arranging)
        val kept = Config.load(ctx).metroTiles
        assertTrue(kept.toString(), "act:scene.film|b" in kept)
        val x = a.tile("act:scene.film").layoutParams.let { (it as android.widget.FrameLayout.LayoutParams).leftMargin to it.topMargin }
        c.pause().stop().destroy()
        // the same wall the next time
        val b = home().get()
        assertEquals(x, b.tile("act:scene.film").layoutParams.let { (it as android.widget.FrameLayout.LayoutParams).leftMargin to it.topMargin })
    }

    @Test fun thereAndBack() {
        val c = home()
        val a = c.get()
        c.pause()
        ConfigStore.edit(ctx) { it.put("home_look", "standard") }
        c.resume(); idle(); lay(a)
        assertEquals(View.GONE, a.metro.box!!.visibility)
        assertEquals(View.VISIBLE, a.bottom.visibility)
        assertEquals(View.VISIBLE, a.backdrop.visibility)
        assertEquals(android.widget.LinearLayout.VERTICAL, a.clockCol.orientation)
        assertFalse(a.now() is MetroTile)
        c.pause()
        ConfigStore.edit(ctx) { it.put("home_look", "metro"); it.put("metro_picture", true) }
        c.resume(); idle(); lay(a)
        assertEquals(View.VISIBLE, a.metro.box!!.visibility)
        assertEquals(View.VISIBLE, a.backdrop.visibility)
        assertTrue(a.now() is MetroTile)
    }
}

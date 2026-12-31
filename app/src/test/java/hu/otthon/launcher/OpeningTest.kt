package hu.otthon.launcher

import android.os.Looper
import android.provider.Settings
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import hu.otthon.launcher.home.Opening
import hu.otthon.launcher.ui.Reveal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.Config as Sdk
import java.io.File
import java.time.Duration

/** The start screen: once for each start of the TV, gone by itself or at a button. */
@RunWith(RobolectricTestRunner::class)
@Sdk(sdk = [28], qualifiers = "w960dp-h540dp-land-television-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class OpeningTest {
    private val ctx get() = RuntimeEnvironment.getApplication()
    private fun boot(n: Int) = Settings.Global.putInt(ctx.contentResolver, Settings.Global.BOOT_COUNT, n)
    private fun idle(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))
    private fun find(v: View): Reveal? = v as? Reveal ?: (v as? ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { find(g.getChildAt(it)) } }

    private fun shot(v: View, name: String) {
        val b = android.graphics.Bitmap.createBitmap(1920, 1080, android.graphics.Bitmap.Config.ARGB_8888)
        v.draw(android.graphics.Canvas(b))
        val dir = System.getenv("CINEMA_SHOTS") ?: return
        File(dir, "$name.png").outputStream().use { b.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
    }

    @org.junit.Before fun remote() = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().setInTouchMode(false)

    @Test
    fun oncePerStart() {
        assertNull("the TV does not say", Opening.ifDue(ctx))
        boot(5)
        assertNotNull(Opening.ifDue(ctx))
        assertNull(Opening.ifDue(ctx))
        boot(6)
        assertNotNull(Opening.ifDue(ctx))
    }

    @Test
    fun opensByItself() {
        boot(1)
        val a = Robolectric.buildActivity(HomeActivity::class.java).setup().get()
        val v = a.window.decorView
        assertNotNull(find(v))
        shot(v, "start-1")
        // the door half way: the test's clock jumps over the animation's frames
        find(v)!!.gone = 0.45f
        shot(v, "start-2")
        idle(3000)
        assertNull(find(v))
        shot(v, "start-3")
    }

    @Test
    fun aButtonOnlyEndsIt() {
        boot(1)
        val a = Robolectric.buildActivity(HomeActivity::class.java).setup().get()
        val before = a.currentFocus
        a.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT))
        assertNull(find(a.window.decorView))
        assertEquals(before, a.currentFocus)
    }

    @Test
    fun theNameOnTheSettings() {
        val a = Robolectric.buildActivity(SettingsActivity::class.java).setup().get()
        idle(500)
        shot(a.window.decorView, "settings")
    }

    /** The quick settings' button wears the launcher's mark, in both of its styles and on the cursor's light. */
    @Test
    fun theMarkOnTheQuickSettings() {
        for (opening in listOf(true, false)) {
            hu.otthon.launcher.base.Config.load(ctx)
            hu.otthon.launcher.base.ConfigStore.edit(ctx) { it.put("button_expand", opening) }
            val a = Robolectric.buildActivity(HomeActivity::class.java).setup().get()
            val b = a.gearButton!!
            val icon = b as? android.widget.ImageView ?: (b as ViewGroup).getChildAt(0) as android.widget.ImageView
            org.junit.Assert.assertTrue(icon.drawable is hu.otthon.launcher.ui.BrandMark)
            a.rootView.findViewWithTag<View>("slot:apps")?.requestFocus()
            idle(600)
            shot(a.window.decorView, "mark-$opening")
            org.junit.Assert.assertTrue(b.requestFocus())
            idle(600)
            shot(a.window.decorView, "mark-$opening-focused")
        }
    }

    private fun library(title: String? = null) = Robolectric.buildActivity(MediaActivity::class.java,
        android.content.Intent().apply { if (title != null) putExtra("title", title) }).setup().get()

    @Test
    fun theCurtainPartsInFrontOfTheLibrary() {
        val v = library().window.decorView
        for ((i, p) in listOf(0f, 0.3f, 0.6f, 0.85f).withIndex()) { find(v)!!.gone = p; shot(v, "curtain-$i") }
        idle(5000)
        assertNull(find(v))
    }

    @Test
    fun aButtonDrawsTheCurtainAside() {
        val a = library()
        // the OK that opened the library comes up only here
        a.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_CENTER))
        assertNotNull(find(a.window.decorView))
        a.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_DOWN))
        assertNull(find(a.window.decorView))
    }

    @Test
    fun noCurtainStraightToATitle() = assertNull(find(library("x").window.decorView))
}

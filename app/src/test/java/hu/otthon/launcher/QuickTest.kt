package hu.otthon.launcher

import android.os.Looper
import android.view.KeyEvent
import hu.otthon.launcher.home.LampSlider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config as Sdk
import java.time.Duration

/** The quick settings' lamp sliders. */
@RunWith(RobolectricTestRunner::class)
@Sdk(sdk = [28])
class QuickTest {
    @Test fun oneMessageAfterThePresses() {
        val act = Robolectric.buildActivity(android.app.Activity::class.java).setup().get()
        val told = ArrayList<Pair<Int, Int>>()
        val s = LampSlider(act, "Lamp", true).apply { onSet = { pct, by -> told.add(pct to by) } }
        act.setContentView(s)
        shadowOf(Looper.getMainLooper()).idle()
        s.show(30)
        val right = KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT)
        repeat(3) { s.onKeyDown(KeyEvent.KEYCODE_DPAD_RIGHT, right) }
        assertEquals(45, s.pct)
        assertEquals(emptyList<Any>(), told)
        // an old answer does not pull the slider back
        s.show(30)
        assertEquals(45, s.pct)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(400))
        assertEquals(listOf(45 to 15), told)
        // the panel closes right after a press: still sent
        s.onKeyDown(KeyEvent.KEYCODE_DPAD_RIGHT, right)
        act.setContentView(android.view.View(act))
        assertEquals(listOf(45 to 15, 50 to 5), told)
    }

    /** On a glass panel the rows let through what is under them: the cursor's light must stay around them. */
    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    @Test fun theLightStaysBehindNoWords() {
        val act = Robolectric.buildActivity(android.app.Activity::class.java).setup().get()
        val host = android.widget.FrameLayout(act).apply { setBackgroundColor(0xFF000000.toInt()) }
        val row = android.view.View(act).apply { isFocusable = true; isFocusableInTouchMode = true; setBackgroundColor(0x1AFFFFFF) }
        host.addView(row, android.widget.FrameLayout.LayoutParams(300, 40).apply { leftMargin = 60; topMargin = 100 })
        hu.otthon.launcher.ui.FocusGlide.install(host)
        hu.otthon.launcher.ui.FocusGlide.shape(row, 10f)
        hu.otthon.launcher.ui.FocusGlide.glow(row, lights = false)
        act.setContentView(host)
        shadowOf(Looper.getMainLooper()).idle()
        row.requestFocus()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(600))
        host.viewTreeObserver.dispatchOnPreDraw()
        val b = android.graphics.Bitmap.createBitmap(host.width, host.height, android.graphics.Bitmap.Config.ARGB_8888)
        host.draw(android.graphics.Canvas(b))
        fun light(x: Int, y: Int) = android.graphics.Color.green(b.getPixel(x, y))
        assertTrue("dark behind the words: ${light(210, 120)}", light(210, 120) < 60)
        assertTrue("lit around the row: ${light(210, 146)}", light(210, 146) > 60)
    }
}

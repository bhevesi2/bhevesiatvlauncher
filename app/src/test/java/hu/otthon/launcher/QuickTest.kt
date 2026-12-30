package hu.otthon.launcher

import android.os.Looper
import android.view.KeyEvent
import hu.otthon.launcher.home.LampSlider
import org.junit.Assert.assertEquals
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
}

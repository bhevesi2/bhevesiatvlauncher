package hu.otthon.launcher

import hu.otthon.launcher.tv.ButtonWatch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** The button service ended by Android for want of memory: the remote must not wait minutes for it. */
@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [28, 34])
class ButtonWatchTest {
    private val judge = ButtonWatch.Judge()

    /** The times (s) at which the service is switched off and on, looked at every 3 seconds. */
    private fun tries(from: Int, to: Int, listed: Boolean = true, alive: Boolean = false) =
        (from..to step 3).filter { judge.rebind(it * 1000L, listed, alive) }

    @Test fun backWithinSecondsWhenItDied() {
        assertEquals(emptyList<Int>(), tries(0, 60, alive = true))
        assertEquals(listOf(66), tries(63, 90))
        // and the next time as quickly
        assertEquals(emptyList<Int>(), tries(93, 120, alive = true))
        assertEquals(listOf(126), tries(123, 130))
    }

    @Test fun patientWhileTheTvStartsIt() {
        assertEquals(emptyList<Int>(), tries(0, 24))
        assertEquals(emptyList<Int>(), tries(27, 60, alive = true))
    }

    @Test fun aLauncherStartedLaterSeesItToo() {
        assertEquals(listOf(27), tries(0, 54))
    }

    @Test fun leftAloneWhenSwitchedOff() {
        tries(0, 9, alive = true)
        assertEquals(emptyList<Int>(), tries(12, 600, listed = false))
    }

    @Test fun lessAndLessOftenWhenItDoesNotHelp() {
        tries(0, 9, alive = true)
        val t = tries(12, 24 * 3600)
        assertTrue("$t", t.size < 60)
        assertTrue(t.zipWithNext { a, b -> b - a }.last() >= 1800)
    }

    @Test fun theLockTells() {
        val ctx = RuntimeEnvironment.getApplication()
        assertFalse(ButtonWatch.alive(ctx))
        ButtonWatch.hold(ctx)
        assertTrue(ButtonWatch.alive(ctx))
        ButtonWatch.letGo()
        assertFalse(ButtonWatch.alive(ctx))
    }
}

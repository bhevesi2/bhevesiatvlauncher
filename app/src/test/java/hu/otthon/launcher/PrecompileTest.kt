package hu.otthon.launcher

import android.app.ActivityManager
import android.content.Context
import android.os.Looper
import android.os.PowerManager
import hu.otthon.launcher.base.LowRam
import hu.otthon.launcher.tv.Precompile
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import java.time.Duration

/** After an update the launcher is compiled only on a sleeping TV: done in front of someone it took the Sony's memory and its remote. */
@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [28, 34])
class PrecompileTest {
    private val ctx get() = RuntimeEnvironment.getApplication()
    private val compile = Precompile.compile
    private val ripe = Precompile.ripe
    private val end = Precompile.end
    private var compiled = 0
    private var ended = 0

    @Before fun start() {
        Precompile.compile = { compiled++; true }
        Precompile.ripe = { true }
        Precompile.end = { ended++ }
        memory(900)
    }

    @After fun stop() {
        idle(Precompile.SETTLE_MS)
        Precompile.compile = compile; Precompile.ripe = ripe; Precompile.end = end
    }

    private fun memory(mb: Long) = shadowOf(ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager)
        .setMemoryInfo(ActivityManager.MemoryInfo().apply { availMem = mb * 1024 * 1024; totalMem = 2048L * 1024 * 1024 })

    private fun screen(on: Boolean) {
        shadowOf(ctx.getSystemService(Context.POWER_SERVICE) as PowerManager).setIsInteractive(on)
        if (!on) Precompile.onSleep(ctx)
    }

    /** The time passes, and what runs in the background gets its turn. */
    private fun idle(ms: Long) {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))
        repeat(20) { Thread.sleep(10); shadowOf(Looper.getMainLooper()).idle() }
    }

    @Test fun neverWhileSomeoneIsThere() {
        screen(true)
        Precompile.afterUpdate(ctx)
        idle(30 * 60_000L)
        assertEquals(0, compiled)
        // off and on again at once
        screen(false); idle(5000); screen(true); idle(Precompile.SETTLE_MS)
        assertEquals(0, compiled)
    }

    @Test fun onceAsleepThenStartedAgain() {
        Precompile.afterUpdate(ctx)
        screen(false); idle(Precompile.SETTLE_MS + 1000)
        assertEquals(1, compiled)
        assertEquals(1, ended)
        screen(true); screen(false); idle(Precompile.SETTLE_MS + 1000)
        assertEquals(1, compiled)
        assertEquals(1, ended)
    }

    @Test fun waitsForMemoryAndForUse() {
        Precompile.afterUpdate(ctx)
        memory(300)
        screen(false); idle(Precompile.SETTLE_MS + 1000)
        assertEquals(0, compiled)
        memory(900); screen(true)
        Precompile.ripe = { false }
        screen(false); idle(Precompile.SETTLE_MS + 1000)
        assertEquals(0, compiled)
        Precompile.ripe = { true }; screen(true)
        screen(false); idle(Precompile.SETTLE_MS + 1000)
        assertEquals(1, compiled)
    }

    @Test fun givesUpAfterThreeFailures() {
        Precompile.compile = { compiled++; false }
        Precompile.afterUpdate(ctx)
        repeat(5) { screen(true); screen(false); idle(Precompile.SETTLE_MS + 1000) }
        assertEquals(3, compiled)
        assertEquals(0, ended)
    }

    @Test fun sparingOnTheSmallerTvs() {
        assertEquals("speed", Precompile.mode(LowRam.HIGH))
        assertEquals("speed-profile", Precompile.mode(LowRam.MEDIUM))
        assertEquals("speed-profile", Precompile.mode(LowRam.LOW))
    }
}

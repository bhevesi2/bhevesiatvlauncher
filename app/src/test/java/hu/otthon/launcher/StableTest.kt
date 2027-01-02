package hu.otthon.launcher

import android.os.Looper
import hu.otthon.launcher.base.BlackBox
import hu.otthon.launcher.base.MemoryGuard
import hu.otthon.launcher.base.Prefs
import hu.otthon.launcher.core.Memory
import hu.otthon.launcher.media.Frames
import hu.otthon.launcher.media.NasStore
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import java.io.File

/** The memory guard and the black box. */
@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [28])
class StableTest {
    private val ctx get() = RuntimeEnvironment.getApplication()
    private val log = BlackBox.log
    private val restart = MemoryGuard.restart
    private lateinit var nas: FolderShelf
    private var restarts = 0

    @Before fun start() {
        nas = shelf(ctx)
        BlackBox.forget()
        BlackBox.log = { "the TV's log\nGET /api?access_token=abc123 Authorization: Bearer xyz.789" }
        MemoryGuard.restart = { restarts++ }
    }

    @After fun stop() {
        act(Memory.Level.CALM, 100)
        BlackBox.settle()
        BlackBox.log = log; MemoryGuard.restart = restart
        NasStore.shelf = null; NasStore.forget()
    }

    private fun act(level: Memory.Level, own: Int, ours: Boolean = true) {
        MemoryGuard.act(ctx, level, Memory.Sample(own, 1500, 900, 150, false), ours)
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun boxes() = File(nas.dir, "logs").listFiles().orEmpty().filter { it.name.startsWith("blackbox-") }

    @Test fun savedOnTheNetworkStorageWithoutSecrets() {
        BlackBox.line("a line before")
        BlackBox.save(ctx, "buttons", "the button service is gone")
        BlackBox.save(ctx, "buttons", "again")
        BlackBox.settle()
        val text = boxes().single().readText()
        assertTrue(text, "the button service is gone" in text && "a line before" in text && "the TV's log" in text)
        assertFalse(text, "abc123" in text || "xyz.789" in text)
        assertTrue(boxes().single().name.endsWith("-buttons.txt"))
    }

    @Test fun aCrashIsToldByTheNextStart() {
        BlackBox.due(ctx, "crash", "java.lang.IllegalStateException: x")
        BlackBox.look(ctx)
        BlackBox.settle()
        assertTrue("IllegalStateException" in boxes().single().readText())
        BlackBox.look(ctx)
        BlackBox.settle()
        assertEquals(1, boxes().size)
    }

    @Test fun theOldestGo() {
        repeat(60) { nas.write("logs\\" + BlackBox.name(ctx, 1_700_000_000_000L + it * 60_000L, "old"), byteArrayOf(1)) }
        nas.write("logs\\player-x.log", byteArrayOf(1))
        BlackBox.save(ctx, "stall", "x")
        BlackBox.settle()
        assertEquals(40, boxes().size)
        assertTrue(boxes().any { it.name.endsWith("-stall.txt") })
        assertTrue(nas.at("logs/player-x.log").exists())
    }

    @Test fun workStopsWhenMemoryRunsShort() {
        Frames.busyWhy(ctx)
        Frames.stop = false
        act(Memory.Level.TIGHT, 300)
        assertEquals("memory running short", Frames.busyWhy(ctx))
        assertFalse(MemoryGuard.goOn(0))
        assertFalse(Frames.stop)
        act(Memory.Level.SHORT, 500)
        assertTrue(Frames.stop)
        act(Memory.Level.CALM, 120)
        assertEquals(null, Frames.busyWhy(ctx))
        assertTrue(MemoryGuard.goOn(0))
        BlackBox.settle()
        assertEquals(1, boxes().size)
    }

    @Test fun startsAnewOnceOnly() {
        Prefs.of(ctx).edit().remove("memory_restart_at").commit()
        act(Memory.Level.LAST, 900)
        act(Memory.Level.LAST, 950)
        assertEquals(1, restarts)
    }

    @Test fun anotherAppsShortageLeavesNoBox() {
        act(Memory.Level.SHORT, 120, ours = false)
        BlackBox.settle()
        assertEquals(0, boxes().size)
    }
}

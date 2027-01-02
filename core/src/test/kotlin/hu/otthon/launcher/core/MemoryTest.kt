package hu.otthon.launcher.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException

class MemoryTest {
    private fun s(own: Int, free: Int = 900, space: Int = 1500, wide: Boolean = false) = Memory.Sample(own, space, free, 150, wide)
    private fun judge() = Memory.Judge(Memory.budget(1))

    @Test fun inUseNothingHappens() {
        val j = judge()
        repeat(50) { assertEquals(Memory.Level.CALM, j.look(s(140))) }
    }

    @Test fun oneBigPictureIsNotShortage() {
        val j = judge()
        assertEquals(Memory.Level.CALM, j.look(s(300)))
        assertEquals(Memory.Level.CALM, j.look(s(140)))
        j.look(s(300))
        assertEquals(Memory.Level.TIGHT, j.look(s(300)))
    }

    @Test fun whatRunsAwayIsStoppedStepByStep() {
        val j = judge()
        assertEquals(Memory.Level.SHORT, j.look(s(700)))
        assertEquals(Memory.Level.SHORT, j.look(s(800)))
        assertEquals(Memory.Level.LAST, j.look(s(900)))
        // given back in between: no new start
        assertEquals(Memory.Level.CALM, j.look(s(140)))
        assertEquals(Memory.Level.SHORT, j.look(s(700)))
    }

    @Test fun anotherAppsShortageIsNotOurs() {
        val j = judge()
        assertEquals(Memory.Level.SHORT, j.look(s(140, free = 100)))
        assertFalse(j.ours(s(140, free = 100)))
        assertEquals(Memory.Level.TIGHT, j.look(s(140, free = 200)))
    }

    /** The Sony had 1264 MB free as the launcher stopped: a 32-bit program runs out of addresses. */
    @Test fun addressesRunOut() {
        val j = judge()
        assertEquals(Memory.Level.SHORT, j.look(s(140, free = 1264, space = 2900)))
        assertTrue(j.ours(s(140, free = 1264, space = 2900)))
        assertEquals(Memory.Level.CALM, j.look(s(140, free = 1264, space = 9000, wide = true)))
    }

    @Test fun answersHaveAnEnd() {
        assertEquals(100_000, Scan.read(ByteArrayInputStream(ByteArray(100_000)), 100_000).size)
        try { Scan.read(ByteArrayInputStream(ByteArray(100_001)), 100_000); fail() } catch (e: IOException) { }
    }

    @Test fun everyPlaceIsFound() {
        val out = ArrayList<String>()
        Scan.each(Regex("'([^']+)'"), "a 'b' c 'd'") { out.add(it.group(1)) }
        assertEquals(listOf("b", "d"), out)
    }

    /** Kotlin's findAll copies the whole text for every match on Android: gigabytes for a long list ([Scan.each]). */
    @Test fun nobodyUsesFindAll() {
        val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle.kts").exists() }
        val bad = listOf("app/src/main", "core/src/main").flatMap { File(root, it).walkTopDown().filter { f -> f.extension == "kt" && f.readText().contains(".findAll(") } }
        assertEquals(emptyList<File>(), bad)
    }
}

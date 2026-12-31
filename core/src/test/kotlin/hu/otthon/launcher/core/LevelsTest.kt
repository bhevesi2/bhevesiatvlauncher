package hu.otthon.launcher.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LevelsTest {
    @Test
    fun bothSidesAreReadOnTheirOwn() {
        // left at full scale, right 20 dB (40 half decibels) lower
        val l = Levels.of("c8a0".repeat(50))!!
        assertEquals(1f, l.at(1.0, 0), 0.001f)
        assertEquals(0.1f, l.at(1.0, 1), 0.001f)
        assertEquals(0f, l.at(5.1, 0), 0f)
        assertEquals(0f, l.at(-1.0, 0), 0f)
    }

    @Test
    fun quietMusicMovesTheNeedlesAsWell() = assertEquals(1f, Levels.of("7878".repeat(50))!!.at(1.0, 0), 0.001f)

    @Test
    fun nothingKnownIsNothing() {
        assertNull(Levels.of(""))
        assertNull(Levels.of(FloatArray(0), 200.0))
    }

    @Test
    fun thePeaksStandInForTheLevels() {
        val l = Levels.of(floatArrayOf(1f, 1f, 1f, 1f), 40.0)!!
        assertEquals(1f, l.at(20.0, 0), 0.001f)
        assertEquals(l.at(20.0, 0), l.at(20.0, 1), 0f)
    }

    /** The standard of the VU meter: 99 % in 0.3 s, over it by 1 to 1.5 %; also when a weak TV draws 20 pictures a second. */
    @Test
    fun theNeedleIsThatOfARealMeter() {
        for (frame in listOf(1 / 60f, 1 / 30f, 1 / 20f)) {
            val n = Needle()
            var there = 0f
            var top = 0f
            var t = 0f
            while (t < 1f) {
                n.move(0.7f, frame)
                t += frame
                if (there == 0f && n.at >= 0.693f) there = t
                top = maxOf(top, n.at)
            }
            assertTrue("$there", there in 0.24f..0.34f)
            assertTrue("$top", top / 0.7f in 1.005f..1.02f)
            assertEquals(0.7f, n.at, 0.002f)
        }
    }

    @Test
    fun zeroVuIsAtSevenTenths() = assertEquals(0.708f, Levels.deflectionOfVu(0f), 0.001f)
}

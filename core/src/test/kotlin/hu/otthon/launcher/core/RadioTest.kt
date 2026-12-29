package hu.otthon.launcher.core

import org.junit.Assert.*
import org.junit.Test

class RadioTest {
    private fun s(name: String, city: String = "", lon: Double? = null, country: String = "Hungary") = Station("http://x/$name", name, city = city, lon = lon, country = country)

    @Test
    fun theAirStandsByFrequency() {
        val t = Strip.of(Tower("Budapest", emptyList(), listOf(Wave(105.3, "Bartók", "", null), Wave(88.1, "Info", "", s("Info")), Wave(107.8, "Kossuth", "", s("Kossuth")))))
        assertTrue(t.air)
        assertEquals(listOf("Info", "Bartók", "Kossuth"), t.spots.map { it.name })
        assertEquals(1, t.nearest(Strip.xOf(105.0)))
        assertEquals(2, t.find("http://x/Kossuth"))
        assertEquals(-1, t.find("http://x/none"))
        assertEquals("105.3 Bartók", t.spots[1].key)
        assertEquals(listOf(0..2), t.groups)
    }

    @Test
    fun theInternetStandsFromWestToEast() {
        val t = Strip.of(listOf(s("Tokyo", "Tokyo", 139.7), s("Nowhere", country = ""), s("Kossuth", "Budapest", 19.05), s("KEXP", "Seattle", -122.3), s("Bartók", "Budapest", 19.03), s("Kossuth", "Budapest", 19.05)), "Place not known") { it.country }
        assertEquals(listOf("KEXP", "Bartók", "Kossuth", "Tokyo", "Nowhere"), t.spots.map { it.name })
        assertEquals("Place not known", t.spots.last().place)
        assertEquals(listOf(0..0, 1..2, 3..3, 4..4), t.groups)
        assertTrue(t.spots.zipWithNext().all { (a, b) -> b.x - a.x >= 128f })
        assertTrue(Strip.of(emptyList(), "") { "" }.groups.isEmpty())
    }

    @Test
    fun namesDoNotTouch() {
        val t = Strip.of(Tower("B", emptyList(), (0 until 12).map { Wave(88.0 + it * .4, "S$it", "", null) }))
        val h = t.heights(3, 40f, 10f) { 130f }
        for (r in 0 until 3) {
            val on = t.spots.indices.filter { h.row[it] == r }
            for ((a, b) in on.zipWithNext()) if (!h.bare[a] && !h.bare[b]) assertTrue(t.spots[b].x - t.spots[a].x >= 140f)
        }
        assertTrue(h.row.toSet().size == 3)
    }

    @Test
    fun words() {
        assertTrue(Radio.named("Petőfi Rádió", "radio petofi"))
        assertFalse(Radio.named("Petőfi Rádió", "kossuth"))
        assertTrue(Radio.named("anything", ""))
        assertEquals("BR", Radio.initials("Bartók Rádió"))
        assertEquals("?", Radio.initials("…"))
        assertEquals("Jazz", Radio.kind("jazz"))
        assertEquals("polka", Radio.kind("polka"))
        assertEquals("One is here.", Radio.shorten("One is here. Two is a long one that does not fit.", 20))
        assertEquals("Short", Radio.shorten("Short", 20))
    }
}

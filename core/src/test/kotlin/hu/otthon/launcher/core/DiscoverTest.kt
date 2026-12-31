package hu.otthon.launcher.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DiscoverTest {
    private val genres = listOf("Rock", "Jazz", "Classical", "Pop", "Folk", "Blues", "Metal", "Soul", "Disco", "Latin", "")
    private fun library(n: Int) = List(n) { i ->
        MapAlbum(i + 1, "Album $i", "Artist ${i % 37}", "", genres[(Discover.noise(i) * Discover.noise(i + 9) * genres.size).toInt()], if (i % 40 == 7) 0 else 1955 + (Discover.noise(i * 3) * 70).toInt())
    }

    private fun river(n: Int) = River(library(n), "Other", "None")

    @Test
    fun everyAlbumFloatsInItsOwnCurrent() {
        for (n in intArrayOf(1, 2, 30, 4000)) {
            val r = river(n)
            assertEquals(n, r.albums.map { it.id }.toSet().size)
            assertTrue(r.currents.size <= 8)
            val e = FloatArray(r.currents.size + 1)
            for (i in r.albums.indices) {
                r.edges(r.x[i], e)
                assertTrue(r.y[i] > e[r.current[i]] - .1f && r.y[i] < e[r.current[i] + 1] + .1f)
                assertTrue(e.last() - e.first() <= r.width + .01f)
                val year = r.years.first { r.x[i] >= it.from && r.x[i] < it.to }
                assertEquals(r.albums[i].year, year.year)
            }
        }
    }

    @Test
    fun noTwoAlbumsOfTheRiverLieOnEachOther() {
        val r = river(600)
        for (i in r.albums.indices) for (j in i + 1 until r.albums.size) {
            if (r.x[j] - r.x[i] > 1.2f) break
            assertTrue("$i $j", Math.hypot((r.x[i] - r.x[j]).toDouble(), (r.y[i] - r.y[j]).toDouble()) > .55)
        }
    }

    @Test
    fun theArrowsReachEveryAlbumOfTheRiver() {
        for (n in intArrayOf(5, 60, 900)) {
            val r = river(n)
            reach(n, 0) { i, w -> r.step(i, w) }
            assertTrue(r.step(0, Way.RIGHT) != 0)
            assertEquals(0, r.yearFrom(0, -1))
            assertEquals(r.years.last().year, r.albums[r.yearFrom(0, 999)].year)
        }
    }

    @Test
    fun theArrowsReachEveryStar() {
        val s = Sky(LibraryMap(library(400), listOf(9, 3, 9999)), "Other", "None")
        assertEquals(400, s.albums.size)
        reach(400, 0) { i, w -> s.step(i, w) }
        reach(s.genres.size, 0) { i, w -> s.stepGenre(i, w) }
        assertEquals(listOf(3, 9), s.heard.map { s.albums[it].id })
        for (i in s.albums.indices) { val g = s.genres[s.genreOf(i)]; assertTrue(Math.hypot((s.x[i] - g.x).toDouble(), (s.y[i] - g.y).toDouble()) <= g.r) }
    }

    /** From the first place the arrows lead to all others. */
    private fun reach(n: Int, from: Int, step: (Int, Way) -> Int) {
        val seen = hashSetOf(from)
        val open = ArrayDeque(listOf(from))
        while (open.isNotEmpty()) { val i = open.removeFirst(); for (w in Way.entries) step(i, w).let { if (it >= 0 && seen.add(it)) open.add(it) } }
        assertEquals(n, seen.size)
    }

    @Test
    fun anEmptyLibraryIsNoTrouble() {
        val r = River(emptyList(), "Other", "None")
        assertEquals(-1, r.step(0, Way.LEFT))
        assertEquals(0, Sky(LibraryMap(emptyList(), listOf(1)), "Other", "None").albums.size)
        assertEquals(-1, Rim(emptyList()).step(0, 1))
        assertEquals(-1, Rim(emptyList()).letterFrom(0, 1))
    }

    @Test
    fun theRimGoesByArtist() {
        val a = Discover.byArtist(listOf("The Beatles", "ABBA", "Cream", "Björk", "abba").mapIndexed { i, n -> MapAlbum(i, "t$i", n, "", "", 1990 - i) })
        assertEquals(listOf("abba", "ABBA", "The Beatles", "Björk", "Cream"), a.map { it.artist })
        val rim = Rim(a)
        assertEquals(2, rim.letterFrom(0, 1))
        assertEquals(4, rim.letterFrom(3, 1))
        assertEquals(2, rim.letterFrom(4, -1))
        assertEquals(0, rim.letterFrom(3, -1))
        assertEquals(0, rim.step(0, -1))
        val ring = Rim(library(30))
        assertEquals(29, ring.step(0, -1))
        assertEquals(-1f, ring.apart(29, 0f), 0f)
    }

    @Test
    fun theRowOfCovers() {
        val a = listOf("Abba" to 1980, "Ákos" to 2001, "The Beatles" to 1967, "Björk" to 0, "Cream" to 1967).mapIndexed { i, (n, y) -> MapAlbum(i, "t${9 - i}", n, "", "", y) }.shuffled(kotlin.random.Random(1))
        val by = Flip(a, Flip.Order.ARTIST, 1)
        assertEquals(listOf("Abba", "Ákos", "The Beatles", "Björk", "Cream"), by.albums.map { it.artist })
        assertEquals("an accent is the same letter", 2, by.jump(0, 1))
        assertEquals(4, by.jump(3, 1))
        assertEquals(2, by.jump(4, -1))
        assertEquals("the ends hold", 4, by.jump(4, 1))
        assertEquals(0, by.jump(1, -1))
        assertEquals(listOf(2001, 1980, 1967, 1967, 0), Flip(a, Flip.Order.YEAR, 1).albums.map { it.year })
        assertEquals("Cream", Flip(a, Flip.Order.TITLE, 1).albums.first().artist)
        val random = Flip(a, Flip.Order.RANDOM, 7)
        assertEquals("the same order again", random.albums, Flip(a, Flip.Order.RANDOM, 7).albums)
        assertEquals(4, random.jump(0, 1))
        assertEquals(-1, Flip(emptyList(), Flip.Order.YEAR, 1).jump(0, 1))
    }
}

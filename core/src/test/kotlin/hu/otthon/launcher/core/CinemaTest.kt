package hu.otthon.launcher.core

import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream

class CinemaTest {
    // ---------- the mix ----------

    @Test
    fun centreGoesToBothSidesAndMoreOfItWhenTheTalkIsWanted() {
        fun talk(mode: String): Float {
            val out = FloatArray(2)
            Downmix.fold(floatArrayOf(0f, 0f, 0.5f, 0f, 0f, 0f), 1, 6, Downmix.matrix(6, mode), out)
            assertEquals(out[0], out[1], 0f)
            return out[0]
        }
        assertTrue(talk(Downmix.CLEAR) > talk(Downmix.NATURAL))
        assertTrue(talk(Downmix.CLEARER) > talk(Downmix.CLEAR))
    }

    @Test
    fun sidesStayOnTheirSide() {
        for (n in 3..8) {
            val m = Downmix.matrix(n, Downmix.NATURAL)
            assertTrue("$n", m[0][0] > 0f && m[1][0] == 0f && m[1][1] > 0f && m[0][1] == 0f)
            assertEquals("$n: as much on the left as on the right", m[0].sum(), m[1].sum(), 1e-6f)
        }
        val out = FloatArray(2)
        Downmix.fold(floatArrayOf(0f, 0f, 0f, 0f, 0.4f, 0f), 1, 6, Downmix.matrix(6, Downmix.NATURAL), out)
        assertTrue(out[0] > 0f && out[1] == 0f)
    }

    @Test
    fun everythingLoudAtOnceDoesNotClip() {
        val out = FloatArray(2)
        for (mode in listOf(Downmix.NATURAL, Downmix.CLEAR, Downmix.CLEARER)) {
            Downmix.fold(FloatArray(8) { 1f }, 1, 8, Downmix.matrix(8, mode), out)
            assertTrue(out[0] <= 1f && out[1] <= 1f)
        }
    }

    // ---------- the chapters ----------

    private fun el(id: Long, body: ByteArray): ByteArray {
        val o = ByteArrayOutputStream()
        val n = when { id > 0xFFFFFF -> 4; id > 0xFFFF -> 3; id > 0xFF -> 2; else -> 1 }
        for (k in n - 1 downTo 0) o.write((id shr (8 * k)).toInt() and 0xFF)
        // the length in eight bytes, as many programs write it
        o.write(0x01)
        for (k in 6 downTo 0) o.write((body.size.toLong() shr (8 * k)).toInt() and 0xFF)
        o.write(body)
        return o.toByteArray()
    }
    private fun num(id: Long, v: Long) = el(id, ByteArray(8) { (v shr (8 * (7 - it))).toByte() })
    private fun str(id: Long, s: String) = el(id, s.toByteArray())
    private fun atom(s: Long, vararg names: Pair<String, String>) = el(0xB6, num(0x91, s * 1_000_000_000L) +
        names.map { (l, n) -> el(0x80, str(0x85, n) + str(0x437C, l)) }.fold(ByteArray(0)) { a, b -> a + b })

    private fun chapters() = el(0x1043A770, el(0x45B9, atom(0, "eng" to "Opening") + atom(600, "eng" to "The road", "hun" to "Az út") + atom(5400, "eng" to "End Credits")))

    private fun film(index: Boolean): ByteArray {
        val head = el(0x1A45DFA3, str(0x4282, "matroska"))
        val info = el(0x1549A966, ByteArray(300))
        val cluster = el(0x1F43B675, ByteArray(5000))
        if (!index) return head + el(0x18538067, info + chapters() + cluster)
        fun seek(at: Long) = el(0x114D9B74, el(0x4DBB, el(0x53AB, byteArrayOf(0x10, 0x43, 0xA7.toByte(), 0x70)) + num(0x53AC, at)))
        val at = seek(0).size + info.size + cluster.size
        return head + el(0x18538067, seek(at.toLong()) + info + cluster + chapters())
    }

    private fun reads(b: ByteArray, count: IntArray = IntArray(1)) = Reads { at, size ->
        if (at >= b.size) ByteArray(0) else b.copyOfRange(at.toInt(), minOf(b.size, at.toInt() + size)).also { count[0] += it.size }
    }

    @Test
    fun chaptersBeforeThePictureAndBehindIt() {
        for (index in listOf(false, true)) {
            val read = IntArray(1)
            val c = Chapters.mkv(reads(film(index), read))
            assertEquals(listOf(0L, 600_000L, 5_400_000L), c.map { it.at })
            assertEquals(listOf("Opening", "Az út", "End Credits"), c.map { it.name })
            assertTrue("only what it needs", read[0] < 1500)
        }
    }

    @Test
    fun brokenOrOtherFilesHaveNoChapters() {
        assertTrue(Chapters.mkv(reads(ByteArray(0))).isEmpty())
        assertTrue(Chapters.mkv(reads("RIFF....AVI LIST".toByteArray())).isEmpty())
        val f = film(true)
        // cut short, or a byte wrong, anywhere: nothing thrown
        for (n in 0 until f.size step 7) Chapters.mkv(reads(f.copyOf(n)))
        val dice = java.util.Random(1)
        repeat(4000) { val g = f.clone(); repeat(3) { g[dice.nextInt(g.size)] = dice.nextInt().toByte() }; Chapters.mkv(reads(g)) }
    }

    @Test
    fun creditsFromTheChapterElseNearTheEnd() {
        val h = 3_600_000L
        assertEquals(5_400_000L, Chapters.creditsAt(95 * 60_000L, listOf(Chapter(0, "Opening credits"), Chapter(5_400_000L, "End Credits"))))
        // the opening credits are not the end
        assertEquals(h - 120_000, Chapters.creditsAt(h, listOf(Chapter(0, "Opening credits"))))
        assertEquals(20 * 60_000L - 42_000, Chapters.creditsAt(20 * 60_000L, emptyList()))
        assertEquals(Long.MAX_VALUE, Chapters.creditsAt(0, emptyList()))
    }

    // ---------- the small pictures ----------

    @Test
    fun previewsGoToAFileAndBack() {
        val p = Previews(60_000, 4, listOf(byteArrayOf(1, 2), ByteArray(0), byteArrayOf(3)), spread = false)
        val q = Previews.read(p.write())!!
        assertEquals(60_000L, q.stepMs)
        assertFalse(q.whole)
        assertArrayEquals(byteArrayOf(3), q.pictures[2])
        assertEquals(0, q.near(10_000))
        assertEquals("the one beside an empty one", 0, q.near(60_000))
        assertEquals(2, q.near(125_000))
        assertEquals(2, q.near(200_000))
        val b = p.write()
        for (n in 0 until b.size) assertNull(Previews.read(b.copyOf(n)))
    }

    @Test
    fun aQuarterOfThePreviewsCoversTheFilm() {
        for (count in listOf(3, 4, 5, 22, 101, 150)) {
            assertEquals((0 until count).toList(), Previews.order(count).sorted())
            val rough = Previews.order(count).take(Previews.rough(count)).map { byteArrayOf(it.toByte()) }
            val p = Previews.read(Previews(60_000, count, rough).write())!!
            assertTrue(p.spread)
            assertFalse(p.whole)
            for (k in 0 until count) {
                val near = p.near(k * 60_000L) ?: fail("$count: nothing near $k") as Int
                assertTrue(Math.abs(near - k) <= if (k == count - 1) 3 else 2)
                assertEquals("the picture of its own place", near.toByte(), p.picture(near)!![0])
            }
        }
    }

    @Test
    fun previewsAreNeverTooMany() {
        for (m in listOf(1L, 22L, 64L, 66L, 120L, 200L, 600L)) {
            val d = m * 60_000
            assertTrue("$m", Previews.count(d) in 1..Previews.MOST)
            assertTrue("$m: to the end", Previews.count(d) * Previews.step(d) >= d - Previews.step(d))
        }
        assertEquals(0, Previews.count(0))
    }

    // ---------- the library ----------

    private val films = listOf(
        Film("a", "The Matrix", year = 1999, rating = 8.2, genres = listOf("Action", "Sci-Fi"), cast = listOf("Keanu Reeves"), minutes = 136, added = 1, collection = 7),
        Film("b", "The Matrix Reloaded", year = 2003, rating = 7.0, genres = listOf("Action", "Sci-Fi"), cast = listOf("Keanu Reeves"), minutes = 138, added = 5, collection = 7),
        Film("c", "Az ötödik elem", year = 1997, rating = 7.5, genres = listOf("Sci-Fi"), minutes = 126, added = 2, watched = true, played = 10),
        Film("d", "Amélie", year = 2001, rating = 7.9, genres = listOf("Romance"), minutes = 122, added = 3, uhd = true),
        Film("e", "Óriások", series = true, year = 2020, rating = 6.0, genres = listOf("Drama"), minutes = 45, added = 4),
    )

    @Test
    fun filterAndOrder() {
        fun keys(f: FilmFilter) = FilmList.apply(films, f).joinToString("") { it.key }
        assertEquals("bedca", keys(FilmFilter()))
        // without the article, in the Hungarian order
        assertEquals("dabec".toSet(), keys(FilmFilter(sort = FilmSort.TITLE)).toSet())
        assertEquals("d", keys(FilmFilter(sort = FilmSort.TITLE)).take(1))
        assertEquals("ec", keys(FilmFilter(sort = FilmSort.TITLE)).takeLast(2))
        assertEquals("ab", keys(FilmFilter(collection = 7)))
        assertEquals("ba", keys(FilmFilter(genre = "Sci-Fi", unwatched = true)))
        assertEquals("a", keys(FilmFilter(decade = 1990, unwatched = true)))
        assertEquals("d", keys(FilmFilter(uhd = true)))
        assertEquals("e", keys(FilmFilter(longest = 60)))
        assertFalse(FilmFilter(sort = FilmSort.YEAR).on)
        assertEquals(setOf(7L), FilmList.collections(films).keys)
    }

    @Test
    fun similarAndTonight() {
        assertEquals("b", FilmList.similar(films[0], films).first().key)
        assertTrue(FilmList.similar(films[3], films).none { it.key == "e" })
        for (seed in 1L..30L) {
            val t = FilmList.tonight(films, 130, seed)
            assertTrue(t.none { it.watched || it.minutes > 130 })
            assertEquals(setOf("d", "e"), t.map { it.key }.toSet())
        }
        assertEquals(4, FilmList.tonight(films, null, 1).size)
        // a film begun: what is left of it counts
        val begun = films.map { if (it.key == "a") it.copy(started = true, leftMinutes = 40) else it }
        assertTrue(FilmList.tonight(begun, 45, 1).any { it.key == "a" })
    }

    // ---------- where the TVs left off ----------

    @Test
    fun theLatestTvIsRight() {
        val a = mapOf("Filmek\\Alien.mkv" to Watch(1000, 9000, false, 50), "x" to Watch(5, 9, false, 10))
        val b = mapOf("filmek\\alien.mkv" to Watch(0, 9000, true, 70))
        assertEquals(a, WatchLog.read(WatchLog.write(a)))
        val m = WatchLog.merge(listOf(WatchLog.read(WatchLog.write(a)), b), 100)
        assertTrue(m.getValue("filmek\\alien.mkv").watched)
        assertEquals(5L, m.getValue("x").position)
        // a clock years ahead counts as now
        assertEquals(100L, WatchLog.merge(listOf(mapOf("y" to Watch(1, 2, false, 99999))), 100).getValue("y").at)
        assertTrue(WatchLog.read("{broken").isEmpty())
        assertTrue(WatchLog.read("").isEmpty())
    }

    // ---------- a file's fingerprint ----------

    @Test
    fun theFingerprintIsLengthAndBothEnds() {
        val size = 200_000L
        val bytes = ByteArray(size.toInt())
        fun of(b: ByteArray) = FilmHash.of(Reads { at, n -> b.copyOfRange(at.toInt(), minOf(b.size, at.toInt() + n)) }, b.size.toLong())
        assertEquals("%016x".format(size), of(bytes))
        bytes[1] = 1                          // 256, little-endian
        bytes[bytes.size - 8] = 2
        assertEquals("%016x".format(size + 258), of(bytes))
        bytes[100_000] = 9                    // the middle does not count
        assertEquals("%016x".format(size + 258), of(bytes))
        assertNull(of(ByteArray(1000)))
    }
}

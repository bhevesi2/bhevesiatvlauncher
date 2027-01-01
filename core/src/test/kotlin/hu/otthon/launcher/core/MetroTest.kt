package hu.otthon.launcher.core

import hu.otthon.launcher.core.Metro.Offer
import hu.otthon.launcher.core.Metro.Size.*
import hu.otthon.launcher.core.Metro.Way.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MetroTest {
    private val offers = listOf(Offer("n", "apps", MEDIUM), Offer("y", "apps", MEDIUM), Offer("s", "apps", BANNER), Offer("p", "apps", BANNER),
        Offer("np", "now", WIDE), Offer("go", "now", WIDE), Offer("la", "home", MEDIUM), Offer("t1", "home", SMALL))
    private val all = offers.map { it.id }.toSet()
    private fun wall(vararg saved: String) = Metro.read(saved.toList(), offers)
    private fun at(g: List<Metro.Group>, id: String) = Metro.places(g, all).first { it.id == id }.let { Triple(it.group, it.col, it.row) }

    @Test fun firstWall() {
        val g = wall()
        assertEquals(Triple(0, 0, 0), at(g, "n"))
        assertEquals(Triple(0, 0, 2), at(g, "y"))
        assertEquals(Triple(0, 2, 0), at(g, "s"))
        assertEquals(Triple(0, 2, 1), at(g, "p"))
        assertEquals(Triple(1, 0, 2), at(g, "go"))
        assertEquals(4f + Metro.GROUP_GAP, Metro.places(g, all).first { it.id == "np" }.x, 0.001f)
    }

    @Test fun keptAndBack() {
        val g = Metro.hide(Metro.resize(wall(), "n"), "la", true)
        assertEquals(g, Metro.read(Metro.write(g), offers))
        assertTrue(Metro.places(g, all).none { it.id == "la" })
        // a folder's or a package's name may hold anything but the last bar
        assertEquals("a|b", Metro.read(listOf("a|b|m"), emptyList())[0].tiles.single().id)
        // not there now: off the wall, its place kept; new ones at the end of their group
        val later = Metro.read(listOf("#apps", "gone|w", "y|s"), offers)
        assertEquals(listOf("gone", "y", "n", "s", "p"), later[0].tiles.map { it.id })
        assertTrue(Metro.places(later, all).none { it.id == "gone" })
        // rubbish does not stop it
        assertEquals(wall(), wall("", "|", "#nowhere", "x|q"))
    }

    @Test fun noTwoTilesShareASpot() {
        val sizes = Metro.Size.values()
        val many = (0 until 60).map { Offer("t$it", Metro.GROUPS[it % 4], sizes[(it * 7 + it / 4) % 4]) }
        val seen = HashSet<Triple<Int, Int, Int>>()
        for (p in Metro.places(Metro.read(emptyList(), many), many.map { it.id }.toSet())) {
            assertTrue(p.row + p.size.h <= Metro.ROWS)
            for (c in 0 until p.size.w) for (r in 0 until p.size.h) assertTrue(seen.add(Triple(p.group, p.col + c, p.row + r)))
        }
    }

    @Test fun arrows() {
        val p = Metro.places(wall(), all)
        assertEquals("s", Metro.next(p, "n", RIGHT))
        assertEquals("y", Metro.next(p, "n", DOWN))
        assertEquals("np", Metro.next(p, "s", RIGHT))
        assertEquals("go", Metro.next(p, "np", DOWN))
        assertEquals("s", Metro.next(p, "np", LEFT))
        assertNull(Metro.next(p, "n", LEFT))
        assertNull(Metro.next(p, "n", UP))
        assertNull(Metro.next(p, "go", DOWN))
    }

    @Test fun everyTileIsReached() {
        val p = Metro.places(wall(), all)
        val seen = linkedSetOf("n")
        val todo = ArrayDeque(seen)
        while (todo.isNotEmpty()) { val a = todo.removeFirst(); for (w in Metro.Way.values()) Metro.next(p, a, w)?.let { if (seen.add(it)) todo.add(it) } }
        assertEquals(all, seen)
    }

    @Test fun moving() {
        var g = Metro.move(wall(), all, "n", DOWN)
        assertEquals(Triple(0, 0, 2), at(g, "n"))
        g = Metro.move(g, all, "n", UP)
        assertEquals(wall(), g)
        // over to the next group and back
        g = Metro.move(g, all, "s", RIGHT)
        assertEquals("now", g.first { x -> x.tiles.any { it.id == "s" } }.key)
        g = Metro.move(g, all, "s", LEFT)
        assertEquals("apps", g.first { x -> x.tiles.any { it.id == "s" } }.key)
        // at the edge nothing happens
        assertEquals(wall(), Metro.move(wall(), all, "n", LEFT))
    }

    @Test fun whiteReadsOnEveryColour() {
        for (c in listOf(0xFFFFFFFF, 0xFFFFD21F, 0xFF9FE1CB, 0xFF2060FF)) {
            val s = Metro.shade(c.toInt())
            val l = listOf(16 to 0.2126, 8 to 0.7152, 0 to 0.0722).sumOf { (sh, w) -> Math.pow(((s shr sh) and 0xFF) / 255.0, 2.2) * w }
            assertTrue(1.05 / (l + 0.05) >= 4.4)
        }
        assertEquals(0xFF14506B.toInt(), Metro.shade(0xFF14506B.toInt()))
    }
}

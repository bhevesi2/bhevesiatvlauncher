package hu.otthon.launcher.core

import org.junit.Assert.*
import org.junit.Test

class GameCoversTest {
    private val covers = GameCovers(listOf(
        "Blues Brothers, The (1991).png", "Blues Brothers, The - Jukebox Adventure (1993).png", "DOOM (1993).png", "Doom.png",
        "DOOM II (1994).png", "Final DOOM (1996).png", "Grand Theft Auto (1997).png", "Lemmings 2 - The Tribes (1993).png", "Lemmings (1991).png",
        "Alone - One (1992).png", "Alone - Two (1993).png", "Sim City (1989).png", "Tyrian - Full (1995).png", "Command _ Conquer (1995).png",
        "Dune II_ The Building of a Dynasty.png", "Dune (1992).png", "Supaplex (Demo).png", "Supaplex.png", "Sid Meier's Civilization (1991).png"))

    @Test
    fun namesWrittenByHand() {
        assertEquals("Blues Brothers, The (1991).png", covers.find("The Blues Brothers").first())
        assertEquals("Blues Brothers, The - Jukebox Adventure (1993).png", covers.find("blues brothers jukebox adventure").first())
        assertEquals("Grand Theft Auto (1997).png", covers.find("GRAND THEFT AUTO").first())
        assertEquals("DOOM II (1994).png", covers.find("Doom 2").first())
        assertEquals("DOOM II (1994).png", covers.find("Doom II - Hell on Earth").first())
        assertEquals("Sim City (1989).png", covers.find("SimCity").first())
        assertEquals("Dune II_ The Building of a Dynasty.png", covers.find("Dune 2").first())
        assertEquals("Supaplex.png", covers.find("SUPAPLEX").first())
        assertEquals("Sid Meier's Civilization (1991).png", covers.find("Civilization").first())
        assertEquals("Command _ Conquer (1995).png", covers.find("Command & Conquer").first())
        assertEquals("DOOM (1993).png", covers.find("doom", 1993).first())
        assertEquals(listOf("Doom.png", "DOOM (1993).png"), covers.find("doom"))
    }

    @Test
    fun ratherNoneThanAnotherGame() {
        assertEquals("Tyrian - Full (1995).png", covers.find("Tyrian").single())
        assertTrue("two games are called so", covers.find("Alone").isEmpty())
        assertTrue(covers.find("Lemmings 3").isEmpty())
        assertTrue(covers.find("Lemmings - Holiday").isEmpty())
        assertTrue(covers.find("Prehistorik 2").isEmpty())
        assertTrue(covers.find("---").isEmpty())
    }

    @Test
    fun theServersList() {
        val html = """<a href="../">../</a><a href="?C=M">x</a><a href="Blues%20Brothers%2C%20The%20%281991%29.png">Blues Brothers, T..&gt;</a>
            <a href="A+B &amp; C.png">A</a><a href="bad%zz.png">b</a><a href="readme.txt">r</a>"""
        assertEquals(listOf("Blues Brothers, The (1991).png", "A+B & C.png"), GameCovers.files(html))
    }

    @Test
    fun shortNames() {
        assertEquals("Prehistorik 2", GameCovers.fullName("PRE2", "Games\\PRE2.zip"))
        assertEquals("Grand Theft Auto", GameCovers.fullName("GTA", "Games\\GTA"))
        assertEquals("Lotus", GameCovers.fullName("Lotus", "Games\\Lotus"))
        assertEquals(1993, GameCovers.yearOf("Doom (1993).zip"))
    }
}

package hu.otthon.launcher

import hu.otthon.launcher.core.GameCovers
import hu.otthon.launcher.games.Games
import hu.otthon.launcher.media.NasStore
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.io.IOException

/** The covers of the games, looked for on the internet and kept on the Network Storage. */
@RunWith(RobolectricTestRunner::class)
class GameCoverTest {
    private val ctx get() = RuntimeEnvironment.getApplication()
    private val real = Games.fetch
    private lateinit var nas: FolderShelf
    private val png = ByteArray(200).also { it[0] = 0x89.toByte(); it[1] = 'P'.code.toByte() }
    private val asked = ArrayList<String>()
    private val web = HashMap<String, ByteArray>()
    private var online = true

    private fun game(name: String) = Games.Game("id-$name", name, "games", "Games\\$name.zip", "zip", 1, 1, null)

    /** What is being written to the Network Storage is there when this returns. */
    private fun waitFor(name: String) { for (i in 0 until 200) { if (nas.at("covers\\$name").exists()) return; Thread.sleep(10) }; fail("$name was not kept") }

    @Before
    fun start() {
        nas = shelf(ctx)
        Games.forgetBoxes()
        web[GameCovers.FOLDER] = "<a href=\"Blues%20Brothers%2C%20The%20%281991%29.png\">x</a><a href=\"Doom.png\">x</a>".toByteArray()
        Games.fetch = { u -> asked.add(u); if (!online) throw IOException("offline"); web[u] }
    }

    @After
    fun end() { Games.fetch = real; Games.forgetBoxes(); NasStore.shelf = null }

    @Test
    fun theBoxIsFoundAndKept() {
        web[GameCovers.FOLDER + "Blues%20Brothers%2C%20The%20%281991%29.png"] = png
        val g = game("BLUES_BROTHERS")
        assertArrayEquals(png, away { Games.cover(ctx, g) })
        waitFor("${g.id}.img")
        asked.clear()
        assertArrayEquals(png, away { Games.cover(ctx, g) })
        assertTrue("from the Network Storage now", asked.isEmpty())
    }

    @Test
    fun wikipediaWhenThereIsNoBox() {
        web["https://en.wikipedia.org/api/rest_v1/page/summary/Tyrian"] =
            """{"description":"1995 video game","thumbnail":{"source":"https://pic/t.jpg"}}""".toByteArray()
        web["https://pic/t.jpg"] = png
        assertArrayEquals(png, away { Games.cover(ctx, game("Tyrian")) })
    }

    /** Offline is not "no picture": up to build 260 it was kept as that for half a year. */
    @Test
    fun offlineIsNotNoPicture() {
        online = false
        val g = game("Doom")
        assertNull(away { Games.cover(ctx, g) })
        online = true
        Games.forgetBoxes()
        web[GameCovers.FOLDER + "Doom.png"] = png
        assertArrayEquals(png, away { Games.cover(ctx, g) })
    }

    @Test
    fun noPictureIsRememberedUntilAskedAnew() {
        val g = game("Own Game")
        assertNull(away { Games.cover(ctx, g) })
        waitFor("${g.id}.nopicture")
        asked.clear()
        assertNull(away { Games.cover(ctx, g) })
        assertTrue(asked.isEmpty())
        away { Games.forgetCover(ctx, g) }
        away { Games.cover(ctx, g) }
        assertTrue(asked.isNotEmpty())
    }
}

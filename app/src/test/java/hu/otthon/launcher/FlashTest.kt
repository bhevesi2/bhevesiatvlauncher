package hu.otthon.launcher

import android.content.ContentValues
import hu.otthon.launcher.base.Keep
import hu.otthon.launcher.core.Lang
import hu.otthon.launcher.media.FilmPreviews
import hu.otthon.launcher.media.MediaLib
import hu.otthon.launcher.media.NasStore
import hu.otthon.launcher.media.OldFiles
import hu.otthon.launcher.media.PlayerLog
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

/** The TV's own storage is spared: what the launcher collects goes to the Network Storage, what earlier versions left on the TV goes there too. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class FlashTest {
    private val ctx get() = RuntimeEnvironment.getApplication()

    @After fun away() { NasStore.shelf = null; NasStore.forget() }

    private fun put(f: File, vararg b: Byte) = f.apply { parentFile!!.mkdirs() }.writeBytes(b)

    private fun old() {
        put(File(ctx.cacheDir, "media/w342_a.jpg"), 1)
        put(File(ctx.cacheDir, "media/half.tmp"), 1)
        put(File(ctx.noBackupFilesDir, "frames/ab.b.jpg"), 2, 2)
        put(File(ctx.filesDir, "musicinfo/x.json"), 3)
        put(File(ctx.filesDir, "subtitles/0a1b/hu.srt"), 4)
        put(File(ctx.cacheDir, "photos/p"), 5)
        put(File(ctx.cacheDir, "reco/r"), 5)
        put(File(ctx.getExternalFilesDir(null), "nas/wall.jpg"), 5)
        put(File(ctx.getExternalFilesDir(null), "player.log"), 5)
        put(File(ctx.getExternalFilesDir(null), "update.apk"), 5)
        File(ctx.getExternalFilesDir(null), "update.apk").setLastModified(System.currentTimeMillis() - 3600_000L)
    }

    @Test
    fun oldFilesGoToTheNetworkStorage() {
        val nas = shelf(ctx)
        old()
        away { OldFiles.clear(ctx) }
        assertArrayEquals(byteArrayOf(1), nas.at("pictures/w342_a.jpg").readBytes())
        assertArrayEquals(byteArrayOf(2, 2), nas.at("frames/ab.b.jpg").readBytes())
        assertArrayEquals(byteArrayOf(3), nas.at("music/x.json").readBytes())
        assertArrayEquals(byteArrayOf(4), nas.at("subtitles/0a1b/hu.srt").readBytes())
        assertFalse(nas.at("pictures/half.tmp").exists())
        for (f in listOf(File(ctx.cacheDir, "media"), File(ctx.noBackupFilesDir, "frames"), File(ctx.filesDir, "musicinfo"), File(ctx.filesDir, "subtitles"),
            File(ctx.cacheDir, "photos"), File(ctx.cacheDir, "reco"), File(ctx.getExternalFilesDir(null), "nas"),
            File(ctx.getExternalFilesDir(null), "player.log"), File(ctx.getExternalFilesDir(null), "update.apk"))) assertFalse("$f", f.exists())
    }

    @Test
    fun nothingMadeWithWorkIsLostWhileTheNetworkStorageIsAway() {
        NasStore.shelf = { null }
        NasStore.forget()
        old()
        away { OldFiles.clear(ctx) }
        assertTrue(File(ctx.noBackupFilesDir, "frames/ab.b.jpg").exists())
        assertTrue(File(ctx.filesDir, "musicinfo/x.json").exists())
        assertTrue(File(ctx.filesDir, "subtitles/0a1b/hu.srt").exists())
        assertFalse("a copy only", File(ctx.cacheDir, "photos").exists())
    }

    @Test
    fun aKeptFileIsWrittenOnlyWhenItChanged() {
        val f = File(ctx.filesDir, "k.txt").apply { delete() }
        Keep.text(f, "a")
        f.setLastModified(1_000_000L)
        Keep.text(f, "a")
        assertEquals(1_000_000L, f.lastModified())
        Keep.text(f, "b")
        assertEquals("b", f.readText())
    }

    @Test
    fun thePlayersLogIsNotOnTheTv() {
        val nas = shelf(ctx)
        // the TV's name among the others is a setting: made once
        hu.otthon.launcher.media.WatchShare.id(ctx)
        val before = ctx.dataDir.walkTopDown().filter { it.isFile && !it.path.startsWith(nas.dir.path) }.map { it.path }.toSet()
        PlayerLog.w(ctx, "a film")
        away { PlayerLog.end(ctx) }
        assertTrue(nas.at("logs").listFiles().orEmpty().any { "a film" in it.readText() })
        assertEquals(before, ctx.dataDir.walkTopDown().filter { it.isFile && !it.path.startsWith(nas.dir.path) }.map { it.path }.toSet())
        assertNull(ctx.getExternalFilesDir(null)?.listFiles()?.firstOrNull { it.name.startsWith("player") })
    }

    /** The film being watched gets its small pictures first, one seen to the end lately too. */
    @Test
    fun previewsOfTheFilmsPlayedLastComeFirst() {
        MediaLib.saveSources(ctx, listOf(MediaLib.Source("t", "Test", "smb", "h", "s", "", "")))
        val db = MediaLib.Db.of(ctx).writableDatabase
        for (t in listOf("files", "titles")) db.delete(t, null, null)
        for (i in 1..6) db.insert("files", null, ContentValues().apply {
            put("source", "t"); put("path", "$i.mkv"); put("series", 0); put("title", "Film $i"); put("seen", 1); put("added", i.toLong())
            if (i == 2) { put("played", 500L); put("position", 9L) }
            if (i == 3) { put("played", 400L); put("watched", 1) }
        })
        assertEquals(listOf("2.mkv", "3.mkv", "6.mkv", "5.mkv", "4.mkv", "1.mkv"), FilmPreviews.wanted(ctx).map { it.path })
    }

    @Test
    fun whyPreviewsWaitIsSaidInHungarian() {
        Lang.set("hu")
        try {
            for (t in listOf("Waiting: sound playing", "Waiting: an app in front (com.netflix.ninja)", "Being made now", "3 of 34", "2 partly", "1 not possible",
                "The Network Storage cannot be written: its user needs the right to write", "No preview pictures of this film yet")) assertFalse(t, Lang.tr(t) == t)
        } finally { Lang.set("en") }
    }
}

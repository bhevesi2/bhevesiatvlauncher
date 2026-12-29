package hu.otthon.launcher

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.time.Instant
import hu.otthon.launcher.base.ConfigStore
import hu.otthon.launcher.base.LowRam
import hu.otthon.launcher.base.Config
import hu.otthon.launcher.ha.EntityInfo
import hu.otthon.launcher.storage.FileSource
import hu.otthon.launcher.ha.Forecast
import hu.otthon.launcher.ha.Ha
import hu.otthon.launcher.ha.HaApi
import hu.otthon.launcher.media.MediaLib
import hu.otthon.launcher.media.MetadataSource
import hu.otthon.launcher.storage.Storage

/**
 * The places where the launcher reaches outside (Home Assistant, the files, the film lookups) can be
 * answered by a test: each is reached through one replaceable entry ([Ha.connect], [Storage.files],
 * [MediaLib.metadata]), and the code behind it works the same with what a test gives it.
 */
@RunWith(RobolectricTestRunner::class)
class SeamTest {
    private val ctx: Context get() = RuntimeEnvironment.getApplication()
    private val haBefore = Ha.connect
    private val filesBefore = Storage.files
    private val metadataBefore = MediaLib.metadata

    @After
    fun restore() {
        Ha.connect = haBefore
        Storage.files = filesBefore
        MediaLib.metadata = metadataBefore
    }

    @Test
    fun homeAssistantComesFromConnect() {
        var asked: Pair<String, String>? = null
        val fake = FakeHa()
        Ha.connect = { url, token -> asked = url to token; fake }
        val cfg = Config.parse(JSONObject().put("ha_url", "http://ha.local:8123/").put("ha_token", "t0k"))
        assertSame(fake, cfg.client())
        assertEquals("http://ha.local:8123" to "t0k", asked)
        assertEquals("2026.12", cfg.client()!!.ping())
        // switched off: no client at all
        assertNull(Config.parse(JSONObject().put("ha_url", "http://ha.local:8123").put("ha_token", "t0k").put("ha_on", false)).client())
    }

    @Test
    fun filesListedFoldersFirstByName() {
        Storage.files = { _, _ ->
            object : FileSource {
                override fun list(dir: String) = listOf(
                    Storage.Entry("b.jpg", "b.jpg", false, 10, 0), Storage.Entry("Zene", "Zene", true, 0, 0),
                    Storage.Entry("a.mkv", "a.mkv", false, 20, 0), Storage.Entry("filmek", "filmek", true, 0, 0)
                )
                override fun read(path: String, max: Long) = if (path == "a.mkv") byteArrayOf(1, 2, 3) else null
            }
        }
        val place = Storage.Place("usb", Storage.Use.LIBRARY, MediaLib.Source("usb", "USB", "usb", "", "", "", ""))
        assertEquals(listOf("filmek", "Zene", "a.mkv", "b.jpg"), Storage.list(ctx, place, "").map { it.name })
        assertEquals(3, Storage.read(ctx, place, "a.mkv")!!.size)
    }

    @Test
    fun titlesAskedOfTheSourcesInTurn() {
        val db = MediaLib.Db.of(ctx).writableDatabase
        db.delete("files", null, null)
        db.delete("misses", null, null)
        fun file(path: String, title: String) = db.insert("files", null, ContentValues().apply {
            put("source", "t"); put("path", path); put("series", 0); put("title", title); put("seen", 1)
        })
        file("a.mkv", "Known only to the second")
        file("b.mkv", "Not reachable now")
        val asked = ArrayList<String>()
        val first = object : MetadataSource {
            override fun find(ctx: Context, series: Boolean, title: String, year: Int?, lang: String): Long? {
                asked.add("1:$title")
                if (title == "Not reachable now") throw java.io.IOException("offline")
                return null
            }
        }
        val second = object : MetadataSource {
            override fun find(ctx: Context, series: Boolean, title: String, year: Int?, lang: String): Long? {
                asked.add("2:$title"); return 42L
            }
        }
        MediaLib.metadata = { listOf(first, second) }
        assertEquals(1, MediaLib.enrich(ctx))
        assertEquals(listOf("1:Known only to the second", "2:Known only to the second", "1:Not reachable now"), asked)
        db.rawQuery("SELECT title, tmdb FROM files ORDER BY path", null).use { c ->
            c.moveToNext(); assertEquals(42L, c.getLong(1))
            // not reachable: neither found nor kept as a miss, asked again next time
            c.moveToNext(); assertEquals(true, c.isNull(1))
        }
        db.rawQuery("SELECT COUNT(*) FROM misses", null).use { c -> c.moveToNext(); assertEquals(0, c.getInt(0)) }
    }

    /** Two films of the same title and another year are two films: each keeps its own data. */
    @Test
    fun remakesAreNotMixedUp() {
        val db = MediaLib.Db.of(ctx).writableDatabase
        db.delete("files", null, null)
        db.delete("misses", null, null)
        fun file(path: String, title: String, series: Int, year: Int?) = db.insert("files", null, ContentValues().apply {
            put("source", "t"); put("path", path); put("series", series); put("title", title); put("seen", 1); year?.let { put("year", it) }
        })
        file("a.mkv", "Dune", 0, 1984)
        file("b.mkv", "Dune", 0, 2021)
        file("c.mkv", "Dune", 0, null)
        file("d.mkv", "Fargo", 1, 2014)
        MediaLib.metadata = { listOf(object : MetadataSource {
            override fun find(ctx: Context, series: Boolean, title: String, year: Int?, lang: String): Long? = (year ?: 1).toLong()
        }) }
        assertEquals(4, MediaLib.enrich(ctx))
        val got = ArrayList<Long>()
        db.rawQuery("SELECT tmdb FROM files ORDER BY path", null).use { c -> while (c.moveToNext()) got.add(c.getLong(0)) }
        assertEquals(listOf(1984L, 2021L, 1L, 2014L), got)
        db.delete("files", null, null)
    }

    /** The launcher's own films and photos use up the kids' time like an app; its other screens do not. */
    @Test
    fun kidsTimeCountsTheLibrary() {
        val guard = hu.otthon.launcher.kids.KidsGuard
        val own = ctx.packageName
        val cfg = Config.parse(JSONObject())
        val over = hu.otthon.launcher.kids.KidsTime.Status(hu.otthon.launcher.kids.KidsTime.Reason.USED_UP, 0, null, null)
        val fine = hu.otthon.launcher.kids.KidsTime.Status(null, 20, null, null)
        try {
            guard.front = own
            guard.screen(own, "$own.PlayerActivity", own)
            assertTrue(guard.watching(own, cfg))
            assertTrue(guard.allowed(ctx, cfg, own, fine))
            assertEquals(false, guard.allowed(ctx, cfg, own, over))
            // a menu over the film: still the film
            guard.screen(own, "android.app.Dialog", own)
            assertTrue(guard.watching(own, cfg))
            guard.screen(own, "$own.HomeActivity", own)
            assertEquals(false, guard.watching(own, cfg))
            assertTrue(guard.allowed(ctx, cfg, own, over))
        } finally {
            guard.front = null
            guard.inLibrary = false
        }
    }

    /** A folder refused by the server is passed over; a broken connection is not taken for an empty folder. */
    @Test
    fun brokenConnectionIsNotARefusal() {
        assertEquals(false, MediaLib.refused(java.net.SocketException("Broken pipe")))
        assertEquals(false, MediaLib.refused(RuntimeException(java.util.concurrent.TimeoutException("Timeout expired"))))
    }

    @Test
    fun readGivenUpIsNotANetworkError() {
        val given = hu.otthon.launcher.media.LibraryDataSource
        assertTrue(given.interrupted(RuntimeException(java.util.concurrent.ExecutionException(InterruptedException()))))
        assertEquals(false, given.interrupted(java.net.SocketTimeoutException("slow")))
        assertEquals(false, given.interrupted(java.io.IOException("DiskShare has already been closed")))
    }

    /** A sleep timer left over from a TV switched off earlier must not switch it off when it is on again. */
    @Test
    fun sleepTimerOnlyWhenItsTimeComes() {
        val timer = hu.otthon.launcher.tv.SleepTimer
        assertEquals(hu.otthon.launcher.tv.SleepTimer.Due.NOT_YET, timer.due(0L, 1_000L))
        assertEquals(hu.otthon.launcher.tv.SleepTimer.Due.NOT_YET, timer.due(2_000L, 1_000L))
        assertEquals(hu.otthon.launcher.tv.SleepTimer.Due.NOW, timer.due(1_000L, 31_000L))
        assertEquals(hu.otthon.launcher.tv.SleepTimer.Due.TOO_LATE, timer.due(1_000L, 3_600_000L))
        timer.set(ctx, 30)
        assertTrue(timer.describe(ctx) != "Off")
        timer.screenOff(ctx)
        assertEquals("Off", timer.describe(ctx))
    }

    /** Home Assistant accepts the connection and then says nothing: the call ends, it does not wait for ever. */
    @Test
    fun silentHomeAssistantDoesNotHangACall() {
        val server = java.net.ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1"))
        val held = ArrayList<java.net.Socket>()
        val t = Thread {
            try {
                val s = server.accept().also { held.add(it) }
                val inp = s.getInputStream()
                val out = s.getOutputStream()
                var last = ""
                while (!last.endsWith("\r\n\r\n")) { val c = inp.read(); if (c < 0) return@Thread; last = (last + c.toChar()).takeLast(4) }
                fun text(t: String) { out.write(byteArrayOf(0x81.toByte(), t.length.toByte()) + t.toByteArray()); out.flush() }
                out.write("HTTP/1.1 101 Switching Protocols\r\n\r\n".toByteArray())
                text("{\"type\":\"auth_required\"}")
                text("{\"type\":\"auth_ok\"}")
            } catch (e: Exception) { }
        }.apply { isDaemon = true; start() }
        try {
            val started = System.currentTimeMillis()
            val e = try {
                hu.otthon.launcher.ha.HaWs.call("http://127.0.0.1:${server.localPort}", "t0k", JSONObject().put("type", "x"), 500)
                null
            } catch (x: IllegalStateException) { x }
            assertEquals("no answer from Home Assistant", e?.message)
            assertTrue(System.currentTimeMillis() - started < 10_000)
        } finally {
            held.forEach { it.close() }
            server.close()
            t.join(2_000)
        }
    }

    /**
     * A title nobody knows shows the pictures made from its frames; found later, it shows its
     * own and the frames are thrown away. Turned off or deleted, none are shown.
     */
    @Test
    fun picturesFromFramesUntilTheTitleIsFound() {
        // a TV with memory for it, whichever screens were tested before this
        ConfigStore.edit(ctx) { it.put("performance", "high") }
        LowRam.init(ctx)
        val frames = hu.otthon.launcher.media.Frames
        val db = MediaLib.Db.of(ctx).writableDatabase
        db.delete("files", null, null)
        db.delete("titles", null, null)
        val nas = shelf(ctx)
        away { frames.clear(ctx) }
        frames.setOn(ctx, true)
        MediaLib.saveSources(ctx, listOf(MediaLib.Source("t", "Test", "usb", "", "", "", "")))
        db.insert("files", null, ContentValues().apply {
            put("source", "t"); put("path", "Home video.mkv"); put("series", 0); put("title", "Home video"); put("seen", 1); put("added", 1L)
        })
        val key = "m:Home video"
        assertEquals(null, MediaLib.titles(ctx).single().poster)
        // made in the background (here: written by hand)
        val dir = nas.at("frames").apply { mkdirs() }
        java.io.File(dir, frames.name(key) + ".b.jpg").writeBytes(byteArrayOf(1))
        java.io.File(dir, frames.name(key) + ".p.jpg").writeBytes(byteArrayOf(2))
        away { frames.look(ctx) }
        val t = MediaLib.titles(ctx).single()
        assertTrue(frames.isFrame(t.poster) && frames.isFrame(t.backdrop))
        assertEquals(1, frames.usage(ctx).first)
        assertEquals(1, away { frames.bytes(ctx, t.backdrop!!) }!!.size)
        // still wanted: kept
        assertEquals(0, away { frames.sweep(ctx) })
        // turned off: not shown (still kept)
        frames.setOn(ctx, false)
        assertEquals(null, MediaLib.titles(ctx).single().poster)
        frames.setOn(ctx, true)
        // found since: its own pictures, the frames thrown away
        db.execSQL("UPDATE files SET tmdb = 7")
        db.insert("titles", null, ContentValues().apply {
            put("tmdb", 7); put("series", 0); put("title", "Home video"); put("poster", "/p.jpg"); put("backdrop", "/b.jpg")
        })
        assertEquals("/p.jpg", MediaLib.titles(ctx).single().poster)
        // not at once: another TV may still show them
        assertEquals(0, away { frames.sweep(ctx) })
        dir.listFiles()!!.forEach { it.setLastModified(System.currentTimeMillis() - 61 * 24 * 3600_000L) }
        assertEquals(2, away { frames.sweep(ctx) })
        assertEquals(0, frames.usage(ctx).first)
        // the first time the whole library is looked through, then only what comes new
        db.delete("files", null, null)
        db.delete("titles", null, null)
        away { frames.clear(ctx) }
        assertTrue(frames.lookingThrough(ctx))
        db.insert("files", null, ContentValues().apply {
            put("source", "t"); put("path", "Old.mkv"); put("series", 0); put("title", "Old"); put("seen", 1); put("added", 1L)
        })
        away { frames.make(ctx) }   // its source is not set up: no picture, but looked at
        assertTrue(frames.lookedThrough(ctx))
        assertEquals(false, frames.lookingThrough(ctx))
        // deleted: looked through again
        away { frames.clear(ctx) }
        assertTrue(frames.lookingThrough(ctx))
        // a film starting: the work stops, none made while the player is open
        frames.playerStarts(ctx)
        assertTrue(frames.busy(ctx))
        assertEquals(0, frames.make(ctx))
        assertTrue(frames.lookingThrough(ctx))
        frames.playerEnds(ctx)
        assertEquals(false, frames.busy(ctx))
        db.delete("files", null, null)
    }

    /** A folder taken off (or taken off and added again, with a new id): its films leave the library, they could not be played. */
    @Test
    fun filmsOfAFolderTakenOffAreHidden() {
        val db = MediaLib.Db.of(ctx).writableDatabase
        db.delete("files", null, null)
        MediaLib.saveSources(ctx, listOf(MediaLib.Source("old", "NAS", "smb", "nas", "Filmek", "", "tv")))
        fun file(src: String) = db.insert("files", null, ContentValues().apply {
            put("source", src); put("path", "Film (2020).mkv"); put("series", 0); put("title", "Film"); put("seen", 1); put("added", 1L)
        })
        file("old")
        assertEquals(1, MediaLib.items(ctx, MediaLib.titles(ctx).single()).size)
        // taken off and added again: a new id, the same film found again by its scan
        MediaLib.saveSources(ctx, listOf(MediaLib.Source("new", "NAS", "smb", "nas", "Filmek", "", "tv")))
        val again = file("new")
        val items = MediaLib.items(ctx, MediaLib.titles(ctx).single())
        assertEquals(listOf(again), items.map { it.id })
        // deleted from its folder, as a player found: out of the library at once
        MediaLib.forget(ctx, again)
        assertEquals(0, MediaLib.titles(ctx).size)
        assertTrue(MediaLib.gone(java.io.IOException("open", RuntimeException("STATUS_OBJECT_NAME_NOT_FOUND (0xc0000034)"))))
        assertTrue(MediaLib.gone(java.io.FileNotFoundException("x")))
        assertEquals(false, MediaLib.gone(java.net.SocketTimeoutException("slow")))
        // what goes to Home Assistant: the kind of file, never its name
        val log = hu.otthon.launcher.media.PlayerLog
        assertEquals("play smb «….mkv» from 0 ms", log.redact("play smb " + log.file("Filmek\\Secret name (2020).mkv") + " from 0 ms"))
        assertEquals("play smb ….avi from 0 ms", log.redact("play smb Old\\name here.avi from 0 ms"))
        assertEquals("video decoder c2.mtk.avc.decoder", log.redact("video decoder c2.mtk.avc.decoder"))
        // an error's text after "(try 1): " is not a film's name
        assertEquals("read at 5 failed (try 1): java.io.IOException: x", log.redact("read at 5 failed (try 1): java.io.IOException: x"))
        db.delete("files", null, null)
    }

    /** The kids' library: only the films of the folders chosen for them, episodes too. */
    @Test
    fun kidsSeeOnlyTheirFolders() {
        val db = MediaLib.Db.of(ctx).writableDatabase
        db.delete("files", null, null)
        MediaLib.saveSources(ctx, listOf(MediaLib.Source("films", "Films", "smb", "nas", "Filmek", "", "tv"),
            MediaLib.Source("tales", "Tales", "smb", "nas", "Mesek", "", "tv")))
        fun file(src: String, path: String, title: String) = db.insert("files", null, ContentValues().apply {
            put("source", src); put("path", path); put("series", 0); put("title", title); put("seen", 1); put("added", 1L)
        })
        file("films", "Grown-up film.mkv", "Grown-up film")
        file("tales", "Cartoon.mkv", "Cartoon")
        assertEquals(2, MediaLib.titles(ctx).size)
        val kids = MediaLib.titles(ctx, only = setOf("tales"))
        assertEquals(listOf("Cartoon"), kids.map { it.title })
        assertEquals(1, MediaLib.items(ctx, kids.single(), setOf("tales")).size)
        assertEquals(0, MediaLib.items(ctx, kids.single(), setOf("films")).size)
        assertEquals(0, MediaLib.titles(ctx, only = emptySet()).size)
        // the kids' settings: the folders, and the films tile among the apps with them
        hu.otthon.launcher.kids.KidsStore.setLibrary(ctx, listOf("tales"), listOf("com.example.app"))
        val k = hu.otthon.launcher.base.Config.load(ctx).kids
        assertEquals(listOf("tales"), k.library)
        assertEquals(listOf("com.example.app", hu.otthon.launcher.kids.KidsLibrary.PKG), k.apps)
        hu.otthon.launcher.kids.KidsStore.setLibrary(ctx, emptyList(), k.apps)
        assertEquals(listOf("com.example.app"), hu.otthon.launcher.base.Config.load(ctx).kids.apps)
        db.delete("files", null, null)
    }

    /** A game's second copy is made from the first (no NAS needed), and both go with "remove from the TV"; the saves stay. */
    @Test
    fun gameCopiesMadeOnceAndRemoved() {
        val g = hu.otthon.launcher.games.Games.Game("t1", "Test game", "nas", "Games\\test.zip", "zip", 3, 1000L, null)
        val games = hu.otthon.launcher.games.Games
        val local = games.localZip(ctx, g)
        local.writeBytes(byteArrayOf(1, 2, 3))
        java.io.File(games.gameDir(ctx, g), "stamp").writeText("zip|3|1000")
        games.changes(ctx, g).writeBytes(byteArrayOf(9))
        val other = java.io.File(ctx.cacheDir, "other/Test game.zip").apply { parentFile!!.mkdirs(); delete() }
        val stamp = java.io.File(ctx.cacheDir, "other/stamp").apply { delete() }
        // no NAS is set up: it can only have come from the copy on the TV
        val out = games.prepareInto(ctx, g, other, stamp, { })
        assertEquals(listOf<Byte>(1, 2, 3), out.readBytes().toList())
        org.junit.Assert.assertTrue(games.current(g, other, stamp))
        // asked again: already there
        assertSame(other, games.prepareInto(ctx, g, other, stamp, { }))
        assertEquals(3L, games.removeCopies(ctx, g))
        org.junit.Assert.assertFalse(local.exists())
        org.junit.Assert.assertTrue("the saves stay", games.changes(ctx, g).exists())
    }

    @Test
    fun prehistorik2DataTakenOutOfItsZip() {
        val g = hu.otthon.launcher.games.Games.Game("p2", "Prehistorik 2", "nas", "Games\\Prehistorik 2", "dir", 0, 1000L, null)
        val p2 = hu.otthon.launcher.games.Pre2Native
        fun zip(name: String, vararg files: String) = java.io.File(ctx.cacheDir, name).apply {
            java.util.zip.ZipOutputStream(outputStream()).use { z ->
                for (f in files) {
                    z.putNextEntry(java.util.zip.ZipEntry(f))
                    z.write(f.toByteArray())
                    z.closeEntry()
                }
            }
        }
        val good = zip("p2.zip", "README.TXT", "PRE2/MOTIF.SQZ", "PRE2/MAP.SQZ", "PRE2/PRES.TRK", "PRE2/SAVE/x.dat")
        val K = hu.otthon.launcher.games.Pre2Native.Kind.PRE2
        org.junit.Assert.assertTrue(p2.hasData(good, K))
        org.junit.Assert.assertFalse(p2.hasData(good, hu.otthon.launcher.games.Pre2Native.Kind.BLUES))
        val dir = p2.extract(ctx, g, good, K)!!
        // the folder MOTIF.SQZ is in, nothing above or below it
        assertEquals(listOf("MAP.SQZ", "MOTIF.SQZ", "PRES.TRK"), dir.list()!!.filter { !it.startsWith(".") }.sorted())
        assertEquals("PRE2/MAP.SQZ", java.io.File(dir, "MAP.SQZ").readText())
        // taken out once for each copy of the zip
        java.io.File(dir, "MAP.SQZ").writeText("kept")
        p2.extract(ctx, g, good, K)
        assertEquals("kept", java.io.File(dir, "MAP.SQZ").readText())
        // gone with the game's other copies
        org.junit.Assert.assertTrue(hu.otthon.launcher.games.Games.removeCopies(ctx, g) > 0)
        org.junit.Assert.assertFalse(dir.exists())
        // a zip that is not Prehistorik 2
        val other = zip("other.zip", "GAME.EXE", "DATA/LEVEL1.DAT")
        org.junit.Assert.assertFalse(p2.hasData(other, K))
        org.junit.Assert.assertNull(p2.extract(ctx, g, other, K))
        // The Blues Brothers: its own marker, its own folder
        val bb = zip("bb.zip", "BLUES/SPRITE.SQV", "BLUES/MAGASIN.BIN", "BLUES/RUN.COM")
        val bbDir = p2.extract(ctx, g, bb, hu.otthon.launcher.games.Pre2Native.Kind.BLUES)!!
        assertEquals("blues", bbDir.name)
        assertEquals(listOf("MAGASIN.BIN", "RUN.COM", "SPRITE.SQV"), bbDir.list()!!.filter { !it.startsWith(".") }.sorted())
    }

    private class FakeHa : HaApi {
        override fun state(entity: String) = JSONObject()
        override fun call(domain: String, service: String, data: JSONObject, readMs: Int) {}
        override fun fireEvent(type: String, data: JSONObject) {}
        override fun setState(entity: String, state: String, attributes: JSONObject) {}
        override fun callResponse(domain: String, service: String, data: JSONObject, readMs: Int) = JSONObject()
        override fun template(template: String) = ""
        override fun config(): JSONObject = JSONObject().put("version", "2026.12")
        override fun states() = emptyList<EntityInfo>()
        override fun history(entity: String, hours: Int) = emptyList<Pair<Long, String>>()
        override fun calendars() = emptyList<Pair<String, String>>()
        override fun events(calendar: String, name: String, from: Instant, to: Instant) = emptyList<HaApi.Event>()
        override fun todoItems(entity: String) = emptyList<HaApi.TodoItem>()
        override fun forecast(entity: String, type: String) = emptyList<Forecast>()
        override fun bitmap(path: String, maxW: Int, readMs: Int): Bitmap? = null
    }
}

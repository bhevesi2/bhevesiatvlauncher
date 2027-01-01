package hu.otthon.launcher

import android.content.Intent
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config as Sdk
import org.robolectric.annotation.GraphicsMode
import hu.otthon.launcher.base.Config
import hu.otthon.launcher.base.ConfigStore
import hu.otthon.launcher.base.Prefs
import hu.otthon.launcher.core.Lang
import hu.otthon.launcher.music.FilmMusic
import hu.otthon.launcher.music.MusicPlayer
import hu.otthon.launcher.music.DiscoverPage
import hu.otthon.launcher.music.MagnusServer
import hu.otthon.launcher.music.MagnusSource
import hu.otthon.launcher.music.MusicCommand
import hu.otthon.launcher.music.MusicSystem
import hu.otthon.launcher.music.MusicTrouble
import hu.otthon.launcher.music.NowPage
import hu.otthon.launcher.music.RadioView
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.ExecutionException
import java.util.concurrent.FutureTask
import kotlin.concurrent.thread

/**
 * The music screen on both music systems, against small stand-ins for them: a Magnus server and a
 * Home Assistant with Music Assistant.
 */
@RunWith(RobolectricTestRunner::class)
@Sdk(sdk = [28, 34], qualifiers = "w960dp-h540dp-land-television-xhdpi")
class MusicTest {
    private val ctx get() = RuntimeEnvironment.getApplication()
    private val servers = ArrayList<ServerSocket>()

    @After
    fun close() = servers.forEach { it.close() }

    /** Answers every request with code and text. */
    private fun serve(answer: (path: String, body: String, headers: String) -> Pair<Int, String>): String {
        val s = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1")).also { servers.add(it) }
        thread(isDaemon = true) {
            while (!s.isClosed) {
                val c = try { s.accept() } catch (e: Exception) { return@thread }
                thread(isDaemon = true) {
                    try {
                        c.use {
                            val inp = c.getInputStream()
                            val head = StringBuilder()
                            while (!head.endsWith("\r\n\r\n")) { val b = inp.read(); if (b < 0) return@thread; head.append(b.toChar()) }
                            val size = Regex("(?i)content-length: (\\d+)").find(head)?.groupValues?.get(1)?.toInt() ?: 0
                            val body = ByteArray(size)
                            var at = 0
                            while (at < size) { val n = inp.read(body, at, size - at); if (n < 0) break; at += n }
                            val (code, text) = answer(head.split(" ")[1], String(body), head.toString())
                            val out = text.toByteArray()
                            c.getOutputStream().write("HTTP/1.1 $code X\r\nContent-Type: application/json\r\nContent-Length: ${out.size}\r\nConnection: close\r\n\r\n".toByteArray() + out)
                        }
                    } catch (e: Exception) { }
                }
            }
        }
        return "http://127.0.0.1:${s.localPort}"
    }

    /** What the screens ask on their own threads, asked here. */
    private fun <T> away(work: () -> T): T {
        val t = FutureTask(work)
        thread { t.run() }
        return try { t.get() } catch (e: ExecutionException) { throw e.cause!! }
    }

    private fun until(what: String, met: () -> Boolean) {
        val end = System.nanoTime() + 15_000_000_000L
        while (System.nanoTime() < end) {
            shadowOf(Looper.getMainLooper()).idle()
            if (met()) return
            Thread.sleep(20)
        }
        fail("did not happen: $what")
    }

    private fun texts(v: View): List<String> = when (v) {
        is TextView -> if (v.visibility == View.VISIBLE) listOf(v.text.toString()) else emptyList()
        is ViewGroup -> if (v.visibility != View.VISIBLE) emptyList() else (0 until v.childCount).flatMap { texts(v.getChildAt(it)) }
        else -> emptyList()
    }

    private fun MaActivity.says(text: String) = texts(window.decorView).any { text in it }

    // ---------- the stand-ins ----------

    private val asked = CopyOnWriteArrayList<JSONObject>()
    /** The zone of a phone, as the server tells it; "": there is none. */
    @Volatile private var onPhone = ""
    @Volatile private var playing = true
    @Volatile private var known = true
    /** An AI is set up on the server. */
    @Volatile private var clever = true
    /** The server knows "sky" (from 1.15 on), and tells the years there. */
    @Volatile private var sky = true
    @Volatile private var years = true
    /** The server knows the frequencies (from 1.18 on). */
    @Volatile private var airs = true
    /** The server's part for the internet is on. */
    @Volatile private var internet = false
    /** The server passes a search on to its apps (from the version after 1.18). */
    @Volatile private var shows = true

    private fun magnus(): String = serve { path, body, headers ->
        val track = """{"path": "nas/a/1.flac", "title": "So What", "artist": "Miles Davis", "album": "Kind of Blue", "album_id": 7, "length": 240.0, "kind": "FLAC", "detail": "96 kHz / 24 bit", "qid": 1}"""
        val after = """{"path": "nas/a/2.flac", "title": "Blue in Green", "artist": "Miles Davis", "album_id": 7, "length": 200.0, "qid": 2}"""
        val album = """{"id": 7, "title": "Kind of Blue", "artist": "Miles Davis", "art": "1"}"""
        when {
            path == "/api/hello" -> 200 to """{"ok": true, "magnus": 1, "name": "Magnus", "id": "m1", "port": 5580}"""
            path == "/api/pair" -> 200 to if (JSONObject(body).optString("code") == "123456") """{"ok": true, "token": "key", "id": "m1", "name": "Magnus"}"""
                else """{"ok": false, "message": "This is not the code on the core's web page."}"""
            path != "/api/do" -> 404 to ""
            !known || "Bearer key" !in headers -> 401 to """{"ok": false}"""
            else -> {
                val d = JSONObject(body).also { asked.add(it) }
                200 to when (d.optString("op")) {
                    "zones" -> """{"ok": true, "zones": [{"id": "", "name": "", "kind": "", "on": true, "available": true, "state": "playing"},
                        {"id": "k", "name": "Kitchen", "kind": "cast", "on": true, "available": true, "state": "stopped"}, {"id": "x", "name": "Gone", "kind": "", "on": true, "available": false}${if (onPhone.isEmpty()) "" else ", $onPhone"}]}"""
                    "zone-move" -> { onPhone = ""; """{"ok": true}""" }
                    "history" -> """{"ok": true, "total": 2, "tracks": [${track.dropLast(1)}, "at": ${System.currentTimeMillis() / 1000 - 750}, "zone": "p"}, ${after.dropLast(1)}, "at": 5, "zone": null}]}"""
                    "liked" -> """{"ok": true, "tracks": [$track]}"""
                    "playlists" -> """{"ok": true, "playlists": [{"id": 3, "name": "Evening"}]}"""
                    "home" -> """{"ok": true, "lately": [$album], "picks": [$album], "new": [$album]}"""
                    "albums" -> """{"ok": true, "albums": [$album], "total": 1}"""
                    "sky" -> if (!sky) """{"ok": false, "message": "unknown command"}""" else {
                        val year = if (years) """, "year": "1959"""" else ""
                        """{"ok": true, "total": 2, "heard": [7], "albums": [{"id": 7, "title": "Kind of Blue", "artist": "Miles Davis", "art": "1", "genre": "Jazz"$year},
                            {"id": 8, "title": "Abraxas", "artist": "Santana", "art": "1", "genre": "Rock"$year}]}"""
                    }
                    "genres" -> """{"ok": true, "genres": [{"name": "Jazz", "albums": 1}]}"""
                    "album" -> """{"ok": true, "tracks": [$track, $after]}"""
                    "queue" -> """{"ok": true, "tracks": [$track, $after], "queue_version": 3}"""
                    "state" -> """{"ok": true, "state": "${if (playing) "playing" else "paused"}", "index": 0, "second": 12.0, "track": $track, "queue_version": 3, "path": {"exact": true, "work": ""}}"""
                    "favourites" -> """{"ok": true, "tracks": ["nas/a/1.flac"]}"""
                    "dj" -> """{"ok": true, "there": $clever, "on": true, "busy": false, "paused": false, "title": "Quiet evening", "talk": [{"who": "dj", "text": "Piano first."}]}"""
                    "services" -> """{"ok": true, "offered": []}"""
                    "wish" -> """{"ok": true, "title": "Quiet evening", "tracks": [$track, $after]}"""
                    "devices" -> if (!shows) """{"ok": false, "message": "unknown command"}""" else
                        """{"ok": true, "devices": [{"id": "tv", "name": "TV", "here": true, "online": true}, {"id": "t", "name": "Tablet", "here": false, "online": false}, {"id": "p", "name": "Phone", "here": false, "online": true}]}"""
                    "show" -> """{"ok": true, "shown": ${d.optString("device") == "p"}}"""
                    "wave" -> """{"ok": true, "wave": "10ff8040"}"""
                    "levels" -> """{"ok": true, "levels": "${("c8b4".repeat(3) + "8c78".repeat(3)).repeat(400)}"}"""
                    "pause" -> { playing = false; """{"ok": true}""" }
                    "resume" -> { playing = true; """{"ok": true}""" }
                    "volume" -> """{"ok": true, "volume": 98}"""
                    "radio", "radio-dial", "radio-search", "radio-keep" -> if (!internet) """{"ok": false, "message": "Information from the internet is switched off in the settings."}""" else {
                        fun station(name: String, more: String = "") = """{"url": "http://r/$name", "name": "$name", "country": "Hungary", "code": "HU", "city": "Budapest", "lon": 19.04, "genre": "jazz", "detail": "MP3 128 kbps", "icon": "", "fm": [{"mhz": 90.9, "place": "Budapest"}]$more}"""
                        when (d.optString("op")) {
                            "radio-dial" -> if (!airs) """{"ok": false, "message": "unknown command"}""" else
                                """{"ok": true, "place": "${d.optString("place").ifEmpty { "Budapest" }}", "places": ["Budapest", "Szeged"], "stations": [{"mhz": 107.8, "name": "Kossuth", "station": ${station("Kossuth")}}, {"mhz": 90.9, "name": "Jazzy", "station": ${station("Jazzy")}}, {"mhz": 95.3, "name": "Silent", "station": null}]}"""
                            "radio-search" -> if (d.optString("country").isEmpty() && d.optString("text").isEmpty()) """{"ok": true, "stations": [], "more": false}""" else if (d.optInt("offset") > 0 || d.optString("text") == "none") """{"ok": true, "stations": [], "more": false}""" else """{"ok": true, "stations": [${station("Tilos")}, ${station("Jazzy")}], "more": true}"""
                            else -> """{"ok": true, "kept": [${station("Jazzy")}, ${station("Pest")}, {"url": "http://r/other", "name": "Kossuth", "code": "HU"}, {"url": "http://r/Oslo", "name": "Oslo", "code": "NO", "country": "Norway"}], "lately": []}"""
                        }
                    }
                    else -> """{"ok": true}"""
                }
            }
        }
    }

    private fun homeAssistant(): String = serve { path, body, _ ->
        val d = try { JSONObject(body) } catch (e: Exception) { JSONObject() }
        d.put("asked", path)
        asked.add(d)
        val item = """{"media_type": "album", "uri": "library://album/1", "name": "Dark Side", "artists": [{"name": "Pink Floyd"}]}"""
        when {
            path == "/api/template" && "config_entry_id" in body -> 200 to "entry1"
            path == "/api/template" && "namespace" in body -> 200 to """[["media_player.room", "Room", "playing", ""]]"""
            path.startsWith("/api/states/") -> 200 to """{"state": "playing", "attributes": {}}"""
            "get_library" in path -> 200 to """{"service_response": {"items": [$item]}}"""
            "get_queue" in path -> 200 to """{"service_response": {"media_player.room": {"elapsed_time": 5, "current_item": {"duration": 200,
                "stream_details": {"provider": "qobuz--aB12", "content_type": "flac", "sample_rate": 44100, "bit_depth": 16},
                "media_item": {"name": "Time", "uri": "library://track/4", "artists": [{"name": "Pink Floyd"}], "album": {"name": "Dark Side", "uri": "library://album/1"}}},
                "next_item": {"media_item": {"name": "Money", "artists": [{"name": "Pink Floyd"}]}}}}}"""
            "browse_media" in path -> 200 to """{"service_response": {"media_player.room": {"children": [{"title": "Pink Floyd - Time", "media_content_id": "library://track/4"}]}}}"""
            path.startsWith("/api/services/") -> 200 to "[]"
            else -> 404 to ""
        }
    }

    private fun connect(): MagnusSource {
        val url = magnus()
        away { MagnusServer.pair(ctx, MagnusServer.at(url), "123456", "Test TV") }
        return MusicSystem.MAGNUS.source(ctx, Config.load(ctx)) as MagnusSource
    }

    // ---------- Magnus ----------

    @Test
    fun theCodeLetsThisTvIn() {
        val url = magnus()
        val there = away { MagnusServer.at(url) }
        assertEquals("Magnus", there.name)
        try { away { MagnusServer.pair(ctx, there, "000000", "Test TV") }; fail() } catch (e: MusicTrouble) { assertTrue("code" in e.message!!) }
        assertFalse(MagnusServer.paired(ctx))
        assertNull(MusicSystem.current(ctx, Config.load(ctx)))
        away { MagnusServer.pair(ctx, there, "123456", "Test TV") }
        assertTrue(MagnusServer.paired(ctx))
        // works without Home Assistant
        assertEquals(MusicSystem.MAGNUS, MusicSystem.current(ctx, Config.load(ctx)))
        // the key is not among the settings that are copied and sent about
        assertFalse(Prefs.of(ctx).all.values.any { it == "key" })
    }

    @Test
    fun removedOnTheServer() {
        val s = connect()
        known = false
        try { away { s.players() }; fail() } catch (e: MusicTrouble) { assertTrue("removed" in e.message!!) }
        assertFalse(MagnusServer.paired(ctx))
    }

    @Test
    fun theSignalPathAndTheDj() {
        val s = connect()
        assertEquals(hu.otthon.launcher.R.drawable.place_cast, away { s.players() }.first { it.id == "k" }.sign)
        assertEquals("Piano first.", away { s.dj("") }!!.said)
        away { s.djSay("", "Calmer", "en") }
        assertFalse(last("dj-say").getBoolean("elsewhere"))
        val a = Robolectric.buildActivity(MaActivity::class.java, Intent().putExtra("now", true)).setup().get()
        fun button(name: String): View? {
            fun find(v: View): View? = if (v.contentDescription == name && v is hu.otthon.launcher.ui.OpenButton) v else (v as? ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { find(g.getChildAt(it)) } }
            return find(a.window.decorView)
        }
        until("the DJ's button") { button("AI DJ")?.visibility == View.VISIBLE }
        button("Signal path")!!.performClick()
        val path = org.robolectric.shadows.ShadowDialog.getLatestDialog()
        assertTrue(texts(path.window!!.decorView).containsAll(listOf("Bit-perfect", "File", "DAC")))
        path.dismiss()
        button("Playback device")!!.performClick()
        until("the players") { org.robolectric.shadows.ShadowDialog.getLatestDialog() !== path }
        assertTrue("Kitchen" in texts(org.robolectric.shadows.ShadowDialog.getLatestDialog().window!!.decorView))
        // no AI on the server: no button
        clever = false
        until("the DJ's button gone") { shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(4)); button("AI DJ")?.visibility == View.GONE }
    }

    private fun last(op: String) = asked.last { it.optString("op") == op }

    @Test
    fun favouritesWishesAndSeeking() {
        val s = connect()
        away { s.seek("k", 61.5) }
        assertEquals(61.5, last("seek").getDouble("second"), 0.0)
        assertEquals("k", last("seek").getString("zone"))
        assertEquals(setOf("magnus:track/nas/a/1.flac"), away { s.favourites() })
        away { s.favourite("magnus:track/nas/a/2.flac", true) }
        assertEquals("nas/a/2.flac", last("favourite").getString("ref"))
        val w = away { s.wish("quiet piano", "en") }
        assertEquals("Quiet evening", w.title)
        away { s.playSongs("k", w.items, 1) }
        assertEquals("[\"nas/a/1.flac\",\"nas/a/2.flac\"]", last("play").getJSONArray("paths").toString().replace("\\/", "/"))
        assertEquals(1, last("play").getInt("index"))
    }

    @Test
    fun theMusicWaitsForTheFilm() {
        connect()
        // no place chosen: a film leaves the music alone
        FilmMusic.filmStarts(ctx)
        Thread.sleep(300)
        assertFalse(asked.any { it.optString("op") == "pause" })
        FilmMusic.setZone(ctx, MusicPlayer("k", "Kitchen", "playing"))
        FilmMusic.filmStarts(ctx)
        until("the music stops and waits") { FilmMusic.waiting(ctx) }
        assertEquals("k", last("pause").getString("zone"))
        assertTrue(away { FilmMusic.check(ctx) })
        away { FilmMusic.goOn(ctx) }
        assertTrue(playing)
        assertFalse(FilmMusic.waiting(ctx))
    }

    @Test
    fun aFilmsMusicIsSentToAnApp() {
        connect()
        // the open one first, this TV not at all
        assertEquals(listOf("p", "t"), away { FilmMusic.devices(ctx) }.map { it.id })
        assertTrue(away { FilmMusic.show(ctx, "p", "Interstellar") })
        assertEquals("search" to "Interstellar", last("show").getString("page") to last("show").getString("text"))
        assertFalse(away { FilmMusic.show(ctx, "t", "Interstellar") })
        shows = false
        try { away { FilmMusic.devices(ctx) }; fail() } catch (e: MusicTrouble) { assertTrue("update" in e.message!!) }
    }

    @Test
    fun commands() {
        val s = connect()
        assertEquals(listOf("Magnus Fluvius", "Kitchen"), away { s.players() }.map { it.name })
        fun last(op: String) = asked.last { it.optString("op") == op }
        away { s.command("k", MusicCommand.VOLUME_UP, true) }
        assertEquals(100, last("volume").getInt("level"))
        // the streamer has no volume of its own: nothing is asked of it
        asked.clear()
        away { s.command("", MusicCommand.VOLUME_UP, true) }
        assertTrue(asked.isEmpty())
        val album = away { s.list("album", 0) }.items.single()
        away { s.playFrom("k", album, s.songs(album, "k").songs[1], 1) }
        assertEquals(7, last("play").getInt("album"))
        assertEquals(1, last("play").getInt("index"))
        assertEquals("k", last("play").getString("zone"))
        away { s.play("", album, "next", false, null) }
        assertEquals("next", last("add").getString("where"))
        val n = away { s.now("") }!!
        assertEquals("FLAC · 96 kHz · 24 bit", n.quality)
        assertEquals("Bit-perfect", n.way)
        assertEquals("Own library", n.origin?.name)
        assertEquals("Blue in Green · Miles Davis", n.next)
        assertEquals(4, n.wave.size)
        // the internet part of the server is off: the rest of the home tab is there all the same
        assertTrue(away { s.home() }.first { it.title == "Radio" }.items.isEmpty())
    }

    @Test
    fun theScreenOnMagnus() {
        // with everything a TV with enough memory gets
        ConfigStore.edit(ctx) { it.put("performance", "high") }
        connect()
        val c = Robolectric.buildActivity(MaActivity::class.java, Intent().putExtra("now", true)).setup()
        val a = c.get()
        until("the song is shown") { a.says("So What") && a.says("Own library") && a.says("Bit-perfect") && a.says("FLAC · 96 kHz · 24 bit") }
        // OK on the page stops the music
        a.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE))
        until("paused") { asked.any { it.optString("op") == "pause" } }
        for (act in listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) a.dispatchKeyEvent(KeyEvent(act, KeyEvent.KEYCODE_BACK))
        until("the library") { a.says("Picked for today") && a.says("Kind of Blue") }
        c.pause().stop().destroy()
    }

    /** The controls go after a while, and the cursor's light plate goes with them (it once stayed, an empty white square). */
    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun nothingIsLeftOfTheControls() {
        connect()
        // without the photo's slow drift: that long animation makes the test's clock run ahead, past the controls
        ConfigStore.edit(ctx) { it.put("performance", "low") }
        androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        val c = Robolectric.buildActivity(MaActivity::class.java, Intent().putExtra("now", true)).setup()
        val a = c.get()
        until("the song is shown") { a.says("So What") }
        c.windowFocusChanged(true)
        val root = a.window.decorView
        fun page(v: View): NowPage? = v as? NowPage ?: (v as? ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { page(g.getChildAt(it)) } }
        val p = page(root)!!
        p.play.requestFocus()
        // the photo behind it comes from the internet, or not: here always
        p.photo("Miles Davis", "test", android.graphics.Bitmap.createBitmap(1280, 720, android.graphics.Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF805030.toInt()) })
        /** How light the corner of the play button is, beside its picture. */
        fun light(): Float {
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(600))
            root.viewTreeObserver.dispatchOnPreDraw()
            val b = android.graphics.Bitmap.createBitmap(root.width, root.height, android.graphics.Bitmap.Config.ARGB_8888)
            root.draw(android.graphics.Canvas(b))
            val at = IntArray(2).also { p.play.getLocationInWindow(it) }
            return android.graphics.Color.luminance(b.getPixel(at[0] + p.play.width / 2, at[1] + p.play.height / 8))
        }
        assertTrue("the cursor is on the button", p.play.isFocused && light() > 0.6f)
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(9))
        assertTrue(p.hushed)
        assertTrue("nothing is left of it", light() < 0.2f)
        a.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_UP))
        assertTrue("and it comes back", !p.hushed && light() > 0.6f)
        c.pause().stop().destroy()
    }

    /** The button beside the clock opens the page of the two level meters, and the TV remembers it. */
    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun metersInPlaceOfTheCover() {
        connect()
        androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        for (tier in listOf("high", "low")) {
            ConfigStore.edit(ctx) { it.put("performance", tier) }
            Prefs.of(ctx).edit().remove("now_meters").commit()
            asked.clear()
            fun all(v: View): List<View> = listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { all(v.getChildAt(it)) } else emptyList()
            fun open(then: (MaActivity) -> Unit) {
                val c = Robolectric.buildActivity(MaActivity::class.java, Intent().putExtra("now", true)).setup()
                until("the song is shown") { c.get().says("So What") }
                then(c.get())
                c.pause().stop().destroy()
            }
            fun meters(a: MaActivity) = all(a.window.decorView).first { it.javaClass.simpleName == "MeterView" }
            fun rack(a: MaActivity) = (meters(a).parent.parent as View).visibility
            fun button(a: MaActivity) = all(a.window.decorView).first { it is hu.otthon.launcher.ui.OpenButton && it.contentDescription in listOf(Lang.tr("VU meters"), Lang.tr("Cover")) }
            fun picture(a: MaActivity): android.graphics.Bitmap {
                val v = meters(a)
                return android.graphics.Bitmap.createBitmap(v.width, v.height, android.graphics.Bitmap.Config.ARGB_8888).also { v.draw(android.graphics.Canvas(it)) }
            }
            open { a ->
                assertEquals(View.GONE, rack(a))
                assertTrue("nothing is asked for while the cover is shown", asked.none { it.optString("op") == "levels" })
                button(a).performClick()
                assertEquals(View.VISIBLE, rack(a))
                until("the levels") { asked.any { it.optString("op") == "levels" && it.optString("path") == "nas/a/1.flac" } }
                until("painted") { picture(a).getPixel(4, 200) != 0 }
                val rest = picture(a)
                until("the needles move") { shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(100)); !picture(a).sameAs(rest) }
            }
            open { a ->
                assertEquals("remembered", View.VISIBLE, rack(a))
                button(a).performClick()
                assertEquals(View.GONE, rack(a))
            }
        }
    }

    @Test
    fun theWholeLibraryFromAnyServer() {
        connect()
        val source = MusicSystem.MAGNUS.source(ctx, Config.load(ctx)) as MagnusSource
        away { source.map() }.let { m ->
            assertEquals(listOf("Kind of Blue", "Abraxas"), m.albums.map { it.title })
            assertEquals(listOf(1959, 1959), m.albums.map { it.year })
            assertEquals(listOf(7), m.heard)
        }
        // the years are not in the sky yet: they come with the albums
        years = false
        away { source.map() }.let { m -> assertEquals(listOf("Jazz"), m.albums.map { it.genre }) }
        sky = false
        away { source.map() }.let { m ->
            assertEquals(listOf("Jazz"), m.albums.map { it.genre })
            assertEquals(listOf(7), m.heard)
        }
    }

    /** Discover: into each of the four pictures, to a song, and out again. */
    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun theLibraryInOnePicture() {
        connect()
        ConfigStore.edit(ctx) { it.put("performance", "low") }
        androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        val c = Robolectric.buildActivity(MaActivity::class.java).setup()
        val a = c.get()
        val root = a.window.decorView
        fun all(v: View): List<View> = listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { all(v.getChildAt(it)) } else emptyList()
        fun page() = all(root).firstNotNullOfOrNull { it as? DiscoverPage }
        fun draw() = root.draw(android.graphics.Canvas(android.graphics.Bitmap.createBitmap(root.width, root.height, android.graphics.Bitmap.Config.ARGB_8888)))
        fun press(vararg codes: Int) = codes.forEach { k ->
            for (act in listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) a.dispatchKeyEvent(KeyEvent(act, k))
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(400))
            draw()
        }
        fun button(text: String) = all(root).first { it is TextView && it.text == text && it.isShown }
        fun played() = asked.filter { it.optString("op") == "play" }
        until("the library") { a.says("Recently played") }
        button("Discover").performClick()
        // the album that plays is the one in the middle
        until("the river") { page() != null && a.says("Miles Davis  ·  1959  ·  Jazz") }
        assertEquals("RiverView", a.currentFocus?.javaClass?.simpleName ?: root.findFocus().javaClass.simpleName)

        press(KeyEvent.KEYCODE_DPAD_UP)
        assertTrue("the other current", a.says("Santana  ·  1959  ·  Rock"))
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        assertTrue(a.says("Miles Davis  ·  1959  ·  Jazz"))
        press(KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_UP)
        assertEquals("up leads to the buttons", "Music river", (root.findFocus() as TextView).text)
        button("Star map").performClick()
        until("the sky") { a.says("Arrows: choose a genre") && a.says("Rock") }
        press(KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_DPAD_CENTER)
        assertTrue(a.says("OK: play the album"))
        until("its songs") { press(KeyEvent.KEYCODE_DPAD_RIGHT); a.says("Blue in Green") }
        press(KeyEvent.KEYCODE_DPAD_CENTER)
        until("played from there") { played().any { it.optInt("album") == 8 && it.optInt("index", -1) == 1 } }
        press(KeyEvent.KEYCODE_BACK, KeyEvent.KEYCODE_BACK)
        assertTrue("back at the whole sky", page() != null && a.says("Arrows: choose a genre"))

        button("Jukebox").performClick()
        assertEquals("RecordView", root.findFocus().javaClass.simpleName)
        press(KeyEvent.KEYCODE_DPAD_CENTER)
        until("the album plays") { played().any { it.optInt("album") == 8 && !it.has("index") } }
        press(KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_CENTER)
        until("the one before it plays") { played().any { it.optInt("album") == 7 } }

        val before = played().size
        button("Cover flow").performClick()
        assertEquals("FlipView", root.findFocus().javaClass.simpleName)
        assertTrue("the same album is in front", a.says("Santana  ·  1959  ·  Rock") || a.says("Miles Davis  ·  1959  ·  Jazz"))
        // OK turns it over: nothing plays yet
        press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertTrue(a.says("Back: the cover"))
        assertEquals(before, played().size)
        press(KeyEvent.KEYCODE_DPAD_CENTER)
        until("the whole album plays") { played().size == before + 1 }
        val first = played().last()
        assertFalse(first.has("index"))
        // a song of it, once they are known
        until("its second song") { press(KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_CENTER); played().last().optInt("index", -1) == 1 }
        assertEquals(first.optInt("album"), played().last().optInt("album"))
        press(KeyEvent.KEYCODE_BACK)
        assertTrue("the cover again, the page stays", page() != null && a.says("OK: its songs"))
        // to the other end of the row, whichever that is
        press(KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_DPAD_CENTER)
        until("another one plays") { played().any { it.optInt("album") != first.optInt("album") && played().indexOf(it) > before } }
        // leafing on has turned the cover back; the one now in front is open
        press(KeyEvent.KEYCODE_BACK)
        press(KeyEvent.KEYCODE_BACK)
        assertNull("back in the library", page())
        c.pause().stop().destroy()
    }

    @Test
    fun theStationsOfTheRadio() {
        internet = true
        val r = connect().radio
        val t = away { r.air("Szeged") }
        assertEquals("Szeged", t.place)
        assertEquals("Szeged", last("radio-dial").optString("place"))
        assertEquals(3, t.waves.size)
        assertNull(t.waves.first { it.name == "Silent" }.station)
        val s = away { r.search("", "HU", "jazz", 0) }
        assertEquals(60, s.next)
        assertEquals("jazz", last("radio-search").optString("tag"))
        assertFalse(away { r.search("", "HU", "", 60) }.more)
        away { r.keep(s.stations[0], true) }
        assertEquals("http://r/Tilos", last("radio-keep").getJSONObject("station").optString("url"))
    }

    @Test
    fun tuningTheRadio() {
        internet = true
        val (c, a) = radio()
        until("the scale") { dial(a)?.strip?.spots?.size == 3 }
        assertEquals(listOf("Jazzy", "Silent", "Kossuth"), dial(a)!!.strip.spots.map { it.name })
        // beyond the last one there is nothing
        repeat(4) { press(a, KeyEvent.KEYCODE_DPAD_RIGHT) }
        assertEquals("Kossuth", station(a))
        press(a, KeyEvent.KEYCODE_DPAD_CENTER)
        until("it plays") { asked.any { it.optString("op") == "play" } }
        assertEquals("http://r/Kossuth", last("play").getJSONObject("station").optString("url"))
        // a station without a stream is passed by, not played
        press(a, KeyEvent.KEYCODE_DPAD_LEFT)
        assertNull(station(a))
        press(a, KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals(1, asked.count { it.optString("op") == "play" })
        // down over the panel to the keys of the favourites, back to the scale
        repeat(2) { press(a, KeyEvent.KEYCODE_DPAD_DOWN) }
        assertEquals("Jazzy", station(a))
        assertTrue(dial(a)!!.back())
        assertFalse(dial(a)!!.back())
        c.pause().stop().destroy()
    }

    @Test
    fun theNeedleGoesToAStartedFavourite() {
        internet = true
        val (c, a) = radio()
        until("the scale") { dial(a)?.strip?.spots?.size == 3 }
        fun under() = dial(a)!!.strip.spots.firstOrNull { it.key == dial(a)!!.under }?.name
        repeat(2) { press(a, KeyEvent.KEYCODE_DPAD_DOWN) }
        // on the air under another address
        repeat(2) { press(a, KeyEvent.KEYCODE_DPAD_RIGHT) }
        assertEquals("Kossuth", under())
        press(a, KeyEvent.KEYCODE_DPAD_CENTER)
        assertTrue(dial(a)!!.strip.air)
        // not on the air: the scale of the country comes, although the directory's list does not have it
        press(a, KeyEvent.KEYCODE_DPAD_LEFT)
        assertEquals("Pest", station(a))
        press(a, KeyEvent.KEYCODE_DPAD_CENTER)
        until("the country's scale") { !dial(a)!!.strip.air && under() == "Pest" }
        assertEquals("the cursor stays on the key", "Pest", station(a))
        // from another country
        repeat(2) { press(a, KeyEvent.KEYCODE_DPAD_RIGHT) }
        press(a, KeyEvent.KEYCODE_DPAD_CENTER)
        until("the world's scale") { !dial(a)!!.strip.air && under() == "Oslo" }
        c.pause().stop().destroy()
    }

    @Test
    fun thePanelOfTheRadio() {
        internet = true
        val (c, a) = radio()
        until("the scale") { dial(a)?.strip?.spots?.size == 3 }
        repeat(3) { press(a, KeyEvent.KEYCODE_DPAD_RIGHT) }
        press(a, KeyEvent.KEYCODE_DPAD_DOWN)
        // the heart first; it is about the station under the needle, and plays nothing
        press(a, KeyEvent.KEYCODE_DPAD_CENTER)
        until("it is kept") { asked.any { it.optString("op") == "radio-keep" } }
        assertEquals("http://r/Kossuth", last("radio-keep").getJSONObject("station").optString("url"))
        assertTrue(asked.none { it.optString("op") == "play" })
        // the switch: to the internet and back, and the cursor stays on it
        repeat(3) { press(a, KeyEvent.KEYCODE_DPAD_RIGHT) }
        press(a, KeyEvent.KEYCODE_DPAD_CENTER)
        until("the internet") { !dial(a)!!.strip.air && dial(a)!!.strip.spots.isNotEmpty() }
        press(a, KeyEvent.KEYCODE_DPAD_CENTER)
        until("the air") { dial(a)!!.strip.air }
        assertTrue(dial(a)!!.part >= 0)
        assertTrue(dial(a)!!.back())
        assertFalse(dial(a)!!.back())
        c.pause().stop().destroy()
    }

    @Test
    fun theRadioOfAnOlderServer() {
        internet = true
        airs = false
        val (c, a) = radio()
        until("the country's stations") { (dial(a)?.strip?.spots?.size ?: 0) >= 2 }
        assertFalse(dial(a)!!.strip.air)
        c.pause().stop().destroy()
    }

    @Test
    fun theRadioWithoutTheInternet() {
        val (c, a) = radio()
        until("the reason") { "switched off" in (dial(a)?.note ?: "") }
        c.pause().stop().destroy()
    }

    private fun every(v: View): List<View> = listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { every(v.getChildAt(it)) } else emptyList()
    private fun dial(a: MaActivity) = every(a.window.decorView).firstNotNullOfOrNull { it as? RadioView }
    private fun station(a: MaActivity) = dial(a)?.station?.name
    private fun press(a: MaActivity, code: Int) {
        dial(a)!!.requestFocus()
        a.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, code))
        a.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, code))
    }
    private fun radio(): Pair<org.robolectric.android.controller.ActivityController<MaActivity>, MaActivity> {
        connect()
        val c = Robolectric.buildActivity(MaActivity::class.java, Intent()).setup()
        val a = c.get()
        until("the library") { a.says("Kind of Blue") }
        every(a.window.decorView).first { v -> v is TextView && v.text == "Radio" && v.isClickable }.performClick()
        until("the page") { dial(a) != null }
        return c to a
    }

    private fun phone(state: String, more: String = "", path: String = "nas/a/1.flac") = """{"id": "p", "name": "Phone", "phone": true, "kind": "", "on": true, "available": false, "state": "$state",
        "second": 60.0, "live": false, "track": {"path": "$path", "title": "So What", "artist": "Miles Davis", "album_id": 7, "length": 240.0}$more}"""

    @Test
    fun whatWaitsOnThePhone() {
        val s = connect()
        val now = System.currentTimeMillis() / 1000
        fun look(zone: String, who: Int? = 1): hu.otthon.launcher.music.Elsewhere? { onPhone = zone; return away { s.elsewhere("", who) } }
        assertEquals(null, look(""))
        // an older server: the history knows when; counted half a minute in, heard to its 60th second
        assertEquals("On your phone, 12 min ago", look(phone("stopped"))!!.said())
        assertEquals("On your phone, 5 min ago", look(phone("stopped", ""","at": ${now - 310}"""))!!.said())
        assertEquals("On your phone, 3 h ago", look(phone("paused", ""","at": ${now - 3 * 3600 - 5}"""))!!.said())
        assertEquals("Playing on your phone", look(phone("playing"))!!.said())
        assertEquals("Paused on your phone", look(phone("paused", path = "podcast:1"))!!.said())
        // too old, of unknown age, another listener's, or the TV's own player
        assertEquals(null, look(phone("stopped", ""","at": ${now - 90_000}""")))
        assertEquals(null, look(phone("stopped", path = "podcast:1")))
        assertEquals(null, look(phone("playing"), who = 2))
        onPhone = phone("playing"); assertEquals(null, away { s.elsewhere("p", 1) })
    }

    @Test
    fun theMusicOfThePhoneGoesOnHere() {
        connect()
        MagnusServer.setZone(ctx, "k", "Kitchen")
        onPhone = phone("stopped")
        val c = Robolectric.buildActivity(HomeActivity::class.java).setup()
        val card = { c.get().phone.card!! }
        until("the card") { card().visibility == View.VISIBLE && c.get().phone.shown?.said() == "On your phone, 12 min ago" }
        card().performClick()
        until("it plays here") { asked.any { it.optString("op") == "resume" } }
        assertEquals("p" to "k", last("zone-move").let { it.optString("from") to it.optString("to") })
        assertEquals("k", last("resume").optString("zone"))
        until("the card is gone") { card().visibility == View.GONE }
        c.pause().stop().destroy()
    }

    @Test
    fun theFavouritesPage() {
        internet = true
        connect()
        onPhone = phone("stopped")
        val c = Robolectric.buildActivity(MaActivity::class.java).setup()
        val a = c.get()
        until("the library") { a.says("Recently played") }
        every(a.window.decorView).first { it is TextView && it.text == "Favourites" && it.isClickable }.performClick()
        until("the page") { a.says("Heard lately, on every device") }
        for (t in listOf("Favourite albums", "Your lists and favourite stations", "Evening", "Jazzy", "Favourite songs", "Blue in Green")) assertTrue(t, a.says(t))
        assertEquals("marked", asked.last { it.optString("op") == "albums" }.optString("order"))
        val s = connect()
        away { s.favourite("magnus:album/7", false) }
        assertEquals("album" to 7, last("favourite").let { it.optString("kind") to it.optInt("ref") })
        val heard = away { s.marked() }.last().items
        assertEquals(listOf(R.drawable.place_phone, 0), heard.map { it.sign })
        c.pause().stop().destroy()
    }

    @Test
    fun theCardOnTheHomeScreen() {
        connect()
        val c = Robolectric.buildActivity(HomeActivity::class.java).setup()
        until("the card") { c.get().np.npMagnus?.title == "So What" && c.get().np.shows() }
        c.get().np.togglePlay()
        until("paused") { asked.any { it.optString("op") == "pause" } }
        c.pause().stop().destroy()
    }

    // ---------- Music Assistant ----------

    private fun withHome() {
        val url = homeAssistant()
        ConfigStore.edit(ctx) { it.put("ha_url", url).put("ha_token", "test") }
    }

    @Test
    fun theScreenOnMusicAssistant() {
        withHome()
        val c = Robolectric.buildActivity(MaActivity::class.java, Intent().putExtra("now", true)).setup()
        val a = c.get()
        until("the song is shown") { a.says("Time") && a.says("Qobuz") && a.says("FLAC · 44.1 kHz · 16 bit") }
        a.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_NEXT))
        until("skipped") { asked.any { it.optString("asked").endsWith("media_player/media_next_track") && it.optString("entity_id") == "media_player.room" } }
        for (act in listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) a.dispatchKeyEvent(KeyEvent(act, KeyEvent.KEYCODE_BACK))
        until("the library") { a.says("Recently played") && a.says("Dark Side") }
        c.pause().stop().destroy()
    }

    @Test
    fun songsOfMusicAssistant() {
        withHome()
        val s = MusicSystem.ASSISTANT.source(ctx, Config.load(ctx))!!
        assertEquals("media_player.room", away { s.connect() }!!.id)
        val album = away { s.home() }.first().items.single()
        val song = away { s.songs(album, "media_player.room") }.songs.single()
        assertEquals("Time" to "Pink Floyd", song.title to song.artist)
        away { s.playFrom("media_player.room", album, song, 0) }
        assertEquals("library://track/4", asked.last { it.has("start_item") }.getString("start_item"))
    }

    /** Home Assistant away for a moment: the way to the music screen stays. */
    @Test
    fun noAnswerIsNotNoMusicAssistant() {
        ConfigStore.edit(ctx) { it.put("ha_url", "http://127.0.0.1:1").put("ha_token", "test") }
        val c = Robolectric.buildActivity(MaActivity::class.java).setup()
        until("it says so") { c.get().says("Music Assistant did not answer.") }
        assertEquals(MusicSystem.ASSISTANT, MusicSystem.current(ctx, Config.load(ctx)))
        c.pause().stop().destroy()
    }

    // ---------- both ----------

    @Test
    fun theChoiceIsKept() {
        withHome()
        assertEquals(MusicSystem.ASSISTANT, MusicSystem.current(ctx, Config.load(ctx)))
        connect()
        val cfg = Config.load(ctx)
        // the one just connected is the one wanted
        assertEquals(MusicSystem.MAGNUS, MusicSystem.current(ctx, cfg))
        MusicSystem.choose(ctx, MusicSystem.ASSISTANT)
        assertEquals(MusicSystem.ASSISTANT, MusicSystem.current(ctx, cfg))
        MusicSystem.choose(ctx, MusicSystem.MAGNUS)
        MagnusServer.forget(ctx)
        // gone: the other one is left
        assertEquals(MusicSystem.ASSISTANT, MusicSystem.current(ctx, cfg))
    }
}

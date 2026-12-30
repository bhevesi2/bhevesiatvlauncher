package hu.otthon.launcher.core

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The logic that needs no Android, on the plain JVM: texts, corner buttons, addresses, releases, carried settings. */
class CoreTest {
    @Test
    fun hungarianTexts() {
        Lang.set("hu")
        try {
            assertEquals("Értesítések", Lang.tr("Notifications"))
            assertEquals("Értesítések · 3", Lang.tr("Notifications · 3"))
            assertEquals("Tegnap 21:10", Lang.tr("Yesterday 21:10"))
            assertEquals("Bejárat · Személy".lowercase(), Lang.tr("Bejárat · person").lowercase())
        } finally {
            Lang.set("en")
        }
        assertEquals("Notifications", Lang.tr("Notifications"))
    }

    @Test
    fun updateNumbers() {
        val r = Release("Build 136", 1000L, "x.apk")
        // published only 11 minutes after the installed build: still newer by its number
        assertEquals(true, Releases.isNewer("0.1.135", 989L, r))
        assertEquals(false, Releases.isNewer("0.1.136", 989L, r))
        assertEquals(false, Releases.isNewer("0.1.137", 989L, r))
        // no number to read: by the time
        assertEquals(true, Releases.isNewer(null, 900L, r))
        assertEquals(136, Releases.buildNumber("Build 136"))
    }

    @Test
    fun tokenOnlyToHomeAssistant() {
        val base = "http://192.168.2.2:8123"
        assertTrue(sameOrigin("http://192.168.2.2:8123/api/image/x.png", base))
        assertTrue(sameOrigin("HTTP://192.168.2.2:8123/x", base))
        assertFalse(sameOrigin("http://192.168.2.2:8123@evil.example/x", base))
        assertFalse(sameOrigin("http://evil.example/http://192.168.2.2:8123", base))
        assertFalse(sameOrigin("https://192.168.2.2:8123/x", base))
        assertFalse(sameOrigin("http://192.168.2.2:8124/x", base))
        assertTrue(sameOrigin("https://ha.example/x", "https://ha.example:443"))
        assertFalse(sameOrigin("not a url", base))
    }

    @Test
    fun homeCornerButtons() {
        val d = HomeSlots.from(JSONObject())
        assertFalse(d.custom)
        assertEquals(HomeSlots.DEFAULT_BOTTOM, d.bottom)
        // unknown ids, doubles, the status bar at the bottom and too many: cleaned up
        val l = HomeSlots.from(JSONObject("""{"home_bottom":["music","x","status","apps","music","games","cameras","library","today"],"home_top":["quick","music"]}"""))
        assertEquals(listOf("apps", "games", "cameras", "library", "today"), l.bottom)
        assertEquals(listOf("quick", "music"), l.top)
        // the quick settings can't go, and come back when left out
        assertNull(HomeSlots.remove(l, "quick"))
        val noQuick = HomeSlots.from(JSONObject("""{"home_bottom":["apps"],"home_top":["status","today","music","cameras"]}"""))
        assertTrue(noQuick.placed("quick"))
        assertTrue(noQuick.top.size <= HomeSlots.TOP_MAX)
        // full corners take nothing more
        assertNull(HomeSlots.add(l, "dashboard", false))
        val moved = HomeSlots.add(l, "today", true)!!
        assertEquals(listOf("quick", "music", "today"), moved.top)
        assertFalse("today" in moved.bottom)
        assertNull(HomeSlots.add(l, "status", false))
        assertEquals(listOf("music", "quick"), HomeSlots.shift(l, "quick", 1).top)
        assertEquals(l.top, HomeSlots.shift(l, "quick", -1).top)
        val r = HomeSlots.remove(l, "music")!!
        assertTrue("music" in r.unplaced())
        val j = JSONObject(); r.write(j)
        assertEquals(r, HomeSlots.from(j))
    }

    @Test
    fun releaseFromGitHub() {
        val r = Release.from(JSONObject("""{"name":"build-120","tag_name":"build-120","published_at":"2026-11-23T10:00:00Z",
            "assets":[{"name":"notes.txt","browser_download_url":"x"},{"name":"launcher.apk","browser_download_url":"https://e/launcher.apk"}]}"""))!!
        assertEquals("build-120", r.name)
        assertEquals("https://e/launcher.apk", r.apk)
        assertEquals(java.time.Instant.parse("2026-11-23T10:00:00Z").toEpochMilli() / 60_000L, r.minute)
        assertEquals(null, Release.from(JSONObject("""{"name":"x","published_at":"2026-11-23T10:00:00Z","assets":[]}""")))
    }

    @Test
    fun newerOnlyWellAfterTheInstalledBuild() {
        val r = Release("b", 1000L, "u")
        assertTrue(Releases.isNewer(900L, r))
        // a release published with the installed build (within 15 minutes) is the same build
        assertFalse(Releases.isNewer(990L, r))
        assertFalse(Releases.isNewer(1000L, r))
    }

    @Test
    fun settingsAreCarried() {
        val config = JSONObject("""{"ha_url":"http://x","ha_token":"secret"}""")
        val prefs = mapOf<String, Any?>(
            "kids_ha_pin" to "1234", "kids_ask" to true, "ma_present" to 3, "update_checked" to 5L,
            "local_adb" to "ok", "front" to true, "volume" to 0.5f, "set" to setOf("a", "b")
        )
        val packed = JSONObject(CarryPack.pack(config, prefs).toString())
        assertEquals("secret", packed.getJSONObject("config").getString("ha_token"))
        val back = CarryPack.values(packed).associate { it.key to it.value }
        assertEquals("1234", back["kids_ha_pin"])
        assertEquals(true, back["kids_ask"])
        assertEquals(3, back["ma_present"])
        assertEquals(0.5f, back["volume"])
        assertEquals(setOf("a", "b"), back["set"])
        // what belongs to the old install stays behind (its ADB key is not the new one's)
        assertFalse(back.containsKey("local_adb"))
        assertFalse(back.containsKey("front"))
        assertFalse(back.containsKey("update_checked"))
    }

    @Test
    fun settingsReadThroughTheSchema() {
        val empty = JSONObject()
        // missing: the defaults
        assertTrue(Schema.haOn.get(empty))
        assertEquals("alpine", Schema.background.get(empty))
        assertEquals(0.7f, Schema.dim.get(empty))
        assertEquals(20, Schema.popupSeconds.get(empty))
        assertEquals(Schema.DEFAULT_LIVE_URL, Schema.liveUrl.get(empty))
        assertNull(Schema.haUrl.get(empty))
        // stored the way the earlier builds stored them
        val old = JSONObject("""{"ha_url":" http://ha:8123/ ","clock_format":"12","clock_position":"center","dim":"0.5",
            "critters":7,"background":"alpesi","popups":{"seconds":200},"animations":"wild","state_entity":"light.x",
            "weather_place":"clock","christmas":"true","reco_hidden":["a","","b"]}""")
        assertEquals("http://ha:8123", Schema.haUrl.get(old))
        assertFalse(Schema.clock24.get(old))
        assertTrue(Schema.clockCenter.get(old))
        assertEquals(0.5f, Schema.dim.get(old))
        assertEquals(2, Schema.critters.get(old))
        assertEquals("alpine", Schema.background.get(old))
        assertEquals(120, Schema.popupSeconds.get(old))
        assertEquals("full", Schema.animations.get(old))
        assertNull(Schema.stateEntity.get(old))
        assertTrue(Schema.weatherByClock.get(old))
        assertTrue(Schema.christmas.get(old))
        assertEquals(listOf("a", "b"), Schema.recoHidden.get(old))
        // a value of the wrong type: the default, not a crash
        assertTrue(Schema.favoritesRow.get(JSONObject("""{"favorites_row":[1]}""")))
    }

    @Test
    fun settingsWrittenThroughTheSchema() {
        val j = JSONObject()
        Schema.clock24.put(j, false)
        Schema.weatherByClock.put(j, true)
        Schema.dim.put(j, 0.6999f)
        Schema.notifySeconds.put(j, 30)
        Schema.recoOrder.put(j, listOf("x", "y"))
        Schema.nowPlaying.put(j, "media_player.tv")
        // the words and places the settings file has always had
        assertEquals("12", j.getString("clock_format"))
        assertEquals("clock", j.getString("weather_place"))
        assertEquals(0.7, j.getDouble("dim"), 0.0001)
        assertEquals(30, j.getJSONObject("notify").getInt("seconds"))
        assertEquals(listOf("x", "y"), Schema.recoOrder.get(j))
        Schema.nowPlaying.put(j, null)
        assertFalse(j.has("now_playing"))
        Schema.weather.clear(j)
        Schema.notifySeconds.clear(j)
        assertFalse(j.getJSONObject("notify").has("seconds"))
        // the kids' keys live inside their own group
        val kids = JSONObject()
        Schema.Kids.limit.put(kids, 45)
        assertEquals(45, Schema.Kids.limit.get(kids))
        assertEquals(600, Schema.Kids.limit.get(JSONObject().put("limit", 9999)))
        assertEquals("Kids", Schema.Kids.name.get(JSONObject().put("name", "  ")))
    }

    @Test
    fun coloursFromPictures() {
        assertEquals(0xFFFF0000.toInt(), Vivid.fromHsv(0f, 1f, 1f))
        assertEquals(0xFF00FF00.toInt(), Vivid.fromHsv(120f, 1f, 1f))
        val hsv = FloatArray(3)
        Vivid.toHsv(0xFF0000FF.toInt(), hsv)
        assertEquals(240f, hsv[0], 0.01f)
        assertEquals(1f, hsv[1], 0.01f)
        // a red banner with a white logo: red, fully bright
        val red = IntArray(100) { if (it < 80) 0xFFD81F26.toInt() else 0xFFFFFFFF.toInt() }
        val c = Vivid.of(red)!!
        Vivid.toHsv(c, hsv)
        assertTrue(hsv[0] < 5f || hsv[0] > 355f)
        assertEquals(1f, hsv[2], 0.01f)
        // grey and see-through pictures have no colour of their own
        assertNull(Vivid.of(IntArray(100) { 0xFF808080.toInt() }))
        assertNull(Vivid.of(IntArray(100) { 0x20FF0000 }))
        assertEquals(0x80FF0000.toInt(), Vivid.mix(0xFFFF0000.toInt(), 0x00FF0000, 0.5f))
        assertEquals(0xFF000000.toInt() or 0x7F7F7F, Vivid.mix(0xFF000000.toInt(), 0xFFFEFEFE.toInt(), 0.5f))
        Vivid.toHsv(Vivid.dim(0xFFFF0000.toInt(), 0.5f), hsv)
        assertEquals(0.5f, hsv[2], 0.01f)
    }

    @Test
    fun liveBackgroundTimesAndPlaces() {
        assertEquals(-1, Ambient.next(-1, 0))
        assertEquals(0, Ambient.next(-1, 3))
        assertEquals(0, Ambient.next(2, 3))
        assertEquals(1f, Ambient.glowLeft(Ambient.HOLD_MS))
        assertEquals(0.5f, Ambient.glowLeft(Ambient.HOLD_MS + Ambient.BACK_MS / 2), 0.001f)
        assertEquals(0f, Ambient.glowLeft(Ambient.HOLD_MS + Ambient.BACK_MS))
        // a wide picture: the hero area at the top right, touching the right edge
        val wide = Ambient.place(1920, 1080, 16f / 9f)
        assertEquals(1920, wide[2])
        assertEquals(0, wide[1])
        assertEquals(1920 - (1920 * 0.68f).toInt(), wide[4])
        assertTrue(wide[2] - wide[0] >= wide[6] - wide[4] && wide[3] - wide[1] >= wide[7] - wide[5])
        // a poster: the full height at the right edge
        val tall = Ambient.place(1920, 1080, 2f / 3f)
        assertEquals(1080, tall[3])
        assertEquals(1920 - 720, tall[0])
    }

    @Test
    fun afterACrash() {
        val now = 50 * Recovery.WINDOW_MS
        val min = 60_000L
        // the first: started again
        assertEquals(Recovery.Action.RESTART, Recovery.after(listOf(now), now, false))
        // a second within ten minutes: safe mode
        assertEquals(Recovery.Action.RESTART_SAFE, Recovery.after(listOf(now - 3 * min, now), now, false))
        // one long ago does not count
        assertEquals(Recovery.Action.RESTART, Recovery.after(listOf(now - 11 * min, now), now, false))
        // in safe mode, or too many: the TV's own home screen
        assertEquals(Recovery.Action.STOCK_HOME, Recovery.after(listOf(now), now, true))
        assertEquals(Recovery.Action.STOCK_HOME, Recovery.after(listOf(now - 4 * min, now - 3 * min, now - 2 * min, now), now, false))
        assertEquals(listOf(now - min, now), Recovery.recent(listOf(now - 20 * min, now - min, now), now))
        // a part rests after a few failures
        assertFalse(Recovery.partOff(Recovery.PART_FAILS - 1))
        assertTrue(Recovery.partOff(Recovery.PART_FAILS))
    }

    @Test
    fun howAGameRuns() {
        val A = GameEngine
        // heavy by name, by its file's name, or by size
        assertTrue(A.heavy("GTA", "Games\\gta.zip", 5_000_000))
        assertTrue(A.heavy("Game", "Games\\tomb_raider.zip", 5_000_000))
        assertTrue(A.heavy("Big one", "x.zip", 70L * 1024 * 1024))
        assertFalse(A.heavy("Prince of Persia", "pop.zip", 1_000_000))
        // automatic: RetroArch for the heavy ones only
        assertEquals(A.RETROARCH, A.pick(null, A.AUTO, true, true))
        assertEquals(A.BUILTIN, A.pick(null, A.AUTO, true, false))
        // for every game
        assertEquals(A.RETROARCH, A.pick(null, A.RETROARCH, true, false))
        assertEquals(A.BUILTIN, A.pick(null, A.BUILTIN, true, true))
        // the game's own choice comes first
        assertEquals(A.BUILTIN, A.pick(A.BUILTIN, A.RETROARCH, true, true))
        assertEquals(A.RETROARCH, A.pick(A.RETROARCH, A.BUILTIN, true, false))
        // without RetroArch: built in, whatever was chosen
        assertEquals(A.BUILTIN, A.pick(A.RETROARCH, A.RETROARCH, false, true))
        assertEquals(A.AUTO, Schema.gamesEngine.get(JSONObject()))
        // Prehistorik 2 has an engine of its own, by its name or its file's
        assertTrue(A.hasOwnEngine("Prehistorik 2", "Games\\Prehistorik 2"))
        assertTrue(A.hasOwnEngine("Game", "Games\\PRE2.zip"))
        assertTrue(A.hasOwnEngine("Prehistorik II", "x.zip"))
        assertFalse(A.hasOwnEngine("Prehistorik", "Games\\prehistorik.zip"))
        assertFalse(A.hasOwnEngine("Prehistorik Man", "x.zip"))
        assertFalse(A.hasOwnEngine("Prepare 2", "Games\\Pre2x.zip"))
        // and the two Blues Brothers games, each with its own
        assertEquals("blues", A.ownEngine("bluesbrothers", "Games\\bluesbrothers.zip"))
        assertEquals("blues", A.ownEngine("The Blues Brothers", "x.zip"))
        assertEquals("ja", A.ownEngine("Blues Brothers Jukebox Adventure", "x.zip"))
        assertEquals("ja", A.ownEngine("Game", "Games\\BBJA"))
        assertEquals("pre2", A.ownEngine("Prehistorik 2", "x.zip"))
        assertEquals(null, A.ownEngine("Aladdin", "Games\\Aladdin.zip"))
        // and runs with it, whatever the one for every game, with or without RetroArch
        assertEquals(A.NATIVE, A.pick(null, A.AUTO, false, false, true))
        assertEquals(A.NATIVE, A.pick(null, A.RETROARCH, true, true, true))
        assertEquals(A.NATIVE, A.pick(A.NATIVE, A.BUILTIN, true, false, true))
        // unless its own choice says otherwise
        assertEquals(A.BUILTIN, A.pick(A.BUILTIN, A.AUTO, true, false, true))
        assertEquals(A.RETROARCH, A.pick(A.RETROARCH, A.AUTO, true, false, true))
        // a choice of the own engine for a game that has none: as before
        assertEquals(A.BUILTIN, A.pick(A.NATIVE, A.AUTO, true, false, false))
    }

    @Test
    fun aPictureFromTheFilm() {
        val P = FramePick
        // where to look: past the opening, before the credits
        val t = P.times(100 * 60_000L)
        assertEquals(5, t.size)
        assertTrue(t.first() >= 15 * 60_000L && t.last() <= 70 * 60_000L)
        assertEquals(2, P.times(0).size)
        // a wide film: black bars cut off, a fade is not bars
        val w = 16; val h = 9
        fun frame(f: (Int, Int) -> Int) = IntArray(w * h) { f(it % w, it / w) }
        val black = 0xFF000000.toInt()
        val wide = frame { x, y -> if (y < 2 || y >= h - 2) black else (0xFF000000.toInt() or ((x * 15) shl 16) or ((y * 25) shl 8) or 0x40) }
        assertEquals(2 to 2, P.bars(wide, w, h))
        assertEquals(0 to 0, P.bars(frame { _, _ -> black }, w, h))
        // a picture with something in it beats a dark one and a flat grey one
        val busy = P.score(wide, w, h, 2, 2)
        val dark = P.score(frame { x, _ -> 0xFF000000.toInt() or (x shl 16) }, w, h)
        val grey = P.score(frame { _, _ -> 0xFF777777.toInt() }, w, h)
        assertTrue(busy > grey && grey > dark)
        assertEquals(0, P.best(listOf(busy, grey, dark)))
        assertEquals(-1, P.best(emptyList()))
        // a film that could not be read: tried again when its file changes, or after a month
        val day = 86_400_000L
        assertFalse(P.tryAgain(0L, 5L, 5L, 2 * day))
        assertTrue(P.tryAgain(0L, 5L, 6L, 2 * day))
        assertTrue(P.tryAgain(0L, 5L, 5L, 31 * day))
    }

    @Test
    fun whichPlayerPlaysIt() {
        val S = Streaming
        assertTrue(S.vlcFirst("Films\\Old.WMV", false))
        assertTrue(S.vlcFirst("a.rmvb", false))
        assertFalse(S.vlcFirst("a.mkv", false))
        assertTrue(S.vlcFirst("a.avi", true))
        // the network's errors stay with Media3, the file's go to VLC
        assertFalse(S.toVlc(2001))
        assertFalse(S.toVlc(1003))
        assertTrue(S.toVlc(3003))
        assertTrue(S.toVlc(4001))
        // ranges
        assertEquals(0L to 99L, S.range(null, 100))
        assertEquals(10L to 99L, S.range("bytes=10-", 100))
        assertEquals(10L to 19L, S.range("bytes=10-19", 100))
        assertEquals(90L to 99L, S.range("bytes=-10", 100))
        assertEquals(10L to 99L, S.range("bytes=10-500", 100))
    }

    @Test
    fun loudnessAsBroadcastingMeasuresIt() {
        fun sine(rate: Int, ch: Int, amp: Double, seconds: Double): FloatArray {
            val n = (rate * seconds).toInt()
            return FloatArray(n * ch) { i -> (amp * Math.sin(2 * Math.PI * 997.0 * (i / ch) / rate)).toFloat() }
        }
        // a full-scale 997 Hz sine in one channel is -3.01 LUFS (BS.1770's own check)
        val m = Loudness.Meter(48000, 1)
        m.feed(sine(48000, 1, 1.0, 10.0), 480000)
        assertEquals(-3.01, m.integrated()!!, 0.1)
        // in both channels at -20 dBFS: -20 + 3 - 3.01
        val st = Loudness.Meter(44100, 2)
        st.feed(sine(44100, 2, Loudness.linear(-20.0), 10.0), 441000)
        assertEquals(-20.0, st.integrated()!!, 0.15)
        // silence between does not pull it down (the gates), a jump does not break it
        val g = Loudness.Meter(48000, 1)
        g.feed(sine(48000, 1, Loudness.linear(-20.0), 5.0), 240000)
        g.gap()
        g.feed(FloatArray(240000), 240000)
        g.feed(sine(48000, 1, Loudness.linear(-20.0), 5.0), 240000)
        assertEquals(-23.01, g.integrated()!!, 0.15)
        // too little: no answer
        val short = Loudness.Meter(48000, 1)
        short.feed(sine(48000, 1, 1.0, 1.0), 48000)
        assertEquals(null, short.integrated())
        // the gain, kept within 10 dB
        assertEquals(3.0, Loudness.gainDb(-26.0), 1e-9)
        assertEquals(10.0, Loudness.gainDb(-45.0), 1e-9)
        assertEquals(-10.0, Loudness.gainDb(-5.0), 1e-9)
        // following a film's level while it plays: slowly, and only after half a minute
        assertEquals(0.0, Loudness.follow(0.0, -30.0, 10.0), 1e-9)
        assertEquals(0.5, Loudness.follow(0.0, -30.0, 60.0), 1e-9)
        // night mode: nothing below the threshold, two thirds of what is above it off
        assertEquals(0.0, Loudness.compress(-30.0), 1e-9)
        assertEquals(-6.0, Loudness.compress(-17.0), 1e-9)
        // the soft limit: never past full scale
        assertEquals(0.5f, Loudness.soft(0.5f), 0f)
        assertTrue(Loudness.soft(3f) <= 1f && Loudness.soft(-3f) >= -1f)
        assertEquals(6, Loudness.weights(6).size)
        assertEquals(5, Loudness.sampleTimes(100 * 60_000L).size)
    }

    /** Minutes in Hungarian words. */
    @Test
    fun minutesInWords() {
        Lang.set("hu")
        try {
            assertEquals("még 57 perc", Lang.tr("57 min left"))
            assertEquals("még 1 óra 5 perc", Lang.tr("65 min left"))
            assertEquals("még 2 óra", Lang.tr("120 min left"))
            assertEquals("1 óra 40 perc", Lang.tr("1h 40m"))
            assertEquals("45 perc", Lang.tr("0h 45m"))
        } finally { Lang.set("en") }
    }
}

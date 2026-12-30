package hu.otthon.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Test
import hu.otthon.launcher.tv.AutoOff
import hu.otthon.launcher.kids.Avatars
import hu.otthon.launcher.ui.C
import hu.otthon.launcher.apps.Folders
import hu.otthon.launcher.media.FrameRate
import hu.otthon.launcher.games.Games
import hu.otthon.launcher.lovelace.HaMeta
import hu.otthon.launcher.ha.Inbox
import hu.otthon.launcher.kids.Kids
import hu.otthon.launcher.lovelace.LiveHa
import hu.otthon.launcher.lovelace.LoveCards
import hu.otthon.launcher.lovelace.LoveCond
import hu.otthon.launcher.lovelace.LoveFmt
import hu.otthon.launcher.lovelace.Lovelace
import hu.otthon.launcher.base.LowRam
import hu.otthon.launcher.media.MediaLib
import hu.otthon.launcher.media.MusicInfo
import hu.otthon.launcher.media.OpenData
import hu.otthon.launcher.base.PopupTrigger
import hu.otthon.launcher.media.RecoDisk
import hu.otthon.launcher.games.RetroArch
import hu.otthon.launcher.base.SecretBox
import hu.otthon.launcher.lovelace.St

/** The parts that decide things without a screen: run by the build before every release. */
class LogicTest {

    /** A status with its label: the value in the launcher's language, numbers as it writes them. */
    @Test
    fun aStatusWithItsLabel() {
        fun chip(entity: String, label: String, state: String, attrs: JSONObject = JSONObject()) =
            hu.otthon.launcher.base.Fmt.chip(hu.otthon.launcher.base.HaItem(entity, label, ""), JSONObject().put("state", state).put("attributes", attrs))
        val lock = JSONObject().put("device_class", "lock")
        val door = JSONObject().put("device_class", "door")
        val heat = JSONObject().put("unit_of_measurement", "°C")
        try {
            hu.otthon.launcher.core.Lang.set("hu")
            assertEquals("Kapu zárva", chip("binary_sensor.gate", "Kapu", "off", lock))
            assertEquals("Kapu nyitva", chip("binary_sensor.gate", "Kapu", "on", door))
            assertEquals("Nappali 22,4°", chip("sensor.t", "Nappali", "22.4", heat))
            assertEquals("Áram 640 W", chip("sensor.p", "Áram", "640", JSONObject().put("unit_of_measurement", "W")))
            hu.otthon.launcher.core.Lang.set("en")
            assertEquals("Gate Open", chip("binary_sensor.gate", "Gate", "on", door))
            assertEquals("Living 22.4°", chip("sensor.t", "Living", "22.4", heat))
        } finally { hu.otthon.launcher.core.Lang.set("en") }
    }

    @Test
    fun noteFromTheHelper() {
        val n = Inbox.note("1794651277|garage|warn|Garage gate open|Open for 15 minutes")
        assertNotNull(n)
        assertEquals("note:1794651277", n!!.id)
        assertEquals(1794651277000L, n.at)
        assertEquals("garage", n.icon)
        assertEquals("warn", n.level)
        assertEquals("Garage gate open", n.title)
        assertEquals("Open for 15 minutes", n.text)
    }

    @Test
    fun noteKeepsBarsInItsText() {
        assertEquals("a | b", Inbox.note("5|bell|info|T|a | b")!!.text)
    }

    @Test
    fun notANote() {
        assertNull(Inbox.note(""))
        assertNull(Inbox.note("unknown"))
        assertNull(Inbox.note("x|bell|info|T|text"))
        assertNull(Inbox.note("5|bell|info| | "))
    }

    @Test
    fun alertIdIsTheSameForTheSameChange() {
        val t = PopupTrigger("binary_sensor.entrance_camera_person_occupancy", "camera.entrance_camera")
        assertEquals(Inbox.alert(t, 1_000_500L).id, Inbox.alert(t, 1_000_900L).id)
        assertEquals("camera.entrance_camera", Inbox.alert(t, 1L).camera)
    }

    @Test
    fun triggerTitleAndCamera() {
        val t = PopupTrigger("binary_sensor.entrance_camera_person_occupancy", "camera.entrance_camera")
        assertEquals("Entrance · person", t.title)
        assertEquals("camera.driveway_camera", PopupTrigger.cameraFor("binary_sensor.driveway_camera_person_occupancy"))
    }

    @Test
    fun memoryTiers() {
        // the TCL reports 2.4 GB
        assertEquals(LowRam.HIGH, LowRam.auto(2.34, false, 192))
        // near a boundary the maker's per-app limit decides
        assertEquals(LowRam.HIGH, LowRam.auto(2.15, false, 192))
        assertEquals(LowRam.MEDIUM, LowRam.auto(2.15, false, 128))
        // a 2 GB TV like the Sony
        assertEquals(LowRam.MEDIUM, LowRam.auto(1.8, false, 192))
        assertEquals(LowRam.MEDIUM, LowRam.auto(1.45, false, 256))
        assertEquals(LowRam.LOW, LowRam.auto(1.45, false, 128))
        assertEquals(LowRam.LOW, LowRam.auto(1.2, false, 256))
        // Android's own low-RAM mark wins
        assertEquals(LowRam.LOW, LowRam.auto(3.0, true, 512))
    }

    @Test
    fun recoPictureSizes() {
        // kept in steps of 128 pixels, never smaller than shown
        assertEquals(128, RecoDisk.bucket(0))
        assertEquals(128, RecoDisk.bucket(100))
        assertEquals(128, RecoDisk.bucket(128))
        assertEquals(256, RecoDisk.bucket(129))
        assertEquals(512, RecoDisk.bucket(493))
        // one file per address, the same each time
        assertEquals(RecoDisk.hash("https://x/a.jpg"), RecoDisk.hash("https://x/a.jpg"))
        assertEquals(40, RecoDisk.hash("https://x/a.jpg").length)
    }

    @Test
    fun autoOffCommands() {
        val c = AutoOff.parse("1795725209|sensor.living_room_tv_launcher|auto_off|60")!!
        assertEquals(1795725209L, c.id)
        assertEquals("sensor.living_room_tv_launcher", c.target)
        assertEquals("auto_off", c.command)
        assertEquals(60, c.seconds)
        assertEquals("cancel", AutoOff.parse("1795725300|sensor.x_launcher|cancel")!!.command)
        assertEquals(60, AutoOff.parse("1|sensor.x|auto_off")!!.seconds)
        assertEquals(10, AutoOff.parse("1|sensor.x|auto_off|2")!!.seconds)
        assertNull(AutoOff.parse(""))
        assertNull(AutoOff.parse("unknown"))
        assertNull(AutoOff.parse("x|sensor.x|auto_off"))
    }

    @Test
    fun folders() {
        var list = listOf(Folders.Folder("a", "Sport", listOf("p1")), Folders.Folder("b", "Kids", emptyList()))
        // an app is in one folder at most
        list = Folders.withApp(list, "b", "p1")
        assertEquals(emptyList<String>(), list[0].apps)
        assertEquals(listOf("p1"), list[1].apps)
        assertEquals("b", Folders.folderOf(list, "p1")!!.id)
        list = Folders.without(list, "p1")
        assertNull(Folders.folderOf(list, "p1"))
        // stored and read back
        val back = Folders.parse(Folders.toJson(Folders.withApp(list, "a", "p2")))
        assertEquals(listOf("p2"), back[0].apps)
        assertEquals("Kids", back[1].name)
        assertEquals(emptyList<Folders.Folder>(), Folders.parse("not json"))
        // names and ids that are not taken
        assertEquals("Folder 1", Folders.nextName(emptyList(), "Folder"))
        assertEquals("Folder 2", Folders.nextName(listOf(Folders.Folder("x", "Folder 1", emptyList())), "Folder"))
        assertEquals("folder:a", Folders.token("a"))
        assertEquals("a", Folders.idOf("folder:a"))
    }

    @Test
    fun mediaNames() {
        val f = MediaLib.guess("Filmek\\Dune.Part.Two.2024.2160p.UHD.BluRay.DV.HDR.x265-GRP.mkv")
        assertEquals(false, f.series)
        assertEquals("Dune Part Two", f.title)
        assertEquals(2024, f.year)
        assertEquals(true, f.uhd)
        assertEquals(true, f.dv)
        val e = MediaLib.guess("Sorozatok\\The Bear\\Season 2\\The.Bear.S02E05.1080p.WEB-DL.mkv")
        assertEquals(true, e.series)
        assertEquals("The Bear", e.title)
        assertEquals(2, e.season)
        assertEquals(5, e.episode)
        // only the episode in the name: the series' folder gives the title
        val f2 = MediaLib.guess("Sorozatok\\Shogun\\S01E03.mkv")
        assertEquals("Shogun", f2.title)
        assertEquals(3, f2.episode)
        val m = MediaLib.guess("Filmek\\A Tanú (1969).avi")
        assertEquals("A Tanú", m.title)
        assertEquals(1969, m.year)
        // a year in the title is not the release year
        val y = MediaLib.guess("2001 A Space Odyssey 1968 1080p.mkv")
        assertEquals("2001 A Space Odyssey", y.title)
        assertEquals(1968, y.year)
    }

    @Test
    fun networkPaths() {
        assertEquals(Triple("192.168.2.2", "Filmek", ""), MediaLib.parsePath("\\\\192.168.2.2\\Filmek"))
        assertEquals(Triple("NAS", "Media", "Sorozatok/4K"), MediaLib.parsePath("\\\\NAS\\Media\\Sorozatok\\4K\\"))
        assertEquals(Triple("NAS", "Media", "Filmek"), MediaLib.parsePath("smb://NAS/Media/Filmek"))
        assertEquals(Triple("NAS", "Media", ""), MediaLib.parsePath("NAS/Media"))
        assertNull(MediaLib.parsePath("\\\\NAS"))
    }

    @Test
    fun frameRates() {
        val tcl = listOf(60f, 59.94f, 50f, 30f, 24f, 23.976f, 120f)
        assertEquals(23.976f, FrameRate.pick(23.976f, tcl))
        assertEquals(50f, FrameRate.pick(25f, tcl))
        assertEquals(59.94f, FrameRate.pick(29.97f, tcl))
        // only 24 Hz for a 23.976 film: close enough (one frame in 42 s)
        assertEquals(24f, FrameRate.pick(23.976f, listOf(60f, 50f, 24f)))
        // a 60 Hz-only screen keeps what it has
        assertEquals(null, FrameRate.pick(23.976f, listOf(60f)))
        assertEquals(60f, FrameRate.pick(60f, listOf(60f, 50f)))
    }

    @Test
    fun musicNames() {
        assertEquals("Abbey Road", MusicInfo.bare("Abbey Road (Remastered 2009)"))
        assertEquals("Help!", MusicInfo.bare("Help! - 2009 Remaster"))
        assertEquals("Parachutes", MusicInfo.bare("Parachutes [Deluxe Edition]"))
        assertEquals("beyonce and jay z", MusicInfo.norm("Beyoncé & Jay-Z"))
        assertEquals("ossian", MusicInfo.norm("Ossián"))
    }

    @Test
    fun variousArtists() {
        assertEquals(true, MusicInfo.isVarious("Various Artists"))
        assertEquals(true, MusicInfo.isVarious("VA"))
        assertEquals(false, MusicInfo.isVarious("ZZ Top"))
        assertEquals("ZZ Top", MusicInfo.mainArtist(List(10) { "ZZ Top" }))
        assertEquals("ZZ Top", MusicInfo.mainArtist(List(8) { "ZZ Top" } + listOf("A", "B")))
        assertEquals(null, MusicInfo.mainArtist(listOf("Kaitlyn Williams", "Seth Lewis Trio", "Kenrick Mervine", "Tom Amend")))
    }

    // ---------- AVI MPEG-4 (XviD/DivX) mending: headers to the decoder, packed frames, B-frame times ----------

    private class Rec : androidx.media3.extractor.TrackOutput {
        val times = ArrayList<Long>()
        var csd: ByteArray? = null
        var fps = -1f
        override fun format(format: androidx.media3.common.Format) { csd = format.initializationData.firstOrNull(); fps = format.frameRate }
        override fun sampleData(input: androidx.media3.common.DataReader, length: Int, allowEndOfInput: Boolean, sampleDataPart: Int): Int {
            val b = ByteArray(length); var n = 0
            while (n < length) { val r = input.read(b, n, length - n); if (r < 0) break; n += r }
            return n
        }
        override fun sampleData(data: androidx.media3.common.util.ParsableByteArray, length: Int, sampleDataPart: Int) { data.skipBytes(length) }
        override fun sampleMetadata(timeUs: Long, flags: Int, size: Int, offset: Int, cryptoData: androidx.media3.extractor.TrackOutput.CryptoData?) { times.add(timeUs / 40_000) }
    }

    private fun bits(s: String): ByteArray { val b = s.padEnd(((s.length + 7) / 8) * 8, '1'); return ByteArray(b.length / 8) { i -> b.substring(i * 8, i * 8 + 8).toInt(2).toByte() } }
    private val vol = byteArrayOf(0, 0, 1, 0x20) + bits("0" + "00000001" + "0" + "0001" + "0" + "00" + "1" + "0000000000011001" + "1" + "0")
    private fun vop(type: Int, coded: Boolean, payload: Int) =
        byteArrayOf(0, 0, 1, 0xB6.toByte()) + bits(type.toString(2).padStart(2, '0') + "0" + "1" + "00001" + "1" + (if (coded) "1" else "0")) + ByteArray(payload) { 0x55 }

    private fun mend(chunks: List<ByteArray>): Rec {
        val rec = Rec()
        val cls = Class.forName("hu.otthon.launcher.media.Mp4vTrack")
        val t = cls.getDeclaredConstructor(androidx.media3.extractor.TrackOutput::class.java).apply { isAccessible = true }.newInstance(rec) as androidx.media3.extractor.TrackOutput
        t.format(androidx.media3.common.Format.Builder().setSampleMimeType("video/mp4v-es").build())
        chunks.forEachIndexed { i, c ->
            t.sampleData(androidx.media3.common.util.ParsableByteArray(c), c.size)
            t.sampleMetadata(i * 40_000L, if (i == 0) androidx.media3.common.C.BUFFER_FLAG_KEY_FRAME else 0, c.size, 0, null)
        }
        cls.getDeclaredMethod("flush").apply { isAccessible = true }.invoke(t)
        return rec
    }

    @Test
    fun aviMpeg4() {
        val normal = mend(listOf(vol + vop(0, true, 50), vop(1, true, 30), vop(2, true, 10), vop(2, true, 11), vop(1, true, 31), vop(2, true, 12)))
        assertEquals(listOf(0L, 3L, 1L, 2L, 5L, 4L), normal.times)
        assertEquals(true, normal.csd?.take(4) == listOf<Byte>(0, 0, 1, 0x20))
        // the frame rate Media3's AVI reader leaves out: 40 ms chunks, 25 fps
        assertEquals(25f, normal.fps, 0.01f)
        val packed = mend(listOf(vol + vop(0, true, 50), vop(1, true, 30) + vop(2, true, 10), vop(1, false, 0), vop(1, true, 31) + vop(2, true, 11), vop(1, false, 0)))
        assertEquals(listOf(0L, 2L, 1L, 4L, 3L), packed.times)
        val skipped = mend(listOf(vol + vop(0, true, 50), vop(1, true, 30), vop(1, false, 0), vop(1, true, 31)))
        assertEquals(listOf(0L, 1L, 3L), skipped.times)
    }

    @Test
    fun tvmazeText() {
        assertEquals("Chef Carmen \"Carmy\" Berzatto & co.\nSeason two.", OpenData.plain("<p>Chef <b>Carmen</b> &quot;Carmy&quot; Berzatto &amp; co.</p><p>Season two.</p>"))
    }

    @Test
    fun lovelaceEntities() {
        val c = JSONObject("""{"views":[{"cards":[{"type":"tile","entity":"light.a","card_mod":{"style":"{{ states('light.x') }}"}},
            {"type":"markdown","content":"{{ states('sensor.t') }} {{ is_state(\"switch.p\", 'on') }}"},{"type":"button","name":"x.y"}]}]}""")
        val e = Lovelace.entitiesIn(c)
        assertTrue("light.a" in e)
        assertTrue("sensor.t" in e)
        assertTrue("switch.p" in e)
        assertFalse("light.x" in e)
        assertFalse("x.y" in e)
    }

    /** One malformed id and Home Assistant refuses the whole subscription: no card would have a value. */
    @Test
    fun lovelaceEntityIdsOnlyValid() {
        val c = JSONObject("""{"type":"markdown","entity":"sensor.b_","content":"{% for s in states.sensor if s.entity_id.startswith('sensor.heating_') %}{{ states('sensor.room_1') }}{{ states('sensor._x') }}{% endfor %}"}""")
        assertEquals(setOf("sensor.room_1"), Lovelace.entitiesIn(c))
        assertFalse(Lovelace.isEntity("sensor.a__b"))
        assertTrue(Lovelace.isEntity("binary_sensor.living_room_tv"))
    }

    @Test
    fun lovelaceConditions() {
        val states = mapOf("binary_sensor.g" to St("on", JSONObject(), 0, 0), "sensor.n" to St("3", JSONObject(), 0, 0))
        val f = { id: String -> states[id] }
        assertTrue(LoveCond.all(JSONArray("""[{"condition":"state","entity":"binary_sensor.g","state":"on"}]"""), f))
        assertFalse(LoveCond.all(JSONArray("""[{"condition":"state","entity":"binary_sensor.g","state_not":"on"}]"""), f))
        assertTrue(LoveCond.all(JSONArray("""[{"condition":"numeric_state","entity":"sensor.n","above":0}]"""), f))
        assertFalse(LoveCond.all(JSONArray("""[{"condition":"numeric_state","entity":"sensor.n","below":2}]"""), f))
        assertFalse(LoveCond.all(JSONArray("""[{"condition":"state","entity":"media_player.x","state":["playing","paused"]}]"""), f))
        assertTrue(LoveCond.all(JSONArray("""[{"condition":"or","conditions":[{"condition":"state","entity":"media_player.x","state":"on"},{"entity":"binary_sensor.g","state":"on"}]}]"""), f))
        assertTrue(LoveCond.all(JSONArray("""[{"condition":"screen","media_query":"(min-width: 1024px)"}]"""), f))
        assertFalse(LoveCond.all(JSONArray("""[{"condition":"screen","media_query":"(max-width: 767px)"}]"""), f))
        assertTrue(LoveCond.all(null, f))
    }

    @Test
    fun lovelaceLiveStates() {
        val l = LiveHa("http://x", "t", {}, {})
        l.merge(JSONObject("""{"a":{"light.a":{"s":"on","a":{"brightness":100,"friendly_name":"A"},"lu":1700000000.5}}}"""))
        assertEquals("on", l.states["light.a"]!!.state)
        assertEquals(1700000000500L, l.states["light.a"]!!.changed)
        l.merge(JSONObject("""{"c":{"light.a":{"+":{"s":"off","lc":1700000100.0,"a":{"x":1}},"-":{"a":["brightness"]}}}}"""))
        val s = l.states["light.a"]!!
        assertEquals("off", s.state)
        assertFalse(s.attrs.has("brightness"))
        assertEquals(1, s.attrs.optInt("x"))
        assertEquals("A", s.attrs.optString("friendly_name"))
        assertEquals(1700000100000L, s.changed)
        l.merge(JSONObject("""{"r":["light.a"]}"""))
        assertNull(l.states["light.a"])
    }

    @Test
    fun lovelaceIconsAndNumbers() {
        val icons = JSONObject("""{"sensor":{"battery":{"default":"mdi:battery","range":{"0":"mdi:battery-alert","50":"mdi:battery-50"}}},
            "binary_sensor":{"_":{"default":"mdi:radiobox-blank"},"door":{"default":"mdi:door-closed","state":{"on":"mdi:door-open"}}}}""")
        val m = HaMeta(icons, JSONObject(), mapOf("component.binary_sensor.entity_component.door.state.on" to "Open!"), JSONObject(), "°C")
        assertEquals("mdi:battery-50", m.icon("sensor.b", "60", "battery"))
        assertEquals("mdi:battery-alert", m.icon("sensor.b", "10", "battery"))
        assertEquals("mdi:door-open", m.icon("binary_sensor.d", "on", "door"))
        assertEquals("mdi:door-closed", m.icon("binary_sensor.d", "off", "door"))
        assertEquals("mdi:radiobox-blank", m.icon("binary_sensor.m", "off", ""))
        assertEquals("Open!", m.stateWord("binary_sensor.d", "on", "door"))
        assertEquals("21.5 °C", LoveFmt.number("21.456", 1, "°C"))
        assertEquals("45%", LoveFmt.number("45", -1, "%"))
        assertEquals("0.25 kW", LoveFmt.number("0.25", -1, "kW"))
        assertEquals(0xFFF44336.toInt(), LoveFmt.color("red"))
        assertEquals(0xFF112233.toInt(), LoveFmt.color("#112233"))
        assertEquals(0xFF0A141E.toInt(), LoveFmt.color("rgb(10, 20, 30)"))
    }

    @Test
    fun gameTitlesAndPrograms() {
        assertEquals("GRAND THEFT AUTO", Games.cleanTitle("GRAND.THEFT.AUTO", true))
        assertEquals("Prehistorik 2", Games.cleanTitle("Prehistorik_2 (1993).zip", false))
        assertEquals("Commander Keen 4", Games.cleanTitle("Commander Keen 4", true))
        assertEquals("Doom", Games.cleanTitle("Doom.jsdos", false))
        val g = Games.Game("x", "Prehistorik", "s", "Games\\Prehistorik", "dir", 0, 0, null)
        assertEquals("PRE.EXE", Games.guess(g, listOf("PRE.EXE")))
        assertEquals("PREHIST/PRE.EXE", Games.guess(g, listOf("PREHIST/INSTALL.BAT", "PREHIST/PRE.EXE", "PREHIST/PATCH.COM")))
        assertNull(Games.guess(g, listOf("A.EXE", "B.EXE")))
        val conf = Games.dosboxConf("PREHIST/PRE.EXE", 1)
        assertTrue(conf.contains("cd \\PREHIST\nPRE.EXE\n"))
        assertTrue(conf.contains("frameskip=1"))
        assertTrue(conf.contains("rem OTTHON-GAME-ENDED"))
        assertTrue(Games.dosboxConf("GO.BAT").contains("call GO.BAT"))
        val zip = java.io.File.createTempFile("game", ".zip")
        java.util.zip.ZipOutputStream(zip.outputStream()).use { z ->
            for (n in listOf("GTA/GTA.EXE", "GTA/SETUP.EXE", "GTA/DOS4GW.EXE", "GTA/DATA/LEVEL1.CMP", "GTA/README.TXT", "GTA/RUN.BAT")) {
                z.putNextEntry(java.util.zip.ZipEntry(n)); z.write(1); z.closeEntry()
            }
        }
        assertEquals(listOf("GTA/GTA.EXE", "GTA/RUN.BAT"), Games.programs(zip))
        zip.delete()
    }

    @Test
    fun heavyGames() {
        fun g(title: String, path: String = "Games\\$title", size: Long = 0) = Games.Game("x", title, "s", path, "dir", size, 0, null)
        assertTrue(RetroArch.heavy(g("GRAND THEFT AUTO")))
        assertTrue(RetroArch.heavy(g("x", "Games\\GRAND.THEFT.AUTO")))
        assertTrue(RetroArch.heavy(g("GTA 3dfx")))
        assertTrue(RetroArch.heavy(g("Quake")))
        assertTrue(RetroArch.heavy(g("Big", size = 100L * 1024 * 1024)))
        assertFalse(RetroArch.heavy(g("Prehistorik 2")))
        assertFalse(RetroArch.heavy(g("Commander Keen 4")))
    }

    @Test
    fun lovelaceCardSizes() {
        fun size(json: String, cols: Int = 12) = LoveCards.sizeOf(JSONObject(json), cols).toList()
        assertEquals(listOf(6, 1), size("""{"type":"tile","entity":"light.a"}"""))
        assertEquals(listOf(6, 2), size("""{"type":"tile","features":[{"type":"light-brightness"}]}"""))
        assertEquals(listOf(6, 1), size("""{"type":"tile","features":[{"type":"toggle"}],"features_position":"inline"}"""))
        assertEquals(listOf(12, 0), size("""{"type":"markdown","grid_options":{"columns":"full","rows":"auto"}}"""))
        assertEquals(listOf(24, 0), size("""{"type":"markdown","grid_options":{"columns":24}}""", 24))
        assertEquals(listOf(12, 0), size("""{"type":"markdown","grid_options":{"columns":24}}"""))
        assertEquals(listOf(6, 2), size("""{"type":"button","layout_options":{"grid_columns":2,"grid_rows":2}}"""))
        assertEquals(listOf(6, 1), size("""{"type":"conditional","card":{"type":"tile"}}"""))
        assertEquals(listOf(6, 0), size("""{"type":"custom:mushroom-template-card"}"""))
    }

    @Test
    fun lovelaceStates() {
        val meta = HaMeta(JSONObject(), JSONObject(), mapOf("component.light.entity_component._.state.on" to "Be"), JSONObject("""{"sensor.p":["x","",  "", 2]}"""), "°C")
        assertEquals("Be", LoveFmt.state("light.a", St("on", JSONObject(), 0, 0), meta))
        assertEquals("1.25 kW", LoveFmt.state("sensor.p", St("1.2531", JSONObject().put("unit_of_measurement", "kW"), 0, 0), meta))
        assertEquals("Unavailable", LoveFmt.state("sensor.p", St("unavailable", JSONObject(), 0, 0), meta))
        assertEquals("–", LoveFmt.state("sensor.p", null, meta))
        assertEquals("70%", LoveFmt.attribute("light.a", St("on", JSONObject().put("brightness", 178.5), 0, 0), "brightness", meta))
        assertTrue(LoveFmt.isOn("cover.g", St("opening", JSONObject(), 0, 0)))
        assertFalse(LoveFmt.isOn("lock.f", St("locked", JSONObject(), 0, 0)))
    }

    @Test
    fun secretsSealed() {
        val gen = javax.crypto.KeyGenerator.getInstance("AES")
        gen.init(256)
        val key = gen.generateKey()
        val plain = """{"ha_token":"abc.def.ghi","nas_password":"titok ő"}"""
        val a = SecretBox.seal(plain, key)
        val b = SecretBox.seal(plain, key)
        assertTrue(SecretBox.isSealed(a))
        assertFalse(a.toString().contains("abc.def"))
        assertFalse(a.getString("iv") == b.getString("iv"))
        assertEquals(plain, SecretBox.open(a, key))
        assertFalse(SecretBox.isSealed(JSONObject(plain)))
        // a changed byte is caught, not read as something else
        val raw = java.util.Base64.getDecoder().decode(a.getString("data"))
        raw[0] = (raw[0].toInt() xor 1).toByte()
        val bad = JSONObject(a.toString()).put("data", java.util.Base64.getEncoder().encodeToString(raw))
        var failed = false
        try { SecretBox.open(bad, key) } catch (e: Exception) { failed = true }
        assertTrue(failed)
    }

    @Test
    fun profilePictures() {
        assertTrue(Avatars.isValid(""))
        assertTrue(Avatars.isValid("emoji:🦊"))
        assertFalse(Avatars.isValid("emoji:💩"))
        assertTrue(Avatars.isValid("photo:person.anna"))
        assertFalse(Avatars.isValid("photo:"))
        assertFalse(Avatars.isValid("http://x"))
        val p = Avatars.parsePeople("person.anna\tAnna\t/api/image/serve/a/512x512\nperson.bob\tBob\t\nsensor.x\tX\t/y\n\n")
        assertEquals(1, p.size)
        assertEquals("person.anna", p[0].id)
        assertEquals("Anna", p[0].name)
        val k = Kids.from(JSONObject("""{"avatar":"emoji:🐼","main_avatar":"bogus"}"""))
        assertEquals("emoji:🐼", k.avatar)
        assertEquals("", k.mainAvatar)
        assertTrue(Avatars.EMOJI.toSet().size == Avatars.EMOJI.size)
    }

    /** auto-entities' template lists, and the values of custom cards the TV cannot draw. */
    @Test
    fun dashboardListsAndUnknownCards() {
        // Home Assistant's JSON, and a Python list written out
        assertEquals(2, Lovelace.listOf("[{\"type\":\"template\",\"content\":\"Gate\"},\"sun.sun\"]")!!.length())
        val py = Lovelace.listOf("[{'type': 'template', 'content': 'It\\'s 3 on', 'x': True, 'y': None}, 'light.a']")!!
        assertEquals("It's 3 on", py.getJSONObject(0).getString("content"))
        assertEquals(true, py.getJSONObject(0).getBoolean("x"))
        assertEquals("light.a", py.getString(1))
        assertEquals(null, Lovelace.listOf("3 lights on"))
        // a vehicle card: its bars' entities, named as the card names them; the picture left out
        val car = JSONObject("""{"type":"custom:ultra-vehicle-card","title":"BMW 530d","vehicle_image_entity":"image.car",
            "bars":[{"entity":"sensor.fuel","left_entity":"sensor.range","left_title":"Range","right_entity":"sensor.km"}],
            "tap_action":{"action":"call-service","target":{"entity_id":"script.x"}}}""")
        val rows = Lovelace.valueRows(car)
        val byId = (0 until rows.length()).associate { rows.getJSONObject(it).getString("entity") to rows.getJSONObject(it).optString("name") }
        assertEquals(setOf("sensor.fuel", "sensor.range", "sensor.km"), byId.keys)
        assertEquals("Range", byId["sensor.range"])
        // a Sankey chart: its nodes, by their names
        val sankey = JSONObject("""{"type":"custom:sankey-chart","nodes":[{"id":"house","entity_id":"sensor.power","name":"House now"}]}""")
        assertEquals("House now", Lovelace.valueRows(sankey).getJSONObject(0).getString("name"))
        // a radar picture names no entity: nothing
        assertEquals(0, Lovelace.valueRows(JSONObject("""{"type":"custom:weather-radar-card","zoom_level":8}""")).length())
    }

}

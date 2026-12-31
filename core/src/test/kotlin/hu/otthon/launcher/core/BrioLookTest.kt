package hu.otthon.launcher.core

import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BrioLookTest {
    private val white = 0xFFF5F3EE.toInt()

    @After fun english() = Lang.set("en")

    @Test fun `words are read on every theme`() {
        assertEquals(15, BrioLook.keys.size)
        for (k in BrioLook.keys) {
            val l = BrioLook.of(k)!!
            assertTrue("$k panel", BrioLook.contrast(l.panel, white) > 7)
            assertTrue("$k part", BrioLook.contrast(l.part, white) > 7)
            assertTrue("$k accent on the panel", BrioLook.contrast(l.accent, l.panel) > 4.5)
            assertTrue("$k words on the accent", BrioLook.contrast(l.accent, l.onAccent) > 4.5)
            assertTrue("$k slider", BrioLook.contrast(l.fill, white) >= 3)
            assertTrue("$k on the cursor", BrioLook.contrast(l.onLight, 0xFFEFD5B3.toInt()) >= 2.9)
        }
        assertNull(BrioLook.of("system"))
        assertNull(BrioLook.of(""))
    }

    @Test fun `the theme of a profile is kept`() {
        val l = Listener.of(JSONObject("""{"id":3,"name":"Anna","look":"arctic"}"""))!!
        assertEquals("arctic", l.look)
        assertEquals(l, Listener.of(l.json()))
        // none chosen, an older server, and nonsense
        for (o in listOf("""{"id":3,"look":null}""", """{"id":3}""", """{"id":3,"look":"../x"}""")) assertEquals("", Listener.of(JSONObject(o))!!.look)
    }

    private fun state(path: String, track: String = """{"path":"a.flac"}""", live: Boolean = false) =
        JSONObject("""{"live":$live,"track":$track,"path":$path}""")

    @Test fun `the way of the sound in its steps`() {
        val exact = SignalPath.of(state("""{"source":"FLAC, 96 kHz, 24 bit","exact":true,"work":"","dac":"96 kHz, S32_LE","underruns":0}"""), "Magnus Fluvius", true)!!
        assertEquals("Bit-perfect", exact.verdict)
        assertEquals(listOf("File", "Magnus Brio on the server", "Magnus Bridge on the streamer", "DAC"), exact.steps.map { it.title })
        assertEquals("Receives 96 kHz, in 32-bit words", exact.steps.last().text)
        assertTrue(exact.troubles.isEmpty())

        val dsd = SignalPath.of(state("""{"source":"FLAC","exact":false,"work":"To DSD256: linear phase, CLANS, 8th order, -3 dB","dac":"DSD256, native","underruns":2}"""), "", true)!!
        assertEquals("Upsampled to DSD", dsd.verdict)
        assertEquals(1, dsd.troubles.size)

        val cast = SignalPath.of(state("""{"source":"MP3","cast":true,"work":"","dac":"44.1 kHz"}""", """{"path":"radio:http://x"}""", live = true), "Konyha", false)!!
        assertEquals(listOf("Station", "Magnus Brio on the server", "Konyha"), cast.steps.map { it.title })
        assertEquals("place", cast.steps.last().sign)

        val shaped = SignalPath.of(state("""{"source":"FLAC","work":"","shape":{"gain":-4.5,"equalizer":"Este"},"dac":"x"}""", """{"path":"service:q"}"""), "Laptop", false)!!
        assertEquals("Changed as you set it", shaped.verdict)
        assertEquals("Normalization: -4.5 dB. Equalizer: Este", shaped.steps[2].text)
        assertEquals("Streaming service", shaped.steps[0].title)
        assertNull(SignalPath.of(JSONObject("{}"), "", true))
    }

    @Test fun `in Hungarian nothing stays in English`() {
        Lang.set("hu")
        val p = SignalPath.of(state("""{"source":"FLAC","work":"To DSD256: linear phase, steep, CLANS, 8th order, same level","dac":"DSD256, native","underruns":3}"""), "", true)!!
        assertEquals("Átalakítva: DSD256, lineáris fázis, meredek, CLANS, nyolcadrendű, változatlan hangerő", p.steps[1].text)
        for (t in listOf(p.verdict, p.about) + p.troubles + p.steps.filter { it.title != "DAC" }.flatMap { listOf(it.title) }) assertTrue(t, Lang.tr(t) != t)
    }
}

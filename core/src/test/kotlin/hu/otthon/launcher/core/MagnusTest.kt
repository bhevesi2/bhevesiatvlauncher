package hu.otthon.launcher.core

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/** What the launcher reads out of a Magnus server's answers. */
class MagnusTest {
    @Test
    fun addresses() {
        assertEquals(listOf("http://192.168.1.20:5580", "http://192.168.1.20:5590"), Magnus.addresses(" 192.168.1.20 "))
        assertEquals(listOf("http://magnus.local:5590"), Magnus.addresses("http://magnus.local:5590/"))
        for (bad in listOf("", "  ", "two words", "a/b", "me@host")) assertEquals(bad, emptyList<String>(), Magnus.addresses(bad))
    }

    @Test
    fun hello() {
        assertNotNull(Magnus.hello("""{"magnus": 1, "name": "Magnus"}"""))
        assertNull(Magnus.hello("""{"name": "a printer"}"""))
        assertNull(Magnus.hello("<html>"))
    }

    @Test
    fun peaks() {
        assertArrayEquals(floatArrayOf(0f, 1f), Magnus.wave("00ff"), 0.001f)
        assertEquals(0, Magnus.wave("zz").size)
        assertArrayEquals(floatArrayOf(0.5f, 1f), Magnus.bars(floatArrayOf(0.1f, 0.4f, 0.8f, 0.2f), 2), 0.001f)
        // more bars than there are peaks, silence, nothing known
        assertEquals(5, Magnus.bars(floatArrayOf(0.1f, 0.4f), 5).size)
        assertEquals(0, Magnus.bars(floatArrayOf(0f, 0f), 2).size)
        assertEquals(0, Magnus.bars(FloatArray(0), 10).size)
        assertEquals(0, Magnus.bars(floatArrayOf(1f), 0).size)
    }

    @Test
    fun quality() {
        assertEquals("FLAC · 96 kHz · 24 bit", Magnus.quality(JSONObject("""{"kind": "FLAC", "detail": "96 kHz / 24 bit"}""")))
        assertEquals("DSD64", Magnus.quality(JSONObject("""{"kind": "DSD64", "detail": ""}""")))
    }

    @Test
    fun way() {
        assertEquals("Bit-perfect", Magnus.way(JSONObject("""{"path": {"exact": true, "work": ""}}""")))
        assertEquals("To DSD256", Magnus.way(JSONObject("""{"path": {"exact": false, "work": "To DSD256: clans-8"}}""")))
        assertEquals("", Magnus.way(JSONObject("{}")))
    }

    @Test
    fun next() {
        val queue = JSONArray("""[{"title": "a"}, {"title": "b"}, {"title": "c"}]""").let { a -> (0 until a.length()).map { a.getJSONObject(it) } }
        fun after(at: Int, more: String = "") = Magnus.next(JSONObject("""{"index": $at $more}"""), queue)?.optString("title")
        assertEquals("b", after(0))
        assertNull(after(2))
        assertEquals("a", after(2, """, "repeat": "all""""))
        assertNull(after(0, """, "repeat": "one""""))
        assertNull(after(0, """, "live": true"""))
    }
}

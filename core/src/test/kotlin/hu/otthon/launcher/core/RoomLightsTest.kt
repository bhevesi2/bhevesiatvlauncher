package hu.otthon.launcher.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class RoomLightsTest {
    @Test fun answer() {
        val r = RoomLights.parse("""{"area":"living","name":"Living room","total":3,"on":["light.a","light.b"],"pct":42,"lamps":[
            {"id":"light.a","name":"A","on":true,"pct":55,"dims":true},
            {"id":"light.b","name":"B","on":true,"pct":0,"dims":false},
            {"id":"light.c","name":"C","on":false,"pct":0,"dims":true}]}""")
        assertEquals(listOf("light.a", "light.b"), r.on)
        assertEquals(listOf(55, 100, 0), r.lamps.map { it.pct })
        assertFalse(r.lamps[1].dims)
    }

    @Test fun steps() {
        assertEquals(35, RoomLights.step(30, true, dims = true, held = false))
        assertEquals(20, RoomLights.step(30, false, dims = true, held = true))
        assertEquals(0, RoomLights.step(3, false, dims = true, held = false))
        assertEquals(100, RoomLights.step(0, true, dims = false, held = false))
    }
}

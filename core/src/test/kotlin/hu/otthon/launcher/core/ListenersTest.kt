package hu.otthon.launcher.core

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ListenersTest {
    private fun answer(vararg people: String, mine: Int = 1) = JSONObject("""{"profiles": [${people.joinToString()}], "mine": $mine}""")

    @Test
    fun aKeyIsNothingButAKey() {
        val l = Listener.all(answer("""{"id": 1, "name": " Dad ", "picture": "../x"}""", """{"id": 2, "name": "Mum", "colour": 3, "picture": "fox", "locked": true}""", """{"name": "nobody"}""").getJSONArray("profiles"))
        assertEquals(listOf(Listener(1, "Dad"), Listener(2, "Mum", 3, true, "fox")), l)
        assertEquals("magnus:3:fox", l[1].avatar)
        assertEquals(3 to "fox", Listener.ofAvatar(l[1].avatar))
        for (bad in listOf("magnus:3:../x", "magnus:x:fox", "magnus:3", "emoji:🦊", "")) assertNull(Listener.ofAvatar(bad))
    }

    @Test
    fun keptAndReadAgain() {
        val h = Household("m1").heard(answer("""{"id": 1, "name": "Dad"}""", """{"id": 5, "name": "Bence"}""")).copy(kid = 5, want = 5, seen = Listener(5, "Bence"), push = true)
        assertEquals(h, Household.read(h.json().toString(), "m1"))
        // the numbers mean nothing on another server
        assertEquals(Household("m2"), Household.read(h.json().toString(), "m2"))
        assertEquals(Household("m1"), Household.read("{", "m1"))
        // gone there: let go here
        assertEquals(Household("m1", listOf(Listener(1, "Dad")), mine = 1), h.heard(answer("""{"id": 1, "name": "Dad"}""")))
        // an answer without anybody is none
        assertEquals(h, h.heard(answer()))
    }
}

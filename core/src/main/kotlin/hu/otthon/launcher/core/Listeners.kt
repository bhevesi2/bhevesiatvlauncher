package hu.otthon.launcher.core

import org.json.JSONArray
import org.json.JSONObject

/** A profile of the Magnus server. [picture]: a key of its drawings ("fox"), a photo of the listener's own, or "" (the letter). */
data class Listener(val id: Int, val name: String, val colour: Int = 0, val locked: Boolean = false, val picture: String = "",
    /** The key of the theme it has in the Magnus apps ([BrioLook]); "": none chosen yet. */ val look: String = "") {
    fun json(): JSONObject = JSONObject().put("id", id).put("name", name).put("colour", colour).put("locked", locked).put("picture", picture).put("look", look)

    /** What the TV shows of it is the same. */
    fun looksLike(o: Listener) = name == o.name && samePicture(o)
    fun samePicture(o: Listener) = picture == o.picture && colour == o.colour

    /** As a picture of a profile on the TV, kept in the settings: "magnus:3:fox". */
    val avatar: String get() = if (picture.isEmpty()) "" else "$MARK$colour:$picture"

    companion object {
        const val MARK = "magnus:"
        /** The colours of the Magnus apps, in their order. */
        val COLOURS = intArrayOf(0xFFB8612F.toInt(), 0xFF2F7D6B.toInt(), 0xFF4A6FA5.toInt(), 0xFF8A4F7D.toInt(), 0xFF7A7A2E.toInt(), 0xFFA33B4A.toInt(), 0xFF5B5F97.toInt(), 0xFF3F7F3A.toInt())

        private val OWN = Regex("l[0-9a-f]{24}")
        private val LOOK = Regex("[a-z]{1,20}")
        private val DRAWING = Regex("[A-Za-z]{1,20}")

        /** It names a file here and an address there: nothing but a key is taken. */
        fun isPicture(key: String) = DRAWING.matches(key) || isOwn(key)
        /** A photo the listener brought, not one of the drawings. */
        fun isOwn(key: String) = OWN.matches(key)

        fun colour(n: Int) = COLOURS[Math.floorMod(n, COLOURS.size)]

        /** Colour and key of "magnus:3:fox", or null. */
        fun ofAvatar(choice: String): Pair<Int, String>? {
            if (!choice.startsWith(MARK)) return null
            val parts = choice.removePrefix(MARK).split(':')
            val colour = parts[0].toIntOrNull() ?: return null
            return if (parts.size == 2 && isPicture(parts[1])) colour to parts[1] else null
        }

        fun of(o: JSONObject): Listener? = o.optInt("id").takeIf { it > 0 }?.let {
            Listener(it, o.optString("name").trim(), o.optInt("colour"), o.optBoolean("locked"), o.optString("picture").takeIf(::isPicture) ?: "",
                if (o.isNull("look")) "" else o.optString("look").takeIf(LOOK::matches) ?: "")
        }

        fun all(a: JSONArray?): List<Listener> = if (a == null) emptyList() else (0 until a.length()).mapNotNull { i -> a.optJSONObject(i)?.let(::of) }

        /** The one of the same name, however it is written. */
        fun named(people: List<Listener>, name: String): Listener? =
            name.trim().takeIf { it.isNotEmpty() }?.let { n -> people.firstOrNull { it.name.equals(n, ignoreCase = true) } }

        /** The drawing of Magnus that shows the same as a picture of the TV's; what is not here is sent as a photo. */
        fun drawingOf(emoji: String): String? = DRAWINGS[emoji]

        private val DRAWINGS = mapOf(
            "🦊" to "fox", "🐻" to "bear", "🐼" to "panda", "🐨" to "koala", "🐯" to "tiger", "🦁" to "lion", "🐸" to "frog", "🐵" to "monkey",
            "🐶" to "dog", "🐱" to "cat", "🐰" to "bunny", "🦄" to "unicorn", "🐧" to "penguin", "🐙" to "octopus", "🦖" to "dino", "🐝" to "bee",
            "🚀" to "rocket", "⚽" to "football", "🎸" to "guitar", "🌈" to "rainbow", "⭐" to "star", "🍓" to "strawberry", "🎨" to "paint",
        )
    }
}

/**
 * What this TV knows of the profiles of its Magnus server: the last answer, kept so that everything
 * works while the server cannot be reached.
 */
data class Household(
    /** The id of the server: the numbers of the profiles mean nothing on another one. */
    val server: String,
    val people: List<Listener> = emptyList(),
    /** The profile the server has for this TV. */
    val mine: Int = 0,
    /** The one chosen here that the server has not heard of yet; 0: none. */
    val want: Int = 0,
    /** The profile that is the TV's kids profile: 0 not known yet, [NOBODY] on purpose none. */
    val kid: Int = 0,
    /** [kid] as it was when both sides were last the same. */
    val seen: Listener? = null,
    /** The kids' name or picture was changed on the TV, and the server has not got it yet. */
    val push: Boolean = false
) {
    fun of(id: Int): Listener? = people.firstOrNull { it.id == id }
    val current: Listener? get() = of(want) ?: of(mine)
    val kidProfile: Listener? get() = of(kid)

    /** With a new answer of the server. A profile removed there is let go here; the TV's own kids profile stays as it is. */
    fun heard(answer: JSONObject): Household {
        val now = Listener.all(answer.optJSONArray("profiles"))
        if (now.isEmpty()) return this
        fun there(id: Int) = now.any { it.id == id }
        val gone = kid > 0 && !there(kid)
        return copy(
            people = now, mine = answer.optInt("mine", mine), want = if (there(want)) want else 0,
            kid = if (gone) 0 else kid, seen = if (gone) null else seen, push = push && !gone
        )
    }

    fun json(): JSONObject = JSONObject().put("server", server).put("people", JSONArray().apply { people.forEach { put(it.json()) } })
        .put("mine", mine).put("want", want).put("kid", kid).put("push", push).apply { seen?.let { put("seen", it.json()) } }

    companion object {
        const val NOBODY = -1

        fun read(text: String, server: String): Household {
            val o = try { JSONObject(text) } catch (e: Exception) { JSONObject() }
            if (o.optString("server") != server) return Household(server)
            return Household(server, Listener.all(o.optJSONArray("people")), o.optInt("mine"), o.optInt("want"), o.optInt("kid"),
                o.optJSONObject("seen")?.let(Listener::of), o.optBoolean("push"))
        }
    }
}

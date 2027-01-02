package hu.otthon.launcher.core

import java.net.URLDecoder
import java.text.Normalizer

/**
 * The box of a DOS game in RetroArch's collection of covers: a folder on a web server with one
 * picture per game, named after it ("Blues Brothers, The - Jukebox Adventure (1993).png").
 * The games on the Network Storage are named by hand, so names are compared without case, accents,
 * signs, articles, "and", years and "Sid Meier's" or "Disney's", and with II as 2. Rather none than another game's: a part of a name
 * is enough only when it leaves one game.
 */
class GameCovers(files: List<String>) {
    private class Entry(val file: String) {
        val name = file.removeSuffix(".png")
        val key = key(name)
        /** The name before its subtitle; a colon is a _ in the files' names. */
        val main = SUBTITLE.split(name, 2).takeIf { it.size > 1 }?.let { key(it[0]) } ?: ""
        val year = yearOf(name)
        val demo = name.contains("(Demo", ignoreCase = true)
    }

    private val entries = files.map(::Entry).filter { it.key.isNotEmpty() }
    private val byKey = entries.groupBy { it.key }
    private val byMain = entries.filter { it.main.isNotEmpty() }.groupBy { it.main }

    val size get() = entries.size

    /** The files that show the game called [title], the best first; [year]: when its folder's name tells it. */
    fun find(title: String, year: Int? = null): List<String> {
        val k = key(title)
        if (k.isEmpty()) return emptyList()
        val found = byKey[k]
            // "Alone in the Dark" for "Alone in the Dark - ...", when only one game is called so
            ?: byMain[k]?.takeIf { l -> l.distinctBy { it.key }.size == 1 }
            // "Doom II - Hell on Earth" for "Doom II": with its number it is the same game
            ?: SUBTITLE.split(title, 2).takeIf { it.size > 1 }?.let { key(it[0]) }?.takeIf { it.isNotEmpty() && it.last().isDigit() }?.let { byKey[it] }
            ?: return emptyList()
        return found.sortedWith(compareBy({ it.demo }, { if (year != null && it.year == year) 0 else 1 }, { it.year ?: 0 })).map { it.file }
    }

    companion object {
        const val FOLDER = "https://thumbnails.libretro.com/DOS/Named_Boxarts/"

        private const val LINK = "href=\""
        private val SUBTITLE = Regex(" - |[:_] ")
        private val YEAR = Regex("\\(((?:19|20)\\d\\d)\\)")
        private val BRACKETS = Regex("[(\\[][^)\\]]*[)\\]]")
        private val MARKS = Regex("\\p{M}+")
        private val SIGNS = Regex("[^a-z0-9]+")
        private val ARTICLES = setOf("the", "a", "an", "and")
        private val ROMAN = mapOf("ii" to "2", "iii" to "3", "iv" to "4", "v" to "5", "vi" to "6", "vii" to "7", "viii" to "8", "ix" to "9")

        /** What people call the folder instead of the game's name. */
        private val SHORT = mapOf(
            "gta" to "Grand Theft Auto", "nfs" to "Need for Speed", "duke3d" to "Duke Nukem 3D", "wolf3d" to "Wolfenstein 3D",
            "pop" to "Prince of Persia", "pop2" to "Prince of Persia 2", "ta" to "Total Annihilation", "cnc" to "Command & Conquer",
            "monkeyisland" to "The Secret of Monkey Island", "redalert" to "Command & Conquer - Red Alert"
        )

        /**
         * The pictures a web server's list of the folder names. Read without a regular expression:
         * Android copies the whole text anew for each match, and this list has thousands in 600 KB,
         * which is gigabytes: a 32-bit TV had no room left and the launcher stopped.
         */
        fun files(html: String): List<String> {
            val out = LinkedHashSet<String>()
            var at = html.indexOf(LINK, 0, ignoreCase = true)
            while (at >= 0) {
                val from = at + LINK.length
                val to = html.indexOf('"', from)
                if (to < 0) break
                val name = html.substring(from, to)
                if (name.length > 4 && name.endsWith(".png", ignoreCase = true) && '/' !in name && '?' !in name) {
                    try { out.add(URLDecoder.decode(name.replace("&amp;", "&").replace("+", "%2B"), "UTF-8")) } catch (e: IllegalArgumentException) { }
                }
                at = html.indexOf(LINK, to + 1, ignoreCase = true)
            }
            return out.toList()
        }

        fun yearOf(name: String): Int? = YEAR.find(name)?.groupValues?.get(1)?.toInt()

        /** The game's whole name, when [title] or its file is a known short one. */
        fun fullName(title: String, path: String): String = when (GameEngine.ownEngine(title, path)) {
            "pre2" -> "Prehistorik 2"
            "blues" -> "The Blues Brothers"
            "ja" -> "The Blues Brothers - Jukebox Adventure"
            else -> SHORT[key(title)] ?: title
        }

        internal fun key(name: String): String {
            val words = Normalizer.normalize(name.replace(BRACKETS, " "), Normalizer.Form.NFD).replace(MARKS, "").lowercase()
                .replace("&", " ").replace("'", "").split(SIGNS).filter { it.isNotEmpty() }
            val kept = words.filter { it !in ARTICLES }.ifEmpty { words }.let { if (it.size > 2 && it[0] == "sid" && it[1] == "meiers") it.drop(2) else if (it.size > 1 && it[0] == "disneys") it.drop(1) else it }
            return kept.mapIndexed { i, w -> if (i == 0) w else ROMAN[w] ?: w }.joinToString("")
        }
    }
}

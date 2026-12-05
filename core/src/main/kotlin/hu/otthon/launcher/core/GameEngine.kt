package hu.otthon.launcher.core

/**
 * Which way a DOS game runs: the built-in DOS (in the launcher, everywhere) or RetroArch with its
 * DOSBox Pure core (much faster, when it is installed). A game's own choice comes first, then the
 * one for every game in the settings; "automatic" gives RetroArch to the games known to be heavy.
 * A game with an engine of its own in the launcher (Prehistorik 2 and the two Blues Brothers
 * games, [NATIVE]) runs with that one
 * unless its own choice says otherwise: no DOS at all, a wide picture.
 */
object GameEngine {
    const val AUTO = "auto"
    const val BUILTIN = "builtin"
    const val RETROARCH = "retroarch"
    const val NATIVE = "native"

    private val OWN_ENGINE = Regex("prehistorik[\\s._-]*(2|ii)(?![0-9a-z])|(^|[^a-z0-9])pre[\\s._-]?2([^a-z0-9]|$)", RegexOption.IGNORE_CASE)

    private val JUKEBOX = Regex("jukebox|(^|[^a-z0-9])bbja([^a-z0-9]|$)", RegexOption.IGNORE_CASE)
    private val BLUES = Regex("blues[\\s._-]*brothers", RegexOption.IGNORE_CASE)

    /**
     * The launcher's own engine for the game, by its name or its file's: "pre2" (Prehistorik 2),
     * "blues" (The Blues Brothers), "ja" (Blues Brothers: Jukebox Adventure), or null.
     */
    fun ownEngine(title: String, path: String): String? {
        val file = path.substringAfterLast('\\')
        fun has(r: Regex) = r.containsMatchIn(title) || r.containsMatchIn(file)
        return when {
            has(JUKEBOX) -> "ja"
            has(BLUES) -> "blues"
            has(OWN_ENGINE) -> "pre2"
            else -> null
        }
    }

    fun hasOwnEngine(title: String, path: String): Boolean = ownEngine(title, path) != null

    /** The choices for every game, in the settings' order. */
    val CHOICES = listOf(AUTO, RETROARCH, BUILTIN)

    private val HEAVY = Regex(
        "gta|grand\\s*theft|quake|duke nukem 3d|carmageddon|tomb raider|need for speed|nfs|blood|shadow warrior|redneck|" +
            "descent|screamer|fifa|nba live|nhl 9|3dfx|voodoo|glide|tie fighter|x-wing|diablo|fallout|syndicate wars|magic carpet|" +
            "destruction derby|interstate|mechwarrior|terminal velocity|hexen|heretic|rise of the triad|dark forces|outlaws|" +
            "settlers ii|warcraft ii|command & conquer|command and conquer|red alert|theme hospital|dungeon keeper|sim city 2000|simcity 2000",
        RegexOption.IGNORE_CASE
    )

    /** Known to need more than the built-in DOS gives: by its name or its file's, or by its size (over 60 MB). */
    fun heavy(title: String, path: String, size: Long): Boolean {
        val name = title.replace(Regex("[._-]+"), " ") + " " + path.substringAfterLast('\\').replace(Regex("[._-]+"), " ")
        return HEAVY.containsMatchIn(name) || size > 60L * 1024 * 1024
    }

    /**
     * The way it runs: [own] the game's own choice (null: none), [all] the one for every game,
     * [retroArch] whether RetroArch is installed, [heavy] whether the game is known to be heavy,
     * [native] whether the launcher has an engine of its own for it. Without RetroArch everything
     * else runs built in.
     */
    fun pick(own: String?, all: String, retroArch: Boolean, heavy: Boolean, native: Boolean = false): String = when {
        native && own != BUILTIN && own != RETROARCH -> NATIVE
        !retroArch -> BUILTIN
        own == RETROARCH || own == BUILTIN -> own
        all == RETROARCH -> RETROARCH
        all == BUILTIN -> BUILTIN
        heavy -> RETROARCH
        else -> BUILTIN
    }
}

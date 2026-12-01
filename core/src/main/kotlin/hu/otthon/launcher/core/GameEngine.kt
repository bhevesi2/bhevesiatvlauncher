package hu.otthon.launcher.core

/**
 * Which way a DOS game runs: the built-in DOS (in the launcher, everywhere) or RetroArch with its
 * DOSBox Pure core (much faster, when it is installed). A game's own choice comes first, then the
 * one for every game in the settings; "automatic" gives RetroArch to the games known to be heavy.
 */
object GameEngine {
    const val AUTO = "auto"
    const val BUILTIN = "builtin"
    const val RETROARCH = "retroarch"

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
     * [retroArch] whether RetroArch is installed, [heavy] whether the game is known to be heavy.
     * Without RetroArch everything runs built in.
     */
    fun pick(own: String?, all: String, retroArch: Boolean, heavy: Boolean): String = when {
        !retroArch -> BUILTIN
        own == RETROARCH || own == BUILTIN -> own
        all == RETROARCH -> RETROARCH
        all == BUILTIN -> BUILTIN
        heavy -> RETROARCH
        else -> BUILTIN
    }
}

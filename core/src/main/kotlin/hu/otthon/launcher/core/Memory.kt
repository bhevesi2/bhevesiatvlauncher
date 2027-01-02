package hu.otthon.launcher.core

/**
 * When the launcher holds too much memory, and what is to be done about it, from numbers taken
 * every few seconds. The TV has little (the Sony 2 GB for everything); once it runs out, Android
 * ends programs one after another, the one that hears the remote among them. So the launcher gives
 * back, and stops its own work, well before that.
 */
object Memory {
    enum class Level {
        /** Nothing to do. */
        CALM,
        /** More than it should need: the pictures kept for later go, no new work in the background begins. */
        TIGHT,
        /** The work in the background stops too. */
        SHORT,
        /** It still grows, so something runs away: the launcher starts anew before the TV's other programs are ended. */
        LAST
    }

    /** [own]: what the launcher itself took, in MB, for each level. */
    class Budget(val tight: Int, val short: Int, val last: Int)

    /** By the launcher's tier (0 low, 1 medium, 2 high). In use it is 110 to 140 MB on the medium tier. */
    fun budget(tier: Int) = when (tier) {
        2 -> Budget(450, 650, 1000)
        1 -> Budget(280, 400, 650)
        else -> Budget(180, 260, 420)
    }

    /**
     * [own]: the launcher's own (Java and native) memory; [space]: the addresses it uses, which a
     * 32-bit program runs out of at about 3 GB whatever the TV has free; [free]: what the whole TV
     * has left; [floor]: where Android begins to end programs. All in MB.
     */
    class Sample(val own: Int, val space: Int, val free: Int, val floor: Int, val wide: Boolean)

    private const val SPACE = 2750

    class Judge(private val budget: Budget) {
        private var overTight = 0
        private var overLast = 0

        /** Two looks in a row: a picture being read is over in one. */
        fun look(s: Sample): Level {
            val crowded = !s.wide && s.space > SPACE
            overTight = if (s.own > budget.tight) overTight + 1 else 0
            overLast = if (s.own > budget.last) overLast + 1 else 0
            return when {
                overLast >= 3 -> Level.LAST
                s.own > budget.short || crowded || s.free < s.floor -> Level.SHORT
                overTight >= 2 || s.free < s.floor * 3 / 2 -> Level.TIGHT
                else -> Level.CALM
            }
        }

        /** It is the launcher's own doing, not another app's. */
        fun ours(s: Sample) = s.own > budget.short || (!s.wide && s.space > SPACE)
    }
}

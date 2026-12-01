package hu.otthon.launcher.core

/**
 * What happens after the launcher crashed with one of its screens in front (or while the home
 * screen was starting), and when one of its parts is left to rest. The TV must stay usable:
 *  - the first crash: the launcher starts again;
 *  - a second within [WINDOW_MS]: it starts again in safe mode (the basics only);
 *  - a crash in safe mode, or too many: the TV's own home screen is opened instead.
 */
object Recovery {
    /** Crashes further apart than this are not counted together. */
    const val WINDOW_MS = 10 * 60_000L

    /** This many crashes within the window: safe mode. */
    const val SAFE_AFTER = 2

    /** More than this many within the window: the TV's own home screen, whatever the mode. */
    const val MOST = 3

    /** A part of a screen failing this many times in one run is left off for the rest of it. */
    const val PART_FAILS = 3

    enum class Action { RESTART, RESTART_SAFE, STOCK_HOME }

    /** The crashes within the window before [now], this one included in [times]. */
    fun recent(times: List<Long>, now: Long): List<Long> = times.filter { now - it in 0 until WINDOW_MS }

    /** What to do after a crash: [times] the crashes so far (this one included), [inSafeMode] whether safe mode was on. */
    fun after(times: List<Long>, now: Long, inSafeMode: Boolean): Action {
        val n = recent(times, now).size
        return when {
            inSafeMode || n > MOST -> Action.STOCK_HOME
            n >= SAFE_AFTER -> Action.RESTART_SAFE
            else -> Action.RESTART
        }
    }

    /** Whether a part that failed [fails] times this run rests now. */
    fun partOff(fails: Int): Boolean = fails >= PART_FAILS
}

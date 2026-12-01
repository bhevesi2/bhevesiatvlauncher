package hu.otthon.launcher.home

import hu.otthon.launcher.base.Guard
import hu.otthon.launcher.HomeActivity

/**
 * One part of the home screen's work ([RecoController], [TopBar], [NowPlayingCard], [CornerButtons],
 * [KidsController], [FavoritesRow], [FocusMemory], [AmbientController]). The screen builds the
 * views and passes the keys on; a part keeps its own state and works on the screen's views
 * inside `with(h)`. What the screen asks of a part goes through the part's wall ([guard]): an
 * error there is written down and that piece is missing, the rest of the home screen works on.
 */
abstract class HomePart(protected val h: HomeActivity) {
    /** The part's name, in the log and for [Guard]. */
    val part: String = javaClass.simpleName

    /** [block] as this part's work: an error in it stops the work, not the home screen. */
    protected fun guard(block: () -> Unit) {
        Guard.run(part, block)
    }

    /** [block]'s answer as this part's work, or [fallback]'s when it failed. */
    protected fun <T> guarded(fallback: () -> T, block: () -> T): T = Guard.get(part, fallback, block)
}

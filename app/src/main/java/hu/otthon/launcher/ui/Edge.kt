package hu.otthon.launcher.ui

/**
 * Where things sit on the screen, in dp: the same on the home screen and on every page, so
 * nothing moves when one page gives way to another.
 */
object Edge {
    /** From the left and right edge of the screen to what is on it. */
    const val SIDE = 48f
    /** From the top of the screen to the header and the corner buttons. */
    const val TOP = 24f
    /** From the bottom of the screen to what stands still there. */
    const val BOTTOM = 30f
    /** The height of the header, and of every round button. */
    const val HEAD = 40f
}

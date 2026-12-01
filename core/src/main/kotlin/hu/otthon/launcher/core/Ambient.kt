package hu.otthon.launcher.core

/**
 * The "Live recommendations" background, as Google TV's home screen has it: a dark gradient; over
 * it a glow in the focused app's colour, and while the app has recommendations their pictures at
 * the top right, one after another, fading into the dark to the left and downwards. Here are its
 * times and its geometry; the screen ([hu.otthon.launcher.scenery.LiveRecoView]) draws it.
 */
object Ambient {
    /** The focus stays this long on an app before the background turns to it: no flicker while scrolling past. */
    const val SETTLE_MS = 250L

    /** Each recommendation's picture stays this long. */
    const val CYCLE_MS = 6_000L

    /** One picture or colour fading into the next. */
    const val FADE_MS = 500L

    /** Away from the apps (the clock, the corner buttons), the last colour stays this long ... */
    const val HOLD_MS = 10_000L

    /** ... then fades back to the plain dark background over this long. */
    const val BACK_MS = 3_000L

    /** At most this many of an app's recommendations take turns. */
    const val MAX_PICTURES = 12

    /** The dark background: top and bottom of its gradient. */
    const val BASE_TOP = 0xFF18202B.toInt()
    const val BASE_BOTTOM = 0xFF07090D.toInt()

    /** The next of [count] pictures after [shown] (-1: none shown yet), round again after the last; -1 when there are none. */
    fun next(shown: Int, count: Int): Int = if (count <= 0) -1 else (shown + 1).mod(count)

    /** How strong the glow is [ms] after the focus left the apps: full while held, then fading to nothing. */
    fun glowLeft(ms: Long): Float = when {
        ms <= HOLD_MS -> 1f
        ms >= HOLD_MS + BACK_MS -> 0f
        else -> 1f - (ms - HOLD_MS).toFloat() / BACK_MS
    }

    /**
     * Where a picture with this [aspect] (width / height) goes on a [w] × [h] screen. A wide one
     * covers the hero area at the top right (two thirds of the width, nearly three quarters of the
     * height), cropped on its left or at its bottom; a tall one (a poster) stands at the right edge
     * in the full height. Returns the picture's own rectangle (left, top, right, bottom) and the
     * part of it that is shown, the same way: 8 numbers.
     */
    fun place(w: Int, h: Int, aspect: Float): IntArray {
        val a = if (aspect > 0f) aspect else 16f / 9f
        if (a < 1f) {
            val pw = (h * a).toInt()
            return intArrayOf(w - pw, 0, w, h, w - pw, 0, w, h)
        }
        val boxW = (w * 0.68f).toInt()
        val boxH = (h * 0.72f).toInt()
        val (pw, ph) = if (a > boxW.toFloat() / boxH) Pair((boxH * a).toInt(), boxH) else Pair(boxW, (boxW / a).toInt())
        return intArrayOf(w - pw, 0, w, ph, w - boxW, 0, w, boxH)
    }

    /** How much of the shown part fades into the dark: its left (as a part of its width) and its bottom (of its height). */
    fun fades(aspect: Float): Pair<Float, Float> = if (aspect in 0.01f..0.999f) Pair(0.55f, 0.3f) else Pair(0.45f, 0.4f)
}

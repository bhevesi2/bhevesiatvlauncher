package hu.otthon.launcher.kids

import android.content.Context
import hu.otthon.launcher.base.Prefs

/**
 * Wrong PINs: after three in a row, a pause before the next try, doubling each time (30 s, 1 min,
 * 2 min… at most 10 min), so the four digits cannot be found by trying them all. Kept in the
 * stored values, so starting the launcher again does not end the pause. A right PIN clears it.
 */
object PinGuard {
    private const val FAILS = "pin_fails"
    private const val UNTIL = "pin_wait_until"

    fun waitSeconds(ctx: Context): Int {
        val until = Prefs.of(ctx).getLong(UNTIL, 0L)
        val left = until - System.currentTimeMillis()
        return if (left > 0) ((left + 999) / 1000).toInt() else 0
    }

    fun wrong(ctx: Context) {
        val p = Prefs.of(ctx)
        val fails = p.getInt(FAILS, 0) + 1
        val e = p.edit().putInt(FAILS, fails)
        if (fails >= 3) e.putLong(UNTIL, System.currentTimeMillis() + pause(fails) * 1000L)
        e.apply()
    }

    fun right(ctx: Context) {
        Prefs.of(ctx).edit().remove(FAILS).remove(UNTIL).apply()
    }

    /** Seconds to wait after the [fails]th wrong PIN in a row (from the third). */
    fun pause(fails: Int): Int = if (fails < 3) 0 else minOf(600, 30 shl minOf(5, fails - 3))
}

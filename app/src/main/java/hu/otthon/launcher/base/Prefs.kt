package hu.otthon.launcher.base

import android.content.Context
import hu.otthon.launcher.core.Phase

object Prefs {
    /**
     * The stored values, shared by the launcher's processes (the button service, the player, the
     * music player…): [SafePrefs], not Android's MODE_MULTI_PROCESS preferences, which lost the
     * living room TV's settings when two processes wrote at once.
     */
    fun of(ctx: Context): SafePrefs = SafePrefs.of(ctx)

    /** Temporary time-of-day preview, valid for 10 minutes. */
    fun setPhaseOverride(ctx: Context, p: Phase?) {
        val e = of(ctx).edit()
        if (p == null) e.remove("phase").remove("phase_until")
        else e.putString("phase", p.key).putLong("phase_until", System.currentTimeMillis() + 10 * 60_000L)
        e.apply()
    }

    fun phaseOverride(ctx: Context): Phase? {
        val p = of(ctx)
        if (p.getLong("phase_until", 0L) < System.currentTimeMillis()) return null
        val k = p.getString("phase", null) ?: return null
        return Phase.values().firstOrNull { it.key == k }
    }
}

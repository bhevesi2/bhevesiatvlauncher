package hu.otthon.launcher.ui

import android.content.Context
import hu.otthon.launcher.base.Config
import hu.otthon.launcher.core.Phase
import hu.otthon.launcher.scenery.Backgrounds

/**
 * The white of the cursor, by the time of day like the wallpaper: neutral by day, warmer towards
 * the night. The home screen and every page's header keep it up to date ([follow]).
 */
enum class Tone(val top: Int, val low: Int, val fill: Int, val light: Int) {
    DAWN(0xFFFFFAF2.toInt(), 0xFFF5E8D8.toInt(), 0xFFFBF1E5.toInt(), 0xFFFFF2E2.toInt()),
    DAY(0xFFFFFFFF.toInt(), 0xFFEBEEF3.toInt(), 0xFFF5F7FA.toInt(), 0xFFF6F9FF.toInt()),
    DUSK(0xFFFFF6E9.toInt(), 0xFFF3DFC5.toInt(), 0xFFF9EBD7.toInt(), 0xFFFFEAD2.toInt()),
    NIGHT(0xFFFFF0DC.toInt(), 0xFFEFD5B3.toInt(), 0xFFF7E3C8.toInt(), 0xFFFFE2C2.toInt());

    companion object {
        @Volatile var now = DAY
            private set

        fun of(p: Phase) = when (p) {
            Phase.HAJNAL -> DAWN
            Phase.NAPPAL -> DAY
            Phase.ALKONY -> DUSK
            Phase.EJSZAKA -> NIGHT
        }

        /** Takes the tone of this minute. True when it changed. */
        fun follow(ctx: Context, cfg: Config): Boolean {
            val t = of(Backgrounds.phase(ctx, cfg))
            if (t == now) return false
            now = t
            return true
        }
    }
}

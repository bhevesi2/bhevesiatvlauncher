package hu.otthon.launcher.ui

import android.content.Context
import hu.otthon.launcher.base.Config
import hu.otthon.launcher.core.BrioLook
import hu.otthon.launcher.kids.MagnusPeople

/**
 * The launcher's colours by the theme the profile has in the Magnus apps: buttons, panels,
 * switches, sliders and marks. Without Magnus, or before a theme was ever chosen, the launcher's
 * own. The cursor's white ([Tone]) and the colours of the app cards are not among them, and
 * neither is the green of "all is well".
 */
class Skin private constructor(
    /** A floating panel, solid. */ val panel: Int,
    /** A part of a panel, solid. */ val part: Int,
    /** Something switched on, running or playing; [accentDark]: the same on the cursor's white. */ val accent: Int, val accentDark: Int,
    /** The filled part of a slider, from its deeper end. */ val fill: Int, val fillDeep: Int,
    /** The accent of the quick settings' words. */ val active: Int,
    /** On a plate in the accent. */ val onAccent: Int,
    floating: Int
) {
    /** Pop-ups and pickers: a little of what is behind shines through. */
    val floating = floating and 0xFFFFFF or (0xE6 shl 24)
    /** The glass under a control on a picture. */
    val surface = part and 0xFFFFFF or (0xA6 shl 24)

    companion object {
        private val OWN = Skin(0xFF14161B.toInt(), 0xFF262A33.toInt(), 0xFF9FE1CB.toInt(), 0xFF1D9E75.toInt(), 0xFFC07A30.toInt(), 0xFF8A4F1C.toInt(),
            0xFFFFCF87.toInt(), 0xFF16130F.toInt(), 0xFF0E0F13.toInt())
        private val made = HashMap<String, Skin>()

        @Volatile var now = OWN
            private set

        @Synchronized
        fun of(look: String): Skin = made.getOrPut(look) {
            BrioLook.of(look)?.let { Skin(it.panel, it.part, it.accent, it.onLight, it.fill, it.fillDeep, it.accent, it.onAccent, it.back) } ?: OWN
        }

        /** Takes the theme of the profile in front of the TV. True when it changed: what is on the screen has to be made again. */
        fun follow(ctx: Context, cfg: Config): Boolean {
            val s = of(MagnusPeople.current(ctx, cfg.kids)?.look.orEmpty())
            if (s === now) return false
            now = s
            return true
        }
    }
}

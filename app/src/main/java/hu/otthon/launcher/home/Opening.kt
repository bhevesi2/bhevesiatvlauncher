package hu.otthon.launcher.home

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.provider.Settings
import hu.otthon.launcher.R
import hu.otthon.launcher.base.Motion
import hu.otthon.launcher.base.Prefs
import hu.otthon.launcher.ui.BrandMark
import hu.otthon.launcher.ui.Reveal
import hu.otthon.launcher.ui.dp

/**
 * Magnus Atrium's start screen: the name, then the door in the middle of the house opens onto the
 * home screen, which gets ready behind it meanwhile. Once after the TV itself has started, not each
 * time Android brings the launcher back; any button ends it.
 */
class Opening(ctx: Context) : Reveal(ctx, 900L, 700L, Motion.EASE) {
    private val dark = Paint().apply { color = 0xFF0B0C0F.toInt() }
    private val light = Paint().apply { color = BrandMark.AMBER }
    private val logo = ctx.getDrawable(R.drawable.brand_logo)!!
    private val edge = ctx.dp(2f).toFloat()

    override fun paint(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val half = w / 2 * gone
        c.drawRect(0f, 0f, w / 2 - half, h, dark)
        c.drawRect(w / 2 + half, 0f, w, h, dark)
        if (gone > 0f) {
            c.drawRect(w / 2 - half - edge, 0f, w / 2 - half, h, light)
            c.drawRect(w / 2 + half, 0f, w / 2 + half + edge, h, light)
        }
        // the name is gone before the door has opened far
        val a = (255 * (1 - gone * 8)).toInt()
        if (a > 0) {
            val lw = (w * 0.44f).toInt()
            val lh = lw * logo.intrinsicHeight / logo.intrinsicWidth
            logo.setBounds((width - lw) / 2, (height - lh) / 2, (width + lw) / 2, (height + lh) / 2)
            logo.alpha = a
            logo.draw(c)
        }
    }

    companion object {
        /** The start screen when the TV has started since it was last shown, else null. */
        fun ifDue(ctx: Context): Opening? {
            val boot = Settings.Global.getInt(ctx.contentResolver, Settings.Global.BOOT_COUNT, -1)
            val prefs = Prefs.of(ctx)
            // written once for each start of the TV: its storage is flash
            if (boot < 0 || prefs.getInt("opening_boot", -1) == boot) return null
            prefs.edit().putInt("opening_boot", boot).apply()
            return if (Motion.level == Motion.OFF) null else Opening(ctx)
        }
    }
}

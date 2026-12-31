package hu.otthon.launcher.home

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.provider.Settings
import android.view.View
import android.view.ViewGroup
import hu.otthon.launcher.R
import hu.otthon.launcher.base.Motion
import hu.otthon.launcher.base.Prefs
import hu.otthon.launcher.ui.dp

/**
 * Magnus Atrium's start screen: the name, then the door in the middle of the house opens onto the
 * home screen, which gets ready behind it meanwhile. Once after the TV itself has started, not each
 * time Android brings the launcher back; any button ends it.
 */
class Opening(ctx: Context) : View(ctx) {
    private val dark = Paint().apply { color = 0xFF0B0C0F.toInt() }
    private val light = Paint().apply { color = AMBER }
    private val logo = ctx.getDrawable(R.drawable.brand_logo)!!
    private val edge = ctx.dp(2f).toFloat()
    /** 0: closed, 1: the door is as wide as the screen. */
    internal var door = 0f
    private var run: ValueAnimator? = null

    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val half = w / 2 * door
        c.drawRect(0f, 0f, w / 2 - half, h, dark)
        c.drawRect(w / 2 + half, 0f, w, h, dark)
        if (door > 0f) {
            c.drawRect(w / 2 - half - edge, 0f, w / 2 - half, h, light)
            c.drawRect(w / 2 + half, 0f, w / 2 + half + edge, h, light)
        }
        // the name is gone before the door has opened far
        val a = (255 * (1 - door * 8)).toInt()
        if (a > 0) {
            val lw = (w * 0.44f).toInt()
            val lh = lw * logo.intrinsicHeight / logo.intrinsicWidth
            logo.setBounds((width - lw) / 2, (height - lh) / 2, (width + lw) / 2, (height + lh) / 2)
            logo.alpha = a
            logo.draw(c)
        }
        // from the first frame on, so a slow start does not eat the picture
        if (run == null) start()
    }

    private fun start() {
        run = ValueAnimator.ofFloat(0f, 1f).apply {
            startDelay = HOLD
            duration = OPEN
            interpolator = Motion.EASE
            addUpdateListener { v ->
                val f = v.animatedValue as Float
                if (Motion.level == Motion.FULL) { door = f; invalidate() } else alpha = 1 - f
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) { post { leave() } }
            })
            start()
        }
    }

    private fun leave() { (parent as? ViewGroup)?.removeView(this) }

    /** Straight to the home screen; true while this was still in front. */
    fun skip(): Boolean {
        if (parent == null) return false
        run?.cancel()
        leave()
        return true
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        run?.cancel()
    }

    companion object {
        const val AMBER = 0xFFE9A94B.toInt()
        const val HOLD = 900L
        const val OPEN = 700L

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

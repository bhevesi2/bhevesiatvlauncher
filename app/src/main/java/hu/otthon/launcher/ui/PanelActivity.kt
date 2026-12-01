package hu.otthon.launcher.ui

import android.animation.ValueAnimator
import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.BlurMaskFilter
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.InputType
import android.view.FocusFinder
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.animation.AccelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.util.Collections
import java.util.WeakHashMap
import hu.otthon.launcher.base.Backgrounds
import hu.otthon.launcher.base.Config
import hu.otthon.launcher.base.CrashLog
import hu.otthon.launcher.tv.KeyLag
import hu.otthon.launcher.base.Lang
import hu.otthon.launcher.base.LowRam
import hu.otthon.launcher.base.Motion

/**
 * Base of every sub-screen. The window itself switches at once (the background and the clock
 * are the same on both sides, so that is invisible, and cross-fading two full-screen windows
 * is more than this TV can do smoothly). Only the panel moves, as one pre-rendered layer.
 */
open class PanelActivity : Activity() {
    override fun onResume() {
        super.onResume()
        CrashLog.entered(this)
    }

    override fun onPause() {
        super.onPause()
        CrashLog.left(this)
    }

    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
        if (KeyLag.swallow(this, event)) return true
        return super.dispatchKeyEvent(event)
    }

    private var moving: View? = null
    private var fromSide = true
    private var entering = false
    private var closing = false
    private val waiting = ArrayList<() -> Unit>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        CrashLog.install(this)
        LowRam.init(this)
        overridePendingTransition(0, 0)
    }

    /** Opens another sub-screen. */
    fun open(intent: Intent, requestCode: Int = -1) {
        if (requestCode >= 0) startActivityForResult(intent, requestCode) else startActivity(intent)
        overridePendingTransition(0, 0)
    }

    /** Call once the panel is in the layout: [side] slides it in from the right, otherwise it grows. */
    protected fun animateIn(panel: View, side: Boolean = true) {
        moving = panel
        fromSide = side
        if (Motion.level == Motion.OFF) return
        val full = Motion.level == Motion.FULL
        entering = true
        panel.alpha = 0f
        if (full && side) panel.translationX = dp(56f).toFloat()
        if (full && !side) {
            panel.scaleX = 0.95f
            panel.scaleY = 0.95f
        }
        // Start on the first frame, when building and laying out the screen is already done.
        panel.viewTreeObserver.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                panel.viewTreeObserver.removeOnPreDrawListener(this)
                panel.animate().alpha(1f).translationX(0f).scaleX(1f).scaleY(1f)
                    .setDuration(if (full) 240L else 140L).setInterpolator(DecelerateInterpolator(2f))
                    .withLayer().withEndAction { entered() }.start()
                return true
            }
        })
        panel.postDelayed({ entered() }, 800)
    }

    private fun entered() {
        if (!entering) return
        entering = false
        val run = ArrayList(waiting)
        waiting.clear()
        run.forEach { it() }
    }

    /** Runs [work] when the opening animation is over, so heavy layout cannot make it stutter. */
    protected fun afterEnter(work: () -> Unit) {
        if (entering) waiting.add(work) else work()
    }

    private fun reallyFinish() {
        if (isFinishing) return
        super.finish()
        overridePendingTransition(0, 0)
    }

    override fun finish() {
        val p = moving
        if (p == null || Motion.level == Motion.OFF || !p.isAttachedToWindow) {
            reallyFinish()
            return
        }
        if (closing) return
        closing = true
        val full = Motion.level == Motion.FULL
        p.animate().cancel()
        val out = p.animate().alpha(0f).setStartDelay(0).setDuration(if (full) 150L else 110L)
            .setInterpolator(AccelerateInterpolator(1.5f)).withLayer()
        if (full && fromSide) out.translationX(dp(40f).toFloat())
        if (full && !fromSide) out.scaleX(0.96f).scaleY(0.96f)
        out.withEndAction { reallyFinish() }.start()
        p.postDelayed({ reallyFinish() }, 400)
    }
}

/**
 * The shared look of every secondary screen: the live background with the clock on the left
 * and a floating glass panel docked to the right, like the settings screen.
 */
class PanelFrame(private val act: Activity, title: String, hint: String? = null) {
    val root = FrameLayout(act)
    val backdrop = Backdrop(act)
    val left = LinearLayout(act)
    val panel = LinearLayout(act)
    val titleView: TextView = act.label(title, 17f, C.TEXT, bold = true)
    private val clock = act.label("", 62f, C.TEXT, light = true)
    private val date = act.label("", 15f, C.TEXT2)

    init {
        root.addView(backdrop, FrameLayout.LayoutParams(-1, -1))

        left.orientation = LinearLayout.VERTICAL
        clock.letterSpacing = -0.02f
        date.setPadding(act.dp(2f), act.dp(6f), 0, 0)
        left.addView(clock, LinearLayout.LayoutParams(-2, -2))
        left.addView(date, LinearLayout.LayoutParams(-2, -2))
        root.addView(left, FrameLayout.LayoutParams(act.dp(272f), -2).apply {
            leftMargin = act.dp(48f)
            topMargin = act.dp(34f)
        })

        panel.orientation = LinearLayout.VERTICAL
        panel.background = Look.panel(act)
        panel.clipToOutline = true
        panel.outlineProvider = android.view.ViewOutlineProvider.BACKGROUND
        FocusGlide.install(panel)
        val header = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.BOTTOM
        }
        header.addView(titleView, LinearLayout.LayoutParams(0, -2, 1f))
        if (hint != null) header.addView(act.label(hint, 10f, C.TEXT3))
        panel.addView(header, LinearLayout.LayoutParams(-1, -2).apply {
            leftMargin = act.dp(22f)
            rightMargin = act.dp(22f)
            topMargin = act.dp(20f)
        })
        root.addView(panel, FrameLayout.LayoutParams(act.dp(610f), -1, Gravity.END).apply {
            topMargin = act.dp(26f)
            bottomMargin = act.dp(26f)
            rightMargin = act.dp(30f)
        })
    }

    fun tick() {
        val now = java.time.ZonedDateTime.now()
        clock.text = now.format(Lang.dtf("HH:mm"))
        date.text = now.format(Lang.dtf("EEEE, MMMM d"))
    }

    fun update(cfg: Config) {
        tick()
        backdrop.setDim(cfg.dim)
        backdrop.show(cfg.background, Backgrounds.phase(act, cfg), false)
    }
}

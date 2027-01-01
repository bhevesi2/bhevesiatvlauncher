package hu.otthon.launcher.ui

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.view.ViewTreeObserver
import android.view.animation.AccelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import hu.otthon.launcher.scenery.Backdrop
import hu.otthon.launcher.scenery.Backgrounds
import hu.otthon.launcher.base.Config
import hu.otthon.launcher.base.CrashLog
import hu.otthon.launcher.tv.KeyLag
import hu.otthon.launcher.base.LowRam
import hu.otthon.launcher.base.Motion
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.Drawable
import android.view.ViewGroup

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
 * The shared look of the pages opened from the home screen (all apps, today, the cameras, the
 * music zones): the live background darkened, the common header ([PageHead]) and under it the page
 * over the full width; with [sheets], [left] and [panel] each on a panel of glass ([Sheets]). [left] is a column beside [panel], for the pages that put something in it.
 */
class PanelFrame(private val act: Activity, title: String, hint: String? = null, sheets: Boolean = false) {
    val root = FrameLayout(act)
    val backdrop = Backdrop(act)
    val head = PageHead(act, title)
    val left = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
    /** The page under the header; what scrolls in it brings its own side padding ([EDGE]). */
    val panel = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
    /** All that moves when the page opens. */
    val page = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL; clipChildren = false }
    val titleView: TextView get() = head.titleView
    /** The dark over the background; the cameras are darker still ([DARKER]), around glass it is less ([AROUND]). */
    val veil = View(act).apply { setBackgroundColor(VEIL) }

    /** The glass under [left] and [panel], if they have it. */
    var sheets: Sheets? = null
        private set

    companion object {
        /** The side padding inside [panel], so a grown tile at the edge is never cut. */
        const val EDGE = 22f
        /** The dark over the background. */
        val VEIL = 0xC70B0C10.toInt()
        /** The dark behind small text and pictures: the wallpaper is only a hint. */
        val DARKER = 0xDA0B0C10.toInt()
        /** The dark around the panels of glass ([Sheets]), which bring their own. */
        val AROUND = 0x8C0B0C10.toInt()
    }

    init {
        root.addView(backdrop, FrameLayout.LayoutParams(-1, -1))
        root.addView(veil, FrameLayout.LayoutParams(-1, -1))
        if (sheets) this.sheets = Sheets(page, listOf(left, panel)).also { page.background = it; Glass.follow(backdrop, it.glass) }
        FocusGlide.install(page)
        if (hint != null) head.status.text = hint
        page.addView(head, head.place())
        val body = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL; clipChildren = false }
        body.addView(left, LinearLayout.LayoutParams(-2, -1).apply { leftMargin = act.dp(Edge.SIDE) })
        body.addView(panel, LinearLayout.LayoutParams(0, -1, 1f).apply { rightMargin = act.dp(Edge.SIDE - EDGE) })
        page.addView(body, LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = act.dp(6f) })
        root.addView(page, FrameLayout.LayoutParams(-1, -1))
        useLeft(false)
    }

    /** Whether the column on the left is there ([width] wide). */
    fun useLeft(on: Boolean, width: Float = 250f) {
        left.visibility = if (on) View.VISIBLE else View.GONE
        left.layoutParams = left.layoutParams.apply { this.width = act.dp(width) }
        panel.layoutParams = (panel.layoutParams as LinearLayout.LayoutParams).apply { leftMargin = if (on) act.dp(12f) else act.dp(Edge.SIDE - EDGE) }
    }

    fun update(cfg: Config) {
        head.tick()
        backdrop.setDim(cfg.dim)
        backdrop.show(cfg.background, Backgrounds.phase(act, cfg), false)
    }
}

/**
 * The glass under [parts] of one [page], drawn as the page's background: the page's cursor
 * ([FocusGlide]) lies over it and glides from one part to the other.
 */
class Sheets(private val page: ViewGroup, private val parts: List<View>) : Drawable() {
    val glass = parts.map { p ->
        GlassDrawable(p, page.context.dp(Glass.RADIUS).toFloat()).apply {
            depth = Glass.DEEP
            onChange = { page.invalidate() }
        }
    }
    private val at = Rect()

    init {
        for (p in parts) p.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> page.invalidate() }
    }

    /** Drawn again where the parts are now, after they have moved. */
    fun again() = glass.forEach { it.again() }

    override fun draw(c: Canvas) {
        parts.forEachIndexed { i, p ->
            if (p.visibility != View.VISIBLE || p.width == 0) return@forEachIndexed
            at.set(0, 0, p.width, p.height)
            page.offsetDescendantRectToMyCoords(p, at)
            val save = c.save()
            c.translate(at.left.toFloat(), at.top.toFloat())
            glass[i].setBounds(0, 0, p.width, p.height)
            glass[i].draw(c)
            c.restoreToCount(save)
        }
    }

    override fun setAlpha(a: Int) {}
    override fun setColorFilter(f: ColorFilter?) {}
    @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.TRANSLUCENT
}

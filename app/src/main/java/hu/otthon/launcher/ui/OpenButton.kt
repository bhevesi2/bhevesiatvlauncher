package hu.otthon.launcher.ui

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import hu.otthon.launcher.base.Motion
import hu.otthon.launcher.core.Lang

/**
 * The launcher's function button, the same everywhere: a round icon that opens into an oval with
 * its name beside the icon while the cursor is on it. [glow]: with the home screen's glow.
 */
open class OpenButton(ctx: Context, icon: Int, name: String, private val glow: Boolean = false) : LinearLayout(ctx) {
    protected val picture = ImageView(ctx).apply { setImageResource(icon); setColorFilter(C.TEXT) }
    // one line that is cut, not wrapped, while the oval is still opening
    private val words: TextView = ctx.label(name, 13f, C.TEXT).apply { isSingleLine = true; ellipsize = null }
    private val state: TextView = ctx.label("", 12f, C.TEXT).apply { isSingleLine = true; maxWidth = ctx.dp(110f); includeFontPadding = false; visibility = GONE }
    private val names = LinearLayout(ctx).apply { orientation = VERTICAL; visibility = GONE; addView(words); addView(state) }
    private val round = ctx.dp(Edge.HEAD)
    private val radius = Look.pillRadius(ctx)
    private val normal = if (glow) Pane.of(this, radius) else Look.surface(ctx, radius)
    private var anim: ValueAnimator? = null

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = round
        minimumWidth = round
        val pad = ctx.dp((Edge.HEAD - ICON) / 2)
        setPadding(pad, 0, pad, 0)
        isFocusable = true
        isClickable = true
        contentDescription = Lang.tr(name)
        addView(picture, LayoutParams(ctx.dp(ICON), ctx.dp(ICON)))
        // the room after the name is its margin, not the oval's padding: the padding stays the
        // same while the oval opens, so the icon always has its full width (no half icon flashing)
        addView(names, LayoutParams(-2, -2).apply { leftMargin = ctx.dp(8f); rightMargin = ctx.dp(6f) })
        background = normal
        if (glow) Glow.on(this, radius) else FocusGlide.shape(this, radius)
        setOnFocusChangeListener { _, f ->
            background = if (!f) normal else if (glow) Glow.lit(radius) else FocusGlide.fill(this, radius)
            picture.setColorFilter(if (f) C.DARK else mark ?: C.TEXT)
            state.setTextColor(if (f) C.DARK2 else C.TEXT)
            words.setTextColor(if (f) C.DARK else C.TEXT)
            // it grows by itself, so its neighbours are not pushed aside as well (that moved them
            // twice and threw the cursor off)
            if (glow) Look.grow(this, f, Look.GROW)
            open(f)
        }
    }

    /** A drawn icon in place of the one from the resources; it is coloured the same way. */
    fun icon(d: android.graphics.drawable.Drawable) = picture.setImageDrawable(d)

    /** It does something else from now on. */
    fun name(s: String) {
        words.text = s
        contentDescription = Lang.tr(s)
    }

    /** The icon's own colour while the cursor is elsewhere: what it stands for is on. */
    private var mark: Int? = null

    /** A second line under the name, what it is set to now; [color] marks the icon too. */
    fun state(text: String, color: Int? = null) {
        state.text = text
        state.visibility = if (text.isEmpty()) GONE else VISIBLE
        words.includeFontPadding = text.isEmpty()
        words.textSize = if (text.isEmpty()) 13f else 12f
        mark = color
        picture.setColorFilter(if (isFocused) C.DARK else color ?: C.TEXT)
    }

    /**
     * With full animations the width runs smoothly from the circle to the oval (or back), and the
     * row lays itself out on every step, so the neighbours slide aside and back with it;
     * otherwise it changes at once.
     */
    private fun open(on: Boolean) {
        anim?.cancel()
        anim = null
        val lp = layoutParams ?: return
        val from = if (width > 0) width else round
        if (on) names.visibility = VISIBLE
        if (Motion.level != Motion.FULL || !isLaidOut) {
            if (!on) names.visibility = GONE
            lp.width = LayoutParams.WRAP_CONTENT
            layoutParams = lp
            return
        }
        val to = if (on) {
            measure(View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
                View.MeasureSpec.makeMeasureSpec(round, View.MeasureSpec.EXACTLY))
            measuredWidth
        } else round
        lp.width = from
        layoutParams = lp
        anim = ValueAnimator.ofInt(from, to).apply {
            duration = 220
            interpolator = Motion.EASE
            addUpdateListener { a ->
                lp.width = a.animatedValue as Int
                layoutParams = lp
            }
            addListener(object : AnimatorListenerAdapter() {
                private var cancelled = false
                override fun onAnimationCancel(animation: Animator) { cancelled = true }
                override fun onAnimationEnd(animation: Animator) {
                    if (cancelled) return
                    if (!on) names.visibility = GONE
                    // back to its own width, so a changed name still fits
                    lp.width = LayoutParams.WRAP_CONTENT
                    layoutParams = lp
                    anim = null
                }
            })
            start()
        }
    }

    protected companion object {
        const val ICON = 20f
    }
}

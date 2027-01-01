package hu.otthon.launcher.home

import android.animation.ValueAnimator
import android.content.Context
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import hu.otthon.launcher.R
import hu.otthon.launcher.base.Motion
import hu.otthon.launcher.ui.C
import hu.otthon.launcher.ui.Look
import hu.otthon.launcher.ui.Pane
import hu.otthon.launcher.ui.dp
import hu.otthon.launcher.ui.rounded

/**
 * A card of the home screen that is only its picture until the cursor is on it; then it opens to
 * its full width with the details, like the corner buttons with their names ([CornerButtons]).
 * The details keep their place while closed, so the card is always equally high. The card is glass
 * and stays so: under the cursor only its round [button] lights up, which shows what OK does.
 */
class OpeningCard(ctx: Context) : LinearLayout(ctx) {
    companion object {
        private const val PAD = 9f
        private const val RADIUS = 16f
        /** The corners of the picture, which follow those of the card around it. */
        const val PICTURE_RADIUS = RADIUS - PAD + 1f
        private const val OPEN = 310f
        private const val BUTTON = 32f
    }

    private var closedWidth = 0
    private val openWidth = ctx.dp(OPEN)
    private var wide = 0

    /** What OK does. Part of the card, not a control of its own. */
    val button = ImageView(ctx).apply {
        val p = ctx.dp(8f)
        setPadding(p, p, p, p)
        setImageResource(R.drawable.ic_play)
        isFocusable = false
    }
    private var details: View? = null
    private var anim: ValueAnimator? = null

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        val p = ctx.dp(PAD)
        setPadding(p, p, p, p)
        background = Pane.of(this, ctx.dp(RADIUS).toFloat())
        isFocusable = true
        isClickable = true
        // the button is the cursor here: no square of the system's around the card
        defaultFocusHighlightEnabled = false
        setOnFocusChangeListener { v, f ->
            light(f)
            Look.grow(v, f, 1.04f)
            open(f)
        }
        light(false)
    }

    private fun light(on: Boolean) {
        val r = context.dp(BUTTON) / 2f
        button.background = if (on) Look.lit(r) else rounded(0x33FFFFFF, r)
        button.setColorFilter(if (on) C.DARK else C.TEXT)
    }

    /** What the card is made of: the [picture] ([w] × [h] dp), and beside it the [words] and the [button]. */
    fun fill(picture: View, w: Float, h: Float, words: View) {
        val details = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(words, LayoutParams(0, -2, 1f))
            addView(button, LayoutParams(context.dp(BUTTON), context.dp(BUTTON)))
        }
        words.setPadding(context.dp(11f), 0, context.dp(11f), 0)
        this.details = details
        closedWidth = context.dp(w) + 2 * paddingLeft
        wide = closedWidth
        addView(picture, LayoutParams(context.dp(w), context.dp(h)))
        addView(details, LayoutParams(openWidth - closedWidth, -2))
        details.visibility = View.INVISIBLE
    }

    fun open(on: Boolean) {
        val d = details ?: return
        anim?.cancel()
        anim = null
        val to = if (on) openWidth else closedWidth
        if (on) d.visibility = View.VISIBLE
        if (Motion.level != Motion.FULL || !isLaidOut) { arrive(to); return }
        anim = ValueAnimator.ofInt(wide, to).apply {
            duration = 220
            interpolator = Motion.EASE
            addUpdateListener {
                wide = it.animatedValue as Int
                if (wide == to) arrive(to) else requestLayout()
            }
            start()
        }
    }

    private fun arrive(to: Int) {
        wide = to
        if (to == closedWidth) details?.visibility = View.INVISIBLE
        requestLayout()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) =
        super.onMeasure(MeasureSpec.makeMeasureSpec(wide, MeasureSpec.EXACTLY), heightMeasureSpec)
}

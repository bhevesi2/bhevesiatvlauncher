package hu.otthon.launcher.home

import android.animation.ValueAnimator
import android.content.Context
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import hu.otthon.launcher.base.Motion
import hu.otthon.launcher.ui.dp

/**
 * A card of the home screen that is only its picture until the cursor is on it; then it opens to
 * its full width with the details, like the corner buttons with their names ([CornerButtons]).
 * The details keep their place while closed, so the card is always equally high.
 */
class OpeningCard(ctx: Context) : LinearLayout(ctx) {
    companion object {
        private const val PAD = 9f
        private const val OPEN = 310f
    }

    private var closedWidth = 0
    private val openWidth = ctx.dp(OPEN)
    private var wide = 0
    private var details: View? = null
    private var anim: ValueAnimator? = null

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        val p = ctx.dp(PAD)
        setPadding(p, p, p, p)
    }

    /** What the card is made of: the [picture] ([w] × [h] dp) and the [details] beside it. */
    fun fill(picture: View, w: Float, h: Float, details: View) {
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

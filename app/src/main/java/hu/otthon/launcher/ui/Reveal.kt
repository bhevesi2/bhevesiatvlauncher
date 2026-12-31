package hu.otthon.launcher.ui

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.TimeInterpolator
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.view.View
import android.view.ViewGroup
import hu.otthon.launcher.base.Motion

/**
 * What covers a screen for a moment while it gets ready, then gives way to it: the start screen's
 * door, the library's curtain. It stands for [hold] ms and opens in [length] ms; with reduced
 * motion it only fades. It never takes the cursor, and [skip] ends it at once.
 */
abstract class Reveal(ctx: Context, private val hold: Long, private val length: Long, private val pace: TimeInterpolator) : View(ctx) {
    /** 0: closed, 1: out of sight. */
    internal var gone = 0f
        set(v) { field = v; invalidate() }
    private var run: ValueAnimator? = null
    private var stood = false

    /** False: it waits for [ready] (at most [WAIT] ms), so opening does not stutter over the work behind it. */
    protected var isReady = true
    private val held = Runnable { stood = true; if (isReady) open() }
    private val waited = Runnable { ready() }

    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

    protected abstract fun paint(c: Canvas)

    private var seen = false

    final override fun onDraw(c: Canvas) {
        paint(c)
        // from the first frame on, so a slow start does not eat the picture
        if (seen) return
        seen = true
        postDelayed(held, hold)
        postDelayed(waited, WAIT)
    }

    /** The screen behind it is there. */
    fun ready() {
        isReady = true
        if (stood) open()
    }

    private fun open() {
        if (run != null || !isAttachedToWindow) return
        run = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = if (Motion.level == Motion.FULL) length else 300L
            interpolator = pace
            addUpdateListener { v ->
                val f = v.animatedValue as Float
                if (Motion.level == Motion.FULL) gone = f else alpha = 1 - f
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) { post { leave() } }
            })
            start()
        }
    }

    private fun leave() { (parent as? ViewGroup)?.removeView(this) }

    /** Straight to the screen behind it; true while this was still in front. */
    fun skip(): Boolean {
        if (parent == null) return false
        leave()
        return true
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        removeCallbacks(held)
        removeCallbacks(waited)
        run?.cancel()
    }

    companion object {
        const val WAIT = 1500L
    }
}

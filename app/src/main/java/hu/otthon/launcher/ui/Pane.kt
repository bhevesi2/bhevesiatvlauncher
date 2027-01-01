package hu.otthon.launcher.ui

import android.graphics.drawable.Drawable
import android.view.View
import android.view.ViewTreeObserver
import hu.otthon.launcher.base.LowRam
import java.util.WeakHashMap

/** A screen whose own controls are cut from one [Pane] of glass. */
interface HasPane { val pane: Pane }

/**
 * The glass of the controls that stand right on a background picture (the home screen's cards and
 * buttons): one blurred copy of the [picture] for all of them, made again only when the picture
 * has changed and stands still ([refresh]). On the low tier they are plain dark glass.
 */
class Pane(private val picture: () -> View?, private val key: () -> Any?) {
    private val parts = WeakHashMap<View, GlassDrawable>()
    private var copy: android.graphics.Bitmap? = null
    private var gen = 0

    companion object {
        /** How dark the plain glass is, without a picture. */
        const val DARK = 0x85

        /** What the control [v] is made of: a piece of its screen's pane, or plain dark glass. */
        fun of(v: View, radius: Float): Drawable =
            (v.context as? HasPane)?.pane?.under(v, radius) ?: rounded(Look.SURFACE_SOLID and 0xFFFFFF or (DARK shl 24), radius)
    }

    /** The piece of glass behind [v]; null on the low tier. */
    fun under(v: View, radius: Float): GlassDrawable? {
        if (LowRam.tier == LowRam.LOW) return null
        parts[v]?.let { return it }
        val g = GlassDrawable(v, radius, plain = true)
        g.picture = copy
        parts[v] = g
        follow(v, g)
        return g
    }

    /** A control that moves sideways (a neighbour opens or closes) keeps the right piece of the picture behind it. */
    private fun follow(v: View, g: GlassDrawable) {
        val moved = ViewTreeObserver.OnPreDrawListener { g.moved(); true }
        v.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(a: View) = a.viewTreeObserver.addOnPreDrawListener(moved)
            override fun onViewDetachedFromWindow(a: View) = a.viewTreeObserver.removeOnPreDrawListener(moved)
        })
        if (v.isAttachedToWindow) v.viewTreeObserver.addOnPreDrawListener(moved)
    }

    /** The background has changed and stands still. */
    fun refresh() {
        if (LowRam.tier == LowRam.LOW) return
        val g = ++gen
        Glass.copy(picture() ?: return, key()) { b ->
            if (g != gen) return@copy
            copy = b
            for (p in parts.values) p.picture = b
        }
    }

    /** There is no picture any more: plain dark glass until the next [refresh]. */
    fun clear() {
        gen++
        copy = null
        for (p in parts.values) p.picture = null
    }

    /** The page has slid back to its place. */
    fun settle() { for (p in parts.values) p.again() }
}

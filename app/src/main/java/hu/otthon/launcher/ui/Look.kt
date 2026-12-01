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
import hu.otthon.launcher.base.Motion

object C {
    const val TEXT = 0xFFF5F3EE.toInt()
    const val TEXT2 = 0xFFE4E1DA.toInt()
    const val TEXT3 = 0xFFC9C6BE.toInt()
    const val DARK = 0xFF141413.toInt()
    const val DARK2 = 0xFF444441.toInt()
    const val GLASS = 0x8C0A0A0E.toInt()
    const val GLASS_SOFT = 0x730A0A0E.toInt()
    const val PANEL = 0xE60E0F13.toInt()
    const val CARD = 0xB30E0F13.toInt()
    const val ROW = 0x12FFFFFF
    const val BORDER = 0x1FFFFFFF
    const val FOCUS_FILL = 0xF0F5F3EE.toInt()
    const val ON = 0xFF9FE1CB.toInt()
}

/**
 * The look of the home screen's controls, in the manner of Google TV: round icon buttons, pills
 * and a status capsule, all on the same dark frosted glass with a hairline edge; the focused one
 * turns light (the gliding cursor) and grows a little.
 */
object Look {
    /** Dark glass under every control, so it reads on a bright photo or snow too. */
    const val SURFACE = 0x700B0D12
    const val HAIRLINE = 0x26FFFFFF
    const val DIVIDER = 0x38FFFFFF
    /** How much a focused control grows. */
    const val GROW = 1.08f
    /** How much a focused picture (app tile, cover, recommendation) grows, with its glow. */
    const val IMAGE_GROW = 1.06f

    /**
     * Corner radii, in dp: list rows and small parts; controls, tiles and pictures; panels.
     * Small and the same everywhere, so nothing looks soft or bubbly next to anything else.
     */
    const val R_SMALL = 6f
    const val R_TILE = 8f
    const val R_PANEL = 12f

    /** Controls on the background: dark glass, no frame (a frame on everything looks busy). */
    fun surface(ctx: Context, radius: Float): GradientDrawable = rounded(SURFACE_SOLID, radius)

    /** A little denser than the old framed glass, since it has no edge any more. */
    const val SURFACE_SOLID = 0x8C0B0D12.toInt()

    /** Every floating panel: settings, quick settings, pop-ups, pickers. */
    fun panel(ctx: Context): GradientDrawable = rounded(C.PANEL, ctx.dp(R_PANEL).toFloat())

    /** The small grow and settle of a control taking or leaving focus. */
    fun grow(v: View, focused: Boolean, by: Float = GROW) {
        val s = if (focused) by else 1f
        v.animate().scaleX(s).scaleY(s).setDuration(if (focused) 220 else 160).setInterpolator(Motion.EASE).start()
    }
}

/**
 * One shader for one place in a drawing, made again only when what it depends on changes (its
 * [key]): a view redrawn frame after frame then makes no new objects, which on a slower TV means
 * fewer pauses for the garbage collector.
 */
class CachedShader {
    @PublishedApi internal var key = Long.MIN_VALUE
    @PublishedApi internal var shader: android.graphics.Shader? = null

    inline fun get(k: Long, make: () -> android.graphics.Shader): android.graphics.Shader {
        shader?.let { if (k == key) return it }
        val s = make()
        shader = s
        key = k
        return s
    }
}

/** Folds a value into a shader's key (see [CachedShader]); allocates nothing. */
fun mixKey(h: Long, v: Float): Long = (h * 1_000_003L) xor java.lang.Float.floatToRawIntBits(v).toLong()
fun mixKey(h: Long, v: Int): Long = (h * 1_000_003L) xor v.toLong()

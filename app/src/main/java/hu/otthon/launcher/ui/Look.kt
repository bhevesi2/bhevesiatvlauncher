package hu.otthon.launcher.ui

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.view.View
import hu.otthon.launcher.base.Motion

object C {
    const val TEXT = 0xFFF5F3EE.toInt()
    const val TEXT2 = 0xFFE4E1DA.toInt()
    const val TEXT3 = 0xFFC9C6BE.toInt()
    /** Text and icons on the lit fill. */
    const val DARK = 0xFF16130F.toInt()
    const val DARK2 = 0xFF47423A.toInt()
    const val GLASS = 0x8C0A0A0E.toInt()
    const val GLASS_SOFT = 0x730A0A0E.toInt()
    /** Every floating panel, in the profile's theme ([Skin]). */
    val PANEL get() = Skin.now.floating
    const val CARD = 0xB30E0F13.toInt()
    const val ROW = 0x12FFFFFF
    const val BORDER = 0x1FFFFFFF
    /**
     * The one cursor of the launcher, white in the colour temperature of the time of day ([Tone]):
     * a filled control is lit from [FOCUS_TOP] to [FOCUS_LOW] ([FOCUS_FILL]: the same in one
     * colour, for drawings), a picture has a frame and a glow in [LIGHT]. The open tab is marked
     * with it too. An app's card glows in the app's own colour instead.
     */
    val FOCUS_TOP get() = Tone.now.top
    val FOCUS_LOW get() = Tone.now.low
    val FOCUS_FILL get() = Tone.now.fill
    val LIGHT get() = Tone.now.light
    /** All is well. */
    const val ON = 0xFF9FE1CB.toInt()
    /** Something switched on, playing or marked, in the profile's theme ([Skin]). */
    val ACCENT get() = Skin.now.accent
}

/**
 * The look of the home screen's controls, in the manner of Google TV: round icon buttons, pills
 * and a status capsule, all on the same dark frosted glass; the focused one is lit white (the
 * gliding cursor) and grows a little.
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
     * Corner radii, in dp: list rows and small parts; tiles and pictures; panels.
     * Small and the same everywhere, so nothing looks soft or bubbly next to anything else.
     */
    const val R_SMALL = 6f
    const val R_TILE = 8f

    /** The corner radius of everything that is a button, a tab, a chip or a capsule: fully round. */
    fun pillRadius(ctx: Context): Float = ctx.dp(30f).toFloat()
    const val R_PANEL = 12f

    /** A lit control: the white fill of the cursor. */
    fun lit(radius: Float): GradientDrawable =
        GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(C.FOCUS_TOP, C.FOCUS_LOW)).apply { cornerRadius = radius }

    /** The frame of a picture under the cursor, for pages without a gliding one ([FocusGlide]). */
    fun frame(ctx: Context, radius: Float): GradientDrawable = rounded(0, radius, ctx.dp(3f), C.LIGHT)

    /** Controls on the background: dark glass, no frame (a frame on everything looks busy). */
    fun surface(ctx: Context, radius: Float): GradientDrawable = rounded(SURFACE_SOLID, radius)

    /** One of several buttons, the [chosen] one with a light edge. */
    fun choice(ctx: Context, chosen: Boolean): GradientDrawable =
        if (chosen) rounded(SURFACE_SOLID, pillRadius(ctx), ctx.dp(2f), C.LIGHT) else surface(ctx, pillRadius(ctx))

    /** Grey glass: dark enough on a bright photo, and its edge still seen on a black page. */
    val SURFACE_SOLID get() = Skin.now.surface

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

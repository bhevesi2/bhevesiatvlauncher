package hu.otthon.launcher.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import hu.otthon.launcher.ui.C
import hu.otthon.launcher.ui.dp
import hu.otthon.launcher.ui.label
import hu.otthon.launcher.ui.rounded

/**
 * A poster in the library: the picture, or the title on a coloured card until the picture comes.
 * [wide]: a scene of it instead (the row to continue from), with its title and what is left of it below.
 */
class PosterCard(ctx: Context, val title: MediaLib.Title, val wide: Boolean = false) : FrameLayout(ctx) {
    /** The picture it shows. */
    val picture: String? get() = if (wide) title.backdrop ?: title.poster else title.poster
    /** Its picture has been asked for (once is enough). */
    var asked = false
    private val image = ImageView(ctx).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
    private val name = ctx.label(title.title, 13f, C.TEXT, bold = true).apply {
        gravity = Gravity.CENTER
        setPadding(ctx.dp(8f), 0, ctx.dp(8f), 0)
    }
    private val ring = View(ctx).apply { background = rounded(0x00000000, ctx.dp(8f).toFloat(), ctx.dp(2f), 0xFFE9E7E2.toInt()); alpha = 0f }
    private val bar = View(ctx)

    init {
        isFocusable = true
        isClickable = true
        clipToOutline = true
        val hue = (title.title.hashCode() and 0xFFFFFF) or 0xFF000000.toInt()
        background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(mix(hue, 0xFF1A1C24.toInt()), 0xFF111218.toInt())).apply {
            cornerRadius = ctx.dp(8f).toFloat()
        }
        outlineProvider = android.view.ViewOutlineProvider.BACKGROUND
        addView(name, LayoutParams(-1, -1))
        addView(image, LayoutParams(-1, -1))
        if (wide) {
            name.visibility = View.GONE
            val words = android.widget.LinearLayout(ctx).apply {
                orientation = android.widget.LinearLayout.VERTICAL
                gravity = Gravity.BOTTOM
                setPadding(ctx.dp(12f), 0, ctx.dp(12f), ctx.dp(11f))
                background = GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP, intArrayOf(0xE6000000.toInt(), 0x66000000, 0x00000000))
            }
            words.addView(ctx.label(title.title, 14f, C.TEXT, bold = true).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
            if (title.left > 0) words.addView(ctx.label("${title.left} min left", 12f, 0xFFD9D7D2.toInt()),
                android.widget.LinearLayout.LayoutParams(-2, -2).apply { topMargin = ctx.dp(2f) })
            addView(words, LayoutParams(-1, -1))
        }
        // how far it is watched: a thin line at the bottom
        if (title.position > 0 && title.duration > 0 && !title.watched) {
            bar.background = rounded(0xFFFAC775.toInt(), 0f)
            addView(bar, LayoutParams(0, ctx.dp(4f), Gravity.BOTTOM).apply { width = 0 })
            post { (bar.layoutParams as LayoutParams).width = (width * title.position / title.duration).toInt(); bar.requestLayout() }
        }
        if (title.watched) addView(ctx.label("✓", 11f, 0xFF111111.toInt(), bold = true).apply {
            gravity = Gravity.CENTER
            background = rounded(0xFFFAC775.toInt(), ctx.dp(9f).toFloat())
        }, LayoutParams(ctx.dp(18f), ctx.dp(18f), Gravity.TOP or Gravity.END).apply { topMargin = ctx.dp(6f); rightMargin = ctx.dp(6f) })
        addView(ring, LayoutParams(-1, -1))
    }

    private fun mix(a: Int, b: Int): Int {
        fun ch(s: Int) = (((a shr s) and 0xFF) * 0.35f + ((b shr s) and 0xFF) * 0.65f).toInt() shl s
        return 0xFF000000.toInt() or ch(16) or ch(8) or ch(0)
    }

    fun setPicture(b: Bitmap, fade: Boolean) {
        image.setImageBitmap(b)
        if (fade) { image.alpha = 0f; image.animate().alpha(1f).setDuration(220).start() }
    }

    fun focused(f: Boolean) {
        ring.animate().alpha(if (f) 1f else 0f).setDuration(150).start()
    }
}

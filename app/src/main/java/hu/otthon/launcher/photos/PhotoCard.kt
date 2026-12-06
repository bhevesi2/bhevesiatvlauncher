package hu.otthon.launcher.photos

import android.content.Context
import android.graphics.Bitmap
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import hu.otthon.launcher.ui.C
import hu.otthon.launcher.ui.dp
import hu.otthon.launcher.ui.label
import hu.otthon.launcher.ui.rounded

/**
 * A card on the photos screen: a photo, a video (its length in the corner), an album (its name
 * under the cover) or a person (a round face, the name under it). [key] says which.
 */
class PhotoCard(ctx: Context, val key: String, round: Boolean = false, name: String? = null, badge: String? = null) : FrameLayout(ctx) {
    /** Its picture has been asked for (once is enough). */
    var asked = false
    private val radius = if (round) ctx.dp(60f).toFloat() else ctx.dp(8f).toFloat()
    private val image = ImageView(ctx).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
    private val ring = View(ctx).apply { background = rounded(0x00000000, radius, ctx.dp(2f), 0xFFE9E7E2.toInt()); alpha = 0f }

    init {
        isFocusable = true
        isClickable = true
        clipToOutline = true
        background = rounded(0xFF1A1C24.toInt(), radius)
        outlineProvider = android.view.ViewOutlineProvider.BACKGROUND
        addView(image, LayoutParams(-1, -1))
        if (name != null) {
            // the name over a dark fade at the bottom, so it reads over any photo
            val shade = View(ctx).apply {
                background = android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.BOTTOM_TOP,
                    intArrayOf(0xE6000000.toInt(), 0x00000000))
            }
            addView(shade, LayoutParams(-1, ctx.dp(48f), Gravity.BOTTOM))
            addView(ctx.label(name, 11f, C.TEXT, bold = true).apply {
                maxLines = 2
                ellipsize = android.text.TextUtils.TruncateAt.END
                gravity = if (round) Gravity.CENTER_HORIZONTAL else Gravity.START
                setPadding(ctx.dp(8f), 0, ctx.dp(8f), ctx.dp(6f))
            }, LayoutParams(-1, -2, Gravity.BOTTOM))
        }
        if (badge != null) addView(ctx.label(badge, 10f, C.TEXT, bold = true).apply {
            setPadding(ctx.dp(6f), ctx.dp(2f), ctx.dp(6f), ctx.dp(2f))
            background = rounded(0xB3000000.toInt(), ctx.dp(8f).toFloat())
        }, LayoutParams(-2, -2, Gravity.TOP or Gravity.END).apply { topMargin = ctx.dp(6f); rightMargin = ctx.dp(6f) })
        addView(ring, LayoutParams(-1, -1))
    }

    fun setPicture(b: Bitmap, fade: Boolean) {
        image.setImageBitmap(b)
        if (fade) { image.alpha = 0f; image.animate().alpha(1f).setDuration(220).start() }
    }

    fun focused(f: Boolean) {
        ring.animate().alpha(if (f) 1f else 0f).setDuration(150).start()
    }
}

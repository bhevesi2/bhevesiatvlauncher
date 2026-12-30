package hu.otthon.launcher.dash

import android.content.Context
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.ImageView
import hu.otthon.launcher.ui.C
import hu.otthon.launcher.ui.Look
import hu.otthon.launcher.ui.FocusGlide
import hu.otthon.launcher.base.HaItem
import hu.otthon.launcher.ui.dp
import hu.otthon.launcher.ui.label
import hu.otthon.launcher.ui.rounded

/** Camera tile: latest snapshot with the camera name along the bottom edge. */
class CamTile(ctx: Context, val item: HaItem, radius: Float, labelSp: Float, zoom: Float) : FrameLayout(ctx) {
    val image = ImageView(ctx).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
    private val ring = Look.frame(ctx, radius)

    init {
        isFocusable = true
        isClickable = true
        background = rounded(0xFF22262C.toInt(), radius)
        clipToOutline = true
        outlineProvider = android.view.ViewOutlineProvider.BACKGROUND
        addView(image, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        val name = item.title
        val caption = ctx.label(name, labelSp, C.TEXT, bold = true)
        caption.maxLines = 1
        caption.setPadding(ctx.dp(labelSp * 0.6f), ctx.dp(labelSp * 0.25f), ctx.dp(labelSp * 0.6f), ctx.dp(labelSp * 0.3f))
        caption.setBackgroundColor(0x99060709.toInt())
        addView(caption, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))
        contentDescription = "$name camera"
        FocusGlide.shape(this, radius, ctx.dp(3f).toFloat())
        setOnFocusChangeListener { v, f ->
            val glide = f && FocusGlide.covers(this)
            foreground = if (f && !glide) ring else null
            v.animate().scaleX(if (f) zoom else 1f).scaleY(if (f) zoom else 1f)
                .translationZ(if (f && !glide) ctx.dp(6f).toFloat() else 0f).setDuration(140).start()
        }
    }
}

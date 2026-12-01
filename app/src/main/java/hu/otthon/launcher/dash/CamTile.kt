package hu.otthon.launcher.dash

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
import hu.otthon.launcher.ui.C
import hu.otthon.launcher.ui.FocusGlide
import hu.otthon.launcher.base.HaItem
import hu.otthon.launcher.ui.dp
import hu.otthon.launcher.ui.label
import hu.otthon.launcher.ui.rounded

/** Camera tile: latest snapshot with the camera name along the bottom edge. */
class CamTile(ctx: Context, val item: HaItem, radius: Float, labelSp: Float, zoom: Float) : FrameLayout(ctx) {
    val image = ImageView(ctx).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
    private val ring = rounded(0, radius, ctx.dp(2f), C.TEXT)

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

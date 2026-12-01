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
import hu.otthon.launcher.R

fun Context.dp(v: Float): Int = (v * resources.displayMetrics.density + 0.5f).toInt()

fun rounded(color: Int, radius: Float, stroke: Int = 0, strokeColor: Int = 0): GradientDrawable =
    GradientDrawable().apply {
        setColor(color)
        cornerRadius = radius
        if (stroke > 0) setStroke(stroke, strokeColor)
    }

fun Context.label(text: String, sp: Float, color: Int = C.TEXT, bold: Boolean = false, light: Boolean = false): TextView =
    LText(this).apply {
        this.text = text
        textSize = sp
        setTextColor(color)
        typeface = when {
            light -> Typeface.create("sans-serif-light", Typeface.NORMAL)
            bold -> Typeface.create("sans-serif-medium", Typeface.NORMAL)
            else -> Typeface.create("sans-serif", Typeface.NORMAL)
        }
        includeFontPadding = false
    }

/** One status in the status capsule (icon + text); the capsule itself is the glass. */
fun Context.chip(iconRes: Int, text: String): TextView = label(text, 12f, C.TEXT2).apply {
    val d = getDrawable(iconRes)!!.mutate()
    d.setBounds(0, 0, dp(13f), dp(13f))
    d.setTint(C.TEXT2)
    setCompoundDrawables(d, null, null, null)
    compoundDrawablePadding = dp(6f)
    gravity = Gravity.CENTER_VERTICAL
    maxLines = 1
    maxWidth = dp(240f)
    ellipsize = android.text.TextUtils.TruncateAt.END
    setPadding(0, 0, 0, 0)
}

/** Focusable pill button: dark glass, turns light when focused. */
fun Context.pill(text: String, iconRes: Int?, glow: Boolean = false, onClick: () -> Unit): TextView {
    val ctx = this
    return label(text, 12f, C.TEXT, bold = true).apply {
        isFocusable = true
        isClickable = true
        maxLines = 1
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(if (iconRes != null) 12f else 15f), dp(8f), dp(15f), dp(8f))
        val icon: Drawable? = iconRes?.let { ctx.getDrawable(it)!!.mutate().apply { setBounds(0, 0, dp(14f), dp(14f)) } }
        if (icon != null) {
            setCompoundDrawables(icon, null, null, null)
            compoundDrawablePadding = dp(6f)
        }
        val r = dp(Look.R_TILE).toFloat()
        if (glow) Glow.on(this, r) else FocusGlide.shape(this, r)
        fun paint(focused: Boolean) {
            val dark = focused && !(glow && Glow.glows(this))
            background = if (!focused) Look.surface(ctx, r) else if (glow) Glow.lit(this, r) else FocusGlide.fill(this, r)
            setTextColor(if (dark) C.DARK else C.TEXT)
            icon?.setTint(if (dark) C.DARK else C.TEXT)
        }
        paint(false)
        // pills in a scrolling list only light up (a pill that grew would be cut); the home
        // screen's glow and grow like its app tiles
        setOnFocusChangeListener { v, f ->
            paint(f)
            if (glow) Glow.move(v, f)
        }
        setOnClickListener { onClick() }
    }
}

fun weatherIcon(condition: String): Int = when (condition) {
    "sunny" -> R.drawable.ic_sun
    "clear-night" -> R.drawable.ic_moon
    "partlycloudy" -> R.drawable.ic_partly
    "fog" -> R.drawable.ic_fog
    "rainy", "pouring" -> R.drawable.ic_rain
    "snowy", "snowy-rainy", "hail" -> R.drawable.ic_snow
    "lightning", "lightning-rainy" -> R.drawable.ic_storm
    "windy", "windy-variant" -> R.drawable.ic_wind
    else -> R.drawable.ic_cloud
}

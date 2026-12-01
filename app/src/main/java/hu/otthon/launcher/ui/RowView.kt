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

/** Small on/off indicator for toggle rows. */
class SwitchDot(ctx: Context) : View(ctx) {
    var on = false
        set(v) { field = v; invalidate() }
    var dark = false
        set(v) { field = v; invalidate() }
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun onDraw(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        p.style = Paint.Style.FILL
        p.color = if (on) (if (dark) 0xFF1D9E75.toInt() else C.ON) else (if (dark) 0x55141413 else 0x44FFFFFF)
        c.drawRoundRect(0f, 0f, w, h, h / 2, h / 2, p)
        p.color = if (dark && !on) C.DARK2 else if (on) C.DARK else C.TEXT
        val r = h / 2 - h * 0.14f
        c.drawCircle(if (on) w - h / 2 else h / 2, h / 2, r, p)
    }
}

/** One line in a settings list or popup: title, optional value on the right, optional radio mark. */
class RowView(ctx: Context, title: String, value: String? = null, selected: Boolean? = null) : LinearLayout(ctx) {
    private val radio: TextView? = if (selected != null) ctx.label(if (selected) "●" else "○", 12f, C.TEXT2) else null
    val titleView: TextView = ctx.label(title, 12f, C.TEXT)
    val valueView: TextView = ctx.label(value ?: "", 11f, C.TEXT3)
    private var dot: SwitchDot? = null
    private var chevron: ImageView? = null
    var passive = false
        set(v) { field = v; paint(isFocused) }

    /** Colour of the value while the row is not focused; null: the usual grey. */
    var tone: Int? = null
        set(v) { field = v; paint(isFocused) }

    /** Shows an on/off switch at the end of the row. */
    fun switch(on: Boolean) {
        val d = dot ?: SwitchDot(context).also {
            dot = it
            addView(it, LayoutParams(context.dp(26f), context.dp(14f)).apply { leftMargin = context.dp(10f) })
        }
        d.on = on
        paint(isFocused)
    }

    /** Marks the row as one that opens in place; the arrow turns over while it is open. */
    fun chevron(open: Boolean) {
        val c = chevron ?: ImageView(context).also {
            it.setImageResource(R.drawable.ic_chevron)
            chevron = it
            addView(it, LayoutParams(context.dp(12f), context.dp(12f)).apply { leftMargin = context.dp(8f) })
        }
        c.rotation = if (open) 180f else 0f
        paint(isFocused)
    }

    /** Marks the row as one that opens a page one level down: the arrow points right. */
    fun forward() {
        chevron(false)
        chevron?.rotation = -90f
    }

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        isFocusable = true
        isClickable = true
        setPadding(ctx.dp(12f), ctx.dp(9f), ctx.dp(14f), ctx.dp(9f))
        radio?.let { addView(it, LayoutParams(-2, -2).apply { rightMargin = ctx.dp(10f) }) }
        titleView.maxLines = 1
        titleView.ellipsize = android.text.TextUtils.TruncateAt.END
        addView(titleView, LayoutParams(0, -2, 1f))
        valueView.maxLines = 1
        valueView.maxWidth = ctx.dp(210f)
        valueView.ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
        valueView.gravity = Gravity.END
        addView(valueView, LayoutParams(-2, -2).apply { leftMargin = ctx.dp(12f) })
        FocusGlide.shape(this, ctx.dp(Look.R_SMALL).toFloat())
        paint(false)
        setOnFocusChangeListener { _, f -> paint(f) }
    }

    private fun paint(f: Boolean) {
        val r = context.dp(Look.R_SMALL).toFloat()
        background = if (f) FocusGlide.fill(this, r) else rounded(C.ROW, r)
        titleView.setTextColor(if (f) C.DARK else if (passive) C.TEXT3 else C.TEXT)
        valueView.setTextColor(if (f) C.DARK2 else tone ?: C.TEXT3)
        radio?.setTextColor(if (f) C.DARK else C.TEXT2)
        dot?.dark = f
        chevron?.setColorFilter(if (f) C.DARK2 else C.TEXT3)
    }
}

package hu.otthon.launcher.home

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import hu.otthon.launcher.R
import hu.otthon.launcher.ui.C
import hu.otthon.launcher.ui.FocusGlide
import hu.otthon.launcher.ui.Skin
import hu.otthon.launcher.ui.dp
import hu.otthon.launcher.ui.label
import hu.otthon.launcher.ui.rounded

/** The quick settings' own colours and measures. */
internal object QuickLook {
    /** The panel stands on glass that shows what is behind it: its parts let that through too. */
    var glass = false
    val PART get() = if (glass) 0x1AFFFFFF else Skin.now.part
    val LAMP get() = Skin.now.fill
    val LAMP_DEEP get() = Skin.now.fillDeep
    /** Something that is running or switched on. */
    val ACTIVE get() = Skin.now.active
    const val WIDTH = 360f
    const val PAD = 16f
    const val GAP = 6f
    const val RADIUS = 10f
}

/** A still picture of the first camera; OK opens the camera wall. */
internal class CameraTile(ctx: Context, name: String, more: String?) : FrameLayout(ctx) {
    private val radius = ctx.dp(QuickLook.RADIUS).toFloat()
    private val picture = ImageView(ctx).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
    private val waiting = ImageView(ctx).apply { setImageResource(R.drawable.ic_camera); setColorFilter(C.TEXT3) }

    init {
        isFocusable = true
        isClickable = true
        background = rounded(QuickLook.PART, radius)
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(v: View, o: Outline) = o.setRoundRect(0, 0, v.width, v.height, radius)
        }
        clipToOutline = true
        addView(waiting, LayoutParams(ctx.dp(20f), ctx.dp(20f), Gravity.TOP or Gravity.START).apply { leftMargin = ctx.dp(12f); topMargin = ctx.dp(10f) })
        addView(picture, LayoutParams(-1, -1))
        // the name stays readable on a bright picture
        addView(View(ctx).apply { background = GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP, intArrayOf(0xCC000000.toInt(), 0)) },
            LayoutParams(-1, ctx.dp(40f), Gravity.BOTTOM))
        val words = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        words.addView(ctx.label(name, 12f, C.TEXT, bold = true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }, LinearLayout.LayoutParams(0, -2, 1f))
        if (more != null) words.addView(ctx.label(more, 12f, C.TEXT).apply { maxLines = 1 })
        addView(words, LayoutParams(-1, -2, Gravity.BOTTOM).apply { setMargins(ctx.dp(10f), 0, ctx.dp(10f), ctx.dp(7f)) })
        FocusGlide.shape(this, radius)
        FocusGlide.glow(this, lights = false)
    }

    fun show(b: Bitmap) {
        picture.setImageBitmap(b)
        waiting.visibility = GONE
    }
}

/** Something that is on or off, with a switch that shows it. */
internal class SwitchTile(ctx: Context, icon: Int, name: String) : LinearLayout(ctx) {
    private val state = ctx.label("", 12f, C.TEXT3)
    private val sign = ImageView(ctx).apply { setImageResource(icon); setColorFilter(C.TEXT) }
    private val title = ctx.label(name, 12f, C.TEXT).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END; includeFontPadding = false }
    private val knob = Knob(ctx)

    init {
        orientation = VERTICAL
        isFocusable = true
        isClickable = true
        val r = ctx.dp(QuickLook.RADIUS).toFloat()
        background = rounded(QuickLook.PART, r)
        setPadding(ctx.dp(10f), ctx.dp(8f), ctx.dp(10f), ctx.dp(6f))
        val top = LinearLayout(ctx).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        top.addView(sign, LayoutParams(ctx.dp(18f), ctx.dp(18f)))
        top.addView(View(ctx), LayoutParams(0, 1, 1f))
        top.addView(knob, LayoutParams(ctx.dp(34f), ctx.dp(19f)))
        addView(top, LayoutParams(-1, -2))
        addView(View(ctx), LayoutParams(1, 0, 1f))
        addView(title)
        addView(state.apply { includeFontPadding = false }, LayoutParams(-2, -2).apply { topMargin = ctx.dp(1f) })
        FocusGlide.shape(this, r)
        setOnFocusChangeListener { _, f ->
            background = if (f) FocusGlide.fill(this, r) else rounded(QuickLook.PART, r)
            sign.setColorFilter(if (f) C.DARK else C.TEXT)
            title.setTextColor(if (f) C.DARK else C.TEXT)
            state.setTextColor(if (f) C.DARK2 else C.TEXT3)
        }
    }

    fun show(on: Boolean) {
        state.text = if (on) "On" else "Off"
        knob.on = on
        knob.invalidate()
    }

    private class Knob(ctx: Context) : View(ctx) {
        var on = false
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

        override fun onDraw(c: Canvas) {
            val h = height.toFloat()
            paint.color = if (on) QuickLook.LAMP else 0xFF4A4F5A.toInt()
            c.drawRoundRect(0f, 0f, width.toFloat(), h, h / 2, h / 2, paint)
            paint.color = C.TEXT
            c.drawCircle(if (on) width - h / 2 else h / 2, h / 2, h * 0.37f, paint)
        }
    }
}

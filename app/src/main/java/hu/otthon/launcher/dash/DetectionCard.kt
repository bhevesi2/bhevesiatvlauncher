package hu.otthon.launcher.dash

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.BitmapDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.util.concurrent.Executors
import hu.otthon.launcher.ui.C
import hu.otthon.launcher.ha.Detection
import hu.otthon.launcher.base.Lang
import hu.otthon.launcher.ui.Look
import hu.otthon.launcher.ui.dp
import hu.otthon.launcher.ui.label
import hu.otthon.launcher.ui.rounded

/** A detection in the strip: its picture, what and when. */
class DetectionCard(ctx: android.content.Context, val d: Detection) : LinearLayout(ctx) {
    val image = ImageView(ctx).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
    private val frame = FrameLayout(ctx)
    private val ring = rounded(0, ctx.dp(Look.R_TILE).toFloat(), ctx.dp(2f), C.TEXT)

    init {
        orientation = VERTICAL
        isFocusable = true
        isClickable = true
        frame.background = rounded(0xFF22262C.toInt(), ctx.dp(Look.R_TILE).toFloat())
        frame.clipToOutline = true
        frame.outlineProvider = android.view.ViewOutlineProvider.BACKGROUND
        frame.addView(image, FrameLayout.LayoutParams(-1, -1))
        if (d.seconds > 0) {
            val len = ctx.label("%d:%02d".format(d.seconds / 60, d.seconds % 60), 10f, C.TEXT, bold = true)
            len.setPadding(ctx.dp(6f), ctx.dp(2f), ctx.dp(6f), ctx.dp(2f))
            len.background = rounded(0xB0060709.toInt(), ctx.dp(Look.R_SMALL).toFloat())
            frame.addView(len, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.END).apply {
                rightMargin = ctx.dp(6f)
                bottomMargin = ctx.dp(6f)
            })
        }
        addView(frame, LayoutParams(-1, ctx.dp(112f)))
        val what = ctx.label(d.title, 12f, C.TEXT, bold = true).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }
        addView(what, LayoutParams(-1, -2).apply { topMargin = ctx.dp(7f) })
        addView(ctx.label(whenText(d.start), 11f, C.TEXT2).apply { maxLines = 1 })
        setOnFocusChangeListener { _, f -> mark(f) }
    }

    fun mark(on: Boolean) {
        frame.foreground = if (on) ring else null
        frame.animate().scaleX(if (on) 1.05f else 1f).scaleY(if (on) 1.05f else 1f).setDuration(120).start()
    }

    companion object {
        private val hm = java.time.format.DateTimeFormatter.ofPattern("HH:mm:ss")
        private val day get() = Lang.dtf("MMM d")

        /** "Today 21:05:34", "Yesterday 18:00:02", "Nov 19 10:12:40". */
        fun whenText(epochSeconds: Double): String {
            val z = java.time.ZoneId.systemDefault()
            val t = java.time.Instant.ofEpochMilli((epochSeconds * 1000).toLong()).atZone(z)
            val today = java.time.LocalDate.now(z)
            val d = t.toLocalDate()
            val dayText = when (d) {
                today -> "Today"
                today.minusDays(1) -> "Yesterday"
                else -> t.format(day)
            }
            return dayText + " " + t.format(hm)
        }
    }
}

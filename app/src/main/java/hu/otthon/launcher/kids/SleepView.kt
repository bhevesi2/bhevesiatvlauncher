package hu.otthon.launcher.kids

import android.animation.ValueAnimator
import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.os.SystemClock
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.LocalTime
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random
import hu.otthon.launcher.ui.C
import hu.otthon.launcher.ui.CachedShader
import hu.otthon.launcher.ui.dp
import hu.otthon.launcher.ui.label
import hu.otthon.launcher.ui.mixKey
import hu.otthon.launcher.ui.rounded

/** The screen when the TV time is over: a night sky with a sleepy moon, floating Zzz and a kind message. */
class SleepView(ctx: Context, onMore: () -> Unit = {}) : FrameLayout(ctx) {
    private val title: TextView
    private val sub: TextView
    /** A grown-up's way to more time: asks for the PIN. */
    val more: TextView
    private val sky = SkyView(ctx)

    init {
        isClickable = true
        addView(sky, LayoutParams(-1, -1))
        val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
        title = ctx.label("", 40f, C.TEXT).apply {
            typeface = KidsLook.headline
            gravity = Gravity.CENTER
            setShadowLayer(ctx.dp(6f).toFloat(), 0f, ctx.dp(2f).toFloat(), 0x99000000.toInt())
        }
        sub = ctx.label("", 18f, 0xFFDCE3FF.toInt()).apply {
            gravity = Gravity.CENTER
            setPadding(0, ctx.dp(10f), 0, 0)
        }
        col.addView(title)
        col.addView(sub)
        more = ctx.label("More time (grown-up)", 14f, C.DARK).apply {
            typeface = KidsLook.headline
            isFocusable = true
            isClickable = true
            gravity = Gravity.CENTER
            setPadding(ctx.dp(20f), ctx.dp(9f), ctx.dp(20f), ctx.dp(9f))
            background = rounded(0xE6FFF4D6.toInt(), ctx.dp(20f).toFloat())
            alpha = 0.8f
            setOnClickListener { onMore() }
            setOnFocusChangeListener { v, f ->
                v.alpha = if (f) 1f else 0.8f
                v.animate().scaleX(if (f) 1.08f else 1f).scaleY(if (f) 1.08f else 1f).setDuration(160).start()
            }
        }
        col.addView(more, LinearLayout.LayoutParams(-2, -2).apply { topMargin = ctx.dp(26f) })
        addView(col, LayoutParams(-1, -2, Gravity.CENTER).apply { topMargin = ctx.dp(110f) })
    }

    fun set(t: String, s: String, morning: Boolean) {
        title.text = t
        sub.text = s
        sky.morning = morning
    }

    private class SkyView(ctx: Context) : View(ctx) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val skyShader = CachedShader()
        private val haloShader = CachedShader()
        private val haloAt = android.graphics.Matrix()
        private val d = ctx.resources.displayMetrics.density
        private val stars = FloatArray(60 * 3).also { a ->
            for (i in 0 until 60) {
                a[i * 3] = Random.nextFloat()
                a[i * 3 + 1] = Random.nextFloat() * 0.7f
                a[i * 3 + 2] = Random.nextFloat() * 6.28f
            }
        }
        private val start = SystemClock.uptimeMillis()
        var morning = false

        override fun onDraw(c: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            val t = (SystemClock.uptimeMillis() - start) / 1000f
            p.shader = skyShader.get(mixKey(mixKey(0L, h), if (morning) 1 else 0)) {
                LinearGradient(0f, 0f, 0f, h,
                    if (morning) 0xF01B2550.toInt() else 0xF2070B1F.toInt(),
                    if (morning) 0xF06A5A9E.toInt() else 0xF2213063.toInt(), Shader.TileMode.CLAMP)
            }
            c.drawRect(0f, 0f, w, h, p)
            p.shader = null
            for (i in 0 until 60) {
                val tw = 0.45f + 0.55f * (0.5f + 0.5f * sin(t * 1.6f + stars[i * 3 + 2]))
                p.color = Color.WHITE
                p.alpha = (210 * tw).toInt()
                c.drawCircle(stars[i * 3] * w, stars[i * 3 + 1] * h, (1.2f + (i % 3) * 0.6f) * d, p)
            }
            // a sleepy crescent moon with a soft glow, bobbing gently
            val mx = w * 0.5f
            val my = h * 0.27f + sin(t * 0.8f) * 6f * d
            val r = 46f * d
            // the halo is made once around (0, 0) and moved where the moon is
            val halo = haloShader.get(mixKey(0L, r)) { RadialGradient(0f, 0f, r * 2.6f, 0x55FFF1B8, 0x00FFF1B8, Shader.TileMode.CLAMP) }
            haloAt.setTranslate(mx, my)
            halo.setLocalMatrix(haloAt)
            p.shader = halo
            c.drawCircle(mx, my, r * 2.6f, p)
            p.shader = null
            p.color = 0xFFFFE9A8.toInt()
            c.drawCircle(mx, my, r, p)
            p.color = if (morning) 0xFF2A3463.toInt() else 0xFF0D1430.toInt()
            c.drawCircle(mx + r * 0.42f, my - r * 0.22f, r * 0.86f, p)
            // a closed, smiling eye and a rosy cheek on the lit side
            p.style = Paint.Style.STROKE
            p.strokeWidth = 3f * d
            p.strokeCap = Paint.Cap.ROUND
            p.color = 0xFF8A6A2E.toInt()
            c.drawArc(mx - r * 0.72f, my - r * 0.2f, mx - r * 0.36f, my + r * 0.12f, 20f, 140f, false, p)
            p.style = Paint.Style.FILL
            p.color = 0x66FF9AA8
            c.drawCircle(mx - r * 0.5f, my + r * 0.32f, r * 0.12f, p)
            // Zzz floating up and fading
            p.color = Color.WHITE
            p.typeface = KidsLook.headline
            for (i in 0 until 3) {
                val k = ((t * 0.35f + i / 3f) % 1f)
                p.alpha = (255 * sin(k * Math.PI).toFloat()).toInt().coerceIn(0, 255)
                p.textSize = (16f + 10f * k) * d
                c.drawText("Z", mx + r * 0.9f + k * 60f * d + cos(k * 6f) * 6f * d, my - r * 0.4f - k * 90f * d, p)
            }
            if (isShown) postInvalidateDelayed(50)
        }
    }
}

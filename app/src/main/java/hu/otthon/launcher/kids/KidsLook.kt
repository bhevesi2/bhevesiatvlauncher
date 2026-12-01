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
import hu.otthon.launcher.ui.CachedShader
import hu.otthon.launcher.ui.mixKey

object KidsLook {
    /** The grown-ups' avatar: a calm blue-violet. */
    const val GROWN = 0xFF6F8BFF.toInt()
    const val GROWN2 = 0xFF9F7BFF.toInt()

    fun kidAvatar(ctx: Context, k: Kids) = Avatars.drawable(ctx, k.avatar, k.name, kids = true)
    fun grownAvatar(ctx: Context, k: Kids) = Avatars.drawable(ctx, k.mainAvatar, k.mainName, kids = false)

    /** Candy colours for the tiles' frames and the avatar. */
    val CANDY = intArrayOf(0xFFFF8FB8.toInt(), 0xFFFFD166.toInt(), 0xFF7DE2B5.toInt(), 0xFF74C0FC.toInt(), 0xFFC3A6FF.toInt(), 0xFFFFA37A.toInt())

    val headline: Typeface by lazy { Typeface.create("sans-serif-black", Typeface.NORMAL) }
}

/** A round avatar: the first letter on a candy gradient, or a person outline for the grown-ups' profile. */
class AvatarDrawable(
    private val letter: String?,
    private val color: Int,
    private val color2: Int = 0,
    /** [letter] is an emoji: drawn a little smaller, so it sits inside the circle. */
    private val emoji: Boolean = false
) : Drawable() {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val fillShader = CachedShader()
    private val path = Path()

    override fun draw(c: Canvas) {
        val b = bounds
        val r = minOf(b.width(), b.height()) / 2f
        val cx = b.exactCenterX()
        val cy = b.exactCenterY()
        if (letter != null) {
            val second = if (color2 != 0) color2 else KidsLook.CANDY[(KidsLook.CANDY.indexOf(color) + 2).coerceAtLeast(0) % KidsLook.CANDY.size]
            p.shader = fillShader.get(mixKey(mixKey(mixKey(mixKey(0L, cx), cy), r), second)) {
                LinearGradient(cx - r, cy - r, cx + r, cy + r, color, second, Shader.TileMode.CLAMP)
            }
            c.drawCircle(cx, cy, r, p)
            p.shader = null
            p.color = Color.WHITE
            p.textAlign = Paint.Align.CENTER
            p.typeface = KidsLook.headline
            p.textSize = if (emoji) r * 0.95f else r * 1.1f
            p.setShadowLayer(r * 0.08f, 0f, r * 0.04f, 0x40000000)
            c.drawText(letter, cx, cy + if (emoji) r * 0.33f else r * 0.38f, p)
            p.clearShadowLayer()
        } else {
            p.color = color
            c.drawCircle(cx, cy - r * 0.22f, r * 0.3f, p)
            path.reset()
            path.addArc(cx - r * 0.56f, cy + r * 0.12f, cx + r * 0.56f, cy + r * 1.2f, 180f, 180f)
            path.close()
            c.drawPath(path, p)
        }
    }

    override fun setAlpha(alpha: Int) { p.alpha = alpha }
    override fun setColorFilter(colorFilter: ColorFilter?) {}
    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}

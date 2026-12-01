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
import hu.otthon.launcher.base.Prefs

/**
 * Wrong PINs: after three in a row, a pause before the next try, doubling each time (30 s, 1 min,
 * 2 min… at most 10 min), so the four digits cannot be found by trying them all. Kept in the
 * stored values, so starting the launcher again does not end the pause. A right PIN clears it.
 */
object PinGuard {
    private const val FAILS = "pin_fails"
    private const val UNTIL = "pin_wait_until"

    fun waitSeconds(ctx: Context): Int {
        val until = Prefs.of(ctx).getLong(UNTIL, 0L)
        val left = until - System.currentTimeMillis()
        return if (left > 0) ((left + 999) / 1000).toInt() else 0
    }

    fun wrong(ctx: Context) {
        val p = Prefs.of(ctx)
        val fails = p.getInt(FAILS, 0) + 1
        val e = p.edit().putInt(FAILS, fails)
        if (fails >= 3) e.putLong(UNTIL, System.currentTimeMillis() + pause(fails) * 1000L)
        e.apply()
    }

    fun right(ctx: Context) {
        Prefs.of(ctx).edit().remove(FAILS).remove(UNTIL).apply()
    }

    /** Seconds to wait after the [fails]th wrong PIN in a row (from the third). */
    fun pause(fails: Int): Int = if (fails < 3) 0 else minOf(600, 30 shl minOf(5, fails - 3))
}

package hu.otthon.launcher.tv

import android.accessibilityservice.AccessibilityService
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import hu.otthon.launcher.base.Config
import hu.otthon.launcher.base.Prefs

/**
 * The sleep timer: puts the TV to sleep after 15 minutes … 2 hours, through Home Assistant's
 * ADB (an app cannot press the remote's power button). The time is kept, so the button service's
 * tick can still do it if the launcher was restarted meanwhile.
 */
object SleepTimer {
    private val STEPS = listOf(0, 15, 30, 60, 90, 120)
    private const val KEY = "sleep_at"
    private val main = Handler(Looper.getMainLooper())
    private var app: Context? = null
    private val fire = Runnable { app?.let { check(it) } }

    private fun at(ctx: Context) = Prefs.of(ctx).getLong(KEY, 0L)

    fun describe(ctx: Context): String {
        val t = at(ctx)
        val left = ((t - System.currentTimeMillis()) / 60_000L).toInt()
        return if (t == 0L || left < 0) "Off" else "${left + 1} min left"
    }

    /** One press: the next step (off → 15 → 30 → 60 → 90 → 120 → off). Returns the new value. */
    fun next(ctx: Context): String {
        val t = at(ctx)
        val left = if (t == 0L) 0 else ((t - System.currentTimeMillis()) / 60_000L).toInt() + 1
        val step = STEPS.firstOrNull { it > left } ?: 0
        set(ctx, step)
        return if (step == 0) "Off" else "$step min"
    }

    fun set(ctx: Context, minutes: Int) {
        app = ctx.applicationContext
        main.removeCallbacks(fire)
        if (minutes <= 0) {
            Prefs.of(ctx).edit().remove(KEY).apply()
            return
        }
        Prefs.of(ctx).edit().putLong(KEY, System.currentTimeMillis() + minutes * 60_000L).apply()
        main.postDelayed(fire, minutes * 60_000L + 500L)
    }

    /** Sleeps the TV when the time has come; called by the timer and by the button service's tick. */
    fun check(ctx: Context) {
        val t = at(ctx)
        if (t == 0L || System.currentTimeMillis() < t) return
        Prefs.of(ctx).edit().remove(KEY).apply()
        Adb.run(ctx.applicationContext, Config.load(ctx), "input keyevent KEYCODE_SLEEP") { }
    }
}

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
import hu.otthon.launcher.base.Config
import hu.otthon.launcher.base.Prefs
import hu.otthon.launcher.base.Schema

/**
 * The kids profile: only the apps a grown-up chose, big friendly tiles, and leaving it needs the
 * PIN. Daily time, bedtime and wake-up come from Home Assistant ("Kids TV" helpers) when they are
 * there, so they are shared by every TV and can be changed from the phone; otherwise from the
 * settings of this TV.
 */
data class Kids(
    val on: Boolean,
    val name: String,
    /** Packages the kids profile may open. */
    val apps: List<String>,
    /** Empty: leaving the kids profile needs no PIN. */
    val pin: String,
    /** What the TV shows when it wakes up or starts: "ask" (who's watching?), "kids" or "last". */
    val onWake: String,
    /** The grown-ups' profile, as named on the profile picker. */
    val mainName: String,
    /** Minutes a day; 0 = no limit. Used when Home Assistant has no "Kids TV" helpers. */
    val limit: Int,
    /** "19:30" or null. */
    val bedtime: String?,
    /** "07:00" or null. */
    val wake: String?,
    /** The kids' picture ([Avatars]): "" is the first letter. */
    val avatar: String = "",
    /** The grown-ups' picture. */
    val mainAvatar: String = ""
) {
    companion object {
        /** A good start for the list of allowed apps: whichever of these is installed. */
        val SUGGESTED = listOf(
            "com.google.android.youtube.tvkids",
            "com.disney.disneyplus",
            "com.netflix.ninja"
        )

        fun from(o: JSONObject?): Kids {
            val j = o ?: JSONObject()
            val S = Schema.Kids
            val arr = j.optJSONArray(S.APPS)
            val apps = if (arr == null) SUGGESTED else (0 until arr.length()).mapNotNull { arr.optString(it, "").ifBlank { null } }
            return Kids(
                on = S.on.get(j),
                name = S.name.get(j),
                apps = apps,
                pin = S.pin.get(j),
                // before "on_wake" there was only "start_kids"
                onWake = if (j.optString(S.onWake.key) == S.onWake.get(j)) S.onWake.get(j) else if (S.startKids.get(j)) "kids" else "ask",
                mainName = S.mainName.get(j),
                limit = S.limit.get(j),
                bedtime = S.bedtime.get(j),
                wake = S.wake.get(j),
                avatar = S.avatar.get(j).takeIf { Avatars.isValid(it) } ?: "",
                mainAvatar = S.mainAvatar.get(j).takeIf { Avatars.isValid(it) } ?: ""
            )
        }
    }
}

/** Which profile this TV is in. Kept in the preferences, so it survives a restart. */
object Profile {
    private const val KEY = "kids_active"

    fun kids(ctx: Context, cfg: Config): Boolean = cfg.kids.on && Prefs.of(ctx).getBoolean(KEY, false)

    fun set(ctx: Context, kids: Boolean) {
        Prefs.of(ctx).edit().putBoolean(KEY, kids).apply()
        listeners.toList().forEach { it() }
    }

    /** Things that redraw when the profile changes (the home screen). */
    val listeners = ArrayList<() -> Unit>()

    /** True while the profile picker should come up on the home screen. */
    fun askPending(ctx: Context, cfg: Config): Boolean = cfg.kids.on && Prefs.of(ctx).getBoolean("kids_ask", false)

    fun clearAsk(ctx: Context) = Prefs.of(ctx).edit().putBoolean("kids_ask", false).apply()

    /**
     * The TV went to sleep (or has just started): get ready for whoever comes next, by asking who
     * is watching or by going to the kids profile. True when the home screen should come to the front.
     */
    fun onSleep(ctx: Context, cfg: Config): Boolean {
        val k = cfg.kids
        if (!k.on) return false
        return when (k.onWake) {
            "ask" -> {
                Prefs.of(ctx).edit().putBoolean("kids_ask", true).apply()
                true
            }
            "kids" -> {
                set(ctx, true)
                true
            }
            else -> false
        }
    }

    /** After the TV has started: the same as after it went to sleep. */
    fun checkBoot(ctx: Context, cfg: Config) {
        val boot = System.currentTimeMillis() - SystemClock.elapsedRealtime()
        val p = Prefs.of(ctx)
        val last = p.getLong("boot_at", 0L)
        if (Math.abs(boot - last) > 120_000L) {
            p.edit().putLong("boot_at", boot).apply()
            if (last != 0L) onSleep(ctx, cfg)
        }
    }
}

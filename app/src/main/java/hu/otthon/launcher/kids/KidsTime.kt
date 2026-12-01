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
import hu.otthon.launcher.base.Secrets

/**
 * Time in the kids profile: how much is used today, how much is allowed, bedtime and wake-up.
 * Every minute spent in an allowed app is counted here and in Home Assistant.
 */
object KidsTime {
    const val ALLOWED = "input_boolean.kids_tv_allowed"
    const val LIMIT = "input_number.kids_tv_daily_limit"
    const val USED = "input_number.kids_tv_minutes_today"
    const val EXTRA = "input_number.kids_tv_extra_minutes"
    const val BEDTIME = "input_datetime.kids_tv_bedtime"
    const val WAKE = "input_datetime.kids_tv_wake_up"
    const val PIN = "input_text.kids_tv_pin"

    enum class Reason { PAUSED, EARLY, BEDTIME, USED_UP }

    /** [left]: minutes left today, or null without a daily limit. */
    data class Status(val blocked: Reason?, val left: Int?, val bedtime: String?, val wake: String?, val bonusUntil: Long? = null)

    // ---------- extra time, given by a grown-up with the PIN on the sleep screen ----------

    /**
     * Kept in a file of its own, not in the stored values: the button service's process checks
     * the apps too, and must see the extra time at once.
     */
    private fun bonusFile(ctx: Context) = java.io.File(ctx.filesDir, "kids_bonus")

    /** Until when the extra time lasts (ms), or 0. */
    fun bonusUntil(ctx: Context): Long = try { bonusFile(ctx).readText().trim().toLong() } catch (e: Exception) { 0L }

    /**
     * [minutes] more on this TV, from now or from the end of extra time already given: the time
     * limit, bedtime, the wake-up time and a pause from Home Assistant all wait until then.
     */
    fun grant(ctx: Context, minutes: Int) {
        val now = System.currentTimeMillis()
        val from = maxOf(now, bonusUntil(ctx))
        try { bonusFile(ctx).writeText((from + minutes * 60_000L).toString()) } catch (e: Exception) { }
    }

    fun endBonus(ctx: Context) {
        bonusFile(ctx).delete()
    }

    // what Home Assistant said last; null where it has no such helper
    @Volatile private var haAllowed: Boolean? = null
    @Volatile private var haLimit: Int? = null
    @Volatile private var haUsed: Int? = null
    @Volatile private var haExtra: Int? = null
    @Volatile private var haBedtime: String? = null
    @Volatile private var haWake: String? = null
    @Volatile private var haAt = 0L
    @Volatile var haReady = false
        private set
    /** True when Home Assistant has the PIN helper: the PIN is then set and kept there. */
    @Volatile var haPinHelper = false
        private set

    private fun today() = LocalDate.now().toString()

    private fun localUsed(ctx: Context): Int {
        val p = Prefs.of(ctx)
        return if (p.getString("kids_day", "") == today()) p.getInt("kids_used", 0) else 0
    }

    /** Reads the "Kids TV" helpers from Home Assistant, at most once a minute (or now with [force]). Blocking. */
    fun refresh(cfg: Config, force: Boolean = false) {
        if (!cfg.haEnabled) {
            haReady = false
            return
        }
        val now = System.currentTimeMillis()
        if (!force && now - haAt < 55_000L) return
        haAt = now
        val ha = cfg.client() ?: return
        fun st(e: String): String? = try {
            ha.state(e).optString("state", "").takeIf { it.isNotBlank() && it != "unavailable" && it != "unknown" }
        } catch (x: Exception) {
            null
        }
        haAllowed = st(ALLOWED)?.let { it == "on" }
        haLimit = st(LIMIT)?.toDoubleOrNull()?.toInt()
        haUsed = st(USED)?.toDoubleOrNull()?.toInt()
        haExtra = st(EXTRA)?.toDoubleOrNull()?.toInt()
        haBedtime = st(BEDTIME)?.take(5)
        haWake = st(WAKE)?.take(5)
        haReady = haLimit != null || haUsed != null || haAllowed != null
        // the PIN: kept here too, so it also works while Home Assistant cannot be reached
        val pin = try { ha.state(PIN).optString("state", null) } catch (x: Exception) { null }
        haPinHelper = pin != null
        if (pin != null) {
            appCtx?.let { c ->
                // written only when it changed: the kept secrets are not rewritten on every refresh
                val v = if (pin.matches(PIN_FORMAT)) pin else ""
                if (Secrets.get(c, "kids_ha_pin") != v) Secrets.put(c, "kids_ha_pin", v)
            }
        }
    }

    private val PIN_FORMAT = Regex("^[0-9]{4}$")
    @Volatile var appCtx: Context? = null

    /** The PIN that opens the grown-ups' profile: Home Assistant's when it has one, otherwise this TV's. */
    fun pin(ctx: Context, cfg: Config): String {
        appCtx = ctx.applicationContext
        moveIntoSecrets(ctx, cfg)
        val ha = Secrets.get(ctx, "kids_ha_pin")
        return if (ha.matches(PIN_FORMAT)) ha else Secrets.get(ctx, "kids_pin")
    }

    /**
     * The PIN is a secret like the token: kept sealed in the app's own storage, not in config.json
     * (on the shared storage) nor in the stored values. Where an older launcher left it, it is moved.
     */
    private fun moveIntoSecrets(ctx: Context, cfg: Config) {
        if (cfg.kids.pin.isNotEmpty()) {
            Secrets.put(ctx, "kids_pin", cfg.kids.pin)
            KidsStore.edit(ctx) { it.remove("pin") }
        }
        val p = Prefs.of(ctx)
        val old = p.getString("kids_ha_pin", null)
        if (old != null) {
            if (old.isNotEmpty()) Secrets.put(ctx, "kids_ha_pin", old)
            p.edit().remove("kids_ha_pin").apply()
        }
    }

    /** Saves a new PIN: in Home Assistant when it keeps the PIN, on this TV otherwise. Blocking. */
    fun savePin(ctx: Context, cfg: Config, pin: String): Boolean {
        appCtx = ctx.applicationContext
        if (haPinHelper && cfg.haEnabled) {
            return try {
                cfg.client()!!.call("input_text", "set_value", JSONObject().put("entity_id", PIN).put("value", pin))
                Secrets.put(ctx, "kids_ha_pin", pin)
                true
            } catch (e: Exception) {
                false
            }
        }
        Secrets.put(ctx, "kids_pin", pin)
        KidsStore.edit(ctx) { it.remove("pin") }
        return true
    }

    fun status(ctx: Context, cfg: Config): Status {
        appCtx = ctx.applicationContext
        val k = cfg.kids
        val limit = haLimit ?: k.limit
        val used = maxOf(haUsed ?: 0, if (haUsed == null) localUsed(ctx) else 0)
        val extra = haExtra ?: 0
        val bed = if (haReady) haBedtime else k.bedtime
        val wake = if (haReady) haWake else k.wake
        val left = if (limit > 0) maxOf(0, limit + extra - used) else null
        val now = LocalTime.now()
        fun t(s: String?) = try { s?.let { LocalTime.parse(it.padStart(5, '0')) } } catch (e: Exception) { null }
        val bt = t(bed)
        val wt = t(wake)
        val reason = when {
            haAllowed == false -> Reason.PAUSED
            wt != null && bt != null && wt < bt && now < wt -> Reason.EARLY
            wt != null && bt == null && now < wt -> Reason.EARLY
            bt != null && !now.isBefore(bt) && (wt == null || wt < bt) -> Reason.BEDTIME
            left != null && left <= 0 -> Reason.USED_UP
            else -> null
        }
        val until = bonusUntil(ctx)
        if (until > System.currentTimeMillis()) return Status(null, left, bed, wake, until)
        return Status(reason, left, bed, wake)
    }

    /** One more minute watched: counted here, and added to Home Assistant's counter. Blocking. */
    fun countMinute(ctx: Context, cfg: Config) {
        val p = Prefs.of(ctx)
        val day = today()
        val used = if (p.getString("kids_day", "") == day) p.getInt("kids_used", 0) else 0
        p.edit().putString("kids_day", day).putInt("kids_used", used + 1).apply()
        if (cfg.haEnabled && haUsed != null) {
            haUsed = (haUsed ?: 0) + 1
            try {
                cfg.client()!!.call("input_number", "increment", USED)
            } catch (e: Exception) { }
        }
    }

    fun describe(s: Status, name: String): Pair<String, String> = when (s.blocked) {
        Reason.BEDTIME -> "Good night, $name!" to "The TV is going to sleep now. See you tomorrow!"
        Reason.EARLY -> "Good morning, $name!" to "The TV is still asleep. It wakes up at ${s.wake}."
        Reason.USED_UP -> "That's all for today!" to "See you tomorrow, $name! A grown-up can add more time."
        Reason.PAUSED -> "Time for a break!" to "A grown-up has paused the TV for now."
        null -> "" to ""
    }
}

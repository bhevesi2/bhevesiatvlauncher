package hu.otthon.launcher.tv

import android.content.Context
import android.os.Build
import android.os.PowerManager
import org.json.JSONObject
import hu.otthon.launcher.base.Config
import hu.otthon.launcher.base.CrashLog
import hu.otthon.launcher.ha.HaApi
import hu.otthon.launcher.ha.Inbox
import hu.otthon.launcher.base.LowRam
import hu.otthon.launcher.base.Prefs
import hu.otthon.launcher.ui.label

/**
 * What this TV is doing, told to Home Assistant as a sensor of its own
 * (sensor.<the TV's name>_launcher): off, screensaver, home (the launcher in front), menu (the
 * TV's settings, the app store, the search), or watching (any other app, or the launcher's own
 * film player: then the "player" attribute says playing, paused or loading). The launcher knows this
 * first hand, so Home Assistant no longer has to guess from the app ADB reports (a screensaver
 * counted as a film). The attributes tell the app in front, the launcher's version and the TV's
 * health: crashes in the last day, the last crash, low memory.
 *
 * Sent by the pop-up service (the main process may use the network in the background): when the
 * state changes, and every five minutes, since Home Assistant forgets such a state on restart.
 */
object TvState {
    /** The app in front, as the button service last saw it. */
    @Volatile var front: String? = null

    /** The screensaver is on: Android tells it (a screensaver's window is not always seen as an app). */
    @Volatile var dreaming = false

    /**
     * The library's player (in the launcher's own app, so the app in front says "home"): playing,
     * paused or loading while a film is open, else null.
     */
    @Volatile var player: String? = null

    private var sent: String? = null
    private var sentPlayer: String? = null
    private var sentAt = 0L

    private val MENU = setOf(
        "com.android.tv.settings", "com.google.android.tv.settings", "com.android.vending",
        "com.google.android.katniss", "com.google.android.apps.tv.launcherx", "com.google.android.tvlauncher",
        "com.spocky.projengmenu", "com.sony.dtv.sonyselect", "com.sony.dtv.helpandsupport", "com.android.settings"
    )

    /** The system's own windows come and go over apps (volume bar, toasts, the TV's overlays): they do not count. */
    fun counts(pkg: String, cls: String?, own: String): Boolean {
        if (pkg == "android" || pkg.contains("systemui") || pkg.startsWith("com.tcl.") || pkg.startsWith("com.mediatek.")) return false
        // the launcher's own overlays (quick settings, pop-ups) are not its screens
        if (pkg == own) return cls != null && cls.startsWith("$own.") && cls.endsWith("Activity")
        return true
    }

    fun frontApp(ctx: Context): String? = (front ?: Prefs.of(ctx).getString("front_app", null))?.takeIf { it != ctx.packageName }

    fun isDream(pkg: String) = pkg.contains("dream", ignoreCase = true) || pkg == "com.google.android.backdrop" || pkg.contains("screensaver", ignoreCase = true)

    fun state(ctx: Context): String {
        val on = (ctx.getSystemService(Context.POWER_SERVICE) as PowerManager).isInteractive
        if (!on) return "off"
        if (dreaming) return "screensaver"
        // the library's player open: watching, also where the button service does not run (it tells the app in front)
        if (player != null && !playerAlive(ctx)) player = null
        val p = front ?: Prefs.of(ctx).getString("front_app", null) ?: return if (player != null) "watching" else "home"
        return when {
            isDream(p) -> "screensaver"
            p == ctx.packageName && player != null -> "watching"
            p == ctx.packageName -> "home"
            p in MENU -> "menu"
            else -> "watching"
        }
    }

    /** The player's process is still there (a player that broke cannot say it has left). */
    private fun playerAlive(ctx: Context): Boolean = try {
        val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager
        am.runningAppProcesses?.any { it.processName == ctx.packageName + ":player" } ?: true
    } catch (e: Exception) { true }

    /** The sensor's entity id: set in the settings ("state_entity"), or from the TV's name. */
    fun entity(ctx: Context, cfg: Config): String {
        cfg.stateEntity?.let { return it }
        val name = deviceName(ctx)
        val slug = java.text.Normalizer.normalize(name, java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}"), "")
            .lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_').ifBlank { "tv" }
        return "sensor.${slug}_launcher"
    }

    fun deviceName(ctx: Context): String = try {
        android.provider.Settings.Global.getString(ctx.contentResolver, "device_name")
    } catch (e: Exception) { null }?.trim()?.takeIf { it.isNotBlank() } ?: Build.MODEL

    /** Sends the state when it changed, or when five minutes passed. Background thread only. */
    /** Lines the other parts add to the TV's state (the library's work, the player's log…), by name. */
    private val extras = java.util.concurrent.ConcurrentHashMap<String, (Context) -> Any>()

    /** A part's own line in the TV's state in Home Assistant, worked out at each report. */
    fun extra(name: String, value: (Context) -> Any) { extras[name] = value }

    fun report(ctx: Context, cfg: Config, client: HaApi, force: Boolean = false) {
        if (!cfg.reportState) return
        val st = state(ctx)
        val now = System.currentTimeMillis()
        val pl = if (st == "watching") player else null
        if (!force && st == sent && pl == sentPlayer && now - sentAt < 5 * 60_000L) return
        val app = front ?: Prefs.of(ctx).getString("front_app", null)
        val label = app?.let { p ->
            try { ctx.packageManager.getApplicationLabel(ctx.packageManager.getApplicationInfo(p, 0)).toString() } catch (e: Exception) { p }
        }
        val (crashes, lastCrash) = CrashLog.recent(ctx)
        val a = JSONObject()
            .put("friendly_name", "${deviceName(ctx)} launcher")
            .put("icon", when (st) { "off" -> "mdi:television-off"; "screensaver" -> "mdi:image-filter-hdr"; "watching" -> "mdi:television-play"; else -> "mdi:television" })
            .put("app", app ?: "")
            .put("app_name", label ?: "")
            // the launcher's own player: playing / paused / loading ("" when not in it)
            .put("player", pl ?: "")
            .put("version", try { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName } catch (e: Exception) { "?" })
            .put("model", "${Build.MANUFACTURER} ${Build.MODEL}")
            .put("android", Build.VERSION.RELEASE)
            .put("low_memory", LowRam.on)
            .put("tier", LowRam.name())
            .put("tier_reason", LowRam.reason)
            .put("crashes_24h", crashes)
            .put("last_crash", lastCrash ?: "")
            .put("notifications", Inbox.list(ctx).size)
            .put("updated", java.time.OffsetDateTime.now().withNano(0).toString())
        for ((k, f) in extras) try { a.put(k, f(ctx)) } catch (e: Exception) { }
        try {
            client.setState(entity(ctx, cfg), st, a)
            sent = st
            sentPlayer = pl
            sentAt = now
        } catch (e: Exception) {
            android.util.Log.w("OtthonState", "couldn't tell Home Assistant: ${e.message}")
        }
    }
}

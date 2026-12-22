package hu.otthon.launcher.kids

import android.content.Context
import android.content.Intent
import android.os.SystemClock
import hu.otthon.launcher.apps.Apps
import hu.otthon.launcher.base.Config
import hu.otthon.launcher.HomeActivity
import hu.otthon.launcher.tv.TvState
import hu.otthon.launcher.ui.label

/**
 * Keeps the kids profile to its apps: called by [KeyService] whenever a new window comes up.
 * Anything that can be opened as an app, plus the settings and the stock home screens, is checked;
 * system overlays (volume, keyboard, the screensaver) are left alone.
 */
object KidsGuard {
    private val ALWAYS_BLOCKED = setOf(
        "com.android.tv.settings", "com.android.settings", "com.sony.dtv.settings",
        Apps.STOCK_ATV, Apps.STOCK_GTV, "com.android.vending", "com.google.android.katniss",
        "com.google.android.apps.tv.launcherx", "com.google.android.tvrecommendations"
    )
    private val NEVER_BLOCKED = setOf(
        "android", "com.android.systemui", "com.google.android.inputmethod.latin", "com.google.android.leanback.ime",
        // screensavers and ambient mode
        "com.google.android.backdrop", "com.google.android.apps.tv.dreamx", "com.android.dreams.basic", "com.android.dreams.phototable"
    )

    /** Last app seen in front (not counting system overlays). */
    @Volatile var front: String? = null
    /** The launcher's own screen in front is one where films or photos are watched: its time counts like an app's. */
    @Volatile var inLibrary = false
    private var lastBounce = 0L

    private val LIBRARY = setOf("MediaActivity", "PlayerActivity", "VlcPlayerActivity", "PhotosActivity", "PhotoViewerActivity")

    /** A new screen in front, [cls] of the app [pkg]. The launcher's dialogs and overlays leave the screen under them as it was. */
    fun screen(pkg: String, cls: String?, own: String) {
        if (pkg != own) inLibrary = false
        else if (TvState.counts(pkg, cls, own)) inLibrary = cls?.removePrefix("$own.") in LIBRARY
    }

    /** Is what is in front now something the daily time counts: an app of the kids, or the launcher's films and photos? */
    fun watching(own: String, cfg: Config): Boolean {
        val pkg = front ?: return false
        return if (pkg == own) inLibrary else pkg in cfg.kids.apps
    }

    private fun isApp(ctx: Context, pkg: String): Boolean {
        val pm = ctx.packageManager
        return pm.getLeanbackLaunchIntentForPackage(pkg) != null || pm.getLaunchIntentForPackage(pkg) != null
    }

    /** True when [pkg] counts as an app on the screen (and not an overlay). */
    fun relevant(ctx: Context, pkg: String): Boolean =
        pkg == ctx.packageName || pkg in ALWAYS_BLOCKED || (pkg !in NEVER_BLOCKED && isApp(ctx, pkg))

    fun allowed(ctx: Context, cfg: Config, pkg: String, status: KidsTime.Status): Boolean {
        // the launcher's own screens always, its films and photos only while there is time
        if (pkg == ctx.packageName) return !inLibrary || status.blocked == null
        if (pkg in ALWAYS_BLOCKED) return false
        return pkg in cfg.kids.apps && status.blocked == null
    }

    /** Back to the kids home screen, saying why. */
    fun bounce(ctx: Context, pkg: String, reason: KidsTime.Reason?) {
        val now = SystemClock.uptimeMillis()
        if (now - lastBounce < 1200L) return
        lastBounce = now
        val label = try { ctx.packageManager.getApplicationLabel(ctx.packageManager.getApplicationInfo(pkg, 0)).toString() } catch (e: Exception) { "" }
        val i = Intent(ctx, HomeActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra("kids_blocked", label)
            .putExtra("kids_reason", reason?.name ?: "")
        try { ctx.startActivity(i) } catch (e: Exception) { }
    }
}

// ---------- looks ----------

package hu.otthon.launcher.base

import android.content.Context

/**
 * Safe mode: after the launcher crashed twice in a short time ([hu.otthon.launcher.core.Recovery]),
 * or when Home Assistant asks for it over ADB, the home screen starts with the basics only
 * ([hu.otthon.launcher.SafeActivity]). It stays until someone tries the normal home screen again,
 * or a new version is installed (which may well have fixed the error).
 */
object SafeMode {
    private const val KEY = "safe_mode"
    private const val VERSION = "safe_mode_version"

    private fun version(ctx: Context): String = try {
        ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: ""
    } catch (e: Exception) { "" }

    fun on(ctx: Context): Boolean {
        val p = Prefs.of(ctx)
        if (p.getString(KEY, null) == null) return false
        if (p.getString(VERSION, "") != version(ctx)) {
            // a new version since: it gets a fair try
            leave(ctx)
            return false
        }
        return true
    }

    /** Why it is on: the first line of the error, or who asked for it. */
    fun reason(ctx: Context): String = Prefs.of(ctx).getString(KEY, null).orEmpty()

    fun enter(ctx: Context, reason: String) {
        Prefs.of(ctx).edit().putString(KEY, reason.lineSequence().firstOrNull()?.take(200) ?: "").putString(VERSION, version(ctx)).commit()
    }

    /** Back to the normal home screen; the crashes counted so far are forgotten, so it gets a fair try. */
    fun leave(ctx: Context) {
        Prefs.of(ctx).edit().remove(KEY).remove(VERSION).remove("restarts").commit()
    }
}

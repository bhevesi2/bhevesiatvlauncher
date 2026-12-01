package hu.otthon.launcher.base

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent

/**
 * The TV's own home screen (Google TV's, or the maker's), as the last way out when the launcher
 * cannot start. It is only opened, never made the default: the next Home press asks this
 * launcher again, which by then may work (or be in safe mode).
 */
object StockHome {
    /** Known home screens, the likeliest first; any other home screen but ours comes after. */
    private val KNOWN = listOf(
        "com.google.android.apps.tv.launcherx",
        "com.google.android.tvlauncher",
        "com.google.android.leanbacklauncher",
        "com.android.tv.launcher"
    )

    fun intent(ctx: Context): Intent? = try {
        val pm = ctx.packageManager
        val homes = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)
            .map { it.activityInfo }
            .filter { it.packageName != ctx.packageName && it.exported }
        val pick = homes.minByOrNull { a -> KNOWN.indexOf(a.packageName).let { if (it < 0) KNOWN.size else it } }
        pick?.let {
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                .setComponent(ComponentName(it.packageName, it.name))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    } catch (e: Exception) { null }

    /** Opens it now; false when there is none. */
    fun open(ctx: Context): Boolean {
        val i = intent(ctx) ?: return false
        return try { ctx.startActivity(i); true } catch (e: Exception) { false }
    }

    /** Opens it a moment from now: from a process that is about to end. */
    fun openLater(ctx: Context): Boolean {
        val i = intent(ctx) ?: return false
        return try {
            val pi = PendingIntent.getActivity(ctx, 9, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            (ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager).set(AlarmManager.RTC, System.currentTimeMillis() + 800, pi)
            true
        } catch (e: Exception) { false }
    }
}

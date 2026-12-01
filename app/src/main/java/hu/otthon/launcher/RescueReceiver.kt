package hu.otthon.launcher

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import hu.otthon.launcher.base.CrashLog
import hu.otthon.launcher.base.SafeMode
import hu.otthon.launcher.base.StockHome

/**
 * The way out from Home Assistant (or a PC) over ADB, when the launcher misbehaves on a TV:
 *   am broadcast -n hu.otthon.launcher/.RescueReceiver -a hu.otthon.launcher.SAFE_MODE    safe mode
 *   am broadcast -n hu.otthon.launcher/.RescueReceiver -a hu.otthon.launcher.NORMAL_MODE  the normal home screen
 *   am broadcast -n hu.otthon.launcher/.RescueReceiver -a hu.otthon.launcher.STOCK_HOME   the TV's own home screen, once
 * Only the shell may send these (the manifest asks for DUMP, which only ADB has).
 */
class RescueReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        when (intent.action) {
            SAFE -> {
                SafeMode.enter(ctx, "asked for over ADB")
                CrashLog.restartNow(ctx)
            }
            NORMAL -> {
                SafeMode.leave(ctx)
                CrashLog.restartNow(ctx)
            }
            STOCK -> StockHome.open(ctx)
        }
    }

    companion object {
        const val SAFE = "hu.otthon.launcher.SAFE_MODE"
        const val NORMAL = "hu.otthon.launcher.NORMAL_MODE"
        const val STOCK = "hu.otthon.launcher.STOCK_HOME"
    }
}

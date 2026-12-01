package hu.otthon.launcher

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import hu.otthon.launcher.base.Carry
import hu.otthon.launcher.base.CrashLog

/** The EXPORT broadcast (from ADB only: it needs the DUMP permission the shell has). */
class CarryReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val f = try { Carry.export(ctx) } catch (e: Exception) { CrashLog.note(e); null }
        resultData = f?.absolutePath ?: "failed"
    }
}

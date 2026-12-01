package hu.otthon.launcher

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.time.OffsetDateTime
import hu.otthon.launcher.base.Precompile
import hu.otthon.launcher.tv.ServiceKeeper
import hu.otthon.launcher.base.Updates

/**
 * Lets Home Assistant or a PC start an update over ADB, on every TV at once:
 *
 *     am broadcast -n hu.otthon.launcher/.UpdateReceiver -a hu.otthon.launcher.UPDATE
 *
 * Only the TV's own shell can send it: the receiver asks for the DUMP permission, which ADB's
 * shell has and apps cannot get. Add `--ez force true` to install the latest build even when it
 * is not newer.
 */
class UpdateReceiver : BroadcastReceiver() {
    companion object {
        const val ACTION = "hu.otthon.launcher.UPDATE"
    }

    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action != ACTION) return
        val force = intent.getBooleanExtra("force", false)
        val app = ctx.applicationContext
        // The download and the retries take longer than a broadcast may last, so the work goes on
        // in its own thread; the launcher's process stays alive (it is the home screen).
        Thread {
            try {
                android.util.Log.i("OtthonUpdate", Updates.updateNow(app, force))
            } catch (e: Exception) {
                android.util.Log.w("OtthonUpdate", "update failed", e)
            }
        }.start()
    }
}

/**
 * The launcher was just replaced by a newer one. When the launcher installed itself over its own
 * ADB, the steps after the install did not run (the connection ended with the old launcher):
 * Android leaves the button service unbound after an update, so it is switched off and on again,
 * and the home screen comes back.
 */
class ReplacedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: android.content.Intent?) {
        val app = context.applicationContext
        // an install over Home Assistant does this itself: only when the service is still unbound
        // a little later (two rebinds at once leave it in a state that delays every button)
        val pending = goAsync()
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
            try {
                val list = android.provider.Settings.Secure.getString(app.contentResolver, "enabled_accessibility_services").orEmpty()
                if (list.contains("KeyService") && !KeyService.isOn(app)) ServiceKeeper.rebind(app)
            } finally {
                pending.finish()
            }
        }, 8000L)
        try {
            app.startActivity(android.content.Intent(app, HomeActivity::class.java).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Exception) {
            android.util.Log.w("OtthonUpdate", "home screen not reopened after the update: $e")
        }
        Precompile.afterUpdate(app)
    }
}

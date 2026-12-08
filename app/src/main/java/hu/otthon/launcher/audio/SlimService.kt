package hu.otthon.launcher.audio

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.IBinder
import hu.otthon.launcher.R
import hu.otthon.launcher.base.CrashLog

/**
 * Keeps the built-in player running, in a process of its own (":audio"): music goes on while
 * the launcher's screens come and go, and a fault in the player never takes the home screen
 * with it. A foreground service, so Android lets it play with the screen off.
 */
class SlimService : Service() {
    private var player: SlimPlayer? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        CrashLog.install(this)
        foreground()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        foreground()
        if (!BuiltIn.on(this)) {
            stopSelf()
            return START_NOT_STICKY
        }
        val restart = intent?.getBooleanExtra(RESTART, false) == true
        if (player == null || restart) {
            player?.stop()
            val server = BuiltIn.server(this)
            if (server == null) {
                BuiltIn.status(this, org.json.JSONObject().put("state", "connecting").put("error", "No Music Assistant address: set up Home Assistant or enter it here"))
                player = null
                return START_STICKY
            }
            player = SlimPlayer(applicationContext, BuiltIn.name(this), server, BuiltIn.mac(this), BuiltIn.bitPerfect(this)).also { it.start() }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        player?.stop()
        player = null
        super.onDestroy()
    }

    private fun foreground() {
        val n = notification()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(ID, n, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        } else {
            startForeground(ID, n)
        }
    }

    private fun notification(): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) {
            nm?.createNotificationChannel(NotificationChannel(CHANNEL, "Built-in music player", NotificationManager.IMPORTANCE_MIN))
        }
        val b = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CHANNEL) else @Suppress("DEPRECATION") Notification.Builder(this)
        return b.setSmallIcon(R.drawable.ic_speaker)
            .setContentTitle("Built-in music player")
            .setContentText("Ready for Music Assistant")
            .setOngoing(true)
            .build()
    }

    companion object {
        const val RESTART = "restart"
        private const val ID = 7
        private const val CHANNEL = "builtin_music"
    }
}

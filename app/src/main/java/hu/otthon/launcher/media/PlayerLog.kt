package hu.otthon.launcher.media

import android.content.Context

/**
 * The player's own log of network trouble, in the launcher's folder on the TV's storage
 * (/sdcard/Android/data/hu.otthon.launcher/files/player.log, readable over ADB): the system log
 * of a TV turns over in minutes.
 */
object PlayerLog {
    private val fmt = java.text.SimpleDateFormat("MM-dd HH:mm:ss.SSS", java.util.Locale.US)

    /** The last [n] lines, for the TV's state in Home Assistant (a TV far away has no ADB). */
    fun tail(ctx: Context, n: Int): String {
        return try {
            val f = java.io.File(ctx.getExternalFilesDir(null) ?: return "", "player.log")
            if (!f.exists()) "" else f.readLines().takeLast(n).joinToString("\n")
        } catch (e: Exception) { "" }
    }

    fun w(ctx: Context, msg: String) {
        android.util.Log.w("OtthonPlayer", msg)
        try {
            val dir = ctx.getExternalFilesDir(null) ?: return
            val f = java.io.File(dir, "player.log")
            if (f.length() > 256 * 1024) f.renameTo(java.io.File(dir, "player.old.log"))
            synchronized(this) { f.appendText(fmt.format(java.util.Date()) + " " + msg + "\n") }
        } catch (e: Exception) { }
    }
}

object FrameRate {
    /**
     * A refresh rate that is a whole multiple (1–5×) of [fps], within 0.25%: an exact one first
     * (59.94 Hz for 29.97 fps rather than 30 Hz), then the lowest. Null if none.
     */
    fun pick(fps: Float, rates: List<Float>): Float? = rates
        .map { r -> val k = r / fps; val n = Math.round(k); Triple(r, n, Math.abs(k - n) / Math.max(n, 1)) }
        .filter { (_, n, err) -> n in 1..5 && err < 0.0025f }
        .minWithOrNull(compareBy<Triple<Float, Int, Float>>({ if (it.third < 0.0005f) 0 else 1 }, { it.first }))
        ?.first
}

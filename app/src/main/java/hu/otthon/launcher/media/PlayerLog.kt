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
    /** A film's path in a log line, marked so it can be left out of what leaves the TV. */
    fun file(path: String) = "«$path»"

    /**
     * The last [n] lines, for the TV's state in Home Assistant (a TV far away has no ADB). The
     * films' names stay on the TV: only their kind of file goes (Home Assistant keeps its states'
     * history, and shows them to anyone who opens it).
     */
    fun tail(ctx: Context, n: Int): String {
        return try {
            val f = java.io.File(ctx.getExternalFilesDir(null) ?: return "", "player.log")
            if (!f.exists()) "" else f.readLines().takeLast(n).joinToString("\n") { redact(it) }
        } catch (e: Exception) { "" }
    }

    private val MARKED = Regex("«[^»]*?(\\.[A-Za-z0-9]{1,5})?»")
    // lines written before the names were marked: after the words that came before a path
    private val OLD = Regex("(play (?:smb|usb) |VLC plays (?:smb|usb) |no source \\S+ for |deleted from its folder: |to VLC \\([^)]*\\): )(.+?)(\\.[A-Za-z0-9]{1,5})?(?=( from -?\\d+ ms| \\(sources|$))")

    fun redact(line: String): String =
        if (line.contains('«')) MARKED.replace(line) { "«…" + it.groupValues[1] + "»" }
        else OLD.replace(line) { it.groupValues[1] + "…" + it.groupValues[3] }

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

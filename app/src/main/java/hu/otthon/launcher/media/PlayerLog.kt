package hu.otthon.launcher.media

import android.content.Context

/**
 * The player's own log of network trouble, on the Network Storage (.meta\logs\player-<TV>.log):
 * the system log of a TV turns over in minutes. Gathered in memory and written every few seconds
 * while there is something new; without a Network Storage only the last lines are kept, in memory.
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
        val now = System.currentTimeMillis()
        // at most once an hour: the TV's state is told every few minutes, the Network Storage may sleep meanwhile
        if (now - readAt !in 0 until 3600_000L) {
            NasStore.read(ctx, NasStore.LOGS, name(ctx), 2 * MOST)?.let { read = String(it).trim().lines().takeLast(60) }
            readAt = now
        }
        return read.takeLast(n).joinToString("\n") { redact(it) }
    }

    @Volatile private var read = emptyList<String>()
    @Volatile private var readAt = 0L
    private const val MOST = 256L * 1024
    private fun name(ctx: Context) = "player-${WatchShare.id(ctx)}.log"

    private val MARKED = Regex("«[^»]*?(\\.[A-Za-z0-9]{1,5})?»")
    // lines written before the names were marked: after the words that came before a path
    private val OLD = Regex("(play (?:smb|usb) |VLC plays (?:smb|usb) |no source \\S+ for |deleted from its folder: |to VLC \\([^)]*\\): )(.+?)(\\.[A-Za-z0-9]{1,5})?(?=( from -?\\d+ ms| \\(sources|$))")

    fun redact(line: String): String =
        if (line.contains('«')) MARKED.replace(line) { "«…" + it.groupValues[1] + "»" }
        else OLD.replace(line) { it.groupValues[1] + "…" + it.groupValues[3] }

    fun w(ctx: Context, msg: String) {
        android.util.Log.w("OtthonPlayer", msg)
        val app = ctx.applicationContext
        synchronized(lines) {
            lines.add(fmt.format(java.util.Date()) + " " + msg)
            while (lines.size > 400) lines.removeAt(0)
            if (planned) return
            planned = true
        }
        try { writer.schedule({ synchronized(lines) { planned = false }; flush(app) }, 4, java.util.concurrent.TimeUnit.SECONDS) } catch (e: Exception) { }
    }

    private val lines = ArrayList<String>()
    private var planned = false
    private val writer = java.util.concurrent.Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "otthon-player-log").apply { isDaemon = true } }

    /** What is not written yet. Background thread. */
    @Synchronized
    private fun flush(ctx: Context) {
        val todo = synchronized(lines) { ArrayList(lines) }
        if (todo.isEmpty()) return
        // not written now: they go with the next ones
        if (NasStore.append(ctx, NasStore.LOGS, name(ctx), (todo.joinToString("\n") + "\n").toByteArray(), MOST))
            synchronized(lines) { lines.removeAll(todo.toSet()) }
    }

    /** The film ends and its process with it: the last lines, for [ms] at most. */
    fun end(ctx: Context, ms: Long = 1500) {
        val app = ctx.applicationContext
        try { writer.submit { flush(app) }.get(ms, java.util.concurrent.TimeUnit.MILLISECONDS) } catch (e: Exception) { }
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

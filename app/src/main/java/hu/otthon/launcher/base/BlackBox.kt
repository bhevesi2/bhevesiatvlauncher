package hu.otthon.launcher.base

import android.content.Context
import android.os.SystemClock
import android.util.Log
import hu.otthon.launcher.media.NasStore
import hu.otthon.launcher.media.WatchShare
import hu.otthon.launcher.tv.LocalAdb
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * What happened just before a fault, kept on the Network Storage
 * (.meta\logs\blackbox-<TV>-<time>-<kind>.txt): the TV's own log turns over in a minute or two, and
 * nobody can be quick enough to read it. Saved at once when a part of the launcher stopped, the
 * button service is gone, the memory runs out or the main thread does not answer. Nothing of it is
 * written to the TV's flash but a mark that a crash is still to be told. Without a Network Storage
 * it waits in memory and is tried again for an hour.
 */
object BlackBox {
    private const val TAG = "OtthonBox"
    private const val DUE = "blackbox_due"
    private const val SEEN = "blackbox_seen"
    private const val EVERY_MS = 10 * 60_000L
    private const val KEPT = 40
    private const val MOST = 1_500_000

    /** Waits between tries while the Network Storage is away. */
    private val AGAIN = longArrayOf(30, 60, 300, 900, 2700)

    private val writer = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "otthon-blackbox").apply { isDaemon = true } }
    private val lines = ArrayDeque<String>()
    private val savedAt = HashMap<String, Long>()

    private var lookedAt = -20_000L

    /** Replaced by the tests: the TV's log. */
    internal var log: () -> String = ::systemLog

    /** A line for the next black box, in memory only. */
    fun line(text: String) = synchronized(lines) {
        lines.addLast(SimpleDateFormat("HH:mm:ss", Locale.ROOT).format(Date()) + " " + text)
        while (lines.size > 200) lines.removeFirst()
    }

    /** What every thread does now. */
    fun threads(): String = try {
        Thread.getAllStackTraces().entries.sortedBy { if (it.key.name == "main") 0 else 1 }
            .filter { (t, at) -> t.name == "main" || at.any { it.className.startsWith("hu.otthon") } }
            .joinToString("\n\n") { (t, at) -> "thread ${t.name} (${t.state})\n" + at.take(40).joinToString("\n") { "  at $it" } }
    } catch (e: Throwable) { "" }

    /** Saves now, in the background; the same [kind] at most once in ten minutes. */
    fun save(ctx: Context, kind: String, why: String, more: String = "") {
        val now = SystemClock.elapsedRealtime()
        synchronized(savedAt) {
            savedAt[kind]?.let { if (now - it < EVERY_MS) return }
            savedAt[kind] = now
        }
        val app = ctx.applicationContext
        val at = System.currentTimeMillis()
        Log.w(TAG, "$kind: $why")
        writer.execute {
            try { store(app, name(app, at, kind), text(app, at, kind, why, more).toByteArray(), 0) } catch (e: Throwable) { Log.w(TAG, "not saved", e) }
        }
    }

    /** The process is about to end: the next start saves it. */
    fun due(ctx: Context, kind: String, why: String) {
        Prefs.of(ctx).edit().putString(DUE, "$kind|${System.currentTimeMillis()}|${why.lineSequence().first().take(300)}").commit()
    }

    /**
     * Did the last run end badly? As the main process starts, and when a screen comes back from the
     * player: what was marked by [due], and a crash outside the app's code, known from the log only.
     */
    fun look(ctx: Context) {
        val app = ctx.applicationContext
        writer.execute {
            try {
                val p = Prefs.of(app)
                val due = p.getString(DUE, null)
                if (due != null) {
                    p.edit().remove(DUE).commit()
                    val (kind, at, why) = due.split('|', limit = 3)
                    save(app, kind, "$why (at ${stamp(at.toLong())})")
                }
                val now = SystemClock.elapsedRealtime()
                if (now - lookedAt < 20_000L && due == null) return@execute
                lookedAt = now
                val log = ownLog()
                val died = log.getOrNull(CrashLog.lastDeath(log)) ?: return@execute
                // the first look on a TV: what the screen has told about before is not new
                if (CrashLog.told(died, p.getString(SEEN, null) ?: p.getString(CrashLog.TOLD, null))) return@execute
                p.edit().putString(SEEN, died).commit()
                if (due == null) save(app, "crash", died.trim())
            } catch (e: Throwable) { Log.w(TAG, "could not look back", e) }
        }
    }

    /** The launcher's own log; a test gives its own. */
    internal var ownLog: () -> List<String> = { CrashLog.ownLog() }

    private fun stamp(at: Long) = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT).format(Date(at))

    private fun prefix(ctx: Context) = "blackbox-" + android.os.Build.MODEL.replace(Regex("[^A-Za-z0-9]+"), "_") + "-" + WatchShare.id(ctx) + "-"

    internal fun name(ctx: Context, at: Long, kind: String) = prefix(ctx) + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(Date(at)) + "-$kind.txt"

    internal fun text(ctx: Context, at: Long, kind: String, why: String, more: String): String {
        val parts = ArrayList<Pair<String, String>>()
        parts.add("What happened" to "$kind: $why\n${stamp(at)}\n${CrashLog.device(ctx)}\nthe TV runs for ${SystemClock.elapsedRealtime() / 60_000} minutes, this process for " +
            "${(SystemClock.elapsedRealtime() - android.os.Process.getStartElapsedRealtime()) / 1000} s")
        if (more.isNotBlank()) parts.add("Threads" to more)
        synchronized(lines) { lines.joinToString("\n") }.takeIf { it.isNotEmpty() }?.let { parts.add("Before it" to it) }
        try {
            File(ctx.filesDir, "crashes.log").takeIf { it.exists() }?.readText()?.takeLast(20_000)?.let { parts.add("The launcher's own crash log" to it) }
        } catch (e: Exception) { }
        parts.add("The TV's log" to log())
        val all = parts.joinToString("\n\n") { (head, body) -> "===== $head =====\n$body" }
        return all.take(MOST).lineSequence().joinToString("\n") { clean(it) }
    }

    /** The whole TV's log over the launcher's own ADB when the TV allows it, else the launcher's own lines. */
    private fun systemLog(): String {
        if (LocalAdb.ready()) {
            val all = LocalAdb.shell("logcat -d -v threadtime -t 4000; echo; echo == events; logcat -b events -d -v threadtime -t 1200; " +
                "echo; echo == memory; cat /proc/meminfo; echo; echo == button service; dumpsys activity services hu.otthon.launcher/.KeyService", readMs = 15_000)
            if (!all.isNullOrBlank()) return all
        }
        return CrashLog.ownLog(4000).joinToString("\n")
    }

    private val SECRET = Regex("(?i)(bearer\\s+|(?:access_?token|refresh_?token|token|api_?key|x-api-key|password|passwd|pwd|authsig|signature)[\"']?\\s*[=:]\\s*[\"']?)[^\\s\"'&,;}]+")

    /** Keys and passwords never go to the Network Storage. */
    internal fun clean(line: String): String = if (line.length > 4000) clean(line.take(4000)) else SECRET.replace(line, "$1…")

    private fun store(ctx: Context, name: String, bytes: ByteArray, tried: Int) {
        if (NasStore.write(ctx, NasStore.LOGS, name, bytes)) {
            Log.i(TAG, "saved: $name")
            val mine = NasStore.list(ctx, NasStore.LOGS).orEmpty().filter { it.name.startsWith(prefix(ctx)) }.sortedByDescending { it.name }
            for (old in mine.drop(KEPT)) NasStore.delete(ctx, NasStore.LOGS, old.name)
            return
        }
        val wait = AGAIN.getOrNull(tried) ?: return Unit.also { Log.w(TAG, "given up: $name") }
        writer.schedule({ try { store(ctx, name, bytes, tried + 1) } catch (e: Throwable) { Log.w(TAG, "not saved", e) } }, wait, TimeUnit.SECONDS)
    }

    /** For the tests: everything asked for so far is done. */
    internal fun settle() { repeat(3) { writer.submit { }.get(20, TimeUnit.SECONDS) } }
    internal fun forget() { lookedAt = -20_000L; synchronized(savedAt) { savedAt.clear() }; synchronized(lines) { lines.clear() } }
}

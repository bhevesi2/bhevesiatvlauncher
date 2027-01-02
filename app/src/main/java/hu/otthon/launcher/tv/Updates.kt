package hu.otthon.launcher.tv

import hu.otthon.launcher.core.Scan
import android.content.Context
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import hu.otthon.launcher.base.Bg
import hu.otthon.launcher.base.Config
import hu.otthon.launcher.base.CrashLog
import hu.otthon.launcher.base.LowRam
import hu.otthon.launcher.base.Prefs
import hu.otthon.launcher.core.Release
import hu.otthon.launcher.core.Releases

/**
 * Updates from the project's GitHub releases. Every build's version code is the minute it was
 * built, so a release published well after the installed build is newer, and a build made on
 * the PC after the last release is not offered an older one.
 */
object Updates {
    private const val API = "https://api.github.com/repos/bhevesi2/bhevesiatvlauncher/releases/latest"

    /** The newest release, or null if GitHub can't be reached. Background thread only. */
    fun latest(): Release? {
        val c = URL(API).openConnection() as HttpURLConnection
        c.connectTimeout = 6000
        c.readTimeout = 10000
        c.setRequestProperty("Accept", "application/vnd.github+json")
        try {
            if (c.responseCode != 200) return null
            return Release.from(JSONObject(String(Scan.read(c.inputStream))))
        } finally {
            c.disconnect()
        }
    }

    fun installedMinute(ctx: Context): Long = try {
        @Suppress("DEPRECATION")
        ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionCode.toLong()
    } catch (e: Exception) {
        0L
    }

    /**
     * Newer than what is installed: a higher build number ("Build 136" against version 0.1.135).
     * Only when a number cannot be read: published more than 15 minutes after this build was made.
     */
    fun isNewer(ctx: Context, r: Release): Boolean {
        val installed = try { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName } catch (e: Exception) { null }
        return Releases.isNewer(installed, installedMinute(ctx), r)
    }

    /** Remembers the last check, so the home screen can mark the settings button. */
    fun remember(ctx: Context, r: Release?) {
        val e = Prefs.of(ctx).edit().putLong("update_checked", System.currentTimeMillis())
        if (r != null && isNewer(ctx, r)) e.putString("update_name", r.name) else e.remove("update_name")
        e.apply()
    }

    fun pending(ctx: Context): String? = Prefs.of(ctx).getString("update_name", null)

    fun checkedAgo(ctx: Context): Long = System.currentTimeMillis() - Prefs.of(ctx).getLong("update_checked", 0L)

    /** Downloads the release to the app's folder, where the TV's shell can read it. Background thread only. */
    fun download(ctx: Context, r: Release): File? {
        val dir = ctx.getExternalFilesDir(null) ?: return null
        val out = File(dir, "update.apk")
        val tmp = File(dir, "update.apk.part")
        var url = r.apk
        // GitHub answers with a redirect to its file storage, sometimes more than one
        repeat(5) {
            val c = URL(url).openConnection() as HttpURLConnection
            c.instanceFollowRedirects = false
            c.connectTimeout = 8000
            c.readTimeout = 30000
            try {
                val code = c.responseCode
                if (code in 300..399) {
                    url = c.getHeaderField("Location") ?: return null
                    return@repeat
                }
                if (code != 200) return null
                c.inputStream.use { input -> tmp.outputStream().use { input.copyTo(it) } }
                if (tmp.length() < 100_000) return null
                out.delete()
                return if (tmp.renameTo(out)) out else null
            } finally {
                c.disconnect()
            }
        }
        return null
    }

    /**
     * Installs over the running launcher, then opens it again. The package manager may not read
     * the app's own folder on the shared storage, so the file goes through /data/local/tmp.
     */
    fun installCommand(ctx: Context, apk: File): String {
        val steps = "cp ${apk.absolutePath} /data/local/tmp/otthon-update.apk && pm install -r /data/local/tmp/otthon-update.apk && rm -f ${apk.absolutePath}; " +
            "rm -f /data/local/tmp/otthon-update.apk; " +
            // Android leaves the accessibility service unbound after an update even though it is
            // still listed: setting the list again makes it bind (app lock, colour buttons)
            "cur=\$(settings get secure enabled_accessibility_services); case \"\$cur\" in *KeyService*) " +
            "settings delete secure enabled_accessibility_services; sleep 2; settings put secure enabled_accessibility_services \"\$cur\" ;; esac; " +
            "am start -n ${ctx.packageName}/.HomeActivity"
        return steps
    }

    /**
     * Checks GitHub and, when there is a newer build, downloads it and has Home Assistant
     * install it. For a start from outside ([UpdateReceiver]); background thread only.
     */
    private val updating = java.util.concurrent.atomic.AtomicBoolean(false)

    fun updateNow(ctx: Context, force: Boolean = false): String {
        // one at a time: two downloads into the same file would spoil it
        if (!updating.compareAndSet(false, true)) return "already updating"
        try {
            return update(ctx, force)
        } finally {
            updating.set(false)
        }
    }

    private fun update(ctx: Context, force: Boolean): String {
        val r = latest() ?: return "GitHub not reachable"
        remember(ctx, r)
        if (!force && !isNewer(ctx, r)) return "up to date"
        val apk = download(ctx, r) ?: return "download failed"
        LocalAdb.init(ctx)
        // the TV's own ADB not marked as allowed (the mark is a stored value; the TV may well still
        // know the key): asked once now, while someone is there to answer the TV's question
        if (!LocalAdb.ready()) LocalAdb.shell("echo ok", askMs = 60_000)
        // the install ends this process on purpose: not a crash to recover from
        Prefs.of(ctx).edit().putBoolean("front", false).commit()
        // The install replaces this app, so a call that works ends with the process. Home
        // Assistant's ADB connection to a TV drops now and then, and a command sent just then is
        // lost: while this app is still alive half a minute later, it tries again (three times).
        var res = Adb.Result.FAILED
        for (attempt in 1..3) {
            // first on the TV's own ADB; while the launcher is still alive after it, the install
            // did not happen: then over Home Assistant
            res = Adb.runHere(Config.load(ctx), installCommand(ctx, apk), 90000, ownAdb = attempt == 1)
            try { Thread.sleep(25_000) } catch (e: InterruptedException) { break }
        }
        // still alive: the install did not happen
        CrashLog.stillFront(ctx)
        return Adb.explain(res)
    }
}

/**
 * After an update the launcher has the system compile all of it ahead of time (over the TV's own
 * ADB, or Home Assistant's): a TV that only compiles while running stutters in the first scrolls
 * after every start. The compiled code is used from the next start of the process.
 *
 * The compiler takes a minute or more and up to half a gigabyte. Right after the update, with
 * someone at the TV, that emptied the 2 GB Sony's memory: Android ended the button service and
 * the TV's own services, and the remote stopped working. So it only runs while the TV sleeps, and
 * below the high tier it only compiles what was really used since the update ("speed-profile", the
 * way Android does it at night), which takes a fraction of that memory.
 */
object Precompile {
    private const val WANTED = "precompile_wanted"
    private const val RESTART = "precompiled_restart"
    private const val TRIES = 3
    /** A TV switched off and on again at once is not asleep yet. */
    internal const val SETTLE_MS = 120_000L
    private const val LONGEST_MS = 240_000
    /** Free memory the compiler may need, in MB. */
    private const val ROOM = 600L
    /** So long the new launcher has to have run before Android knows what is used of it. */
    internal const val USED_MS = 30 * 60_000L

    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    private val running = java.util.concurrent.atomic.AtomicBoolean(false)
    /** Runs the compiler, true when it worked; the tests put their own here. */
    internal var compile: (Context) -> Boolean = ::compileNow
    internal var ripe: () -> Boolean = ::used
    internal var end: () -> Unit = { android.os.Process.killProcess(android.os.Process.myPid()) }

    /** The launcher is new: to be compiled the next time the TV sleeps. */
    fun afterUpdate(ctx: Context) {
        Prefs.of(ctx).edit().putInt(WANTED, TRIES).putBoolean(RESTART, false).apply()
    }

    internal fun mode(tier: Int) = if (tier == LowRam.HIGH) "speed" else "speed-profile"

    private fun used() = LowRam.tier == LowRam.HIGH || android.os.Build.VERSION.SDK_INT < 24 ||
        android.os.SystemClock.elapsedRealtime() - android.os.Process.getStartElapsedRealtime() >= USED_MS

    private fun asleep(ctx: Context) = !(ctx.getSystemService(Context.POWER_SERVICE) as android.os.PowerManager).isInteractive

    private fun room(ctx: Context): Boolean {
        val m = android.app.ActivityManager.MemoryInfo()
        (ctx.getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager).getMemoryInfo(m)
        return !m.lowMemory && m.availMem / (1024 * 1024) >= ROOM
    }

    /** The TV went to sleep: what an update left to do is done now, when nobody sees it. */
    fun onSleep(ctx: Context) {
        val app = ctx.applicationContext
        restartIfPending(app)
        if (Prefs.of(app).getInt(WANTED, 0) <= 0 || !ripe() || !running.compareAndSet(false, true)) return
        // the TV stays awake inside until it is done
        val lock = try {
            (app.getSystemService(Context.POWER_SERVICE) as android.os.PowerManager)
                .newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "otthon:precompile")
                .apply { setReferenceCounted(false); acquire(SETTLE_MS + LONGEST_MS + 30_000L) }
        } catch (e: Exception) { null }
        fun over() {
            running.set(false)
            try { lock?.release() } catch (e: Exception) { }
        }
        main.postDelayed({
            if (!asleep(app) || !room(app)) {
                android.util.Log.i("OtthonUpdate", "not compiled now: the TV is awake or short of memory")
                over()
            } else Bg.slow({
                val p = Prefs.of(app)
                val left = p.getInt(WANTED, 0) - 1
                p.edit().putInt(WANTED, left).commit()
                val ok = compile(app)
                if (ok) p.edit().putInt(WANTED, 0).putBoolean(RESTART, true).commit()
                ok
            }) { ok ->
                android.util.Log.i("OtthonUpdate", "compiled ahead of time: $ok")
                over()
                // someone came back meanwhile: the next sleep will do
                if (asleep(app)) restartIfPending(app)
            }
        }, SETTLE_MS)
    }

    private fun compileNow(app: Context): Boolean {
        val cmd = "cmd package compile -m ${mode(LowRam.tier)} -f ${app.packageName}"
        return if (LocalAdb.ready()) LocalAdb.shell(cmd, readMs = LONGEST_MS)?.contains("Success") == true
        else Adb.runHere(Config.load(app), cmd, timeoutMs = LONGEST_MS, ownAdb = false) == Adb.Result.OK
    }

    /** A process still running the old code ends, to start again compiled. */
    private fun restartIfPending(ctx: Context) {
        val p = Prefs.of(ctx)
        if (!p.getBoolean(RESTART, false)) return
        p.edit().putBoolean(RESTART, false).putBoolean("front", false).commit()
        android.util.Log.i("OtthonUpdate", "starting again with the compiled code")
        end()
    }
}

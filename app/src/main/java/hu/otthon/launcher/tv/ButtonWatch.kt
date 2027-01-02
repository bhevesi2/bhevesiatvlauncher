package hu.otthon.launcher.tv

import hu.otthon.launcher.base.BlackBox
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import java.io.File
import java.io.RandomAccessFile
import java.nio.channels.FileLock
import java.nio.channels.OverlappingFileLockException

/**
 * Sees when the button service died and connects it again.
 *
 * Every button of the remote passes the button service first. When memory runs out Android ends
 * the service's process, and starts what it ended again one by one, ten seconds or more apart:
 * on the Sony that took the button service nearly three minutes, and the remote was dead so long.
 * The TV still lists the service as on all that time, so its list tells nothing. Here the
 * service holds a lock on a file while it works, which the system itself lets go of when the
 * process ends; the launcher looks at it every few seconds (nothing is written).
 */
object ButtonWatch {
    private const val EVERY_MS = 3_000L

    /** When to switch the service off and on, from what was seen; the time comes from outside. */
    internal class Judge {
        private var seenAlive = false
        private var goneSince = -1L
        private var lastTry = -1L
        private var wait = FIRST_WAIT_MS

        /** [listed]: it is switched on in the TV's settings. [alive]: it holds its lock. */
        fun rebind(now: Long, listed: Boolean, alive: Boolean): Boolean {
            if (alive) {
                seenAlive = true
                goneSince = -1L
                lastTry = -1L
                wait = FIRST_WAIT_MS
                return false
            }
            if (!listed) { goneSince = -1L; return false }
            if (goneSince < 0) goneSince = now
            if (lastTry >= 0) {
                if (now - lastTry < wait) return false
                // it does not help: less and less often, each try writes the TV's settings
                wait = minOf(wait * 2, LONGEST_WAIT_MS)
            } else if (now - goneSince < (if (seenAlive) DIED_MS else NEVER_SEEN_MS)) return false
            lastTry = now
            return true
        }

        /** Someone else is switching it off and on right now. */
        fun tried(now: Long) { lastTry = now }
    }

    /** It worked and is gone. */
    internal const val DIED_MS = 3_000L
    /** Not seen since the launcher started: the TV may be just starting it (after a restart, an update). */
    internal const val NEVER_SEEN_MS = 25_000L
    internal const val FIRST_WAIT_MS = 30_000L
    internal const val LONGEST_WAIT_MS = 30 * 60_000L

    private fun file(ctx: Context) = File(ctx.filesDir, "buttons.lock")

    // ---------- the button service's side ----------

    private var held: FileLock? = null

    fun hold(ctx: Context) {
        if (held != null) return
        try {
            val f = RandomAccessFile(file(ctx), "rw")
            held = f.channel.tryLock().also { if (it == null) f.close() }
        } catch (e: Exception) {
            Log.w("OtthonKeys", "the button service could not take its lock", e)
        }
    }

    fun letGo() {
        try { held?.channel()?.close() } catch (e: Exception) { }
        held = null
    }

    // ---------- the launcher's side ----------

    /** The service works: its lock is taken. */
    internal fun alive(ctx: Context): Boolean {
        val f = file(ctx)
        if (!f.exists()) return false
        return try {
            RandomAccessFile(f, "rw").use { r ->
                val l = r.channel.tryLock()
                l?.release()
                l == null
            }
        } catch (e: OverlappingFileLockException) {
            true
        } catch (e: Exception) {
            // it cannot be told: leave everything as it is
            true
        }
    }

    private val judge = Judge()
    private val main = Handler(Looper.getMainLooper())
    private var app: Context? = null

    private val look = object : Runnable {
        override fun run() {
            main.postDelayed(this, EVERY_MS)
            val ctx = app ?: return
            try {
                val alive = alive(ctx)
                val listed = alive || Settings.Secure.getString(ctx.contentResolver, "enabled_accessibility_services").orEmpty().contains("KeyService")
                if (judge.rebind(SystemClock.elapsedRealtime(), listed, alive)) {
                    Log.w("OtthonKeys", "the button service is gone: switching it off and on")
                    BlackBox.save(ctx, "buttons", "the button service is gone")
                    ServiceKeeper.rebind(ctx)
                }
            } catch (e: Exception) {
                Log.w("OtthonKeys", "could not look after the button service", e)
            }
        }
    }

    /** Once in the launcher's main process; again does nothing. Main thread. */
    fun start(ctx: Context) {
        if (app != null) return
        app = ctx.applicationContext
        main.postDelayed(look, EVERY_MS)
    }

    /** The service is being switched off and on for another reason: not a second time meanwhile. */
    fun rebinding() { main.post { judge.tried(SystemClock.elapsedRealtime()) } }
}

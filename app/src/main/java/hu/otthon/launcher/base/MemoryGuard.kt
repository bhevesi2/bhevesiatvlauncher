package hu.otthon.launcher.base

import android.app.ActivityManager
import android.content.Context
import android.os.Debug
import android.os.SystemClock
import android.util.Log
import hu.otthon.launcher.core.Memory
import java.io.File

/**
 * The launcher's memory, kept within bounds ([Memory]), and its main thread, which must answer.
 * One quiet thread in the main process looks every few seconds; nothing is written to the TV.
 */
object MemoryGuard {
    private const val TAG = "OtthonMem"
    private const val LOOK_MS = 3_000L
    private const val CLOSE_LOOK_MS = 1_000L
    private const val UNSEEN_MS = 15_000L
    /** The main thread gave no sign of life for so long: the remote seems dead on this screen. */
    private const val STALL_MS = 5_000L
    private const val LAST_EVERY_MS = 20 * 60_000L

    @Volatile var level = Memory.Level.CALM
        private set

    /** No new work in the background now, and what runs comes to an end. */
    val short: Boolean get() = level != Memory.Level.CALM

    /** Work in the background says here how it is stopped when memory runs short. */
    private val work = java.util.concurrent.CopyOnWriteArrayList<() -> Unit>()
    fun onShort(stop: () -> Unit) { work.add(stop) }

    /**
     * Called by a long run in the background between two pieces of its work: waits while memory is
     * short, [most] ms at most; false: it is still short, the run ends here and goes on another time.
     */
    fun goOn(most: Long = 60_000L): Boolean {
        val until = SystemClock.uptimeMillis() + most
        while (short) {
            if (SystemClock.uptimeMillis() >= until) return false
            Thread.sleep(500)
        }
        return true
    }

    private var app: Context? = null
    private var tidiedAt = 0L
    private var toldAt = 0L
    private var toldOwn = 0

    /** Once in the main process; again does nothing. After [LowRam.init]. */
    @Synchronized
    fun start(ctx: Context) {
        // the tests call [act] themselves
        if (app != null || android.os.Build.FINGERPRINT == "robolectric") return
        app = ctx.applicationContext
        Thread({ watch(ctx.applicationContext) }, "otthon-memory").apply { isDaemon = true; start() }
    }

    private fun watch(ctx: Context) {
        val judge = Memory.Judge(Memory.budget(LowRam.tier))
        val stall = Stall()
        while (true) {
            val every = if (level != Memory.Level.CALM) CLOSE_LOOK_MS else if (CrashLog.front > 0) LOOK_MS else UNSEEN_MS
            try {
                val s = sample(ctx)
                act(ctx, judge.look(s), s, judge.ours(s))
                stall.look(ctx)
            } catch (e: Throwable) {
                CrashLog.note(e, "MemoryGuard")
            }
            try { Thread.sleep(every) } catch (e: InterruptedException) { return }
        }
    }

    private fun sample(ctx: Context): Memory.Sample {
        val r = Runtime.getRuntime()
        val own = (r.totalMemory() - r.freeMemory() + Debug.getNativeHeapAllocatedSize()) shr 20
        val mi = ActivityManager.MemoryInfo()
        (ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(mi)
        return Memory.Sample(own.toInt(), space(), (mi.availMem shr 20).toInt(), (mi.threshold shr 20).toInt(), android.os.Process.is64Bit())
    }

    /** The addresses in use, in MB: the first number of /proc/self/statm, in pages. */
    private fun space(): Int = try {
        (File("/proc/self/statm").readText().substringBefore(' ').toLong() * 4096 shr 20).toInt()
    } catch (e: Exception) { 0 }

    /** [ours]: the launcher itself holds too much; else another app does, and the launcher only steps back. */
    internal fun act(ctx: Context, now: Memory.Level, s: Memory.Sample, ours: Boolean) {
        val before = level
        level = now
        val t = SystemClock.uptimeMillis()
        // into the system's log, which the black box reads after a crash
        if (now != before || Math.abs(s.own - toldOwn) > 40 || t - toldAt > 60_000L) {
            toldAt = t
            toldOwn = s.own
            val line = "$now: own ${s.own} MB, addresses ${s.space} MB, TV free ${s.free} MB (programs are ended below ${s.floor})"
            if (now == Memory.Level.CALM) Log.i(TAG, line) else Log.w(TAG, line)
            BlackBox.line(line)
        }
        if (now == Memory.Level.CALM) return
        // on entering a level, and once a minute in it: pictures on the screen would else be read again and again
        val again = now > before || t - tidiedAt > 60_000L
        if (again) {
            tidiedAt = t
            // the TV a little short because of another app: the pictures stay (loading them again is slow), only work waits
            if (ours || now >= Memory.Level.SHORT || s.own > Memory.budget(LowRam.tier).tight) {
                // the caches belong to the main thread
                Bg.main.post { LowRam.trim(android.content.ComponentCallbacks2.TRIM_MEMORY_COMPLETE); Thread { Runtime.getRuntime().gc() }.start() }
            }
        }
        if (now >= Memory.Level.SHORT && (again || before < Memory.Level.SHORT)) {
            for (stop in work) try { stop() } catch (e: Throwable) { CrashLog.note(e, "MemoryGuard.stop") }
            if (ours) BlackBox.save(ctx, "memory", "the launcher holds ${s.own} MB", BlackBox.threads())
        }
        if (now == Memory.Level.LAST) last(ctx, s)
    }

    internal var restart: (Context) -> Unit = { ctx ->
        if (CrashLog.front > 0) CrashLog.restartNow(ctx) else android.os.Process.killProcess(android.os.Process.myPid())
    }

    /** What runs away cannot be stopped from outside: the launcher starts anew, at most once in twenty minutes. */
    private fun last(ctx: Context, s: Memory.Sample) {
        val p = Prefs.of(ctx)
        val now = System.currentTimeMillis()
        if (now - p.getLong("memory_restart_at", 0L) in 0 until LAST_EVERY_MS) return
        p.edit().putLong("memory_restart_at", now).commit()
        Log.e(TAG, "own ${s.own} MB and growing: starting anew before the TV runs out")
        BlackBox.due(ctx, "memory-restart", "the launcher held ${s.own} MB and was started anew")
        restart(ctx)
    }

    /** Whether the main thread answers. */
    private class Stall {
        @Volatile private var beat = SystemClock.uptimeMillis()
        private var asked = 0L
        private var looked = SystemClock.uptimeMillis()
        private var told = false

        fun look(ctx: Context) {
            val now = SystemClock.uptimeMillis()
            // this thread stood too (the TV froze the whole program): that says nothing of the main one
            val stood = now - looked > 2 * UNSEEN_MS
            looked = now
            if (beat >= asked) {
                told = false
                asked = now
                Bg.main.post { beat = SystemClock.uptimeMillis() }
            } else if (stood) asked = now
            else if (now - asked > STALL_MS && !told && !Debug.isDebuggerConnected()) {
                told = true
                BlackBox.save(ctx, "stall", "the launcher's main thread has not answered for ${(now - asked) / 1000} s", BlackBox.threads())
            }
        }
    }
}

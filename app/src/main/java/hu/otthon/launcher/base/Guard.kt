package hu.otthon.launcher.base

import java.util.concurrent.ConcurrentHashMap
import hu.otthon.launcher.core.Recovery

/**
 * The walls between the launcher's parts. A part runs its work through [run] or [get]: an error
 * there is written down ([CrashLog.note]) and the screen goes on without that piece of work;
 * after a few ([Recovery.PART_FAILS]) the part rests for the rest of the run. Running out of
 * memory is not stopped here: that is the whole process's, and [CrashLog] steps the tier down.
 */
object Guard {
    private val fails = ConcurrentHashMap<String, Int>()

    /** For the tests: the parts made to fail, as if their own code had an error. */
    @Volatile var failing: Set<String> = emptySet()

    /** Whether [part] rests now. */
    fun off(part: String): Boolean = Recovery.partOff(fails[part] ?: 0)

    /** How many times [part] failed in this run. */
    fun fails(part: String): Int = fails[part] ?: 0

    /** The parts that failed in this run, with how many times. */
    fun failed(): Map<String, Int> = HashMap(fails)

    /** For the tests: every part starts afresh. */
    fun reset() {
        fails.clear()
        failing = emptySet()
    }

    /** Runs [block] as [part]'s work; false when it failed or the part rests. */
    fun run(part: String, block: () -> Unit): Boolean {
        if (off(part)) return false
        return try {
            if (part in failing) throw IllegalStateException("$part made to fail (test)")
            block()
            true
        } catch (e: OutOfMemoryError) {
            throw e
        } catch (e: Throwable) {
            failed(part, e)
            false
        }
    }

    /** [block]'s answer as [part]'s work, or [fallback]'s when it failed or the part rests. */
    fun <T> get(part: String, fallback: () -> T, block: () -> T): T {
        if (off(part)) return fallback()
        return try {
            if (part in failing) throw IllegalStateException("$part made to fail (test)")
            block()
        } catch (e: OutOfMemoryError) {
            throw e
        } catch (e: Throwable) {
            failed(part, e)
            fallback()
        }
    }

    /**
     * [block] drawing [part] on [canvas]: an error leaves the canvas as it was before (no save
     * left over to upset the rest of the screen) and false comes back, so the view can step aside.
     */
    fun draw(part: String, canvas: android.graphics.Canvas, block: () -> Unit): Boolean {
        val n = canvas.save()
        try {
            return run(part, block)
        } finally {
            canvas.restoreToCount(n)
        }
    }

    private fun failed(part: String, e: Throwable) {
        val n = fails.merge(part, 1, Int::plus) ?: 1
        CrashLog.note(e, if (Recovery.partOff(n)) "$part failed $n times: it rests until the launcher starts again" else "in $part")
    }
}

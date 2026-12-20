package hu.otthon.launcher.media

import android.content.Context
import hu.otthon.launcher.base.CrashLog
import com.hierynomus.msdtyp.AccessMask
import com.hierynomus.mssmb2.SMB2CreateDisposition
import com.hierynomus.mssmb2.SMB2ShareAccess
import java.io.IOException
import java.io.InterruptedIOException
import java.util.EnumSet

/**
 * The film being played, read from the Network Storage ahead of the player into memory (48 MB,
 * less on the TVs with less memory; the player's own buffer of up to 200 MB comes after it).
 * Not onto the TV's storage: a film or two a day would write tens of GB into its flash, and wear
 * it out. The player reads from here, never from the network itself, so:
 *
 * - several blocks are asked for at once ([WORKERS]): a slow or far-away NAS answers each one
 *   late, together they still come at the speed of the line;
 * - a request that fails or hangs (15 s) is asked for again on a new connection, from where it
 *   got to, while the player plays on from what it already has: it does not hear of it;
 * - a block a reader waits for is read first and always kept (two readers, as when the player
 *   starts again, never take the window from each other);
 * - [BACK] MB behind the reading point are kept for a short step back.
 *
 * The memory is a ring: block n lives in slot n % slots, overwritten only once the player is
 * past it. One film at a time: another film's cache goes when a new one starts, and all of it
 * when the player leaves.
 */
class FilmCache private constructor(
    private val ctx: Context,
    private val src: MediaLib.Source,
    private val path: String,
    val size: Long,
    private val slots: Int,
) {
    private val chunks = ((size + CHUNK - 1) / CHUNK)
    private val mem = Array(slots) { ByteArray(CHUNK) }
    private val lock = Object()
    /** Which block each slot holds, complete (-1: none), and its length. */
    private val held = LongArray(slots) { -1L }
    private val heldLen = IntArray(slots)
    private val inFlight = HashSet<Long>()
    /** The block the player reads now: the window ahead starts from here. */
    private var cursor = 0L
    @Volatile private var closed = false
    @Volatile private var lastProgress = System.currentTimeMillis()

    // the connection, shared by the workers; a new one when a read fails on it
    private val connLock = Object()
    private var share: MediaLib.SmbShare? = null
    private var file: com.hierynomus.smbj.share.File? = null
    private var gen = 0

    /**
     * The workers start only once the cache is whole ([of] calls this after it is made): started
     * from the constructor, a fast one met fields not made yet and broke the player (build 209).
     */
    private fun start() {
        PlayerLog.w(ctx, "cache: ${slots} MB ahead in memory for a ${size shr 20} MB film")
        for (i in 0 until WORKERS) Thread({ work() }, "otthon-film-cache-$i").apply { isDaemon = true; priority = Thread.NORM_PRIORITY + 1 }.start()
    }

    /** Is this the cache of that film (and still open)? */
    fun isOf(src: MediaLib.Source, path: String) = !closed && src.id == this.src.id && path == this.path

    private fun slot(c: Long) = (c % slots).toInt()
    private fun lenOf(c: Long) = minOf(CHUNK.toLong(), size - c * CHUNK).toInt()

    // ---------- the player's side ----------

    /** Blocks a reader waits for, with how many readers wait: read first, and always kept. */
    private val wanted = HashMap<Long, Int>()
    /** The last error from the NAS, passed on when the player is finally told (a deleted film is recognised by it). */
    @Volatile private var lastError: Exception? = null

    /**
     * Up to [len] bytes from [pos] into [buf]; waits for them to come (interruptible: the player
     * gives up a read at a seek). -1 past the end. An error only after a minute with nothing read.
     */
    fun read(pos: Long, buf: ByteArray, off: Int, len: Int): Int {
        if (pos >= size) return -1
        val c = pos / CHUNK
        val inChunk = (pos - c * CHUNK).toInt()
        val since = System.currentTimeMillis()
        return synchronized(lock) {
            if (c != cursor) { cursor = c; lock.notifyAll() }
            if (held[slot(c)] != c) {
                wanted[c] = (wanted[c] ?: 0) + 1
                lock.notifyAll()
                try {
                    while (held[slot(c)] != c) {
                        if (closed) throw IOException("closed")
                        val now = System.currentTimeMillis()
                        // deleted from its folder: said after 10 s, not a minute (not at once: a NAS remounting its share says "not found" too)
                        if (now - since > 10_000 && MediaLib.gone(lastError)) throw IOException("The film is gone", lastError)
                        if (now - since > 60_000 && now - lastProgress > 60_000) throw IOException("Can't read from the Network Storage", lastError)
                        try { lock.wait(250) } catch (e: InterruptedException) { Thread.currentThread().interrupt(); throw InterruptedIOException("seek") }
                    }
                } finally {
                    val w = (wanted[c] ?: 1) - 1
                    if (w <= 0) wanted.remove(c) else wanted[c] = w
                }
            }
            // copied while the lock is held: the block cannot be overwritten meanwhile
            val n = minOf(len, heldLen[slot(c)] - inChunk)
            if (n <= 0) -1 else { System.arraycopy(mem[slot(c)], inChunk, buf, off, n); n }
        }
    }

    /** How much of the film from the reading point on is already read into memory (bytes). */
    fun ahead(): Long = synchronized(lock) {
        var c = cursor
        var n = 0L
        while (c < chunks && held[slot(c)] == c && n < slots.toLong() * CHUNK) { n += heldLen[slot(c)]; c++ }
        n
    }

    // ---------- reading ahead ----------

    /** Block [c]'s slot does not hold a block a reader waits for (that one is never overwritten). */
    private fun free(c: Long) = held[slot(c)] !in wanted

    private fun inWindow(c: Long) = c >= cursor - BACK && c < cursor + slots - BACK

    /** The next block to read, or null: a block a reader waits for first, then on from the reading point, within the ring. */
    private fun next(): Long? {
        for (w in wanted.keys) if (held[slot(w)] != w && w !in inFlight && free(w)) return take(w)
        val end = minOf(chunks, cursor + slots - BACK)
        var c = cursor
        while (c < end) {
            if (held[slot(c)] != c && c !in inFlight && free(c)) return take(c)
            c++
        }
        return null
    }

    private fun take(c: Long): Long {
        inFlight.add(c)
        held[slot(c)] = -1L   // its slot is about to be written: the old block (behind) goes
        return c
    }

    private val broken = java.util.concurrent.atomic.AtomicInteger()

    /** A worker; whatever goes wrong in it is written down and it goes on: it must never take the player with it. */
    private fun work() {
        try { workLoop() } catch (e: Throwable) {
            if (!closed) {
                PlayerLog.w(ctx, "cache: a worker broke: $e")
                CrashLog.note(e, "film cache")
                // the others go on; a new one takes its place after a moment
                if (!closed && broken.incrementAndGet() <= 20) Thread({ try { Thread.sleep(1000) } catch (x: InterruptedException) { }; work() }, Thread.currentThread().name)
                    .apply { isDaemon = true }.start()
            }
        }
    }

    private fun workLoop() {
        val buf = ByteArray(CHUNK)
        while (!closed) {
            val c = synchronized(lock) {
                next() ?: run { try { lock.wait(500) } catch (e: InterruptedException) { }; null }
            } ?: continue
            var got = -1
            try { got = fetch(c, buf) } catch (e: Exception) { } finally {
                // even when the worker breaks (an Error): the block is asked for again by another
                if (got <= 0) synchronized(lock) { inFlight.remove(c); lock.notifyAll() }
            }
            synchronized(lock) {
                inFlight.remove(c)
                // still wanted: waited for, or in the window (a seek may have taken it elsewhere meanwhile)
                if (got > 0 && !closed && (c in wanted || inWindow(c)) && free(c)) {
                    System.arraycopy(buf, 0, mem[slot(c)], 0, got)
                    held[slot(c)] = c
                    heldLen[slot(c)] = got
                }
                lock.notifyAll()
            }
        }
    }

    /**
     * Block [c] from the NAS into [buf], in requests of [REQUEST] (a slow line still answers each
     * within the timeout). A request that fails gives up its connection and is asked again on a
     * new one, from where the block got to: nothing already read is asked for twice. -1 when the
     * block is no longer wanted or the cache closed.
     */
    private fun fetch(c: Long, buf: ByteArray): Int {
        val want = lenOf(c)
        var got = 0
        var tries = 0
        while (got < want) {
            if (closed) return -1
            // still wanted, at every request: after a seek the old blocks are left at once
            if (!synchronized(lock) { c in wanted || inWindow(c) }) return -1
            val (f, g) = try { connection() } catch (e: Exception) {
                if (closed) return -1
                lastError = e
                tries++
                if (tries == 1 || tries % 10 == 0) PlayerLog.w(ctx, "cache: can't connect (try $tries): $e")
                pause(tries)
                continue
            }
            try {
                val n = f.read(buf, c * CHUNK + got, got, minOf(REQUEST, want - got))
                // the file ends before its size said: an error, never a short block (it would end the film early)
                if (n <= 0) throw IOException("the file ended at ${c * CHUNK + got} of $size")
                got += n
                lastProgress = System.currentTimeMillis()
                lastError = null
                LibraryDataSource.read.addAndGet(n.toLong())
                tries = 0
            } catch (e: Exception) {
                if (closed) return -1
                lastError = e
                tries++
                dropConnection(g, e)
                pause(tries)
            }
        }
        return got
    }

    private fun pause(tries: Int) { try { Thread.sleep(minOf(5_000L, 300L * tries)) } catch (e: InterruptedException) { } }

    private fun connection(): Pair<com.hierynomus.smbj.share.File, Int> = synchronized(connLock) {
        if (closed) throw IOException("closed")
        file?.let { return it to gen }
        var s = if (gen == 0) SharePool.take(ctx, src) else MediaLib.openPlayerShare(ctx, src)
        val f = try { open(s) } catch (e: Exception) {
            // a kept connection gone stale: once more, on a new one
            s.closeLater()
            s = MediaLib.openPlayerShare(ctx, src)
            try { open(s) } catch (e2: Exception) { s.closeLater(); throw e2 }
        }
        // together, only once both are open
        share = s
        file = f
        if (gen > 0) PlayerLog.w(ctx, "cache: connected again")
        f to gen
    }

    private fun open(s: MediaLib.SmbShare) =
        s.share.openFile(path, EnumSet.of(AccessMask.GENERIC_READ), null, SMB2ShareAccess.ALL, SMB2CreateDisposition.FILE_OPEN, null)

    /** The connection of generation [g] failed ([why]): the next read opens a new one (the old one closes in the background). Logged once per connection. */
    private fun dropConnection(g: Int, why: Exception) {
        synchronized(connLock) {
            if (g != gen) return
            PlayerLog.w(ctx, "cache: connection dropped: $why" + (why.cause?.let { " / $it" } ?: ""))
            val old = share
            share = null
            file = null
            gen++
            old?.closeLater()
        }
    }

    private fun close() {
        closed = true
        synchronized(lock) { lock.notifyAll() }
        synchronized(connLock) {
            val s = share
            val f = file
            share = null
            file = null
            Thread({
                try { f?.close() } catch (e: Exception) { }
                if (s != null) SharePool.give(src.id, s)
            }, "otthon-film-cache-close").apply { isDaemon = true }.start()
        }
    }

    companion object {
        const val CHUNK = 1 shl 20
        /** Blocks asked for at once. */
        private const val WORKERS = 4
        /** One request to the NAS: small enough that a slow line answers it within the 15 s timeout. */
        private const val REQUEST = 256 shl 10
        /** Blocks kept behind the reading point (MB). */
        private const val BACK = 4
        /** Files smaller than this are read straight (subtitles, small videos). */
        const val SMALLEST = 64L shl 20

        @Volatile var current: FilmCache? = null
            private set

        /** The cache of this film, started now or kept (the player started again); another film's goes. */
        @Synchronized fun of(ctx: Context, src: MediaLib.Source, path: String, size: Long): FilmCache {
            current?.let { c ->
                if (!c.closed && c.src.id == src.id && c.path == path && c.size == size) return c
                c.close()
            }
            // the old one's memory goes before the new one takes its own
            current = null
            val mb = when { hu.otthon.launcher.base.LowRam.lite -> 12; hu.otthon.launcher.base.LowRam.on -> 24; else -> 48 }
            return FilmCache(ctx.applicationContext, src, path, size, mb).also { current = it; it.start() }
        }

        /** The player leaves: the cache goes. */
        @Synchronized fun closeAll() {
            val c = current
            current = null
            c?.close()
        }
    }
}

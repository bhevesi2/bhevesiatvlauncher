package hu.otthon.launcher.media

import android.content.Context
import com.hierynomus.msdtyp.AccessMask
import com.hierynomus.mssmb2.SMB2CreateDisposition
import com.hierynomus.mssmb2.SMB2ShareAccess
import java.io.File
import java.io.IOException
import java.io.InterruptedIOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.util.EnumSet

/**
 * The film being played, read from the Network Storage ahead of the player onto the TV's own
 * storage, as far as the TV can spare (a quarter of its free space, 128 MB to 2 GB: minutes of a
 * 4K film). The player reads from here, never from the network itself, so:
 *
 * - several blocks are asked for at once ([WORKERS]): a slow or far-away NAS answers each one
 *   late, together they still come at the speed of the line;
 * - a read that fails or hangs (8 s) is asked for again on a new connection, from the same
 *   place, while the player plays on from what is already here: it does not hear of it;
 * - a short step back is already here ([BACK] MB behind the reading point are kept), and when
 *   the player starts again (a stuck decoder), nothing that was read is lost.
 *
 * The file on the TV is a ring: block n lives in slot n % slots, overwritten only once the
 * player is well past it. One film at a time: another film's cache goes when a new one starts,
 * and all of it when the player leaves.
 */
class FilmCache private constructor(
    private val ctx: Context,
    private val src: MediaLib.Source,
    private val path: String,
    val size: Long,
    private val slots: Int,
) {
    private val chunks = ((size + CHUNK - 1) / CHUNK)
    /** A file of its own: a cache that is closing may still finish a write into its file. */
    private val disk = File(ctx.cacheDir, "film-${System.nanoTime()}.cache")
    private val raf = RandomAccessFile(disk, "rw")
    private val channel = raf.channel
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

    init {
        PlayerLog.w(ctx, "cache: ${slots} MB on the TV for a ${size shr 20} MB film")
        for (i in 0 until WORKERS) Thread({ work() }, "otthon-film-cache-$i").apply { isDaemon = true; priority = Thread.NORM_PRIORITY + 1 }.start()
    }

    /** Is this the cache of that film (and still open)? */
    fun isOf(src: MediaLib.Source, path: String) = !closed && src.id == this.src.id && path == this.path

    private fun slot(c: Long) = (c % slots).toInt()
    private fun lenOf(c: Long) = minOf(CHUNK.toLong(), size - c * CHUNK).toInt()

    // ---------- the player's side ----------

    /**
     * Up to [len] bytes from [pos] into [buf]; waits for them to come (interruptible: the player
     * gives up a read at a seek). -1 past the end. An error only after a minute with nothing read.
     */
    fun read(pos: Long, buf: ByteArray, off: Int, len: Int): Int {
        if (pos >= size) return -1
        val c = pos / CHUNK
        val inChunk = (pos - c * CHUNK).toInt()
        while (true) {
            val n: Int
            synchronized(lock) {
                if (c != cursor) { cursor = c; lock.notifyAll() }
                while (held[slot(c)] != c) {
                    if (closed) throw IOException("closed")
                    if (System.currentTimeMillis() - lastProgress > 60_000) throw IOException("Can't read from the Network Storage")
                    try { lock.wait(250) } catch (e: InterruptedException) { Thread.currentThread().interrupt(); throw InterruptedIOException("seek") }
                }
                n = minOf(len, heldLen[slot(c)] - inChunk)
            }
            if (n <= 0) return -1
            channel.read(ByteBuffer.wrap(buf, off, n), slot(c).toLong() * CHUNK + inChunk)
            // still the same block (the window may have moved on while it was read)
            synchronized(lock) { if (held[slot(c)] == c) return n }
        }
    }

    /** How much of the film from the reading point on is already on the TV (bytes). */
    fun ahead(): Long = synchronized(lock) {
        var c = cursor
        var n = 0L
        while (c < chunks && held[slot(c)] == c && n < slots.toLong() * CHUNK) { n += heldLen[slot(c)]; c++ }
        n
    }

    // ---------- reading ahead ----------

    /** The next block to read, or null: from the reading point on, within the ring. */
    private fun next(): Long? {
        val end = minOf(chunks, cursor + slots - BACK)
        var c = cursor
        while (c < end) {
            if (held[slot(c)] != c && c !in inFlight) {
                inFlight.add(c)
                held[slot(c)] = -1L   // its slot is about to be written: the old block (well behind) goes
                return c
            }
            c++
        }
        return null
    }

    private fun work() {
        val buf = ByteArray(CHUNK)
        var tries = 0
        while (!closed) {
            val c = synchronized(lock) {
                next() ?: run { try { lock.wait(500) } catch (e: InterruptedException) { }; null }
            } ?: continue
            var done = false
            try {
                val got = fetch(c, buf)
                synchronized(lock) {
                    inFlight.remove(c)
                    // still wanted (a seek may have taken the window elsewhere meanwhile)
                    if (!closed && c >= cursor - BACK && c < cursor + slots - BACK) {
                        channel.write(ByteBuffer.wrap(buf, 0, got), slot(c).toLong() * CHUNK)
                        held[slot(c)] = c
                        heldLen[slot(c)] = got
                    }
                    lock.notifyAll()
                }
                lastProgress = System.currentTimeMillis()
                LibraryDataSource.read.addAndGet(got.toLong())
                tries = 0
                done = true
            } catch (e: Exception) {
                synchronized(lock) { inFlight.remove(c); lock.notifyAll() }
                if (closed) return
                tries++
                if (tries <= 3 || tries % 10 == 0) PlayerLog.w(ctx, "cache: read at ${c * CHUNK} failed (try $tries): $e" + (e.cause?.let { " / $it" } ?: ""))
                try { Thread.sleep(minOf(5_000L, 300L * tries)) } catch (ie: InterruptedException) { }
            }
            if (!done) continue
        }
    }

    /** Block [c] from the NAS into [buf]; a failure gives up the connection it was read on. */
    private fun fetch(c: Long, buf: ByteArray): Int {
        val (f, g) = connection()
        try {
            val want = lenOf(c)
            var got = 0
            while (got < want) {
                val n = f.read(buf, c * CHUNK + got, got, want - got)
                if (n <= 0) break
                got += n
            }
            if (got <= 0) throw IOException("nothing read")
            return got
        } catch (e: Exception) {
            dropConnection(g)
            throw e
        }
    }

    private fun connection(): Pair<com.hierynomus.smbj.share.File, Int> = synchronized(connLock) {
        if (closed) throw IOException("closed")
        file?.let { return it to gen }
        val s = if (gen == 0) SharePool.take(ctx, src) else MediaLib.openPlayerShare(ctx, src)
        val f = try { open(s) } catch (e: Exception) {
            // a kept connection gone stale: once more, on a new one
            s.closeLater()
            val n = MediaLib.openPlayerShare(ctx, src)
            share = n
            open(n)
        }
        if (share == null) share = s
        file = f
        if (gen > 0) PlayerLog.w(ctx, "cache: connected again")
        f to gen
    }

    private fun open(s: MediaLib.SmbShare) =
        s.share.openFile(path, EnumSet.of(AccessMask.GENERIC_READ), null, SMB2ShareAccess.ALL, SMB2CreateDisposition.FILE_OPEN, null)

    /** The connection of generation [g] failed: the next read opens a new one (the old one closes in the background). */
    private fun dropConnection(g: Int) {
        synchronized(connLock) {
            if (g != gen) return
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
        Thread({
            // the workers stop with their reads (at most a read's timeout)
            try { Thread.sleep(10_000) } catch (e: InterruptedException) { }
            try { channel.close() } catch (e: Exception) { }
            try { raf.close() } catch (e: Exception) { }
            disk.delete()
        }, "otthon-film-cache-delete").apply { isDaemon = true }.start()
    }

    companion object {
        const val CHUNK = 1 shl 20
        /** Blocks asked for at once. */
        private const val WORKERS = 4
        /** Blocks kept behind the reading point (MB). */
        private const val BACK = 32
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
            val app = ctx.applicationContext
            // left behind by a player that broke
            val busy = current?.disk
            app.cacheDir.listFiles { f -> f.name.startsWith("film-") && f.name.endsWith(".cache") && f != busy }?.forEach { it.delete() }
            val free = app.cacheDir.usableSpace
            val bytes = (free / 4).coerceIn(128L shl 20, 2048L shl 20)
            return FilmCache(app, src, path, size, (bytes / CHUNK).toInt().coerceAtLeast(BACK * 2)).also { current = it }
        }

        /** The player leaves: the cache and its file go. */
        @Synchronized fun closeAll() {
            val c = current
            current = null
            c?.close()
        }
    }
}

package hu.otthon.launcher.media

import android.content.Context
import android.net.Uri
import androidx.media3.common.C as M3
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSpec
import com.hierynomus.msdtyp.AccessMask
import com.hierynomus.mssmb2.SMB2CreateDisposition
import com.hierynomus.mssmb2.SMB2ShareAccess
import java.io.RandomAccessFile
import java.util.EnumSet
import hu.otthon.launcher.ui.C

/**
 * Reads a file of the library for the player: from a NAS share (otthon://<source>/<path>, through
 * the same SMB library as the wallpapers) or from a USB drive (file://). Reads in blocks of 1 MB
 * and asks for the next block while the player is still taking the current one, so a 4K film
 * does not wait on the network for every read. The NAS connection stays open between reads and
 * seeks (a seek opens the file again, not the share: no new login each time).
 */
class LibraryDataSource(private val ctx: Context) : BaseDataSource(true) {
    private var uri: Uri? = null
    private var sourceId: String? = null
    private var src: MediaLib.Source? = null
    private var path: String? = null
    private var share: MediaLib.SmbShare? = null
    private var smbFile: com.hierynomus.smbj.share.File? = null
    private var local: RandomAccessFile? = null
    private var position = 0L
    private var remaining = 0L
    private var size = 0L
    private var block = ByteArray(BLOCK)
    private var spare = ByteArray(BLOCK)
    private var blockAt = -1L
    private var blockLen = 0
    /** The next block, being read while the current one is used. */
    private var ahead: java.util.concurrent.Future<Int>? = null
    private var aheadAt = -1L

    override fun open(spec: DataSpec): Long {
        transferInitializing(spec)
        uri = spec.uri
        val u = spec.uri
        if (u.scheme == "otthon") {
            val src = MediaLib.sources(ctx).firstOrNull { it.id == u.host } ?: throw java.io.IOException("No source ${u.host}")
            val path = Uri.decode(u.encodedPath?.removePrefix("/") ?: "")
            sourceId = src.id
            this.src = src
            this.path = path
            var s = SharePool.take(ctx, src)
            val f = try { openOn(s, path) } catch (e: Exception) {
                // the kept connection may have gone stale (the NAS slept): once more, on a new one
                s.closeLater()
                s = MediaLib.openPlayerShare(ctx, src)
                openOn(s, path)
            }
            share = s
            smbFile = f
            size = f.fileInformation.standardInformation.endOfFile
        } else {
            val f = RandomAccessFile(u.path ?: throw java.io.IOException("No path"), "r")
            local = f
            size = f.length()
        }
        position = spec.position
        remaining = if (spec.length != M3.LENGTH_UNSET.toLong()) spec.length else size - spec.position
        if (remaining < 0) throw java.io.EOFException()
        blockAt = -1L
        transferStarted(spec)
        return remaining
    }

    private fun openOn(s: MediaLib.SmbShare, path: String) =
        s.share.openFile(path, EnumSet.of(AccessMask.GENERIC_READ), null, SMB2ShareAccess.ALL, SMB2CreateDisposition.FILE_OPEN, null)

    /**
     * Reads [block] from [at]. A read that fails (the NAS dropped the connection, a read timed
     * out) is tried again on a new connection, up to three times, before the player hears of it:
     * a short break in the network should not show at all.
     */
    private fun readNow(at: Long): Int {
        var tries = 0
        while (true) {
            try {
                return (smbFile ?: throw java.io.IOException("closed")).read(block, at, 0, block.size)
            } catch (e: Exception) {
                if (interrupted(e)) throw e   // the player gave up this read itself (a seek): no retry
                tries++
                PlayerLog.w(ctx, "read at $at failed (try $tries): $e" + (e.cause?.let { " / $it" } ?: ""))
                if (tries > 3) throw java.io.IOException("Can't read from the Network Storage", e)
                try { Thread.sleep(250L * tries) } catch (ie: InterruptedException) { throw e }
                try { reconnect() } catch (re: Exception) { PlayerLog.w(ctx, "reconnect failed: $re") }
            }
        }
    }

    private fun interrupted(e: Throwable): Boolean {
        if (Thread.currentThread().isInterrupted) return true
        var c: Throwable? = e
        while (c != null) { if (c is InterruptedException || c is java.io.InterruptedIOException && c !is java.net.SocketTimeoutException) return true; c = c.cause }
        return false
    }

    /** A new connection and the file opened again on it (the old one is not kept). */
    private fun reconnect() {
        // the old one is closed in the background: on a dropped connection that waited 20 s each time
        val old = share
        val oldFile = smbFile
        smbFile = null
        share = null
        Thread({ try { oldFile?.close() } catch (e: Exception) { }; old?.close() }, "otthon-smb-close").apply { isDaemon = true }.start()
        val s = MediaLib.openPlayerShare(ctx, src ?: throw java.io.IOException("No source"))
        share = s
        smbFile = openOn(s, path ?: "")
        PlayerLog.w(ctx, "connected again")
    }

    /** Makes [block] hold the bytes from [at]: the block read ahead if it is that one, else read now. */
    private fun fill(at: Long): Int {
        val a = ahead
        ahead = null
        var got = -1
        if (a != null) {
            val ready = try { a.get() } catch (e: InterruptedException) {
                // the player gave up this read (a seek): the read ahead goes on writing into spare
                // without us, so spare is left to it and a new one is taken
                abandon(a)
                Thread.currentThread().interrupt()
                throw java.io.InterruptedIOException("seek")
            } catch (e: Exception) {
                PlayerLog.w(ctx, "read ahead at $aheadAt failed: ${e.cause ?: e}")
                -1
            }   // also waits for it to stop writing into spare
            if (aheadAt == at && ready > 0) {
                val t = block; block = spare; spare = t
                got = ready
            }
        }
        if (got <= 0) got = readNow(at)
        if (got <= 0) return got
        val f = smbFile ?: return got
        blockAt = at
        blockLen = got
        read.addAndGet(got.toLong())
        val next = at + got
        if (next < size) {
            aheadAt = next
            val buf = spare
            ahead = reader.submit<Int> { f.read(buf, next, 0, buf.size) }
        }
        return got
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (remaining == 0L) return M3.RESULT_END_OF_INPUT
        val want = minOf(length.toLong(), remaining).toInt()
        val n: Int
        val f = smbFile
        if (f != null) {
            if (blockAt < 0 || position < blockAt || position >= blockAt + blockLen) {
                if (fill(position) <= 0) return M3.RESULT_END_OF_INPUT
            }
            val inBlock = (position - blockAt).toInt()
            n = minOf(want, blockLen - inBlock)
            System.arraycopy(block, inBlock, buffer, offset, n)
        } else {
            val l = local ?: return M3.RESULT_END_OF_INPUT
            l.seek(position)
            n = l.read(buffer, offset, want)
            if (n <= 0) return M3.RESULT_END_OF_INPUT
            read.addAndGet(n.toLong())
        }
        position += n
        remaining -= n
        bytesTransferred(n)
        return n
    }

    override fun getUri(): Uri? = uri

    /**
     * A read ahead that is no longer waited for may still be writing into [spare]: that buffer is
     * left to it and the next read ahead gets a new one. (Sharing it was how, after a few seeks,
     * the bytes of an old read could land in the middle of the new one: the film stuck loading.)
     */
    private fun abandon(a: java.util.concurrent.Future<Int>) {
        if (!a.isDone) spare = ByteArray(BLOCK)
    }

    override fun close() {
        // the block being read ahead finishes first: its file is closed next. A seek closes this
        // on the player's interrupted thread, where waiting stops at once: then it is abandoned.
        ahead?.let { a ->
            try { a.get(5, java.util.concurrent.TimeUnit.SECONDS) }
            catch (e: InterruptedException) { Thread.currentThread().interrupt() }
            catch (e: Exception) { }
            abandon(a)
        }
        ahead = null
        // on a dropped connection closing the file would only wait for its timeout (a seek would wait with it)
        if (share?.alive != false) try { smbFile?.close() } catch (e: Exception) { }
        // the share is kept for the next open (a seek, the next episode)
        share?.let { s -> sourceId?.let { id -> SharePool.give(id, s) } ?: s.close() }
        try { local?.close() } catch (e: Exception) { }
        smbFile = null
        share = null
        local = null
        if (uri != null) transferEnded()
        uri = null
    }

    companion object {
        private const val BLOCK = 1 shl 20
        private val reader = java.util.concurrent.Executors.newCachedThreadPool { r -> Thread(r, "otthon-read-ahead").apply { isDaemon = true } }
        /** Bytes read from the files so far, for the speed shown while buffering. */
        val read = java.util.concurrent.atomic.AtomicLong()

        /** The address the player reads an item from. */
        fun uriOf(source: MediaLib.Source, path: String): Uri =
            if (source.kind == "usb") Uri.fromFile(java.io.File(path))
            else Uri.parse("otthon://${source.id}/" + Uri.encode(path, "\\"))
    }
}

/**
 * One open connection per NAS source in the player's process. Opening a share means a connection
 * and a login, which took the most time of a seek; now the file is opened on a kept share.
 */
object SharePool {
    private val idle = HashMap<String, MediaLib.SmbShare>()

    fun take(ctx: Context, src: MediaLib.Source): MediaLib.SmbShare {
        val kept = synchronized(this) { idle.remove(src.id) }
        if (kept != null) {
            if (kept.alive) return kept
            kept.closeLater()
        }
        return MediaLib.openPlayerShare(ctx, src)
    }

    fun give(id: String, s: MediaLib.SmbShare) {
        if (!s.alive) { s.closeLater(); return }
        val extra = synchronized(this) { if (idle.containsKey(id)) s else { idle[id] = s; null } }
        extra?.closeLater()
    }

    fun closeAll() {
        val all = synchronized(this) { idle.values.toList().also { idle.clear() } }
        all.forEach { it.close() }
    }
}

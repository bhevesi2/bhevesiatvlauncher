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
 * the same SMB library as the wallpapers) or from a USB drive (file://). A film is read through
 * [FilmCache]: ahead of the player, into memory, several requests at once, a failed read
 * asked for again below the player. Small files (subtitles) are read straight, a block at a time.
 */
class LibraryDataSource(private val ctx: Context) : BaseDataSource(true) {
    private var uri: Uri? = null
    private var sourceId: String? = null
    private var src: MediaLib.Source? = null
    private var path: String? = null
    private var cache: FilmCache? = null
    private var share: MediaLib.SmbShare? = null
    private var smbFile: com.hierynomus.smbj.share.File? = null
    private var local: RandomAccessFile? = null
    private var position = 0L
    private var remaining = 0L
    private var size = 0L
    private var block = ByteArray(0)
    private var blockAt = -1L
    private var blockLen = 0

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
            // the film being played: its cache knows its size, no need to ask the NAS at every seek
            val kept = FilmCache.current?.takeIf { it.isOf(src, path) }
            if (kept != null) {
                cache = kept
                size = kept.size
            } else {
                var s = SharePool.take(ctx, src)
                val f = try { openOn(s, path) } catch (e: Exception) {
                    // the kept connection may have gone stale (the NAS slept): once more, on a new one
                    s.closeLater()
                    s = MediaLib.openPlayerShare(ctx, src)
                    try { openOn(s, path) } catch (e2: Exception) { s.closeLater(); throw e2 }
                }
                size = try { f.fileInformation.standardInformation.endOfFile } catch (e: Exception) { s.closeLater(); throw e }
                if (size >= FilmCache.SMALLEST) {
                    try { f.close() } catch (e: Exception) { }
                    SharePool.give(src.id, s)
                    cache = FilmCache.of(ctx, src, path, size)
                } else {
                    share = s
                    smbFile = f
                }
            }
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

    /** A small file's block from [at], read now (tried again three times on a new connection). */
    private fun fill(at: Long): Int {
        if (block.isEmpty()) block = ByteArray(SMALL_BLOCK)
        var tries = 0
        while (true) {
            try {
                val got = (smbFile ?: throw java.io.IOException("closed")).read(block, at, 0, block.size)
                if (got > 0) { blockAt = at; blockLen = got; read.addAndGet(got.toLong()) }
                return got
            } catch (e: Exception) {
                // the player gave this read up (a seek, leaving): not the network's fault, no new connection for it
                if (Thread.currentThread().isInterrupted || interrupted(e)) throw java.io.InterruptedIOException("seek")
                tries++
                PlayerLog.w(ctx, "read at $at failed (try $tries): $e")
                if (tries > 3) throw java.io.IOException("Can't read from the Network Storage", e)
                try { Thread.sleep(250L * tries) } catch (ie: InterruptedException) { throw java.io.InterruptedIOException("seek") }
                val old = share
                share = null
                smbFile = null
                old?.closeLater()
                val s = MediaLib.openPlayerShare(ctx, src ?: throw java.io.IOException("No source"))
                share = s
                smbFile = openOn(s, path ?: "")
            }
        }
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (remaining == 0L) return M3.RESULT_END_OF_INPUT
        val want = minOf(length.toLong(), remaining).toInt()
        val n: Int
        val c = cache
        if (c != null) {
            n = c.read(position, buffer, offset, want)
            if (n <= 0) return M3.RESULT_END_OF_INPUT
        } else if (smbFile != null) {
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
        consumed.addAndGet(n.toLong())
        position += n
        remaining -= n
        bytesTransferred(n)
        return n
    }

    override fun getUri(): Uri? = uri

    override fun close() {
        // the film's cache stays (a seek opens it again at once); it goes when the player leaves
        cache = null
        if (share?.alive != false) try { smbFile?.close() } catch (e: Exception) { }
        share?.let { s -> sourceId?.let { id -> SharePool.give(id, s) } ?: s.closeLater() }
        try { local?.close() } catch (e: Exception) { }
        smbFile = null
        share = null
        local = null
        if (uri != null) transferEnded()
        uri = null
    }

    companion object {
        /** smbj wraps the interruption in its own exceptions and clears the thread's flag. */
        internal fun interrupted(e: Throwable): Boolean =
            generateSequence(e) { it.cause }.take(8).any { it is InterruptedException || (it is java.io.InterruptedIOException && it !is java.net.SocketTimeoutException) }

        private const val SMALL_BLOCK = 256 shl 10
        /** Bytes read from the NAS / USB so far, for the speed shown. */
        val read = java.util.concurrent.atomic.AtomicLong()
        /** Bytes the player has taken so far (with the cache reading ahead, not the same as [read]). */
        val consumed = java.util.concurrent.atomic.AtomicLong()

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

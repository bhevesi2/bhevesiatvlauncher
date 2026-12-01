package hu.otthon.launcher.media

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.media3.common.C as M3
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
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
                s.close()
                s = MediaLib.openShare(ctx, src)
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
                if (tries > 3) throw java.io.IOException("Can't read from the NAS", e)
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
        try { smbFile?.close() } catch (e: Exception) { }
        smbFile = null
        try { share?.close() } catch (e: Exception) { }
        share = null
        val s = MediaLib.openShare(ctx, src ?: throw java.io.IOException("No source"))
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
            val ready = try { a.get() } catch (e: Exception) {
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

    override fun close() {
        // the block being read ahead finishes first: its file is closed next
        try { ahead?.get(5, java.util.concurrent.TimeUnit.SECONDS) } catch (e: Exception) { }
        ahead = null
        try { smbFile?.close() } catch (e: Exception) { }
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
            if (try { kept.share.isConnected() } catch (e: Exception) { false }) return kept
            kept.close()
        }
        return MediaLib.openShare(ctx, src)
    }

    fun give(id: String, s: MediaLib.SmbShare) {
        val extra = synchronized(this) { if (idle.containsKey(id)) s else { idle[id] = s; null } }
        extra?.close()
    }

    fun closeAll() {
        val all = synchronized(this) { idle.values.toList().also { idle.clear() } }
        all.forEach { it.close() }
    }
}

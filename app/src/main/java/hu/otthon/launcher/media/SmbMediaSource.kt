package hu.otthon.launcher.media

import android.media.MediaDataSource
import com.hierynomus.msdtyp.AccessMask
import com.hierynomus.mssmb2.SMB2CreateDisposition
import com.hierynomus.mssmb2.SMB2ShareAccess
import java.util.EnumSet

/**
 * A film on the Network Storage read for Android's own readers (the frame grabber, the sound
 * meter): only the parts they ask for, never more than [budget] bytes, and nothing once
 * [stopped] says so (a film starting). Closes the connection with itself.
 */
class SmbMediaSource(private val share: MediaLib.SmbShare, path: String, private val budget: Long, private val stopped: () -> Boolean) : MediaDataSource() {
    private val file = share.share.openFile(path, EnumSet.of(AccessMask.GENERIC_READ), null, SMB2ShareAccess.ALL, SMB2CreateDisposition.FILE_OPEN, null)
    private val length = file.fileInformation.standardInformation.endOfFile
    @Volatile var read = 0L
        private set

    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
        if (stopped() || position >= length) return -1
        if (read > budget) throw java.io.IOException("read enough of it")
        val n = file.read(buffer, position, offset, minOf(size.toLong(), length - position).toInt())
        if (n > 0) read += n
        return n
    }

    override fun getSize() = length

    override fun close() {
        try { file.close() } catch (e: Exception) { }
        share.close()
    }
}

package hu.otthon.launcher.media

import android.content.Context
import com.hierynomus.msdtyp.AccessMask
import com.hierynomus.mssmb2.SMB2CreateDisposition
import com.hierynomus.mssmb2.SMB2ShareAccess
import java.security.MessageDigest
import java.util.EnumSet

/** Small files on the Network Storage's shares: what the TVs keep there for each other (the hidden .meta folder), subtitles. */
object Nas {
    const val META = ".meta"

    /** The SMB sources by share: one .meta folder for all the sources on a share. */
    fun byShare(ctx: Context): Map<String, List<MediaLib.Source>> =
        MediaLib.sources(ctx).filter { it.kind == "smb" }.groupBy { (it.host + "\\" + it.share).lowercase() }

    /** null: there is no such file. */
    fun read(s: MediaLib.SmbShare, path: String, most: Long = 32L shl 20): ByteArray? {
        if (!s.share.fileExists(path)) return null
        return s.share.openFile(path, EnumSet.of(AccessMask.GENERIC_READ), null, SMB2ShareAccess.ALL, SMB2CreateDisposition.FILE_OPEN, null).use { f ->
            if (f.fileInformation.standardInformation.endOfFile > most) null else f.inputStream.use { it.readBytes() }
        }
    }

    /** Written whole over what was there; [fresh]: only when there is nothing yet (else an exception). */
    fun write(s: MediaLib.SmbShare, path: String, bytes: ByteArray, fresh: Boolean = false) {
        val how = if (fresh) SMB2CreateDisposition.FILE_CREATE else SMB2CreateDisposition.FILE_OVERWRITE_IF
        s.share.openFile(path, EnumSet.of(AccessMask.GENERIC_WRITE), null, SMB2ShareAccess.ALL, how, null).use { f -> f.outputStream.use { it.write(bytes) } }
    }

    fun folder(s: MediaLib.SmbShare, path: String) {
        var at = ""
        for (part in path.split('\\')) {
            at = if (at.isEmpty()) part else "$at\\$part"
            if (!s.share.folderExists(at)) s.share.mkdir(at)
        }
    }

    fun hash(s: String): String = MessageDigest.getInstance("SHA-1").digest(s.toByteArray()).take(12).joinToString("") { "%02x".format(it) }
}

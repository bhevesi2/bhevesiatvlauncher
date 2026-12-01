package hu.otthon.launcher.storage

import android.content.Context
import com.hierynomus.msfscc.FileAttributes
import java.io.File
import hu.otthon.launcher.media.MediaLib

/**
 * Where the file manager reads from: the USB drives or a share on the NAS. [Storage] picks one for
 * a place ([Storage.files]); nothing else knows which it is. Background thread.
 */
interface FileSource {
    /** What is in [dir]; "" is the top (for USB: the list of drives). Unsorted. */
    fun list(dir: String): List<Storage.Entry>

    /** The bytes of a file, or null when it is bigger than [max]. */
    fun read(path: String, max: Long): ByteArray?
}

/** The TV's USB drives; a path is an absolute path. */
class UsbFiles(private val ctx: Context) : FileSource {
    override fun list(dir: String): List<Storage.Entry> {
        if (dir.isEmpty()) return MediaLib.usbRoots(ctx).map { Storage.Entry(it.name, it.absolutePath, true, 0L, it.lastModified()) }
        return (File(dir).listFiles() ?: emptyArray()).filter { !Storage.SKIP.containsMatchIn(it.name) }
            .map { Storage.Entry(it.name, it.absolutePath, it.isDirectory, if (it.isDirectory) 0L else it.length(), it.lastModified()) }
    }

    override fun read(path: String, max: Long): ByteArray? = File(path).takeIf { it.length() <= max }?.readBytes()
}

/** A Windows (SMB) share; a path is inside the share, with backslashes. */
class SmbFiles(private val src: MediaLib.Source, private val password: String) : FileSource {
    override fun list(dir: String): List<Storage.Entry> {
        val out = ArrayList<Storage.Entry>()
        MediaLib.openShareWith(src, password).use { s ->
            for (f in s.share.list(dir.replace('/', '\\'))) {
                val name = f.fileName
                if (name == "." || name == ".." || Storage.SKIP.containsMatchIn(name)) continue
                val isDir = (f.fileAttributes and FileAttributes.FILE_ATTRIBUTE_DIRECTORY.value) != 0L
                out.add(Storage.Entry(name, if (dir.isEmpty()) name else "$dir\\$name", isDir, if (isDir) 0L else f.endOfFile, f.lastWriteTime.toEpochMillis()))
            }
        }
        return out
    }

    override fun read(path: String, max: Long): ByteArray? {
        MediaLib.openShareWith(src, password).use { s ->
            s.share.openFile(path, java.util.EnumSet.of(com.hierynomus.msdtyp.AccessMask.GENERIC_READ), null,
                com.hierynomus.mssmb2.SMB2ShareAccess.ALL, com.hierynomus.mssmb2.SMB2CreateDisposition.FILE_OPEN, null).use { f ->
                if (f.fileInformation.standardInformation.endOfFile > max) return null
                return f.inputStream.use { it.readBytes() }
            }
        }
    }
}

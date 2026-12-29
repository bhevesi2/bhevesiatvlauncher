package hu.otthon.launcher.media

import android.content.Context
import com.hierynomus.msdtyp.AccessMask
import com.hierynomus.mssmb2.SMB2CreateDisposition
import com.hierynomus.mssmb2.SMB2ShareAccess
import hu.otthon.launcher.core.Chapter
import hu.otthon.launcher.core.Chapters
import hu.otthon.launcher.core.Lang
import hu.otthon.launcher.core.Reads
import java.io.RandomAccessFile
import java.util.EnumSet

/** Small parts of a film's file, wherever it is. Background threads only. */
object FilmFiles {
    /** [work] with a reader of the file and its length. */
    fun <T> open(ctx: Context, src: MediaLib.Source, path: String, work: (Reads, Long) -> T): T {
        if (src.kind == "usb") RandomAccessFile(path, "r").use { f ->
            return work({ at, size ->
                f.seek(at)
                val b = ByteArray(size)
                var n = 0
                while (n < size) { val k = f.read(b, n, size - n); if (k <= 0) break; n += k }
                if (n == size) b else b.copyOf(n)
            }, f.length())
        }
        MediaLib.openShare(ctx, src).use { s ->
            s.share.openFile(path, EnumSet.of(AccessMask.GENERIC_READ), null, SMB2ShareAccess.ALL, SMB2CreateDisposition.FILE_OPEN, null).use { f ->
                return work({ at, size ->
                    val b = ByteArray(size)
                    var n = 0
                    while (n < size) { val k = f.read(b, at + n, n, size - n); if (k <= 0) break; n += k }
                    if (n == size) b else b.copyOf(n)
                }, f.fileInformation.standardInformation.endOfFile)
            }
        }
    }

    /** The film's chapters; none when its kind has none here, or it cannot be read now. */
    fun chapters(ctx: Context, src: MediaLib.Source, path: String): List<Chapter> {
        if (path.substringAfterLast('.', "").lowercase() !in setOf("mkv", "webm", "mk3d")) return emptyList()
        return try {
            open(ctx, src, path) { file, _ -> Chapters.mkv(file, if (Lang.hu) "hun" else "eng") }
        } catch (e: Exception) {
            android.util.Log.w("OtthonMedia", "chapters: $e")
            emptyList()
        }
    }
}

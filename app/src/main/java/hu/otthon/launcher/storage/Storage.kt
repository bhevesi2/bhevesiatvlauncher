package hu.otthon.launcher.storage

import android.content.Context
import com.hierynomus.msfscc.FileAttributes
import org.json.JSONObject
import java.io.File
import hu.otthon.launcher.base.Config
import hu.otthon.launcher.base.ConfigStore
import hu.otthon.launcher.games.Games
import hu.otthon.launcher.media.MediaLib
import hu.otthon.launcher.base.Prefs
import hu.otthon.launcher.base.Schema
import hu.otthon.launcher.ui.label

/**
 * Every place the launcher reads files from, in one list: the library's folders (on the NAS and
 * the USB drives), the wallpapers' folder and the games' folder. Each is still kept where its
 * part keeps it (the library's list, config.json's "nas", the games' setting); this is the one
 * place to see, check and change them all, and to look inside them ([FilesActivity]).
 */
object Storage {
    enum class Use(val word: String) { LIBRARY("Library"), WALLPAPERS("Wallpapers"), GAMES("Games") }

    /**
     * A place: [key] names it ("lib:<id>", "nas", "games", "usb"); [src] is where it is, in the
     * library's terms (a USB place has kind "usb").
     */
    data class Place(val key: String, val use: Use, val src: MediaLib.Source) {
        val smb get() = src.kind == "smb"
        val server get() = if (smb) src.host.lowercase() else "usb"
        val label get() = if (smb) "\\\\${src.host}\\${src.share}" + (if (src.path.isBlank()) "" else "\\" + src.path.replace('/', '\\')) else "USB"
    }

    const val NAS = "nas"
    const val GAMES = "games"
    const val USB = "usb"

    fun all(ctx: Context, cfg: Config = Config.load(ctx)): List<Place> {
        val out = ArrayList<Place>()
        for (s in MediaLib.sources(ctx)) {
            out.add(if (s.kind == "usb") Place(USB, Use.LIBRARY, s) else Place("lib:" + s.id, Use.LIBRARY, s))
        }
        cfg.nas?.let { n -> out.add(Place(NAS, Use.WALLPAPERS, MediaLib.Source(NAS, "Wallpapers", "smb", n.host, n.share, n.path, n.user))) }
        Games.place(ctx)?.let { g -> out.add(Place(GAMES, Use.GAMES, g)) }
        return out
    }

    fun find(ctx: Context, key: String): Place? = all(ctx).firstOrNull { it.key == key }

    fun password(ctx: Context, p: Place): String = when (p.use) {
        Use.WALLPAPERS -> Config.load(ctx).nas?.password ?: ""
        else -> MediaLib.password(ctx, p.src.id)
    }

    /** Can [p] be read with [password]? null when it can, else why not. Background thread. */
    fun check(ctx: Context, p: Place, password: String = password(ctx, p)): String? =
        if (!p.smb) (if (MediaLib.usbRoots(ctx).isEmpty()) "No USB drive found" else null) else MediaLib.test(ctx, p.src, password)

    /** [p] at a new address (host, share, folder) and sign-in; [password] null keeps the kept one. */
    fun save(ctx: Context, p: Place, host: String, share: String, path: String, user: String, password: String?) {
        val path0 = path.trim('/', '\\')
        when (p.use) {
            Use.LIBRARY -> {
                MediaLib.saveSources(ctx, MediaLib.sources(ctx).map {
                    if (it.id == p.src.id) it.copy(host = host, share = share, path = path0, user = user) else it
                })
                if (password != null) MediaLib.setPassword(ctx, p.src.id, password)
            }
            Use.GAMES -> Games.setPlace(ctx, p.src.copy(host = host, share = share, path = path0, user = user), password)
            Use.WALLPAPERS -> {
                ConfigStore.edit(ctx) { r ->
                    val o = r.optJSONObject("nas") ?: JSONObject().also { r.put("nas", it) }
                    o.put("host", host).put("share", share).put("path", path0).put("user", user)
                    if (password != null) o.put("password", password)
                }
                Prefs.of(ctx).edit().putLong("nas_list_at", 0L).apply()
            }
        }
    }

    /** The other places on the same NAS with the same user: a new password is likely theirs too. */
    fun sameLogin(ctx: Context, p: Place): List<Place> =
        all(ctx).filter { it.key != p.key && it.smb && it.server == p.server && it.src.user.equals(p.src.user, true) }

    /** Takes [p] off the list: a library folder leaves the library, the wallpapers' and the games' folder are forgotten. */
    fun remove(ctx: Context, p: Place) {
        when (p.use) {
            Use.LIBRARY -> {
                MediaLib.saveSources(ctx, MediaLib.sources(ctx).filter { it.id != p.src.id })
                MediaLib.setPassword(ctx, p.src.id, "")
            }
            Use.GAMES -> Games.setPlace(ctx, null, null)
            Use.WALLPAPERS -> ConfigStore.edit(ctx) { r -> r.remove(Schema.NAS) }
        }
    }

    /** One thing in a folder. [path] is from the share's root (or the drive's root, for USB). */
    data class Entry(val name: String, val path: String, val dir: Boolean, val size: Long, val modified: Long)

    private val SKIP = Regex("^[.@#]|^\\\$RECYCLE|^System Volume Information$", RegexOption.IGNORE_CASE)

    /**
     * What is in [dir] of [p] (folders first, then files, by name); for USB, [dir] is an absolute
     * path, or "" for the list of drives. Background thread.
     */
    fun list(ctx: Context, p: Place, dir: String): List<Entry> {
        val out = ArrayList<Entry>()
        if (!p.smb) {
            if (dir.isEmpty()) {
                for (r in MediaLib.usbRoots(ctx)) out.add(Entry(r.name, r.absolutePath, true, 0L, r.lastModified()))
                return out
            }
            for (f in File(dir).listFiles() ?: emptyArray()) {
                if (SKIP.containsMatchIn(f.name)) continue
                out.add(Entry(f.name, f.absolutePath, f.isDirectory, if (f.isDirectory) 0L else f.length(), f.lastModified()))
            }
        } else {
            MediaLib.openShareWith(p.src, password(ctx, p)).use { s ->
                for (f in s.share.list(dir.replace('/', '\\'))) {
                    val name = f.fileName
                    if (name == "." || name == ".." || SKIP.containsMatchIn(name)) continue
                    val isDir = (f.fileAttributes and FileAttributes.FILE_ATTRIBUTE_DIRECTORY.value) != 0L
                    out.add(Entry(name, if (dir.isEmpty()) name else "$dir\\$name", isDir, if (isDir) 0L else f.endOfFile, f.lastWriteTime.toEpochMillis()))
                }
            }
        }
        return out.sortedWith(compareBy({ !it.dir }, { it.name.lowercase() }))
    }

    /** The bytes of a file (a picture to show), at most [max] of them. Background thread. */
    fun read(ctx: Context, p: Place, path: String, max: Long = 40L shl 20): ByteArray? {
        if (!p.smb) return File(path).takeIf { it.length() <= max }?.readBytes()
        MediaLib.openShareWith(p.src, password(ctx, p)).use { s ->
            s.share.openFile(path, java.util.EnumSet.of(com.hierynomus.msdtyp.AccessMask.GENERIC_READ), null,
                com.hierynomus.mssmb2.SMB2ShareAccess.ALL, com.hierynomus.mssmb2.SMB2CreateDisposition.FILE_OPEN, null).use { f ->
                if (f.fileInformation.standardInformation.endOfFile > max) return null
                return f.inputStream.use { it.readBytes() }
            }
        }
    }

    /** The kind of a file by its name: "video", "picture" or "". */
    fun kind(name: String): String {
        val ext = name.substringAfterLast('.', "").lowercase()
        return when (ext) {
            in MediaLib.VIDEO -> "video"
            "jpg", "jpeg", "png", "webp", "gif", "bmp", "heic" -> "picture"
            else -> ""
        }
    }

    fun size(b: Long): String = when {
        b >= 1L shl 30 -> String.format(java.util.Locale.US, "%.1f GB", b / (1L shl 30).toDouble())
        b >= 1L shl 20 -> String.format(java.util.Locale.US, "%.1f MB", b / (1L shl 20).toDouble())
        b >= 1L shl 10 -> "${b shr 10} kB"
        else -> "$b B"
    }
}

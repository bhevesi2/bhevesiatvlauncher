package hu.otthon.launcher.media

import android.content.Context
import android.net.Uri
import androidx.media3.common.MimeTypes
import java.io.File

/** The subtitle files beside a film (.srt, .hu.srt, .ass, .vtt with its name), and those downloaded for it, for both players. */
object Sidecars {
    class Sidecar(val name: String, val mime: String, val uri: Uri) {
        /** "hu", "en"… from a name like Film.hu.srt; null when it does not say. */
        val language: String? get() {
            val words = name.lowercase().split('.').dropLast(1).takeLast(2)
            return LANGUAGES.entries.firstOrNull { (_, says) -> words.any { it in says } }?.key
        }
    }

    private val LANGUAGES = mapOf("hu" to setOf("hu", "hun", "hungarian", "magyar"), "en" to setOf("en", "eng", "english"), "de" to setOf("de", "ger", "deu"))

    fun mime(name: String): String? = when (name.substringAfterLast('.').lowercase()) {
        "srt" -> MimeTypes.APPLICATION_SUBRIP
        "ass", "ssa" -> MimeTypes.TEXT_SSA
        "vtt" -> MimeTypes.TEXT_VTT
        else -> null
    }

    /** The folder on the Network Storage for a film's downloaded subtitles that could not be put beside it. */
    internal fun own(src: MediaLib.Source, path: String) = NasStore.SUBTITLES + "\\" + Nas.hash(src.id + "|" + path.lowercase())

    /** The subtitle files that start with the name of [path]. Background thread. */
    fun find(ctx: Context, src: MediaLib.Source, path: String): List<Sidecar> {
        val sep = if (src.kind == "usb") '/' else '\\'
        val dir = path.substringBeforeLast(sep, "")
        val base = path.substringAfterLast(sep).substringBeforeLast('.').lowercase()
        val names: List<String> = try {
            if (src.kind == "usb") File(dir).list()?.toList() ?: emptyList()
            else MediaLib.openShare(ctx, src).use { s -> s.share.list(dir).map { f -> f.fileName } }
        } catch (e: Exception) { emptyList() }
        val beside = names.filter { n -> n.lowercase().startsWith(base) }.mapNotNull { n ->
            mime(n)?.let { Sidecar(n, it, LibraryDataSource.uriOf(src, if (dir.isEmpty()) n else "$dir$sep$n")) }
        }
        val apart = own(src, path)
        val more = NasStore.list(ctx, apart).orEmpty()
        val at = if (more.isEmpty()) null else NasStore.source(ctx)
        return beside + more.mapNotNull { f -> if (at == null) null else mime(f.name)?.let { Sidecar(f.name, it, LibraryDataSource.uriOf(at, "${Nas.META}\\$apart\\${f.name}")) } }
    }

    /**
     * Keeps a downloaded subtitle: beside the film as Film.hu.srt (never over a file that is
     * there: Film.2.hu.srt…), or in the launcher's own folder on the Network Storage where the film's
     * cannot be written. Returns its name; an exception when it cannot be kept.
     */
    fun keep(ctx: Context, src: MediaLib.Source, path: String, language: String, ext: String, bytes: ByteArray): String {
        val sep = if (src.kind == "usb") '/' else '\\'
        val base = path.substringBeforeLast('.')
        fun names() = (1..20).asSequence().map { n -> base + (if (n > 1) ".$n" else "") + ".$language.$ext" }
        try {
            if (src.kind == "usb") {
                val f = names().map { File(it) }.first { !it.exists() }
                f.writeBytes(bytes)
                return f.name
            }
            MediaLib.openShare(ctx, src).use { s ->
                val name = names().first { !s.share.fileExists(it) }
                Nas.write(s, name, bytes, fresh = true)
                return name.substringAfterLast(sep)
            }
        } catch (e: Exception) {
            android.util.Log.w("OtthonMedia", "the subtitle cannot be put beside the film: $e")
        }
        val there = NasStore.list(ctx, own(src, path)).orEmpty().map { it.name }
        val name = names().map { it.substringAfterLast(sep) }.first { it !in there }
        if (!NasStore.write(ctx, own(src, path), name, bytes)) throw java.io.IOException("The Network Storage cannot be written")
        return name
    }
}

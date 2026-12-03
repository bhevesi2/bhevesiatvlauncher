package hu.otthon.launcher.media

import android.content.Context
import androidx.media3.common.MimeTypes

/** The subtitle files beside a film (.srt, .hu.srt, .ass, .vtt with its name), for both players. */
object Sidecars {
    /** The subtitle files beside [path] that start with its name. Background thread. */
    fun find(ctx: Context, src: MediaLib.Source, path: String): List<Pair<String, String>> {
        val sep = if (src.kind == "usb") '/' else '\\'
        val dir = path.substringBeforeLast(sep, "")
        val base = path.substringAfterLast(sep).substringBeforeLast('.').lowercase()
        val names: List<String> = try {
            if (src.kind == "usb") java.io.File(dir).list()?.toList() ?: emptyList()
            else MediaLib.openShare(ctx, src).use { s -> s.share.list(dir).map { f -> f.fileName } }
        } catch (e: Exception) { emptyList() }
        return names.filter { n -> n.lowercase().startsWith(base) }.mapNotNull { n ->
            val mime = when (n.substringAfterLast('.').lowercase()) {
                "srt" -> MimeTypes.APPLICATION_SUBRIP
                "ass", "ssa" -> MimeTypes.TEXT_SSA
                "vtt" -> MimeTypes.TEXT_VTT
                else -> null
            } ?: return@mapNotNull null
            Pair(if (dir.isEmpty()) n else "$dir$sep$n", mime)
        }
    }
}

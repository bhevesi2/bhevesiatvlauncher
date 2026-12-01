package hu.otthon.launcher.media

import android.content.Context

/**
 * Who tells the film library what a title is ([Tmdb], [OpenData]). The library asks them in turn
 * ([MediaLib.metadata]) and knows nothing else of them, so a test can put its own in their place.
 */
interface MetadataSource {
    /** The title's id, or null when this source does not know it. IOException: not reachable now. */
    fun find(ctx: Context, series: Boolean, title: String, year: Int?, lang: String): Long?

    /** Its details into the library's database (a source that keeps them while finding needs nothing here). */
    fun fetch(ctx: Context, series: Boolean, id: Long, lang: String) {}
}

package hu.otthon.launcher.media

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import hu.otthon.launcher.base.Secrets

/**
 * The film library's lookups on TMDB (themoviedb.org), with the key from the settings (an API key
 * or a Read Access Token). Finds a title's id, then keeps its details, cast and episodes in the
 * library's database.
 */
object Tmdb : MetadataSource {
    fun key(ctx: Context): String = Secrets.get(ctx, "tmdb_key")

    fun hasKey(ctx: Context): Boolean = key(ctx).isNotBlank()

    private const val API = "https://api.themoviedb.org/3"
    const val IMAGES = "https://image.tmdb.org/t/p/"

    private fun tmdb(ctx: Context, path: String, params: Map<String, String>): JSONObject? {
        val key = key(ctx).ifBlank { return null }
        val bearer = key.length > 40
        val q = params.entries.joinToString("&") { "${it.key}=" + URLEncoder.encode(it.value, "UTF-8") } +
            (if (bearer) "" else "&api_key=$key")
        val c = URL("$API$path?$q").openConnection() as HttpURLConnection
        return try {
            c.connectTimeout = 8000
            c.readTimeout = 15000
            if (bearer) c.setRequestProperty("Authorization", "Bearer $key")
            c.setRequestProperty("Accept", "application/json")
            if (c.responseCode != 200) null else JSONObject(c.inputStream.bufferedReader().readText())
        } finally {
            c.disconnect()
        }
    }

    /** Is the key right? A short answer for the settings page. */
    fun check(ctx: Context): String = try {
        if (tmdb(ctx, "/configuration", emptyMap()) != null) "OK" else "The key was not accepted"
    } catch (e: Exception) { e.message ?: "TMDB not reachable" }

    override fun find(ctx: Context, series: Boolean, title: String, year: Int?, lang: String): Long? {
        val params = HashMap<String, String>()
        params["query"] = title
        params["language"] = lang
        if (year != null) params[if (series) "first_air_date_year" else "year"] = year.toString()
        var r = tmdb(ctx, if (series) "/search/tv" else "/search/movie", params)?.optJSONArray("results")
        if ((r == null || r.length() == 0) && year != null) {
            params.remove("year"); params.remove("first_air_date_year")
            r = tmdb(ctx, if (series) "/search/tv" else "/search/movie", params)?.optJSONArray("results")
        }
        return r?.optJSONObject(0)?.optLong("id")?.takeIf { it > 0 }
    }

    override fun fetch(ctx: Context, series: Boolean, id: Long, lang: String) {
        val j = tmdb(ctx, (if (series) "/tv/" else "/movie/") + id, mapOf("language" to lang, "append_to_response" to "credits")) ?: return
        // an empty Hungarian overview: the English one
        var overview = j.optString("overview")
        if (overview.isBlank() && lang != "en-US") overview = tmdb(ctx, (if (series) "/tv/" else "/movie/") + id, mapOf("language" to "en-US"))?.optString("overview") ?: ""
        val genres = j.optJSONArray("genres")?.let { a -> (0 until a.length()).joinToString(", ") { a.optJSONObject(it).optString("name") } } ?: ""
        val cast = j.optJSONObject("credits")?.optJSONArray("cast")?.let { a -> (0 until minOf(8, a.length())).joinToString(", ") { a.optJSONObject(it).optString("name") } } ?: ""
        val date = j.optString(if (series) "first_air_date" else "release_date")
        val runtime = if (series) j.optJSONArray("episode_run_time")?.optInt(0) ?: 0 else j.optInt("runtime")
        MediaLib.Db.of(ctx).writableDatabase.insertWithOnConflict("titles", null, ContentValues().apply {
            put("tmdb", id); put("series", if (series) 1 else 0)
            put("title", j.optString(if (series) "name" else "title")); put("original", j.optString(if (series) "original_name" else "original_title"))
            put("overview", overview); date.take(4).toIntOrNull()?.let { put("year", it) }
            put("rating", j.optDouble("vote_average", 0.0)); put("genres", genres); put("cast_", cast)
            put("poster", j.optString("poster_path").ifBlank { null }); put("backdrop", j.optString("backdrop_path").ifBlank { null })
            put("runtime", runtime); put("fetched", System.currentTimeMillis())
        }, SQLiteDatabase.CONFLICT_REPLACE)
        if (series) {
            // the episodes' names and pictures, season by season (only the seasons there are files of)
            val seasons = MediaLib.Db.of(ctx).readableDatabase.rawQuery("SELECT DISTINCT season FROM files WHERE series = 1 AND (tmdb = ? OR tmdb IS NULL)", arrayOf(id.toString())).use { c ->
                val l = ArrayList<Int>(); while (c.moveToNext()) if (!c.isNull(0)) l.add(c.getInt(0)); l
            }
            for (s in seasons) {
                val sj = tmdb(ctx, "/tv/$id/season/$s", mapOf("language" to lang)) ?: continue
                val eps = sj.optJSONArray("episodes") ?: continue
                for (k in 0 until eps.length()) {
                    val e = eps.optJSONObject(k) ?: continue
                    MediaLib.Db.of(ctx).writableDatabase.insertWithOnConflict("episodes", null, ContentValues().apply {
                        put("show", id); put("season", s); put("episode", e.optInt("episode_number"))
                        put("name", e.optString("name")); put("overview", e.optString("overview")); put("still", e.optString("still_path").ifBlank { null })
                    }, SQLiteDatabase.CONFLICT_REPLACE)
                }
            }
        }
    }
}

package hu.otthon.launcher.media

import android.content.Context
import hu.otthon.launcher.base.Secrets
import hu.otthon.launcher.core.FilmHash
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * Subtitles from opensubtitles.com, with the owner's own key and account (Settings › Library):
 * the site gives a few downloads a day to a free account. Asked for from the player, by the
 * film's TMDB number and its file's fingerprint, only when somebody chooses it there.
 */
object OpenSubtitles {
    private const val API = "https://api.opensubtitles.com/api/v1"
    /** The site wants a program's name with every question. */
    private const val AGENT = "TvLauncher v1.0"

    /** Why it did not work, in words for the screen. */
    class Trouble(message: String) : Exception(message)

    class Hit(val file: Long, val language: String, val release: String, val downloads: Int, val exact: Boolean, val ai: Boolean)

    fun key(ctx: Context) = Secrets.get(ctx, "opensubtitles_key")
    fun user(ctx: Context) = Secrets.get(ctx, "opensubtitles_user")
    fun ready(ctx: Context) = key(ctx).isNotBlank() && user(ctx).isNotBlank() && Secrets.get(ctx, "opensubtitles_password").isNotBlank()
    fun hasPassword(ctx: Context) = Secrets.get(ctx, "opensubtitles_password").isNotBlank()
    fun setKey(ctx: Context, v: String) = Secrets.put(ctx, "opensubtitles_key", v.trim())
    fun setUser(ctx: Context, v: String) = Secrets.put(ctx, "opensubtitles_user", v.trim())
    fun setPassword(ctx: Context, v: String) = Secrets.put(ctx, "opensubtitles_password", v)

    private class Answer(val code: Int, val json: JSONObject)

    private fun ask(ctx: Context, base: String, path: String, body: JSONObject? = null, token: String? = null): Answer {
        val c = URL(base + path).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 10_000
            c.readTimeout = 20_000
            c.setRequestProperty("Api-Key", key(ctx))
            c.setRequestProperty("User-Agent", AGENT)
            c.setRequestProperty("Accept", "application/json")
            if (token != null) c.setRequestProperty("Authorization", "Bearer $token")
            if (body != null) {
                c.requestMethod = "POST"
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json")
                c.outputStream.use { it.write(body.toString().toByteArray()) }
            }
            val code = c.responseCode
            val text = (if (code < 400) c.inputStream else c.errorStream)?.use { it.bufferedReader().readText() } ?: ""
            return Answer(code, try { JSONObject(text) } catch (e: org.json.JSONException) { JSONObject() })
        } catch (e: IOException) {
            throw Trouble("OpenSubtitles does not answer.")
        } finally {
            c.disconnect()
        }
    }

    private fun check(a: Answer): JSONObject = when (a.code) {
        in 200..299 -> a.json
        401 -> throw Trouble("OpenSubtitles did not accept the user name or the password.")
        403 -> throw Trouble("OpenSubtitles did not accept the key.")
        406 -> throw Trouble("No more subtitles can be downloaded today.")
        429 -> throw Trouble("Too many questions to OpenSubtitles: try again in a minute.")
        else -> throw Trouble("OpenSubtitles does not answer.")
    }

    /** The token of this sign-in and the address the site wants it used at. */
    private fun login(ctx: Context): Pair<String, String> {
        val j = check(ask(ctx, API, "/login", JSONObject().put("username", user(ctx)).put("password", Secrets.get(ctx, "opensubtitles_password"))))
        val host = j.optString("base_url").removePrefix("https://").trimEnd('/')
        // only the site's own addresses get the key and the token
        val base = if (host == "opensubtitles.com" || host.endsWith(".opensubtitles.com")) "https://$host/api/v1" else API
        return j.optString("token").ifBlank { throw Trouble("OpenSubtitles did not accept the user name or the password.") } to base
    }

    /** Are the key and the account right? Null when they are, else why not. */
    fun check(ctx: Context): String? = try { login(ctx); null } catch (e: Trouble) { e.message }

    /** What there is for a film or an episode: the exact file's first, then by [languages] in their order, the most downloaded first. */
    fun search(ctx: Context, src: MediaLib.Source, item: MediaLib.Item, tmdb: Long, languages: List<String>): List<Hit> {
        val hash = try { FilmFiles.open(ctx, src, item.path) { file, size -> FilmHash.of(file, size) } } catch (e: Exception) { null }
        val q = java.util.TreeMap<String, String>()
        q["languages"] = languages.sorted().joinToString(",")
        if (hash != null) q["moviehash"] = hash
        val episode = item.series && item.season != null && item.episode != null
        if (episode) { q["season_number"] = item.season.toString(); q["episode_number"] = item.episode.toString() }
        if (tmdb > 0) q[if (item.series) "parent_tmdb_id" else "tmdb_id"] = tmdb.toString() else q["query"] = item.title.lowercase()
        val j = check(ask(ctx, API, "/subtitles?" + q.entries.joinToString("&") { it.key + "=" + URLEncoder.encode(it.value, "UTF-8") }))
        return hits(j, languages)
    }

    internal fun hits(j: JSONObject, languages: List<String>): List<Hit> {
        val data = j.optJSONArray("data") ?: return emptyList()
        return (0 until data.length()).mapNotNull { data.optJSONObject(it)?.optJSONObject("attributes") }.mapNotNull { a ->
            // one file each: a film cut in two parts has no use here
            val files = a.optJSONArray("files")?.takeIf { it.length() == 1 } ?: return@mapNotNull null
            val f = files.optJSONObject(0)?.optLong("file_id")?.takeIf { it > 0 } ?: return@mapNotNull null
            Hit(f, a.optString("language").lowercase(), a.optString("release").ifBlank { files.optJSONObject(0).optString("file_name") }.trim(),
                a.optInt("download_count"), a.optBoolean("moviehash_match"), a.optBoolean("ai_translated") || a.optBoolean("machine_translated"))
        }.sortedWith(compareBy<Hit> { languages.indexOf(it.language).let { i -> if (i < 0) 99 else i } }.thenBy { !it.exact }.thenBy { it.ai }.thenByDescending { it.downloads }).take(40)
    }

    /** Downloads one and keeps it for the film; returns its file's name and how many downloads are left today (-1: not told). */
    fun download(ctx: Context, src: MediaLib.Source, item: MediaLib.Item, hit: Hit): Pair<String, Int> {
        val (token, base) = login(ctx)
        val j = check(ask(ctx, base, "/download", JSONObject().put("file_id", hit.file).put("sub_format", "srt"), token))
        val link = j.optString("link")
        if (!link.startsWith("https://")) throw Trouble("No more subtitles can be downloaded today.")
        val c = URL(link).openConnection() as HttpURLConnection
        val bytes = try {
            c.connectTimeout = 10_000
            c.readTimeout = 20_000
            c.setRequestProperty("User-Agent", AGENT)
            if (c.responseCode != 200) throw Trouble("The subtitle could not be downloaded.")
            c.inputStream.use { s ->
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(16_384)
                while (true) { val n = s.read(buf); if (n < 0) break; out.write(buf, 0, n); if (out.size() > 4 shl 20) throw Trouble("The subtitle could not be downloaded.") }
                out.toByteArray()
            }
        } catch (e: IOException) { throw Trouble("The subtitle could not be downloaded.") } finally { c.disconnect() }
        if (bytes.size < 20) throw Trouble("The subtitle could not be downloaded.")
        return Sidecars.keep(ctx, src, item.path, hit.language.take(2).filter { it.isLetter() }.ifBlank { "xx" }, "srt", bytes) to j.optInt("remaining", -1)
    }
}

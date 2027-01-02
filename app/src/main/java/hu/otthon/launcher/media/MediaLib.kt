package hu.otthon.launcher.media

import hu.otthon.launcher.base.MemoryGuard
import hu.otthon.launcher.core.Scan
import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.hierynomus.msfscc.FileAttributes
import com.hierynomus.smbj.SMBClient
import com.hierynomus.smbj.SmbConfig
import com.hierynomus.smbj.auth.AuthenticationContext
import com.hierynomus.smbj.connection.Connection
import com.hierynomus.smbj.session.Session
import com.hierynomus.smbj.share.DiskShare
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.TimeUnit
import hu.otthon.launcher.base.Bg
import hu.otthon.launcher.base.Config
import hu.otthon.launcher.base.CrashLog
import hu.otthon.launcher.core.Lang
import hu.otthon.launcher.base.LowRam
import hu.otthon.launcher.MediaActivity
import hu.otthon.launcher.base.Prefs
import hu.otthon.launcher.base.Secrets
import hu.otthon.launcher.ui.label

/**
 * The film and series library: where the files are (shares on the NAS, USB drives plugged into
 * the TV), what they are (read from their names, then looked up on TMDB), and how far each has
 * been watched. Kept in a small database on the TV (media.db); the posters and backdrops are kept
 * in the TV's cache.
 */
object MediaLib {

    // ---------- the sources ----------

    /**
     * A place to look for films and series: a Windows (SMB) share on a NAS, or every USB drive
     * plugged in. [kind] is "smb" or "usb". The password is kept with the other secrets on the TV.
     */
    data class Source(val id: String, val name: String, val kind: String, val host: String, val share: String, val path: String, val user: String) {
        val label get() = if (kind == "usb") "USB" else "\\\\$host\\$share" + (if (path.isBlank()) "" else "\\" + path.replace('/', '\\'))

        fun toJson(): JSONObject = JSONObject().put("id", id).put("name", name).put("kind", kind)
            .put("host", host).put("share", share).put("path", path).put("user", user)

        companion object {
            fun from(o: JSONObject): Source? {
                val id = o.optString("id").ifBlank { return null }
                return Source(id, o.optString("name"), o.optString("kind", "smb"), o.optString("host").trim(),
                    o.optString("share").trim(), o.optString("path").trim().trim('/', '\\'), o.optString("user"))
            }
        }
    }

    /**
     * A network path as typed: \\\\NAS\\Filmek\\4K, //NAS/Filmek, smb://NAS/Filmek/4K or NAS/Filmek.
     * The host, the share, and the folder inside it; null when there is no share in it.
     */
    fun parsePath(input: String): Triple<String, String, String>? {
        val t = input.trim().removePrefix("smb:").replace('\\', '/').trim('/')
        val parts = t.split('/').filter { it.isNotBlank() }
        if (parts.size < 2) return null
        return Triple(parts[0], parts[1], parts.drop(2).joinToString("/"))
    }

    /** Can the share be read with these? null when it can, else why not, in a few words. Background thread. */
    fun test(ctx: Context, src: Source, password: String): String? = try {
        openShareWith(src, password).use { it.share.list(src.path.replace('/', '\\')) }
        null
    } catch (e: Exception) {
        val m = e.toString()
        when {
            m.contains("LOGON_FAILURE", true) || m.contains("ACCESS_DENIED", true) -> "Wrong user name or password"
            m.contains("BAD_NETWORK_NAME", true) -> "No share named ${src.share}"
            m.contains("OBJECT_NAME_NOT_FOUND", true) || m.contains("OBJECT_PATH_NOT_FOUND", true) -> "No folder ${src.path}"
            else -> "Can't reach ${src.host}"
        }
    }

    const val SOURCES = "media_sources"

    /** The folders as text, for carrying a TV's settings across a reinstall ([hu.otthon.launcher.base.Carry]). */
    fun sourcesJson(ctx: Context): String = JSONArray(sources(ctx).map { it.toJson() }).toString()

    /** Carried folders taken in (an empty or unreadable list changes nothing). */
    fun takeSourcesJson(ctx: Context, text: String) {
        val list = parseSources(text) ?: return
        if (list.isNotEmpty()) saveSources(ctx, list)
    }

    /**
     * The Network Storage folders live in a file of their own (with a spare copy), not in the
     * shared settings: those are written by several of the launcher's processes (the button
     * service, the player, the music player), and one with an old copy of them in memory could
     * write it back over the folders (the living room TV lost them so, 2026-12). Written whole or
     * not at all, read from the file every time.
     */
    private fun sourcesFile(ctx: Context) = File(ctx.filesDir, "media_sources.json")

    private fun parseSources(text: String?): List<Source>? = try {
        if (text == null) null else {
            val a = JSONArray(text)
            (0 until a.length()).mapNotNull { a.optJSONObject(it)?.let(Source::from) }
        }
    } catch (e: Exception) { null }

    fun sources(ctx: Context): List<Source> {
        val f = sourcesFile(ctx)
        val spare = File(f.path + ".bak")
        try { if (f.exists()) parseSources(f.readText())?.let { return it } } catch (e: Exception) { }
        try { if (spare.exists()) parseSources(spare.readText())?.let { return it } } catch (e: Exception) { }
        // before the file: the shared settings (moved into the file at the next change)
        val old = parseSources(Prefs.of(ctx).getString(SOURCES, null)) ?: return emptyList()
        if (old.isNotEmpty()) try { Prefs.of(ctx).locked { if (!f.exists()) writeSources(ctx, old) } } catch (e: Exception) { CrashLog.note(e, "sources") }
        return old
    }

    private fun writeSources(ctx: Context, list: List<Source>) {
        val f = sourcesFile(ctx)
        val text = JSONArray(list.map { it.toJson() }).toString()
        try {
            if (f.exists() && parseSources(f.readText()) != null) {
                val spare = File(f.path + ".bak.tmp")
                f.copyTo(spare, overwrite = true)
                if (!spare.renameTo(File(f.path + ".bak"))) spare.delete()
            }
        } catch (e: Exception) { }
        val tmp = File(f.path + ".tmp")
        java.io.FileOutputStream(tmp).use { out -> out.write(text.toByteArray()); out.fd.sync() }
        if (!tmp.renameTo(f)) { f.writeText(text); tmp.delete() }
    }

    /** False when the list could not be written (a full disk): said by the caller, never a crash. */
    fun saveSources(ctx: Context, list: List<Source>): Boolean {
        val ok = try { Prefs.of(ctx).locked { writeSources(ctx, list) }; true } catch (e: Exception) { CrashLog.note(e, "sources"); false }
        if (ok) hideOrphans(ctx, list)
        return ok
    }

    /**
     * The files of folders no longer in the list (taken off, or taken off and added again, which
     * gives the folder a new id) are hidden: they could not be played, and a folder added again
     * would show each film twice. Its files come back when the folder does.
     */
    fun hideOrphans(ctx: Context, list: List<Source> = sources(ctx)) {
        try {
            val ids = list.map { it.id }
            val db = Db.of(ctx).writableDatabase
            if (ids.isEmpty()) db.execSQL("UPDATE files SET seen = 0 WHERE seen = 1")
            else db.execSQL("UPDATE files SET seen = 0 WHERE seen = 1 AND source NOT IN (${ids.joinToString(",") { "?" }})", ids.toTypedArray())
        } catch (e: Exception) {
            android.util.Log.w("OtthonMedia", "can't hide the files of folders gone", e)
        }
    }

    @Volatile private var orphansChecked = false

    fun password(ctx: Context, id: String): String = Secrets.get(ctx, "media_pw_$id")
    fun setPassword(ctx: Context, id: String, pw: String) = Secrets.put(ctx, "media_pw_$id", pw)

    fun setTmdbKey(ctx: Context, key: String) {
        Secrets.put(ctx, "tmdb_key", key.trim())
        if (key.isBlank()) return
        // with a key, what TVmaze and Wikipedia gave (negative ids) and what nobody found are asked of TMDB again
        try {
            val db = Db.of(ctx).writableDatabase
            db.execSQL("UPDATE files SET tmdb = NULL WHERE tmdb < 0")
            db.execSQL("DELETE FROM misses")
        } catch (e: Exception) { }
    }

    // ---------- what a file is, from its name (no Android here: tested) ----------

    // the old kinds too (RealMedia, ASF, DivX, VOB, FLV…): the VLC engine plays them
    val VIDEO = setOf("mkv", "mp4", "m4v", "avi", "mov", "ts", "m2ts", "mts", "webm", "wmv", "asf", "mpg", "mpeg", "m2v",
        "vob", "divx", "xvid", "rm", "rmvb", "flv", "f4v", "ogm", "3gp")

    /** What the name says: a film (title, year) or an episode (series title, season, episode). */
    data class Guess(val series: Boolean, val title: String, val year: Int?, val season: Int?, val episode: Int?,
                     val uhd: Boolean, val hdr: Boolean, val dv: Boolean)

    private val EPISODE = Regex("(?i)\\bS(\\d{1,2})[ ._-]?E(\\d{1,3})\\b|\\b(\\d{1,2})x(\\d{2,3})\\b")
    private val YEAR = Regex("(?<![0-9])(19[2-9][0-9]|20[0-4][0-9])(?![0-9])")
    private val JUNK = Regex(
        "(?i)\\b(2160p|1080p|720p|480p|4k|uhd|hdr10\\+?|hdr|dv|dovi|dolby[ ._-]?vision|x264|x265|h\\.?264|h\\.?265|hevc|avc|" +
            "bluray|blu-ray|bdrip|brrip|remux|web[ ._-]?dl|webrip|web|hdtv|dvdrip|dvd|amzn|nf|dsnp|hmax|atvp|" +
            "aac|ac3|eac3|ddp?5\\.1|dts(-hd)?|truehd|atmos|10bit|8bit|proper|repack|extended|unrated|hun|eng|multi|" +
            "sub|subs|dual|imax)\\b.*"
    )

    fun guess(path: String): Guess {
        val file = path.replace('\\', '/').substringAfterLast('/')
        val base = file.substringBeforeLast('.')
        val folder = path.replace('\\', '/').substringBeforeLast('/', "").substringAfterLast('/')
        val low = base.lowercase()
        val uhd = Regex("(?i)2160p|\\b4k\\b|uhd").containsMatchIn(base)
        val dv = Regex("(?i)\\bdv\\b|dovi|dolby[ ._-]?vision").containsMatchIn(base)
        val hdr = dv || Regex("(?i)hdr").containsMatchIn(base)
        val ep = EPISODE.find(base)
        if (ep != null) {
            val season = (ep.groupValues[1].ifBlank { ep.groupValues[3] }).toInt()
            val episode = (ep.groupValues[2].ifBlank { ep.groupValues[4] }).toInt()
            var title = clean(base.substring(0, ep.range.first))
            // "S01E02.mkv" in a folder named after the series (or after its season)
            if (title.isBlank()) {
                val parent = path.replace('\\', '/').split('/').dropLast(1).reversed()
                    .firstOrNull { !Regex("(?i)^(season|évad|evad|s)[ ._-]?\\d+$").matches(it.trim()) } ?: ""
                title = clean(parent)
            }
            val year = YEAR.find(title)?.value?.toInt()
            return Guess(true, clean(title.replace(YEAR, "")), year, season, episode, uhd, hdr, dv)
        }
        // a film: the title runs up to the year (or to the first technical word)
        var y: Int? = null
        var at = base.length
        Scan.each(YEAR, base) { m -> if (m.start() > 0) { y = m.group().toInt(); at = m.start() } }
        var title = base.substring(0, at)
        title = clean(title)
        if (title.length < 2 && folder.isNotBlank()) title = clean(folder.replace(YEAR, ""))
        return Guess(false, title, y, null, null, uhd, hdr, dv || low.contains(".dv."))
    }

    private fun clean(s: String): String = s
        .replace(Regex("\\[[^\\]]*\\]|\\{[^\\}]*\\}"), " ")
        .replace(Regex("[._]"), " ")
        .replace(JUNK, " ")
        .replace(Regex("[()\\-]+\\s*$"), " ")
        .replace(Regex("\\s+"), " ")
        .trim(' ', '-', '(', ')')

    // ---------- the database ----------

    class Db(ctx: Context) : SQLiteOpenHelper(ctx.applicationContext, "media.db", null, 1) {
        init {
            // the launcher and the player (a process of its own) use it at once: with a write-ahead
            // log, a scan writing does not lock out the player saving where it got to
            setWriteAheadLoggingEnabled(true)
        }

        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL(
                "CREATE TABLE files (id INTEGER PRIMARY KEY, source TEXT, path TEXT, size INTEGER, mtime INTEGER, " +
                    "series INTEGER, title TEXT, year INTEGER, season INTEGER, episode INTEGER, uhd INTEGER, hdr INTEGER, dv INTEGER, " +
                    "tmdb INTEGER, added INTEGER, position INTEGER DEFAULT 0, duration INTEGER DEFAULT 0, watched INTEGER DEFAULT 0, " +
                    "played INTEGER DEFAULT 0, seen INTEGER DEFAULT 1, UNIQUE(source, path))"
            )
            db.execSQL(
                "CREATE TABLE titles (tmdb INTEGER, series INTEGER, title TEXT, original TEXT, overview TEXT, year INTEGER, " +
                    "rating REAL, genres TEXT, cast_ TEXT, poster TEXT, backdrop TEXT, runtime INTEGER, fetched INTEGER, " +
                    "PRIMARY KEY(tmdb, series))"
            )
            db.execSQL("CREATE TABLE episodes (show INTEGER, season INTEGER, episode INTEGER, name TEXT, overview TEXT, still TEXT, PRIMARY KEY(show, season, episode))")
            db.execSQL("CREATE TABLE misses (key TEXT PRIMARY KEY, at INTEGER)")
        }

        override fun onUpgrade(db: SQLiteDatabase, old: Int, new: Int) {}

        /**
         * The tables that came later, made where they are missing: the database's number stays, so
         * that an older launcher can still open it.
         */
        override fun onOpen(db: SQLiteDatabase) {
            if (db.isReadOnly) return
            // when a file's position or "watched" was last changed (for the other TVs)
            db.execSQL("CREATE TABLE IF NOT EXISTS changed (id INTEGER PRIMARY KEY, at INTEGER NOT NULL)")
            // what the film's page shows beside the basics: the drawn title, the cast with photos, the collection
            db.execSQL("CREATE TABLE IF NOT EXISTS extras (tmdb INTEGER, series INTEGER, logo TEXT, people TEXT, collection INTEGER, collection_name TEXT, PRIMARY KEY(tmdb, series))")
        }

        companion object {
            @Volatile private var one: Db? = null
            fun of(ctx: Context): Db = one ?: synchronized(this) { one ?: Db(ctx).also { one = it } }
        }
    }

    /** A film or a series, as shown in the library. */
    data class Title(
        val key: String, val series: Boolean, val tmdb: Long, val title: String, val original: String, val overview: String,
        val year: Int?, val rating: Double, val genres: String, val cast: String, val poster: String?, val backdrop: String?,
        val runtime: Int, val uhd: Boolean, val hdr: Boolean, val dv: Boolean, val added: Long, val played: Long,
        val position: Long, val duration: Long, val watched: Boolean, val files: Int,
        /** The title as it is drawn on the film's own posters (a see-through picture), when TMDB has it. */
        val logo: String? = null,
        val people: List<Person> = emptyList(),
        /** The series of films it belongs to (TMDB's collection), 0: none. */
        val collection: Long = 0, val collectionName: String = "",
        val genreList: List<String> = genres.split(", ").filter { it.isNotBlank() },
    ) {
        /** Its length in minutes: of the file when that is known, else of the film. */
        val minutes: Int get() = if (duration > 0) ((duration + 30_000) / 60_000).toInt() else runtime
        val going: Boolean get() = position > 0 && !watched
        val left: Int get() = if (going && duration > position) ((duration - position + 59_999) / 60_000).toInt() else 0

        fun film() = hu.otthon.launcher.core.Film(key, title, series, year, rating, genreList, cast.split(", ").filter { it.isNotBlank() },
            minutes, added, played, watched, going, left, uhd, hdr || dv, collection)
    }

    /** Somebody who plays in it: name, part, photo (a TMDB path). */
    data class Person(val name: String, val part: String, val photo: String?)

    internal fun people(json: String?): List<Person> = try {
        if (json.isNullOrBlank()) emptyList() else JSONArray(json).let { a ->
            (0 until a.length()).mapNotNull { a.optJSONObject(it) }.map { Person(it.optString("n"), it.optString("p"), it.optString("f").ifBlank { null }) }
        }
    } catch (e: org.json.JSONException) { emptyList() }

    /** One file: a film's file or an episode. */
    /** The files played last, seen to the end or not: likely to be opened again. */
    fun lastPlayed(ctx: Context, n: Int): List<Item> =
        Db.of(ctx).readableDatabase.rawQuery("SELECT id FROM files WHERE seen = 1 AND played > 0 ORDER BY played DESC LIMIT $n", null)
            .use { c -> generateSequence { if (c.moveToNext()) c.getLong(0) else null }.toList() }.mapNotNull { item(ctx, it) }

    data class Item(
        val id: Long, val source: String, val path: String, val series: Boolean, val title: String, val season: Int?, val episode: Int?,
        val position: Long, val duration: Long, val watched: Boolean, val name: String?, val overview: String?, val still: String?,
    )

    /**
     * Every film and series, newest first; a series is one title with its episodes counted. The
     * pictures no film database had are filled from the film's own frames ([Frames]), unless [raw].
     * [only]: just the films of these folders (the kids profile's), all when null.
     */
    fun titles(ctx: Context, limit: Int = 0, raw: Boolean = false, only: Set<String>? = null): List<Title> {
        // once in each run: the films of folders taken off before this was looked after
        if (!orphansChecked) { orphansChecked = true; hideOrphans(ctx) }
        val db = Db.of(ctx).readableDatabase
        val out = ArrayList<Title>()
        db.rawQuery(
            "SELECT f.series, COALESCE(f.tmdb, 0), MIN(f.title), MIN(f.year), MAX(f.uhd), MAX(f.hdr), MAX(f.dv), MAX(f.added), MAX(f.played), " +
                "MAX(CASE WHEN f.position > 0 AND f.watched = 0 THEN f.position ELSE 0 END), MAX(f.duration), MIN(f.watched), COUNT(*), " +
                "t.title, t.original, t.overview, t.year, t.rating, t.genres, t.cast_, t.poster, t.backdrop, t.runtime, " +
                "x.logo, x.people, x.collection, x.collection_name " +
                "FROM files f LEFT JOIN titles t ON t.tmdb = f.tmdb AND t.series = f.series " +
                "LEFT JOIN extras x ON x.tmdb = f.tmdb AND x.series = f.series WHERE f.seen = 1 " + sourceFilter(only) +
                "GROUP BY f.series, CASE WHEN f.tmdb IS NULL THEN f.title ELSE f.tmdb END ORDER BY MAX(f.added) DESC" +
                (if (limit > 0) " LIMIT $limit" else ""), only?.toTypedArray()
        ).use { c ->
            while (c.moveToNext()) {
                val series = c.getInt(0) == 1
                val tmdb = c.getLong(1)
                val fileTitle = c.getString(2) ?: ""
                out.add(Title(
                    key = (if (series) "s:" else "m:") + (if (tmdb != 0L) tmdb.toString() else fileTitle),
                    series = series, tmdb = tmdb,
                    title = c.getString(13) ?: fileTitle, original = c.getString(14) ?: "", overview = c.getString(15) ?: "",
                    year = if (!c.isNull(16)) c.getInt(16) else if (!c.isNull(3)) c.getInt(3) else null,
                    rating = if (c.isNull(17)) 0.0 else c.getDouble(17), genres = c.getString(18) ?: "", cast = c.getString(19) ?: "",
                    poster = c.getString(20), backdrop = c.getString(21), runtime = if (c.isNull(22)) 0 else c.getInt(22),
                    uhd = c.getInt(4) == 1, hdr = c.getInt(5) == 1, dv = c.getInt(6) == 1, added = c.getLong(7), played = c.getLong(8),
                    position = c.getLong(9), duration = c.getLong(10), watched = c.getInt(11) == 1, files = c.getInt(12),
                    logo = c.getString(23)?.ifBlank { null }, people = people(c.getString(24)),
                    collection = if (c.isNull(25)) 0L else c.getLong(25), collectionName = c.getString(26) ?: "",
                ))
            }
        }
        return if (raw) out else out.map { Frames.fill(ctx, it) }
    }

    /** The newest file's id in the library (ids only grow: a file found later has a larger one); 0 when empty. */
    fun lastFileId(ctx: Context): Long = try {
        Db.of(ctx).readableDatabase.rawQuery("SELECT MAX(id) FROM files", null).use { c ->
            if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else 0L
        }
    } catch (e: Exception) { 0L }

    /** A file found deleted from its folder (by a player): out of the library at once, not at the next scan. */
    fun forget(ctx: Context, id: Long) {
        try { Db.of(ctx).writableDatabase.execSQL("UPDATE files SET seen = 0 WHERE id = ?", arrayOf<Any>(id)) } catch (e: Exception) { }
    }

    /** Is the file still in its folder? true when it cannot be told (the NAS not reachable). Background thread. */
    fun exists(ctx: Context, src: Source, path: String): Boolean = try {
        if (src.kind == "usb") File(path).exists() else openShare(ctx, src).use { it.share.fileExists(path) }
    } catch (e: Exception) { true }

    /** An error that says the file is gone (on the NAS or the USB drive). */
    fun gone(e: Throwable?): Boolean = generateSequence(e) { it.cause }.any {
        it is java.io.FileNotFoundException || it.toString().contains("OBJECT_NAME_NOT_FOUND") || it.toString().contains("OBJECT_PATH_NOT_FOUND")
    }

    /** When a file was last changed, as the last scan saw it (0 when not known). */
    fun mtime(ctx: Context, id: Long): Long = try {
        Db.of(ctx).readableDatabase.rawQuery("SELECT mtime FROM files WHERE id = ?", arrayOf(id.toString())).use { c ->
            if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else 0L
        }
    } catch (e: Exception) { 0L }

    /** " AND f.source IN (?, ?) " for [only] (an empty set: none at all); "" for every folder. */
    private fun sourceFilter(only: Set<String>?): String = when {
        only == null -> " "
        only.isEmpty() -> " AND 0 "
        else -> " AND f.source IN (" + only.joinToString(",") { "?" } + ") "
    }

    /** The one to play next of a title's [items]: begun, else the first not watched, else the first. */
    fun next(items: List<Item>): Int = items.indexOfFirst { it.position > 0 && !it.watched }.takeIf { it >= 0 } ?: items.indexOfFirst { !it.watched }.takeIf { it >= 0 } ?: 0

    /** The files of a title: a film's file(s), or a series' episodes in order; [only] as in [titles]. */
    fun items(ctx: Context, t: Title, only: Set<String>? = null): List<Item> {
        val db = Db.of(ctx).readableDatabase
        // a title found anywhere (TMDB: positive id, TVmaze or Wikipedia: negative) by its id, else by its name
        val where = if (t.tmdb != 0L) "f.tmdb = ? AND f.series = ?" else "f.title = ? AND f.series = ?"
        val arg = if (t.tmdb != 0L) t.tmdb.toString() else t.title
        val out = ArrayList<Item>()
        db.rawQuery(
            "SELECT f.id, f.source, f.path, f.series, f.title, f.season, f.episode, f.position, f.duration, f.watched, e.name, e.overview, e.still " +
                "FROM files f LEFT JOIN episodes e ON e.show = f.tmdb AND e.season = f.season AND e.episode = f.episode " +
                "WHERE $where AND f.seen = 1" + sourceFilter(only) + "ORDER BY f.season, f.episode, f.path",
                arrayOf(arg, if (t.series) "1" else "0") + (only?.toTypedArray() ?: emptyArray())
        ).use { c ->
            while (c.moveToNext()) out.add(Item(c.getLong(0), c.getString(1), c.getString(2), c.getInt(3) == 1, c.getString(4) ?: "",
                if (c.isNull(5)) null else c.getInt(5), if (c.isNull(6)) null else c.getInt(6), c.getLong(7), c.getLong(8), c.getInt(9) == 1,
                c.getString(10), c.getString(11), c.getString(12)))
        }
        return out
    }

    /** The library's id of a file (its source and its path as the scan found it), or null when it is not in the library. */
    fun idOf(ctx: Context, source: String, path: String): Long? = try {
        Db.of(ctx).readableDatabase.rawQuery("SELECT id FROM files WHERE source = ? AND path = ? AND seen = 1", arrayOf(source, path)).use { c ->
            if (c.moveToFirst()) c.getLong(0) else null
        }
    } catch (e: Exception) { null }

    /** The newest titles, for the home screen's "New in the library" row. */
    fun newest(ctx: Context, max: Int): List<Title> = try { titles(ctx, max) } catch (e: Exception) { emptyList() }

    /**
     * The home screen's "New in the library" row: the titles added in the last two months, the
     * newest first, each opening its page in the library. null when there are none. Background thread.
     */
    fun newRow(ctx: Context): Reco.Row? {
        val since = System.currentTimeMillis() - 60L * 24 * 3600_000L
        val list = newest(ctx, 15).filter { it.added >= since }
        if (list.isEmpty()) return null
        return Reco.Row(LIBRARY_ROW, ctx.packageName, "New in the library", programs(ctx, list), null)
    }

    /** These titles as cards, each opening its page in the library. */
    fun programs(ctx: Context, list: List<Title>): List<Reco.Program> =
        list.mapIndexed { i, t ->
            val wide = t.backdrop
            fun address(p: String, size: String) = when {
                Frames.isFrame(p) -> p
                p.startsWith("http") -> p
                else -> IMAGES + size + p
            }
            val image = when {
                wide != null -> address(wide, "w780")
                t.poster != null -> address(t.poster, "w342")
                else -> null
            }
            val open = android.content.Intent(ctx, MediaActivity::class.java).putExtra("title", t.key)
                .toUri(android.content.Intent.URI_INTENT_SCHEME)
            Reco.Program(
                id = -1L - i, pkg = ctx.packageName, title = t.title,
                subtitle = listOfNotNull(t.year?.toString(), if (t.series) "Series" else null).joinToString("  ·  "),
                description = t.overview, image = image, aspect = if (wide != null) 16f / 9f else 2f / 3f,
                intent = open, progress = if (t.duration > 0 && !t.watched) (t.position.toFloat() / t.duration).coerceIn(0f, 1f) else 0f,
                weight = 0
            )
        }

    const val LIBRARY_ROW = "library/new"

    fun item(ctx: Context, id: Long): Item? = Db.of(ctx).readableDatabase.rawQuery(
        "SELECT id, source, path, series, title, season, episode, position, duration, watched FROM files WHERE id = ?", arrayOf(id.toString())
    ).use { c ->
        if (!c.moveToFirst()) null else Item(c.getLong(0), c.getString(1), c.getString(2), c.getInt(3) == 1, c.getString(4) ?: "",
            if (c.isNull(5)) null else c.getInt(5), if (c.isNull(6)) null else c.getInt(6), c.getLong(7), c.getLong(8), c.getInt(9) == 1, null, null, null)
    }

    internal fun isWatched(position: Long, duration: Long) = duration > 0 && position > duration * 0.92

    /** Where playback got to; near the end counts as watched. */
    fun savePosition(ctx: Context, id: Long, position: Long, duration: Long) {
        val watched = isWatched(position, duration)
        Db.of(ctx).writableDatabase.update("files", ContentValues().apply {
            put("position", if (watched) 0 else position)
            put("duration", duration)
            put("played", System.currentTimeMillis())
            if (watched) put("watched", 1)
        }, "id = ?", arrayOf(id.toString()))
    }

    /** Written down when a file's state was changed, for the other TVs. */
    internal fun changed(db: SQLiteDatabase, id: Long, at: Long = System.currentTimeMillis()) =
        db.execSQL("INSERT OR REPLACE INTO changed (id, at) VALUES (?, ?)", arrayOf<Any>(id, at))

    /** The TMDB number of a file's film or series, 0 when it is not known (those of other databases are below nought). */
    fun tmdbOf(ctx: Context, id: Long): Long = Db.of(ctx).readableDatabase.rawQuery("SELECT COALESCE(tmdb, 0) FROM files WHERE id = ?", arrayOf(id.toString()))
        .use { c -> if (c.moveToFirst()) c.getLong(0).coerceAtLeast(0L) else 0L }

    /** The title a file belongs to, as the library shows it. Background thread. */
    fun titleOf(ctx: Context, id: Long): Title? = try {
        val (series, tmdb, name) = Db.of(ctx).readableDatabase.rawQuery("SELECT series, COALESCE(tmdb, 0), title FROM files WHERE id = ?", arrayOf(id.toString())).use { c ->
            if (!c.moveToFirst()) return null
            Triple(c.getInt(0) == 1, c.getLong(1), c.getString(2) ?: "")
        }
        val key = (if (series) "s:" else "m:") + (if (tmdb != 0L) tmdb.toString() else name)
        titles(ctx).firstOrNull { it.key == key }
    } catch (e: Exception) { null }

    fun setWatched(ctx: Context, items: List<Item>, watched: Boolean) {
        val db = Db.of(ctx).writableDatabase
        for (i in items) db.update("files", ContentValues().apply { put("watched", if (watched) 1 else 0); put("position", 0) }, "id = ?", arrayOf(i.id.toString()))
        for (i in items) changed(db, i.id)
    }

    // ---------- reading the sources ----------

    private val running = java.util.concurrent.atomic.AtomicBoolean(false)
    val scanning get() = running.get()
    @Volatile var progress = ""
        private set

    /** Looks through every source; new files are added, files gone are hidden. Background thread. */
    fun scan(ctx: Context): String {
        if (!running.compareAndSet(false, true)) return "already running"
        val app = ctx.applicationContext
        return try {
            scanAll(app)
        } catch (e: Exception) {
            android.util.Log.w("OtthonMedia", "scan failed", e)
            val why = "Could not save the films: ${e.javaClass.simpleName} ${e.message ?: ""}".trim()
            Prefs.of(app).edit().putString("media_scan_result", why).apply()
            why
        } finally {
            running.set(false)
            progress = ""
        }
    }

    private fun scanAll(app: Context): String {
        run {
            hideOrphans(app)
            val db = Db.of(app).writableDatabase
            var found = 0
            var added = 0
            val errors = ArrayList<String>()
            for (src in sources(app)) {
                progress = src.name
                val files = ArrayList<Triple<String, Long, Long>>()   // path, size, mtime
                try {
                    if (src.kind == "usb") usbFiles(app, files) else smbFiles(app, src, files)
                    android.util.Log.i("OtthonMedia", "${src.label}: ${files.size} video files (${walked} folders, ${skipped} other files)")
                } catch (e: Exception) {
                    android.util.Log.w("OtthonMedia", "can't read ${src.label}", e)
                    errors.add("${src.name}: ${e.message ?: e.javaClass.simpleName}")
                    continue
                }
                db.beginTransaction()
                try {
                    // only what changed is written: most scans find nothing new, and the TV's flash is spared
                    val before = HashMap<String, Triple<Long, Long, Boolean>>()
                    db.rawQuery("SELECT path, size, mtime, seen FROM files WHERE source = ?", arrayOf(src.id)).use { c ->
                        while (c.moveToNext()) before[c.getString(0)] = Triple(c.getLong(1), c.getLong(2), c.getInt(3) == 1)
                    }
                    val here = files.mapTo(HashSet()) { it.first }
                    for ((path, was) in before) if (was.third && path !in here)
                        db.update("files", ContentValues().apply { put("seen", 0) }, "source = ? AND path = ?", arrayOf(src.id, path))
                    for ((path, size, mtime) in files) {
                        found++
                        val known = before[path]
                        if (known != null) {
                            if (known != Triple(size, mtime, true)) db.update("files", ContentValues().apply { put("seen", 1); put("size", size); put("mtime", mtime) },
                                "source = ? AND path = ?", arrayOf(src.id, path))
                        } else {
                            val g = try { guess(path) } catch (e: Exception) {
                                android.util.Log.w("OtthonMedia", "can't read the name of $path", e)
                                Guess(false, path.replace('\\', '/').substringAfterLast('/').substringBeforeLast('.'), null, null, null, false, false, false)
                            }
                            db.insert("files", null, ContentValues().apply {
                                put("source", src.id); put("path", path); put("size", size); put("mtime", mtime)
                                put("series", if (g.series) 1 else 0); put("title", g.title); g.year?.let { put("year", it) }
                                g.season?.let { put("season", it) }; g.episode?.let { put("episode", it) }
                                put("uhd", if (g.uhd) 1 else 0); put("hdr", if (g.hdr) 1 else 0); put("dv", if (g.dv) 1 else 0)
                                put("added", if (mtime > 0) mtime else System.currentTimeMillis()); put("seen", 1)
                            })
                            added++
                        }
                    }
                    db.setTransactionSuccessful()
                } finally {
                    db.endTransaction()
                }
            }
            // what the TVs found out, from the NAS first (a TV without a key knows TMDB's answers so)
            progress = "Network Storage"
            val shared = try { SharedLibrary.take(app) } catch (e: Exception) { android.util.Log.w("OtthonMedia", "shared list", e); 0 }
            progress = "TMDB"
            android.util.Log.i("OtthonMedia", "saved: $found files, $added new, $shared from the shared list; looking up titles")
            val looked = try { enrich(app) } catch (e: Exception) { android.util.Log.w("OtthonMedia", "TMDB lookup stopped", e); 0 }
            // the drawn titles, photos and collections of the titles known already
            try { Tmdb.extras(app) } catch (e: Exception) { android.util.Log.w("OtthonMedia", "TMDB extras stopped", e) }
            // the pictures made from frames of the titles found now (or gone) are not needed any more
            try { Frames.sweep(app) } catch (e: Exception) { android.util.Log.w("OtthonMedia", "frames", e) }
            // and back to the NAS, for the others (only from a TV with a TMDB key)
            val notWritten = if (tmdbKey(app).isNotBlank()) try { SharedLibrary.give(app) } catch (e: Exception) { e.javaClass.simpleName } else null
            val summary = buildString {
                append("$found films and episodes, $added new")
                if (shared > 0) append(", $shared from the Network Storage's shared list")
                if (looked > 0) append(", $looked looked up")
                if (notWritten != null) append(" · shared list not written ($notWritten)")
                if (errors.isNotEmpty()) append(" · ").append(errors.joinToString("; "))
            }
            android.util.Log.i("OtthonMedia", "scan: $summary")
            Prefs.of(app).edit().putLong("media_scanned_at", System.currentTimeMillis()).putString("media_scan_result", summary).apply()
            return summary
        }
    }

    /**
     * [idle]: how long the connection may hear nothing before it is dropped (the socket's timeout).
     * Not for the player: with its buffer full it reads nothing for a minute, and a dropped
     * connection cost 20 s of loading each time ("DiskShare has already been closed" in its log).
     * Its reads give up after 15 s each (see FilmCache).
     */
    private fun smbClient(idle: Boolean = true) = SMBClient(SmbConfig.builder().withTimeout(20, TimeUnit.SECONDS)
        .withSoTimeout(if (idle) 30L else 0L, TimeUnit.SECONDS)
        // the player's reads give up after 15 s and are asked for again on a new connection (the film plays on meanwhile)
        .withReadTimeout(if (idle) 20L else 15L, TimeUnit.SECONDS)
        .withSecurityProvider(com.hierynomus.security.bc.BCSecurityProvider()).build())

    /** A connection to a source's share, for reading its files (the player keeps one open while it plays). */
    class SmbShare(val client: SMBClient, val connection: Connection, val session: Session, val share: DiskShare) : java.io.Closeable {
        /** Still usable: the share and the connection under it (the share does not hear of a dropped connection). */
        val alive: Boolean get() = try { share.isConnected && connection.isConnected } catch (e: Exception) { false }

        /** Closed on a thread of its own: closing a dead connection waits out its timeouts, nobody waits for that. */
        fun closeLater() { Thread({ close() }, "otthon-smb-close").apply { isDaemon = true }.start() }

        override fun close() {
            try { share.close() } catch (e: Exception) { }
            try { session.close() } catch (e: Exception) { }
            try { connection.close() } catch (e: Exception) { }
            try { client.close() } catch (e: Exception) { }
        }
    }

    fun openShare(ctx: Context, src: Source): SmbShare = openShareWith(src, password(ctx, src.id))

    /** A connection for the player: kept open while nothing is read (its buffer is full, or it is paused). */
    fun openPlayerShare(ctx: Context, src: Source): SmbShare = openShareWith(src, password(ctx, src.id), idle = false)

    /** A connection to [src]'s share with the given password (a place whose password is kept elsewhere). */
    fun openShareWith(src: Source, password: String, idle: Boolean = true): SmbShare {
        val client = smbClient(idle)
        try {
            val conn = client.connect(src.host)
            val auth = AuthenticationContext(src.user, password.toCharArray(), "")
            val session = conn.authenticate(auth)
            val share = session.connectShare(src.share) as DiskShare
            return SmbShare(client, conn, session, share)
        } catch (e: Exception) {
            // a login or share that fails: its connection goes too (the player's cache tries again and again)
            try { client.close() } catch (c: Exception) { }
            throw e
        }
    }

    /** For the log: folders looked through and files that were not films in the last scan. */
    @Volatile private var walked = 0
    @Volatile private var skipped = 0

    private fun smbFiles(ctx: Context, src: Source, out: MutableList<Triple<String, Long, Long>>) {
        walked = 0
        skipped = 0
        openShare(ctx, src).use { s ->
            fun walk(dir: String, depth: Int) {
                if (depth > 8 || out.size > 20000) return
                walked++
                val list = try { s.share.list(dir) } catch (e: Exception) {
                    // one folder that cannot be read does not stop the rest
                    android.util.Log.w("OtthonMedia", "can't list \"$dir\": $e")
                    // but a connection that broke does: with part of the list, the rest would vanish from the library
                    if (depth == 0 || !s.alive || !refused(e)) throw e
                    return
                }
                for (f in list) {
                    val name = f.fileName
                    if (name == "." || name == ".." || name.startsWith(".") || name.startsWith("@") || name.startsWith("#")) continue
                    val full = if (dir.isEmpty()) name else "$dir\\$name"
                    val isDir = (f.fileAttributes and FileAttributes.FILE_ATTRIBUTE_DIRECTORY.value) != 0L
                    if (isDir) walk(full, depth + 1)
                    else if (name.substringAfterLast('.', "").lowercase() in VIDEO && !name.lowercase().contains("sample")) {
                        out.add(Triple(full, f.endOfFile, f.lastWriteTime.toEpochMillis()))
                    } else skipped++
                }
            }
            walk(src.path.replace('/', '\\'), 0)
        }
    }

    /** The server answered and said no to this one folder (not a broken connection or a time-out). */
    internal fun refused(e: Throwable): Boolean =
        generateSequence(e) { it.cause }.take(8).any { it is com.hierynomus.mssmb2.SMBApiException } &&
            listOf("SESSION", "NETWORK_NAME_DELETED", "CONNECTION", "IO_TIMEOUT").none { e.toString().contains(it, true) }

    /** The USB drives plugged into the TV (removable volumes); needs the "all files" permission. */
    fun usbRoots(ctx: Context): List<File> {
        val sm = ctx.getSystemService(Context.STORAGE_SERVICE) as android.os.storage.StorageManager
        val roots = ArrayList<File>()
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            for (v in sm.storageVolumes) if (v.isRemovable) v.directory?.let { roots.add(it) }
        } else {
            File("/storage").listFiles()?.forEach { if (it.name != "emulated" && it.name != "self" && it.canRead()) roots.add(it) }
        }
        return roots
    }

    private fun usbFiles(ctx: Context, out: MutableList<Triple<String, Long, Long>>) {
        walked = 0
        skipped = 0
        fun walk(dir: File, depth: Int) {
            if (depth > 6 || out.size > 20000) return
            walked++
            for (f in dir.listFiles() ?: return) {
                if (f.name.startsWith(".")) continue
                if (f.isDirectory) walk(f, depth + 1)
                else if (f.extension.lowercase() in VIDEO && !f.name.lowercase().contains("sample")) out.add(Triple(f.absolutePath, f.length(), f.lastModified()))
                else skipped++
            }
        }
        for (r in usbRoots(ctx)) walk(r, 0)
    }

    // ---------- titles ----------

    /** Who is asked what a title is, in turn: TMDB with a key, then the keyless open sources. Tests replace it. */
    @Volatile var metadata: (Context) -> List<MetadataSource> = { ctx -> listOfNotNull(Tmdb.takeIf { it.hasKey(ctx) }, OpenData) }

    const val IMAGES = Tmdb.IMAGES

    fun tmdbKey(ctx: Context): String = Tmdb.key(ctx)

    /** Is the key right? A short answer for the settings page. */
    fun checkKey(ctx: Context): String = Tmdb.check(ctx)

    /**
     * Looks up the titles not known yet. TMDB first (with a key); what it does not know, or every
     * title without a key: a series on TVmaze, a film on Wikipedia (neither needs a key). Their ids
     * are kept negative, so a TMDB key added later looks them up again. Background thread.
     */
    fun enrich(ctx: Context): Int {
        val sources = metadata(ctx)
        val db = Db.of(ctx).writableDatabase
        // once: what TMDB did not find before TVmaze and Wikipedia were asked too is looked up again now
        val p = Prefs.of(ctx)
        if (!p.getBoolean("media_open_data", false)) {
            try { db.execSQL("DELETE FROM misses") } catch (e: Exception) { }
            p.edit().putBoolean("media_open_data", true).apply()
        }
        // once: films of the same title but another year were all given the first one's data; looked up again
        if (!p.getBoolean("media_remakes", false)) {
            try {
                db.execSQL("UPDATE files SET tmdb = NULL WHERE series = 0 AND title IN " +
                    "(SELECT title FROM files WHERE series = 0 GROUP BY title HAVING COUNT(DISTINCT year) > 1)")
            } catch (e: Exception) { }
            p.edit().putBoolean("media_remakes", true).apply()
        }
        val lang = if (Lang.hu) "hu-HU" else "en-US"
        val todo = ArrayList<Triple<Boolean, String, Int?>>()
        db.rawQuery("SELECT DISTINCT series, title, year FROM files WHERE tmdb IS NULL AND seen = 1", null).use { c ->
            while (c.moveToNext()) todo.add(Triple(c.getInt(0) == 1, c.getString(1) ?: "", if (c.isNull(2)) null else c.getInt(2)))
        }
        var done = 0
        titles@ for ((series, title, year) in todo) {
            if (title.isBlank()) continue
            // the rest is left for the next time
            if (!MemoryGuard.goOn()) break
            val missKey = "${if (series) "s" else "m"}|$title|$year"
            val missed = db.rawQuery("SELECT at FROM misses WHERE key = ?", arrayOf(missKey)).use { if (it.moveToFirst()) it.getLong(0) else 0L }
            if (System.currentTimeMillis() - missed < 3 * 86_400_000L) continue
            var id: Long? = null
            for (src in sources) {
                // not reachable now (no internet): left for the next time, not kept as "not found"
                id = try { src.find(ctx, series, title, year, lang) } catch (e: java.io.IOException) { continue@titles } catch (e: Exception) { null }
                if (id != null) { try { src.fetch(ctx, series, id, lang) } catch (e: Exception) { continue@titles }; break }
            }
            if (id == null) {
                db.insertWithOnConflict("misses", null, ContentValues().apply { put("key", missKey); put("at", System.currentTimeMillis()) }, SQLiteDatabase.CONFLICT_REPLACE)
                continue
            }
            // a series is one whatever year its files say; a film of another year is another film
            val found = ContentValues().apply { put("tmdb", id) }
            when {
                series -> db.update("files", found, "series = 1 AND title = ? AND tmdb IS NULL", arrayOf(title))
                year == null -> db.update("files", found, "series = 0 AND title = ? AND year IS NULL AND tmdb IS NULL", arrayOf(title))
                else -> db.update("files", found, "series = 0 AND title = ? AND year = ? AND tmdb IS NULL", arrayOf(title, year.toString()))
            }
            done++
        }
        return done
    }

    // ---------- pictures ----------

    /**
     * The pictures in memory, by their size in bytes (not their number: a backdrop is ten posters):
     * 64 MB on the TVs with memory to spare, 24 / 12 MB on the others.
     */
    private val memory = object : android.util.LruCache<String, Bitmap>(when {
        LowRam.lite -> 12 shl 20
        LowRam.on -> 24 shl 20
        else -> 64 shl 20
    }) {
        override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount
    }

    /**
     * The library's own threads for pictures (three, ending when idle): hundreds of posters must
     * not queue up in front of the launcher's other background work.
     */
    private val pictures = java.util.concurrent.ThreadPoolExecutor(3, 3, 20, TimeUnit.SECONDS, java.util.concurrent.LinkedBlockingQueue())
        .apply { allowCoreThreadTimeOut(true) }

    fun cached(path: String, size: String, maxW: Int = 0): Bitmap? = memory.get("$size$path@$maxW")

    /** [picture] on the library's picture threads, [done] on the main thread (null when it could not be had). */
    fun load(ctx: Context, path: String, size: String, maxW: Int = 0, done: (Bitmap?) -> Unit) {
        cached(path, size, maxW)?.let { done(it); return }
        val app = ctx.applicationContext
        pictures.execute {
            val b = try { picture(app, path, size, maxW) } catch (e: Throwable) { null }
            Bg.main.post { try { done(b) } catch (e: Throwable) { CrashLog.note(e) } }
        }
    }

    /**
     * A TMDB picture ([size]: w342, w780, w1280…), from memory, the Network Storage, or the internet
     * (then kept on the Network Storage, for every TV); with [maxW], made that wide (a poster is
     * shown 224 px wide, TMDB's w342 is 342). Nothing is written to the TV. Background thread.
     */
    fun picture(ctx: Context, path: String, size: String, maxW: Int = 0): Bitmap? {
        val k = "$size$path@$maxW"
        memory.get(k)?.let { return it }
        // made from the film's own frames
        if (Frames.isFrame(path)) return Frames.decode(ctx, path, maxW)?.also { memory.put(k, it) }
        val name = pictureName(path, size)
        var b = NasStore.read(ctx, NasStore.PICTURES, name)?.let { decode(it, path, maxW) }
        if (b == null) {
            val bytes = download(if (path.startsWith("http")) path else IMAGES + size + path) ?: return null
            b = decode(bytes, path, maxW) ?: return null
            NasStore.later(ctx, NasStore.PICTURES, name, bytes)
        }
        if (maxW > 0 && b.width > maxW * 1.15f) b = Bitmap.createScaledBitmap(b, maxW, b.height * maxW / b.width, true)
        memory.put(k, b)
        return b
    }

    /** A TMDB path (/abc.jpg), or a whole address (TVmaze, Wikipedia), as a file's name. */
    internal fun pictureName(path: String, size: String) =
        if (path.startsWith("http")) "u_" + Integer.toHexString(path.hashCode()) + "_" + path.length else size + "_" + path.trim('/').replace('/', '_')

    private fun download(address: String): ByteArray? {
        val c = URL(address).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 8000
            c.readTimeout = 15000
            c.setRequestProperty("User-Agent", OpenData.AGENT)
            return if (c.responseCode != 200) null else c.inputStream.use { Scan.read(it) }
        } finally {
            c.disconnect()
        }
    }

    private fun decode(bytes: ByteArray, path: String, maxW: Int): Bitmap? {
        // a big picture (Wikipedia's are often 2000 px and more) read at a fraction when it is shown small
        var sample = 1
        if (maxW > 0) {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            while (bounds.outWidth / (sample * 2) >= maxW) sample *= 2
        }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply {
            // a drawn title is see-through; the photos are not, and take half the memory so
            inPreferredConfig = if (path.endsWith(".png", true)) Bitmap.Config.ARGB_8888 else Bitmap.Config.RGB_565
            inSampleSize = sample
        })
    }

    fun trim() = memory.evictAll()

    init { LowRam.register(alsoWhenLow = false) { trim() } }

    /** The library closed: a few pictures kept for coming back, the rest of the memory to the home screen. */
    fun shrink() = memory.trimToSize(8 shl 20)
}

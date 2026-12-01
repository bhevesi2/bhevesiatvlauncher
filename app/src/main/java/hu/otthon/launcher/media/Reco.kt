package hu.otthon.launcher.media

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.database.Cursor
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.media.tv.TvContract
import android.net.Uri
import android.os.Build
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import hu.otthon.launcher.base.Bg
import hu.otthon.launcher.base.CrashLog
import hu.otthon.launcher.base.LowRam
import hu.otthon.launcher.tv.TvState
import hu.otthon.launcher.ui.dp

/**
 * The streaming apps' recommendations, read the same way the Google TV home reads them: every
 * app publishes "preview channels" (rows of programmes) and a "Watch next" list to the TV's
 * listings provider. A launcher may read the searchable ones with READ_TV_LISTINGS.
 */
object Reco {
    data class Program(
        val id: Long,
        val pkg: String,
        val title: String,
        val subtitle: String,
        val description: String,
        val image: String?,
        /** Width / height of the picture. */
        val aspect: Float,
        val intent: String?,
        val progress: Float,
        val weight: Int
    )

    data class Row(val key: String, val pkg: String, val title: String, val programs: List<Program>, val link: String?)

    const val PERMISSION = "android.permission.READ_TV_LISTINGS"

    fun allowed(ctx: Context): Boolean =
        Build.VERSION.SDK_INT < 26 || ctx.checkSelfPermission(PERMISSION) == PackageManager.PERMISSION_GRANTED

    private fun Cursor.str(col: String): String? {
        val i = getColumnIndex(col)
        return if (i < 0 || isNull(i)) null else getString(i)
    }

    private fun Cursor.long(col: String): Long {
        val i = getColumnIndex(col)
        return if (i < 0 || isNull(i)) 0L else getLong(i)
    }

    private fun Cursor.int(col: String, def: Int): Int {
        val i = getColumnIndex(col)
        return if (i < 0 || isNull(i)) def else getInt(i)
    }

    /** Runs a query, trying a shorter list of columns if the provider refuses some of them. */
    private fun query(ctx: Context, uri: Uri, columns: Array<String>, optional: Array<String>): Cursor? {
        val cr = ctx.contentResolver
        return try {
            cr.query(uri, columns + optional, null, null, null)
        } catch (e: Exception) {
            try { cr.query(uri, columns, null, null, null) } catch (e2: Exception) { null }
        }
    }

    private fun aspect(code: Int): Float = when (code) {
        TvContract.PreviewPrograms.ASPECT_RATIO_3_2 -> 1.5f
        TvContract.PreviewPrograms.ASPECT_RATIO_4_3 -> 4f / 3f
        TvContract.PreviewPrograms.ASPECT_RATIO_1_1 -> 1f
        TvContract.PreviewPrograms.ASPECT_RATIO_2_3 -> 2f / 3f
        5 -> 1f / 1.441f   // ASPECT_RATIO_MOVIE_POSTER, added after API 26
        else -> 16f / 9f
    }

    private fun subtitle(c: Cursor): String {
        val parts = ArrayList<String>()
        val season = c.str(TvContract.PreviewPrograms.COLUMN_SEASON_DISPLAY_NUMBER)
        val episode = c.str(TvContract.PreviewPrograms.COLUMN_EPISODE_DISPLAY_NUMBER)
        if (!season.isNullOrBlank() && !episode.isNullOrBlank()) parts.add("S$season E$episode")
        else if (!episode.isNullOrBlank()) parts.add("Episode $episode")
        c.str(TvContract.PreviewPrograms.COLUMN_EPISODE_TITLE)?.takeIf { it.isNotBlank() }?.let { parts.add(it) }
        return parts.joinToString(" · ")
    }

    private val programColumns = arrayOf(
        TvContract.PreviewPrograms._ID,
        TvContract.PreviewPrograms.COLUMN_PACKAGE_NAME,
        TvContract.PreviewPrograms.COLUMN_TITLE,
        TvContract.PreviewPrograms.COLUMN_EPISODE_TITLE,
        TvContract.PreviewPrograms.COLUMN_SEASON_DISPLAY_NUMBER,
        TvContract.PreviewPrograms.COLUMN_EPISODE_DISPLAY_NUMBER,
        TvContract.PreviewPrograms.COLUMN_SHORT_DESCRIPTION,
        TvContract.PreviewPrograms.COLUMN_POSTER_ART_URI,
        TvContract.PreviewPrograms.COLUMN_THUMBNAIL_URI,
        TvContract.PreviewPrograms.COLUMN_POSTER_ART_ASPECT_RATIO,
        TvContract.PreviewPrograms.COLUMN_INTENT_URI,
        TvContract.PreviewPrograms.COLUMN_DURATION_MILLIS,
        TvContract.PreviewPrograms.COLUMN_LAST_PLAYBACK_POSITION_MILLIS
    )

    private fun program(c: Cursor, weight: Int): Program? {
        val title = c.str(TvContract.PreviewPrograms.COLUMN_TITLE) ?: return null
        val pkg = c.str(TvContract.PreviewPrograms.COLUMN_PACKAGE_NAME) ?: return null
        val dur = c.long(TvContract.PreviewPrograms.COLUMN_DURATION_MILLIS)
        val pos = c.long(TvContract.PreviewPrograms.COLUMN_LAST_PLAYBACK_POSITION_MILLIS)
        return Program(
            c.long(TvContract.PreviewPrograms._ID), pkg, title, subtitle(c),
            c.str(TvContract.PreviewPrograms.COLUMN_SHORT_DESCRIPTION) ?: "",
            c.str(TvContract.PreviewPrograms.COLUMN_POSTER_ART_URI) ?: c.str(TvContract.PreviewPrograms.COLUMN_THUMBNAIL_URI),
            aspect(c.int(TvContract.PreviewPrograms.COLUMN_POSTER_ART_ASPECT_RATIO, 0)),
            c.str(TvContract.PreviewPrograms.COLUMN_INTENT_URI),
            if (dur > 0 && pos > 0) (pos.toFloat() / dur).coerceIn(0f, 1f) else 0f,
            weight
        )
    }

    /**
     * Everything to show, apps in [order] first (the favorites), the rest after them.
     * Background thread only. Empty when the permission is missing or nothing is published.
     */
    fun load(ctx: Context, order: List<String>, hidden: Set<String>, watchNext: Boolean = true, custom: List<String> = emptyList()): List<Row> {
        if (!allowed(ctx)) return emptyList()
        RecoWatch.start(ctx)
        // read again only when an app published something since (or, to be safe, half an hour passed)
        val key = listOf(order.joinToString(","), hidden.sorted().joinToString(","), watchNext, custom.joinToString(",")).joinToString("|")
        val gen = generation
        synchronized(rowCache) {
            rowCache[key]?.let { (g, at, rows) ->
                if (g == gen && RecoWatch.listening && System.currentTimeMillis() - at < 30 * 60_000L) return rows
            }
        }
        val rows = read(ctx, order, hidden, watchNext, custom)
        noteChanges(rows)
        synchronized(rowCache) {
            if (rowCache.size > 6) rowCache.clear()
            rowCache[key] = Triple(gen, System.currentTimeMillis(), rows)
        }
        return rows
    }

    /** Bumped when the listings change: the rows read before are not used again. */
    @Volatile private var generation = 1
    private val rowCache = HashMap<String, Triple<Int, Long, List<Row>>>()

    fun invalidate() { generation++ }

    /** What each programme was last time: one that changed has its picture asked about again. */
    private val seen = HashMap<Long, Int>()

    private fun noteChanges(rows: List<Row>) {
        val now = HashMap<Long, Int>()
        for (r in rows) for (p in r.programs) now[p.id] = listOf(p.image, p.title, p.subtitle, p.description).hashCode()
        synchronized(seen) {
            for ((id, fp) in now) {
                val was = seen[id] ?: continue
                if (was != fp) rows.asSequence().flatMap { it.programs.asSequence() }.firstOrNull { it.id == id }?.image?.let { stale(it) }
            }
            seen.clear()
            seen.putAll(now)
        }
    }

    private fun read(ctx: Context, order: List<String>, hidden: Set<String>, watchNext: Boolean, custom: List<String>): List<Row> {
        val rows = ArrayList<Row>()

        // Continue watching
        if (watchNext) query(
            ctx, TvContract.WatchNextPrograms.CONTENT_URI, programColumns,
            arrayOf(TvContract.WatchNextPrograms.COLUMN_LAST_ENGAGEMENT_TIME_UTC_MILLIS)
        )?.use { c ->
            val list = ArrayList<Pair<Long, Program>>()
            while (c.moveToNext()) {
                val p = program(c, 0) ?: continue
                if (p.pkg in hidden) continue
                list.add(Pair(c.long(TvContract.WatchNextPrograms.COLUMN_LAST_ENGAGEMENT_TIME_UTC_MILLIS), p))
            }
            val programs = list.sortedByDescending { it.first }.map { it.second }.distinctBy { it.pkg + it.title }.take(20)
            if (programs.isNotEmpty()) rows.add(Row("watchnext", "", "Continue watching", programs, null))
        }

        // the apps' own rows
        val channels = HashMap<Long, Triple<String, String, String?>>()
        query(
            ctx, TvContract.Channels.CONTENT_URI,
            arrayOf(TvContract.Channels._ID, TvContract.Channels.COLUMN_PACKAGE_NAME, TvContract.Channels.COLUMN_DISPLAY_NAME, TvContract.Channels.COLUMN_TYPE),
            arrayOf(TvContract.Channels.COLUMN_APP_LINK_INTENT_URI)
        )?.use { c ->
            while (c.moveToNext()) {
                if (c.str(TvContract.Channels.COLUMN_TYPE) != TvContract.Channels.TYPE_PREVIEW) continue
                val pkg = c.str(TvContract.Channels.COLUMN_PACKAGE_NAME) ?: continue
                if (pkg in hidden) continue
                channels[c.long(TvContract.Channels._ID)] = Triple(
                    pkg, c.str(TvContract.Channels.COLUMN_DISPLAY_NAME) ?: "",
                    c.str(TvContract.Channels.COLUMN_APP_LINK_INTENT_URI)
                )
            }
        }
        val byChannel = HashMap<Long, ArrayList<Program>>()
        query(
            ctx, TvContract.PreviewPrograms.CONTENT_URI, programColumns,
            arrayOf(TvContract.PreviewPrograms.COLUMN_CHANNEL_ID, TvContract.PreviewPrograms.COLUMN_WEIGHT)
        )?.use { c ->
            while (c.moveToNext()) {
                val ch = c.long(TvContract.PreviewPrograms.COLUMN_CHANNEL_ID)
                if (!channels.containsKey(ch)) continue
                val p = program(c, c.int(TvContract.PreviewPrograms.COLUMN_WEIGHT, 0)) ?: continue
                byChannel.getOrPut(ch) { ArrayList() }.add(p)
            }
        }
        val pm = ctx.packageManager
        val appRows = byChannel.mapNotNull { (ch, list) ->
            val (pkg, name, link) = channels[ch] ?: return@mapNotNull null
            val app = try { pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString() } catch (e: Exception) { pkg }
            val title = if (name.isBlank() || name.equals(app, true)) app else "$app  ·  $name"
            // keyed by app and row name, which outlive the provider's row numbers
            Row("$pkg/$name", pkg, title, list.sortedByDescending { it.weight }.take(20), link)
        }
        fun rank(pkg: String) = order.indexOf(pkg).let { if (it < 0) Int.MAX_VALUE else it }
        rows.addAll(appRows.sortedWith(compareBy({ rank(it.pkg) }, { it.title.lowercase() })).take(14))
        // rows moved on the home screen keep their place; the others follow in the usual order
        if (custom.isEmpty()) return rows
        return rows.withIndex().sortedWith(compareBy({ custom.indexOf(it.value.key).let { i -> if (i < 0) Int.MAX_VALUE else i } }, { it.index }))
            .map { it.value }
    }

    /** The apps that publish rows (or Continue watching items), as package and name. Background thread only. */
    fun publishers(ctx: Context): List<Pair<String, String>> {
        if (!allowed(ctx)) return emptyList()
        val pkgs = LinkedHashSet<String>()
        query(ctx, TvContract.Channels.CONTENT_URI, arrayOf(TvContract.Channels.COLUMN_PACKAGE_NAME, TvContract.Channels.COLUMN_TYPE), emptyArray())?.use { c ->
            while (c.moveToNext()) {
                if (c.str(TvContract.Channels.COLUMN_TYPE) == TvContract.Channels.TYPE_PREVIEW) c.str(TvContract.Channels.COLUMN_PACKAGE_NAME)?.let { pkgs.add(it) }
            }
        }
        query(ctx, TvContract.WatchNextPrograms.CONTENT_URI, arrayOf(TvContract.WatchNextPrograms.COLUMN_PACKAGE_NAME), emptyArray())?.use { c ->
            while (c.moveToNext()) c.str(TvContract.WatchNextPrograms.COLUMN_PACKAGE_NAME)?.let { pkgs.add(it) }
        }
        val pm = ctx.packageManager
        return pkgs.filter { it != ctx.packageName }.map { pkg ->
            Pair(pkg, try { pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString() } catch (e: Exception) { pkg })
        }.sortedBy { it.second.lowercase() }
    }

    /** Opens a programme in its app; falls back to the row's link, then to the app itself. */
    fun open(ctx: Context, p: Program?, row: Row): Boolean {
        val tries = ArrayList<Intent>()
        p?.intent?.let { u -> try { tries.add(Intent.parseUri(u, Intent.URI_INTENT_SCHEME)) } catch (e: Exception) { } }
        row.link?.let { u -> try { tries.add(Intent.parseUri(u, Intent.URI_INTENT_SCHEME)) } catch (e: Exception) { } }
        val pkg = p?.pkg ?: row.pkg
        ctx.packageManager.getLeanbackLaunchIntentForPackage(pkg)?.let { tries.add(it) }
        for (i in tries) {
            try {
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                ctx.startActivity(i)
                return true
            } catch (e: Exception) { }
        }
        return false
    }

    // ---------- pictures ----------

    /** The width a card of this shape is shown at, in pixels. */
    fun cardWidth(ctx: Context, aspect: Float): Int = (ctx.dp(112f) * aspect.coerceIn(0.6f, 1.8f)).toInt()

    /** The width its picture is made at: a little more than the card, as a focused card grows. */
    fun pictureWidth(ctx: Context, aspect: Float): Int = (cardWidth(ctx, aspect) * 1.1f).toInt()

    /** The pictures in memory, by address and width (a small tile's picture is not a big card's). */
    private val pictures = object : LinkedHashMap<String, Bitmap>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Bitmap>?) =
            size > (if (LowRam.on) 28 else 80)
    }

    private fun key(uri: String, width: Int) = uri + "#" + RecoDisk.bucket(width)

    /** Lets go of the pictures not on screen, when the launcher is behind another app. */
    fun trim() = synchronized(pictures) { pictures.clear() }

    fun cached(uri: String, width: Int): Bitmap? = synchronized(pictures) { pictures[key(uri, width)] }

    /** Pictures whose programme changed: asked about again before they are shown next. */
    private val staleUris = HashSet<String>()

    private fun stale(uri: String) {
        synchronized(staleUris) { staleUris.add(uri) }
        synchronized(pictures) { pictures.keys.removeAll { it.startsWith("$uri#") } }
    }

    /**
     * Pictures load on two low-priority threads of their own, so a screenful of them neither
     * holds up Home Assistant's calls nor takes the processor from the scrolling.
     */
    private val pictureThreads = java.util.concurrent.Executors.newFixedThreadPool(2) { r ->
        Thread {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND)
            r.run()
        }
    }

    fun loadPicture(ctx: Context, uri: String, width: Int, pkg: String = "", done: (Bitmap) -> Unit) {
        val app = ctx.applicationContext
        pictureThreads.execute {
            val b = try { picture(app, uri, width, pkg) } catch (e: Throwable) { if (e !is Exception) CrashLog.note(e); null }
            if (b != null) Bg.main.post { done(b) }
        }
    }

    /**
     * A programme's picture, made about [width] pixels wide: from memory, from the TV's storage,
     * or downloaded (and kept). Background thread only.
     */
    fun picture(ctx: Context, uri: String, width: Int, pkg: String = ""): Bitmap? {
        val bucket = RecoDisk.bucket(width)
        val k = key(uri, width)
        val changed = synchronized(staleUris) { staleUris.remove(uri) }
        if (!changed) synchronized(pictures) { pictures[k] }?.let { return it }
        var b: Bitmap? = null
        if (changed && RecoDisk.has(ctx, uri, bucket)) {
            // the programme changed: a new picture if the server has one, else the kept one
            b = try { RecoDisk.fetch(ctx, uri, bucket, pkg, ask = true) } catch (e: Exception) { null }
        }
        if (b == null) b = RecoDisk.read(ctx, uri, bucket)
        if (b != null) {
            if (!changed && RecoDisk.dueForCheck(ctx, uri)) recheck(ctx, uri, bucket, pkg)
        } else {
            b = try { RecoDisk.fetch(ctx, uri, bucket, pkg, ask = false) } catch (e: Exception) { null } ?: return null
        }
        synchronized(pictures) { pictures[k] = b }
        return b
    }

    /** Asks the server, later and quietly, whether a kept picture changed; a new one is kept for next time. */
    private fun recheck(ctx: Context, uri: String, bucket: Int, pkg: String) {
        pictureThreads.execute {
            try {
                RecoDisk.fetch(ctx, uri, bucket, pkg, ask = true)?.let { nb ->
                    synchronized(pictures) { pictures["$uri#$bucket"] = nb }
                }
            } catch (e: Exception) { }
        }
    }

    /**
     * Fetches the pictures of [rows] onto the TV's storage ahead of time (not into memory), so
     * the cards show them at once. Only the first rows and cards, the ones seen first.
     */
    fun prefetch(ctx: Context, rows: List<Row>) {
        val app = ctx.applicationContext
        for (r in rows.take(8)) for (p in r.programs.take(10)) {
            val uri = p.image ?: continue
            val bucket = RecoDisk.bucket(pictureWidth(app, p.aspect))
            if (RecoDisk.has(app, uri, bucket)) continue
            pictureThreads.execute {
                if (TvState.state(app) == "watching") return@execute
                if (RecoDisk.has(app, uri, bucket)) return@execute
                try { RecoDisk.fetch(app, uri, bucket, p.pkg, ask = false)?.recycle() } catch (e: Exception) { }
            }
        }
    }
}

package hu.otthon.launcher.media

import android.content.ContentValues
import android.content.Context
import hu.otthon.launcher.base.Prefs
import hu.otthon.launcher.core.Watch
import hu.otthon.launcher.core.WatchLog

/**
 * "Continue watching" shared by the TVs: where each film was left, and what has been seen. Every
 * TV writes a file of its own beside the shared film data (.meta\watch-<TV>.json) and reads the
 * others' ([WatchLog]); a film begun in the living room goes on in the bedroom. Needs write access
 * for the user of the Network Storage; without it the TV only takes over what others wrote.
 * Background threads only, from the launcher's process and the player's.
 */
object WatchShare {
    fun on(ctx: Context) = Prefs.of(ctx).getBoolean("watch_share", true)
    fun setOn(ctx: Context, on: Boolean) = Prefs.of(ctx).edit().putBoolean("watch_share", on).commit()

    internal fun id(ctx: Context): String {
        val p = Prefs.of(ctx)
        p.getString("watch_id", null)?.let { return it }
        val made = java.util.UUID.randomUUID().toString().take(8)
        p.edit().putString("watch_id", made).commit()
        return p.getString("watch_id", null) ?: made
    }

    /** What was written last to each share, so nothing is written twice. */
    private val written = HashMap<String, String>()
    @Volatile private var pulledAt = 0L

    /** The film that plays now in this process and where it is: not in the TV's own list until it is paused or left. */
    private class Live(val id: Long, val watch: Watch)
    @Volatile private var live: Live? = null

    /**
     * Where the film that plays has got to, told to the Network Storage only: the TV's flash is
     * not written to minute after minute for it. The TV's own list hears of it at a pause and on
     * leaving; were the power to go before that, [pull] takes it back from there.
     */
    fun playing(ctx: Context, id: Long, position: Long, duration: Long): Boolean {
        val watched = MediaLib.isWatched(position, duration)
        live = Live(id, Watch(if (watched) 0 else position, duration, watched, System.currentTimeMillis()))
        return push(ctx)
    }

    /** This TV's own words to the Network Storage. False: a share could not be written. */
    @Synchronized
    fun push(ctx: Context): Boolean {
        if (!on(ctx)) return true
        var good = true
        for ((share, sources) in Nas.byShare(ctx)) {
            val now = live
            val mine = local(ctx, sources).mapNotNull { (path, l) ->
                val w = if (now != null && now.id in l.first && now.watch.at > l.second.at) now.watch.copy(watched = now.watch.watched || l.second.watched) else l.second
                if (w.at > 0) path to w else null
            }.toMap()
            if (mine.isEmpty()) continue
            val text = WatchLog.write(mine.toSortedMap())
            if (written[share] == text) continue
            try {
                MediaLib.openShare(ctx, sources[0]).use { s ->
                    Nas.folder(s, Nas.META)
                    Nas.write(s, "${Nas.META}\\watch-${id(ctx)}.json", text.toByteArray())
                }
                written[share] = text
            } catch (e: Exception) {
                android.util.Log.w("OtthonMedia", "where the films were left: not written to ${sources[0].label}: $e")
                good = false
            }
        }
        return good
    }

    /** What the other TVs know better (or this one told before the power went). True: something changed here. Asked again after [every] ms at the soonest. */
    @Synchronized
    fun pull(ctx: Context, every: Long = 15_000): Boolean {
        if (!on(ctx)) return false
        val now = System.currentTimeMillis()
        if (now - pulledAt in 0 until every) return false
        pulledAt = now
        var changed = false
        for ((_, sources) in Nas.byShare(ctx)) {
            val others = try {
                MediaLib.openShare(ctx, sources[0]).use { s ->
                    if (!s.share.folderExists(Nas.META)) emptyList()
                    else s.share.list(Nas.META).map { it.fileName }.filter { it.startsWith("watch-") && it.endsWith(".json") }
                        .mapNotNull { n -> try { Nas.read(s, "${Nas.META}\\$n")?.let { WatchLog.read(String(it)) } } catch (e: Exception) { null } }
                }
            } catch (e: Exception) { continue }
            if (others.isNotEmpty() && take(ctx, sources, WatchLog.merge(others, now))) changed = true
        }
        return changed
    }

    /** Puts [theirs] (by path in small letters) in the library where it is newer than what is there. */
    internal fun take(ctx: Context, sources: List<MediaLib.Source>, theirs: Map<String, Watch>): Boolean {
        val better = local(ctx, sources).mapNotNull { (path, l) -> theirs[path.lowercase()]?.takeIf { it.at > l.second.at }?.let { l.first to it } }
        if (better.isEmpty()) return false
        val db = MediaLib.Db.of(ctx).writableDatabase
        db.beginTransaction()
        try {
            for ((ids, w) in better) for (id in ids) {
                db.update("files", ContentValues().apply {
                    put("position", w.position); put("watched", if (w.watched) 1 else 0)
                    if (w.duration > 0) put("duration", w.duration)
                    if (w.position > 0) put("played", w.at)
                }, "id = ?", arrayOf(id.toString()))
                MediaLib.changed(db, id, w.at)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        return true
    }

    /** By path: the files here (one share can be in two sources) and where they were left. */
    private fun local(ctx: Context, sources: List<MediaLib.Source>): Map<String, Pair<List<Long>, Watch>> {
        val out = HashMap<String, Pair<List<Long>, Watch>>()
        val q = sources.joinToString(",") { "?" }
        MediaLib.Db.of(ctx).readableDatabase.rawQuery(
            "SELECT f.id, f.path, f.position, f.duration, f.watched, MAX(COALESCE(c.at, 0), COALESCE(f.played, 0)) FROM files f LEFT JOIN changed c ON c.id = f.id " +
                "WHERE f.seen = 1 AND f.source IN ($q)", sources.map { it.id }.toTypedArray()).use { c ->
            while (c.moveToNext()) {
                val w = Watch(c.getLong(2), c.getLong(3), c.getInt(4) == 1, c.getLong(5))
                val was = out[c.getString(1)]
                out[c.getString(1)] = (was?.first.orEmpty() + c.getLong(0)) to (if (was != null && was.second.at > w.at) was.second else w)
            }
        }
        return out
    }
}

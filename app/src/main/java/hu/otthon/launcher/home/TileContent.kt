package hu.otthon.launcher.home

import android.content.Context
import android.graphics.Bitmap
import hu.otthon.launcher.base.Bg
import hu.otthon.launcher.base.Config
import hu.otthon.launcher.base.LowRam
import hu.otthon.launcher.base.MemoryGuard
import hu.otthon.launcher.base.Pictures
import hu.otthon.launcher.core.Immich
import hu.otthon.launcher.games.Games
import hu.otthon.launcher.media.MediaLib
import hu.otthon.launcher.media.Reco
import hu.otthon.launcher.music.MusicItem
import hu.otthon.launcher.music.MusicSection
import hu.otthon.launcher.music.MusicSystem
import hu.otthon.launcher.photos.PhotoReco
import hu.otthon.launcher.photos.Photos
import java.time.LocalDate

/**
 * What is in the library, the music, the photos and the games, as a few pictures for their tiles
 * on the Metro wall. Found in the background, kept in memory only, and looked for again after a
 * while ([due]).
 */
object TileContent {
    const val LIBRARY = "library"
    const val MUSIC = "music"
    const val PHOTOS = "photos"
    const val GAMES = "games"
    val ALL = listOf(LIBRARY, MUSIC, PHOTOS, GAMES)

    /** So many sides a tile has at most. */
    const val MOST = 6
    /** So many games are looked at for a cover: the first look may have to ask the internet for each. */
    private const val TRIES = 14
    private const val EVERY = 30 * 60_000L
    /** Nothing was found, or not reached: sooner again. */
    private const val EMPTY = 2 * 60_000L

    /** A picture for a tile; [square]: a cover, which a wide tile shows whole beside its words. */
    class Pic(val title: String, val sub: String, val key: String, val square: Boolean, val load: (width: Int, done: (Bitmap?) -> Unit) -> Unit)

    private val asked = HashMap<String, Long>()
    private val running = HashSet<String>()
    private val found = HashMap<String, List<Pic>>()

    /** What was found last. Main thread, as all of this but [look]. */
    fun of(what: String): List<Pic> = found[what].orEmpty()

    /** Looks for it when it is time to; [done]: there is something new. */
    fun ask(ctx: Context, cfg: Config, what: String, now: Long = android.os.SystemClock.elapsedRealtime(), done: () -> Unit) {
        if (what in running || !due(asked[what], of(what).isEmpty(), now) || MemoryGuard.short) return
        running.add(what)
        asked[what] = now
        val app = ctx.applicationContext
        Bg.slow({ look(app, cfg, what) }) { list ->
            running.remove(what)
            // not reached now: what was there stays
            if (!list.isNullOrEmpty()) { found[what] = list; done() }
        }
    }

    internal fun due(last: Long?, empty: Boolean, now: Long) = last == null || now - last >= if (empty) EMPTY else EVERY

    private var whose: String? = null

    /** Another music system or another photo account was chosen: what was found is not theirs, all of it anew. */
    fun settings(ctx: Context, cfg: Config) {
        val now = listOf(MusicSystem.current(ctx, cfg)?.key, Photos.url(ctx), if (Photos.ready(ctx)) Photos.whose(ctx) else "").joinToString("|")
        if (whose != null && whose != now) forget()
        whose = now
    }

    internal fun forget() { asked.clear(); found.clear(); trim() }

    init { LowRam.register(false) { trim() } }

    internal var look: (Context, Config, String) -> List<Pic> = { ctx, cfg, what ->
        when (what) {
            LIBRARY -> programs(ctx, MediaLib.newest(ctx, 15).let { MediaLib.programs(ctx, it) })
            PHOTOS -> photos(ctx)
            MUSIC -> music(ctx, cfg)
            else -> games(ctx)
        }
    }

    private fun programs(ctx: Context, list: List<Reco.Program>) =
        list.filter { !it.image.isNullOrBlank() }.distinctBy { it.image }.take(MOST).map { p ->
            Pic(p.title, p.subtitle, p.image!!, false) { w, done -> Reco.loadPicture(ctx, p.image, w, p.pkg) { done(it) } }
        }

    /** Of this day in earlier years; on a day without any, or until they are found, a few of all of them. */
    private fun photos(ctx: Context): List<Pic> {
        val today = programs(ctx, PhotoReco.row(ctx)?.programs.orEmpty())
        if (today.isNotEmpty()) return today
        return Photos.mix(ctx, Photos.whose(ctx), MOST, false).take(MOST).map { a ->
            val address = Photos.ADDRESS + a.id
            Pic("", Immich.caption(a, null), address, false) { w, done -> Reco.loadPicture(ctx, address, w, ctx.packageName) { done(it) } }
        }
    }

    private fun music(ctx: Context, cfg: Config): List<Pic> {
        val source = MusicSystem.current(ctx, cfg)?.source(ctx, cfg) ?: return emptyList()
        source.connect()
        return albums(source.home()).map { i ->
            Pic(i.name, i.sub, i.image!!, true) { w, done -> kept(i.image, w, done) { source.bitmap(i.image, w) } }
        }
    }

    /** Half of them from the first row (heard lately), the rest from the other rows by turns. */
    internal fun albums(rows: List<MusicSection>): List<MusicItem> {
        val with = rows.map { r -> r.items.filter { (it.type == "album" || it.type == "playlist") && !it.image.isNullOrBlank() && !it.standIn } }.filter { it.isNotEmpty() }
        val first = with.firstOrNull() ?: return emptyList()
        val rest = with.drop(1)
        val others = (0 until (rest.maxOfOrNull { it.size } ?: 0)).flatMap { k -> rest.mapNotNull { it.getOrNull(k) } }
        return (first.take(MOST / 2) + others + first.drop(MOST / 2)).distinctBy { it.image }.take(MOST)
    }

    /** Every day other games; only those with a cover. */
    private fun games(ctx: Context): List<Pic> {
        val out = ArrayList<Pic>()
        for (g in Games.list(ctx).shuffled(java.util.Random(LocalDate.now().toEpochDay())).take(TRIES)) {
            if (out.size >= MOST || MemoryGuard.short) break
            if (Games.cover(ctx, g) == null) continue
            out.add(Pic(g.title, "", "game:" + g.id, true) { w, done -> kept("game:" + g.id, w, done) { Games.cover(ctx, g)?.let { Pictures.decode(it, w) } } })
        }
        return out
    }

    // ---------- the covers, small, in memory: a tile that comes round again reads nothing ----------

    private val covers = object : android.util.LruCache<String, Bitmap>(if (LowRam.on) 3_000 else 10_000) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount / 1024
    }

    fun trim() = covers.evictAll()

    private fun kept(key: String, width: Int, done: (Bitmap?) -> Unit, read: () -> Bitmap?) {
        val k = "$key#$width"
        covers.get(k)?.let { done(it); return }
        Bg.slow({ read()?.let { it.copy(Bitmap.Config.RGB_565, false) ?: it } }) { b ->
            if (b != null) covers.put(k, b)
            done(b)
        }
    }
}

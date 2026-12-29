package hu.otthon.launcher.media

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.os.Build
import hu.otthon.launcher.base.LowRam
import hu.otthon.launcher.base.Prefs
import hu.otthon.launcher.core.Previews
import java.io.ByteArrayOutputStream

/**
 * The small pictures shown above the line while skipping in a film ([Previews]). Made in the
 * background by [FrameJob], for the films likely to be watched next: those
 * played last or begun, then the newest not seen yet. They are kept on the Network Storage (.meta\previews), so
 * one TV makes them and all have them; without write access there none are made. Nothing is
 * made while something plays, nor on the TVs with the least memory. Not for USB films.
 */
object FilmPreviews {
    private const val DIR = Nas.META + "\\previews"
    /** No film may take more reading than this; with a slow file the work goes on in the next run. */
    private const val BUDGET = 1536L shl 20
    private const val NEWEST = 30
    private const val W = 320
    private const val H = 180

    fun on(ctx: Context) = Prefs.of(ctx).getBoolean("film_previews", true)
    fun setOn(ctx: Context, on: Boolean) = Prefs.of(ctx).edit().putBoolean("film_previews", on).commit()

    /** Films are left for the next run. */
    @Volatile var pending = false
        private set

    /** The work is going on now (one at a time). */
    private val busy = java.util.concurrent.atomic.AtomicBoolean(false)
    val making get() = busy.get()
    /** The film it is at. */
    @Volatile var at: String? = null
        private set

    internal fun name(path: String) = Nas.hash(path.lowercase()) + ".opv"

    /** The film's pictures, as many as are made so far; null when there are none. */
    fun load(ctx: Context, src: MediaLib.Source, path: String): Previews? {
        if (src.kind != "smb" || !on(ctx)) return null
        return try {
            MediaLib.openShare(ctx, src).use { s ->
                Nas.read(s, "$DIR\\${name(path)}", 8L shl 20) ?: Nas.read(s, "$DIR\\${name(path)}.part", 8L shl 20)
            }?.let { Previews.read(it) }
        } catch (e: Exception) { null }
    }

    /** The files to make pictures for, the likeliest first. */
    internal fun wanted(ctx: Context): List<MediaLib.Item> {
        val all = MediaLib.titles(ctx, raw = true)
        val going = all.filter { t -> t.played > 0 && !t.watched }.sortedByDescending { it.played }.take(12)
        val fresh = all.filter { !it.watched }.sortedByDescending { it.added }.take(NEWEST)
        return (MediaLib.lastPlayed(ctx, 3) + (going + fresh).distinctBy { it.key }.flatMap { t ->
            val items = MediaLib.items(ctx, t).filter { !it.watched }
            // a series: the episode being watched and the two after it
            if (t.series) (items.indexOfFirst { it.position > 0 }.coerceAtLeast(0)).let { items.drop(it).take(3) } else items.take(1)
        }).distinctBy { it.source + it.path }
    }

    /**
     * Makes pictures for [ms] at most; returns for how many films they were finished. First every
     * film gets a quarter of them, over its whole length, then the rest is filled in. [first]:
     * only the first of these rounds, and only for the few films played last. Background thread.
     */
    fun make(ctx: Context, ms: Long, first: Boolean = false): Int {
        if (!on(ctx) || LowRam.lite) { pending = false; return 0 }
        if (!busy.compareAndSet(false, true)) return 0
        try {
            pending = false
            val until = System.currentTimeMillis() + ms
            Frames.stop = false
            val films = if (first) MediaLib.lastPlayed(ctx, 3) else wanted(ctx)
            val closed = HashSet<String>()
            var made = 0
            for (rough in if (first) listOf(true) else listOf(true, false)) {
                made += round(ctx, films, rough, until, closed)
                if (System.currentTimeMillis() > until || Frames.stop) break
            }
            // the other films, and the rest of these, are still to come
            if (first) pending = true
            return made
        } finally { at = null; busy.set(false) }
    }

    private fun round(ctx: Context, films: List<MediaLib.Item>, rough: Boolean, until: Long, closed: HashSet<String>): Int {
        val sources = MediaLib.sources(ctx).filter { it.kind == "smb" }.associateBy { it.id }
        var made = 0
        for (item in films) {
            val src = sources[item.source] ?: continue
            if (src.id in closed) continue
            if (System.currentTimeMillis() > until || Frames.stop || Frames.busy(ctx)) { pending = true; break }
            // kept open while nothing goes through it: a film takes minutes
            val share = try { MediaLib.openPlayerShare(ctx, src) } catch (e: Exception) { closed.add(src.id); pending = true; continue }
            try {
                val file = "$DIR\\${name(item.path)}"
                val claim = "$file.work"
                if (share.share.fileExists(file) || (rough && share.share.fileExists(part(item)))) continue
                val tried = tries(ctx, share, item)
                if (tried.n >= MOST_TRIES) continue
                // one TV at a time on a film; a claim left by a TV that was switched off runs out, this TV's own does not count
                val by = Nas.read(share, claim, 64)?.let { String(it).trim().split(' ') }.orEmpty()
                if (by.getOrNull(1) != WatchShare.id(ctx) && Math.abs(System.currentTimeMillis() - (by.firstOrNull()?.toLongOrNull() ?: 0L)) < 20 * 60_000L) continue
                try {
                    Nas.folder(share, DIR)
                    Nas.write(share, claim, "${System.currentTimeMillis()} ${WatchShare.id(ctx)}".toByteArray())
                } catch (e: Exception) {
                    // no write access there: the work would be lost
                    android.util.Log.w("OtthonMedia", "previews: ${src.label} cannot be written: $e")
                    closed.add(src.id)
                    continue
                }
                at = PlayerLog.file(item.path)
                // counted before the file is opened: one that hangs the reader is left alone after its third try
                try {
                    tried(ctx, share, item, Tries(tried.n + 1, "it did not come to an end"))
                    val p = grab(ctx, src, share, item, rough, until)
                    if (p.whole) {
                        Nas.write(share, file, p.write())
                        if (share.share.fileExists(part(item))) share.share.rm(part(item))
                        made++
                    } else pending = true
                    // stopped on the way: not the file's fault
                    tried(ctx, share, item, null)
                } catch (e: Throwable) {
                    android.util.Log.w("OtthonMedia", "no previews from ${PlayerLog.file(item.path)}: $e")
                    if (e is OutOfMemoryError) MediaLib.trim()
                    // the player took over, or the Network Storage went away: not the file's fault either
                    if (Frames.stop || !share.alive) { pending = true; tried(ctx, share, item, tried.takeIf { it.n > 0 }) }
                    else tried(ctx, share, item, Tries(tried.n + 1, e.message ?: e.javaClass.simpleName))
                }
                share.share.rm(claim)
            } catch (e: Exception) {
                android.util.Log.w("OtthonMedia", "previews not kept: $e")
                pending = true
            } finally {
                try { share.close() } catch (e: Exception) { }
            }
        }
        return made
    }

    // ---------- how it stands, for the settings ----------

    /** Of [of] films likely to be watched: [ready] whole, [partly] of use already, [failed] given up on this TV (with why). */
    class Standing(val of: Int, val ready: Int, val partly: Int, val failed: List<String>, val state: String)

    /** Background thread. */
    fun standing(ctx: Context): Standing {
        val sources = MediaLib.sources(ctx).filter { it.kind == "smb" }.associateBy { it.id }
        val films = wanted(ctx).filter { it.source in sources }
        var ready = 0
        var partly = 0
        val failed = ArrayList<String>()
        var trouble: String? = null
        for ((id, mine) in films.groupBy { it.source }) {
            try {
                MediaLib.openShare(ctx, sources.getValue(id)).use { s ->
                    val there = if (s.share.folderExists(DIR)) s.share.list(DIR).mapTo(HashSet()) { it.fileName } else HashSet<String>()
                    for (f in mine) when {
                        name(f.path) in there -> ready++
                        name(f.path) + ".part" in there -> partly++
                        name(f.path) + "." + WatchShare.id(ctx) + ".tries" in there ->
                            tries(ctx, s, f).let { if (it.n >= MOST_TRIES) failed.add(PlayerLog.file(f.path) + ": " + it.why) }
                    }
                    if (trouble == null) try {
                        Nas.folder(s, DIR)
                        val test = "$DIR\\write-test-" + WatchShare.id(ctx)
                        Nas.write(s, test, byteArrayOf(1))
                        s.share.rm(test)
                    } catch (e: Exception) { trouble = "The Network Storage cannot be written: its user needs the right to write" }
                }
            } catch (e: Exception) { trouble = "The Network Storage cannot be reached" }
        }
        val waits = Frames.busyWhy(ctx)
        return Standing(films.size, ready, partly, failed, when {
            !on(ctx) -> "Off"
            LowRam.lite -> "Not on this TV: it needs more memory"
            sources.isEmpty() -> "Only for films on the Network Storage"
            trouble != null -> trouble!!
            making -> "Being made now"
            ready + failed.size >= films.size -> "Done"
            waits != null -> "Waiting: $waits"
            else -> "Goes on in a few minutes"
        })
    }

    /** From the settings: now, not waiting for the background run. */
    fun makeNow(ctx: Context, done: () -> Unit) {
        val app = ctx.applicationContext
        Thread({
            try { make(app, 30 * 60_000L) } catch (e: Throwable) { hu.otthon.launcher.base.CrashLog.note(e, "FilmPreviews.makeNow") }
            if (pending) FrameJob.soon(app)
            hu.otthon.launcher.base.Bg.main.post { done() }
        }, "previews-now").apply { priority = Thread.MIN_PRIORITY; start() }
    }

    // ---------- one film ----------

    /** What is made so far of a film, beside the finished ones until it is whole. */
    private fun part(item: MediaLib.Item) = "$DIR\\${name(item.path)}.part"

    private const val MOST_TRIES = 3
    private class Tries(val n: Int, val why: String)

    /** How often this TV began a film without coming to an end with it, and why (another TV's decoder may manage it). A new version of the launcher tries again. */
    private fun triesFile(ctx: Context, item: MediaLib.Item) = "$DIR\\${name(item.path)}.${WatchShare.id(ctx)}.tries"
    private fun tries(ctx: Context, s: MediaLib.SmbShare, item: MediaLib.Item): Tries {
        val t = Nas.read(s, triesFile(ctx, item), 4096)?.let { String(it).split('|', limit = 3) } ?: return Tries(0, "")
        return if (t.size < 3 || t[1] != version(ctx)) Tries(0, "") else Tries(t[0].toIntOrNull() ?: 0, t[2])
    }
    private fun tried(ctx: Context, s: MediaLib.SmbShare, item: MediaLib.Item, t: Tries?) {
        if (t != null) Nas.write(s, triesFile(ctx, item), "${t.n}|${version(ctx)}|${t.why.take(200)}".toByteArray())
        else if (s.share.fileExists(triesFile(ctx, item))) s.share.rm(triesFile(ctx, item))
    }
    @Suppress("DEPRECATION")
    private fun version(ctx: Context) = ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionCode.toString()

    /** Goes on with a film until it is whole ([rough]: until its first quarter is there), the time is up or something plays. An exception: it cannot be read. */
    private fun grab(ctx: Context, src: MediaLib.Source, share: MediaLib.SmbShare, item: MediaLib.Item, rough: Boolean, until: Long): Previews {
        val before = Nas.read(share, part(item), 8L shl 20)?.let { Previews.read(it) }
        val smb = SmbMediaSource(MediaLib.openShare(ctx, src), item.path, BUDGET) { Frames.stop }
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(smb)
            val duration = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            val step = Previews.step(duration)
            val count = Previews.count(duration)
            // too short to need any: kept as a file without pictures, so that it is not asked again
            if (step in 1..Long.MAX_VALUE && count < 3) return Previews(step, count, List(count) { ByteArray(0) })
            if (step <= 0) throw java.io.IOException("the TV cannot tell its length")
            val order = Previews.order(count)
            val goal = if (rough) Previews.rough(count) else count
            val out = ArrayList<ByteArray>()
            if (before != null && before.spread && before.stepMs == step && before.count == count) out.addAll(before.pictures)
            var good = out.size
            fun keep() { if (out.size > good) { Nas.write(share, part(item), Previews(step, count, out).write()); good = out.size } }
            var empty = 0
            while (out.size < goal) {
                if (Frames.stop || System.currentTimeMillis() > until || (out.size % 5 == 0 && Frames.busy(ctx))) break
                // read too much already: what is there has to do
                if (smb.read > BUDGET) { while (out.size < count) out.add(ByteArray(0)); break }
                val shot = shot(r, order[out.size] * step)
                // stopped while at it: this one is made again
                if (Frames.stop) break
                out.add(shot)
                empty = if (shot.isEmpty()) empty + 1 else 0
                // nothing any more: the TV cannot decode the film in the background, or the Network Storage went away
                if (empty >= 6) {
                    repeat(empty) { out.removeAt(out.size - 1) }
                    keep()
                    throw java.io.IOException("the TV cannot decode its picture in the background")
                }
                // now and then: a TV switched off on the way loses little
                if (empty == 0 && out.size - good >= 12) keep()
            }
            val p = Previews(step, count, out)
            if (!p.whole) keep()
            android.util.Log.i("OtthonMedia", "previews of ${PlayerLog.file(item.path)}: ${out.size} of $count, ${smb.read shr 20} MB read")
            return p
        } finally {
            try { r.release() } catch (e: Exception) { }
            try { smb.close() } catch (e: Exception) { }
        }
    }

    private fun shot(r: MediaMetadataRetriever, atMs: Long): ByteArray {
        val f = try {
            if (Build.VERSION.SDK_INT >= 27) r.getScaledFrameAtTime(atMs * 1000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, W, H)
            else r.getFrameAtTime(atMs * 1000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
        } catch (e: Exception) { null } ?: return ByteArray(0)
        val small = if (f.width <= W) f else Bitmap.createScaledBitmap(f, W, (f.height * W / f.width).coerceAtLeast(1), true)
        if (small !== f) f.recycle()
        val out = ByteArrayOutputStream()
        small.compress(Bitmap.CompressFormat.JPEG, 72, out)
        small.recycle()
        return out.toByteArray()
    }
}

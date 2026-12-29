package hu.otthon.launcher.media

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.os.Build
import hu.otthon.launcher.base.LowRam
import hu.otthon.launcher.base.Prefs
import hu.otthon.launcher.core.Previews
import java.io.ByteArrayOutputStream
import java.io.File

/**
 * The small pictures shown above the line while skipping in a film ([Previews]). Made in the
 * background after the other work of [FrameJob], for the films likely to be watched next: those
 * begun, then the newest not seen yet. They are kept on the Network Storage (.meta\previews), so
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

    internal fun name(path: String) = Nas.hash(path.lowercase()) + ".opv"

    /** The film's pictures, when they are made; null when there are none. */
    fun load(ctx: Context, src: MediaLib.Source, path: String): Previews? {
        if (src.kind != "smb" || !on(ctx)) return null
        return try {
            MediaLib.openShare(ctx, src).use { s -> Nas.read(s, "$DIR\\${name(path)}", 8L shl 20) }?.let { Previews.read(it) }
        } catch (e: Exception) { null }
    }

    /** The files to make pictures for, the likeliest first. */
    internal fun wanted(ctx: Context): List<MediaLib.Item> {
        val all = MediaLib.titles(ctx, raw = true)
        val going = all.filter { t -> t.played > 0 && !t.watched }.sortedByDescending { it.played }.take(12)
        val fresh = all.filter { !it.watched }.sortedByDescending { it.added }.take(NEWEST)
        return (going + fresh).distinctBy { it.key }.flatMap { t ->
            val items = MediaLib.items(ctx, t).filter { !it.watched }
            // a series: the episode being watched and the two after it
            if (t.series) (items.indexOfFirst { it.position > 0 }.coerceAtLeast(0)).let { items.drop(it).take(3) } else items.take(1)
        }.distinctBy { it.source + it.path }
    }

    /** Makes pictures for [ms] at most; returns for how many films they were finished. Background thread, from [FrameJob]. */
    fun make(ctx: Context, ms: Long): Int {
        pending = false
        if (!on(ctx) || LowRam.lite) return 0
        val until = System.currentTimeMillis() + ms
        Frames.stop = false
        val sources = MediaLib.sources(ctx).filter { it.kind == "smb" }.associateBy { it.id }
        var made = 0
        val closed = HashSet<String>()
        for (item in wanted(ctx)) {
            val src = sources[item.source] ?: continue
            if (src.id in closed || tooOften(ctx, item)) continue
            if (System.currentTimeMillis() > until || Frames.stop || Frames.busy(ctx)) { pending = true; break }
            val share = try { MediaLib.openShare(ctx, src) } catch (e: Exception) { closed.add(src.id); continue }
            val claim = "$DIR\\${name(item.path)}.work"
            try {
                if (share.share.fileExists("$DIR\\${name(item.path)}")) { share.close(); continue }
                // one TV at a time on a film; a claim left by a TV that was switched off runs out
                val since = Nas.read(share, claim, 64)?.let { String(it).trim().toLongOrNull() } ?: 0L
                if (Math.abs(System.currentTimeMillis() - since) < 20 * 60_000L) { share.close(); continue }
                Nas.folder(share, DIR)
                Nas.write(share, claim, System.currentTimeMillis().toString().toByteArray())
            } catch (e: Exception) {
                // no write access there: the work would be lost
                android.util.Log.w("OtthonMedia", "previews: ${src.label} cannot be written: $e")
                closed.add(src.id)
                try { share.close() } catch (x: Exception) { }
                continue
            }
            // counted before the file is opened: one that hangs the reader is left alone after its third try
            tried(ctx, item, tries(ctx, item) + 1)
            val whole = try { grab(ctx, src, item, until) } catch (e: Throwable) {
                android.util.Log.w("OtthonMedia", "no previews from ${PlayerLog.file(item.path)}: $e")
                null
            }
            try {
                if (whole != null && whole.whole && whole.pictures.any { it.isNotEmpty() }) {
                    Nas.write(share, "$DIR\\${name(item.path)}", whole.write())
                    part(ctx, item).delete()
                    made++
                }
                // stopped on the way: not the file's fault
                if (whole != null) tried(ctx, item, 0)
                if (whole != null && !whole.whole) pending = true
                share.share.rm(claim)
            } catch (e: Exception) {
                android.util.Log.w("OtthonMedia", "previews not kept: $e")
            } finally {
                try { share.close() } catch (e: Exception) { }
            }
        }
        return made
    }

    // ---------- one film ----------

    /** What is made so far of a film, kept on the TV until it is whole. */
    private fun part(ctx: Context, item: MediaLib.Item) = File(File(ctx.noBackupFilesDir, "previews").apply { mkdirs() }, name(item.path) + ".part")

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("previews", Context.MODE_PRIVATE)
    private fun tries(ctx: Context, item: MediaLib.Item) = prefs(ctx).getInt(name(item.path), 0)
    private fun tried(ctx: Context, item: MediaLib.Item, n: Int) =
        prefs(ctx).edit().apply { if (n == 0) remove(name(item.path)) else putInt(name(item.path), n) }.commit()
    private fun tooOften(ctx: Context, item: MediaLib.Item) = tries(ctx, item) >= 3

    /** Goes on with a film until it is whole, the time is up or something plays. Null: it cannot be read. */
    private fun grab(ctx: Context, src: MediaLib.Source, item: MediaLib.Item, until: Long): Previews? {
        val file = part(ctx, item)
        val before = if (file.exists()) Previews.read(file.readBytes()) else null
        val smb = SmbMediaSource(MediaLib.openShare(ctx, src), item.path, BUDGET) { Frames.stop }
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(smb)
            val duration = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            val step = Previews.step(duration)
            val count = Previews.count(duration)
            if (step <= 0 || count < 3) return null
            val out = ArrayList<ByteArray>()
            if (before != null && before.stepMs == step && before.count == count) out.addAll(before.pictures)
            while (out.size < count) {
                if (Frames.stop || System.currentTimeMillis() > until || (out.size % 5 == 0 && Frames.busy(ctx))) break
                // read too much already: what is there has to do
                if (smb.read > BUDGET) { while (out.size < count) out.add(ByteArray(0)); break }
                val shot = shot(r, out.size * step)
                // stopped while at it: this one is made again
                if (Frames.stop) break
                out.add(shot)
                // nothing any more: the TV cannot decode the film in the background, or the Network Storage went away
                if (out.size >= 6 && out.takeLast(6).all { it.isEmpty() }) {
                    val good = out.dropLastWhile { it.isEmpty() }
                    if (good.isNotEmpty()) file.writeBytes(Previews(step, count, good).write())
                    throw java.io.IOException("no pictures from ${out.size - 6} on")
                }
            }
            val p = Previews(step, count, out)
            if (!p.whole) file.writeBytes(p.write())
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

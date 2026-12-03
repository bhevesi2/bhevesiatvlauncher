package hu.otthon.launcher.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Shader
import android.media.AudioManager
import android.media.MediaDataSource
import android.media.MediaMetadataRetriever
import android.os.Build
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import com.hierynomus.msdtyp.AccessMask
import com.hierynomus.mssmb2.SMB2CreateDisposition
import com.hierynomus.mssmb2.SMB2ShareAccess
import java.io.File
import java.security.MessageDigest
import java.util.EnumSet
import hu.otthon.launcher.base.Prefs
import hu.otthon.launcher.core.FramePick
import hu.otthon.launcher.tv.TvState

/**
 * Pictures for the films and series no film database knows: a frame of the file itself, chosen
 * from a few (see [FramePick]), made into a backdrop and a poster with the title on it. They are
 * made in the background now and then ([FrameJob]), a few films at a time and never while
 * something plays, reading only a little of each file. Kept on the TV (frames/), shown in place
 * of the missing pictures; a title found later by TMDB, TVmaze or Wikipedia gets its real
 * pictures and its frames are thrown away. They can be turned off and deleted in the settings.
 *
 * The first time (and after the pictures are deleted) the whole library is looked through, in
 * runs of a few minutes one after another; after that only the films that come new.
 */
object Frames {
    private const val PREF = "media_frames"
    private const val PREFIX = "frame:"
    /** The last file of the library when it was all looked through; none yet: not looked through. */
    private const val UPTO = "media_frames_upto"

    /** The whole library has been looked through once (since the pictures were last deleted). */
    fun lookedThrough(ctx: Context) = Prefs.of(ctx).getLong(UPTO, -1L) >= 0

    /** The first look through the whole library is on and not finished yet. */
    fun lookingThrough(ctx: Context) = on(ctx) && !lookedThrough(ctx)

    fun on(ctx: Context) = Prefs.of(ctx).getBoolean(PREF, true)
    fun setOn(ctx: Context, on: Boolean) = Prefs.of(ctx).edit().putBoolean(PREF, on).apply()

    private fun dir(ctx: Context) = File(ctx.noBackupFilesDir, "frames")

    /** The file name of a title's pictures (its key, made short and safe). */
    fun name(key: String): String = MessageDigest.getInstance("SHA-1").digest(key.toByteArray())
        .take(10).joinToString("") { "%02x".format(it) }

    private fun backdropFile(ctx: Context, key: String) = File(dir(ctx), name(key) + ".b.jpg")
    private fun posterFile(ctx: Context, key: String) = File(dir(ctx), name(key) + ".p.jpg")
    private fun failedFile(ctx: Context, key: String) = File(dir(ctx), name(key) + ".none")

    /** A picture's path as the library keeps it ("frame:/…"), and back. */
    fun isFrame(path: String?) = path != null && path.startsWith(PREFIX)
    fun file(path: String): File? = if (isFrame(path)) File(path.removePrefix(PREFIX)) else null

    /** As an address for the home screen's rows. */
    fun uri(path: String) = "file://" + path.removePrefix(PREFIX)

    /** A title with its missing pictures filled from its frames, where they have been made. */
    fun fill(ctx: Context, t: MediaLib.Title): MediaLib.Title {
        if (t.poster != null && t.backdrop != null) return t
        if (!on(ctx)) return t
        val b = backdropFile(ctx, t.key).takeIf { it.exists() }
        val p = posterFile(ctx, t.key).takeIf { it.exists() }
        if (b == null && p == null) return t
        return t.copy(poster = t.poster ?: p?.let { PREFIX + it.path }, backdrop = t.backdrop ?: b?.let { PREFIX + it.path })
    }

    /** How many titles have pictures made, and how much room they take. */
    fun usage(ctx: Context): Pair<Int, Long> {
        val files = dir(ctx).listFiles() ?: return 0 to 0L
        return files.count { it.name.endsWith(".b.jpg") } to files.sumOf { it.length() }
    }

    /** Every picture made (and every "could not be made"): made again in the background, if they are on. */
    fun clear(ctx: Context) {
        dir(ctx).listFiles()?.forEach { it.delete() }
        Prefs.of(ctx).edit().remove(UPTO).apply()
        MediaLib.trim()
    }

    /** The titles that still need pictures of their own (no poster or no backdrop from anywhere). */
    private fun wanting(ctx: Context): List<MediaLib.Title> =
        MediaLib.titles(ctx, raw = true).filter { it.poster == null || it.backdrop == null }

    /**
     * The pictures of titles that do not need them any more: found since by a film database, or
     * gone from the library. Run after each lookup.
     */
    fun sweep(ctx: Context): Int {
        val files = dir(ctx).listFiles() ?: return 0
        if (files.isEmpty()) return 0
        val keep = wanting(ctx).map { name(it.key) }.toSet()
        var gone = 0
        for (f in files) if (f.name.substringBefore('.') !in keep) { f.delete(); gone++ }
        if (gone > 0) MediaLib.trim()
        return gone
    }

    /**
     * Something is playing (on this TV, in any app), or our player is open (paused too: it holds
     * the video decoder): the network and the decoder are left to it.
     */
    fun busy(ctx: Context): Boolean = busyWhy(ctx) != null

    /** What keeps the work waiting now, in a few words; null when nothing does. */
    fun busyWhy(ctx: Context): String? {
        val audio = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        return when {
            audio.isMusicActive -> "sound playing"
            TvState.state(ctx) == "watching" -> "an app in front"
            playerOpen(ctx) -> "the player open"
            else -> null
        }
    }

    /**
     * Our player's mark while it is open (it runs in a process of its own). A mark with no player
     * process behind it (the system ended the process without a word) does not count, nor an old one.
     */
    private fun playing(ctx: Context) = File(ctx.noBackupFilesDir, "player_open")
    private fun playerOpen(ctx: Context): Boolean {
        val f = playing(ctx)
        if (!f.exists()) return false
        if (System.currentTimeMillis() - f.lastModified() > 6 * 3600_000L || !playerProcess(ctx)) {
            // a film starting writes the mark before its process is up: a few seconds' grace
            if (System.currentTimeMillis() - f.lastModified() > 20_000) { f.delete(); return false }
        }
        return true
    }

    private fun playerProcess(ctx: Context): Boolean = try {
        val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager
        am.runningAppProcesses?.any { it.processName == ctx.packageName + ":player" } == true
    } catch (e: Exception) { true }

    /** A background run's start and how it went ("made 3", "waited: sound playing"…), for the TV's state. */
    fun noteRun(ctx: Context, what: String) {
        Prefs.of(ctx).edit().putString("media_frames_job", java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.US)
            .format(java.util.Date()) + " " + what).apply()
    }

    @Volatile var running = false
        private set

    /** Now, from the settings (on this thread of its own), not waiting for the background run. */
    fun makeNow(ctx: Context, done: (Int) -> Unit) {
        if (running) return
        val app = ctx.applicationContext
        Thread({
            val made = try { sweep(app); make(app) } catch (e: Throwable) { CrashLogNote(e); 0 }
            noteRun(app, "asked for in the settings: made $made")
            hu.otthon.launcher.base.Bg.main.post { done(made) }
        }, "frames-now").apply { priority = Thread.MIN_PRIORITY; start() }
    }

    private fun CrashLogNote(e: Throwable) = hu.otthon.launcher.base.CrashLog.note(e, "Frames.makeNow")

    /**
     * A film is about to play: the picture being made now is given up at once (its file is read
     * no further, the decoder is let go) and no more are made while the player is open.
     */
    fun playerStarts(ctx: Context) {
        stoppedByPlayer = true
        stop = true
        try { playing(ctx).apply { writeText(""); setLastModified(System.currentTimeMillis()) } } catch (e: Exception) { }
    }

    fun playerEnds(ctx: Context) {
        try { playing(ctx).delete() } catch (e: Exception) { }
    }

    @Volatile var stop = false
    @Volatile private var stoppedByPlayer = false

    /**
     * Makes the pictures of the titles that have none: the first time every one in the library
     * (in runs of up to eight minutes, the system's limit for background work being ten), after
     * that only the films new since, up to ten at a time. Stops as soon as something starts
     * playing. Returns how many were made. Background thread.
     */
    @Synchronized
    fun make(ctx: Context): Int {
        // the TVs with the least memory: the launcher's memory is for the home screen
        if (!on(ctx) || hu.otthon.launcher.base.LowRam.lite) return 0
        running = true
        try { return makeAll(ctx) } finally { running = false }
    }

    private fun makeAll(ctx: Context): Int {
        stop = false
        renew(ctx)
        val started = System.currentTimeMillis()
        val whole = !lookedThrough(ctx)
        val upto = Prefs.of(ctx).getLong(UPTO, -1L)
        val last = MediaLib.lastFileId(ctx)
        val max = if (whole) Int.MAX_VALUE else 10
        val until = System.currentTimeMillis() + if (whole) 8 * 60_000L else 4 * 60_000L
        dir(ctx).mkdirs()
        var made = 0
        var cut = false
        for (t in wanting(ctx)) {
            if (made >= max || stop || System.currentTimeMillis() > until || busy(ctx)) { cut = true; break }
            if (backdropFile(ctx, t.key).exists()) continue
            val items = MediaLib.items(ctx, t)
            // once the library has been looked through: only the films (and episodes) come since
            if (!whole && items.none { it.id > upto }) continue
            val item = items.firstOrNull() ?: continue
            // a folder not set up on this TV (any more): not this film's fault, nothing kept against it
            if (MediaLib.sources(ctx).none { it.id == item.source }) continue
            val mtime = MediaLib.mtime(ctx, item.id)
            val failed = failedFile(ctx, t.key)
            var tries = 0
            if (failed.exists()) {
                val f = failed.readText().split(' ')
                val at = f.getOrNull(0)?.toLongOrNull() ?: 0L
                val was = f.getOrNull(1)?.toLongOrNull() ?: 0L
                // "trying": a run that ended while at this film (the system stopped it, or the file hung)
                tries = if (f.getOrNull(2) == "trying") f.getOrNull(3)?.toIntOrNull() ?: 1 else Int.MAX_VALUE
                if (tries >= 2 && !FramePick.tryAgain(at, was, mtime, System.currentTimeMillis())) continue
                if (tries >= 2) tries = 0
            }
            // written before: a file that hangs the reader is left alone after its second try
            failed.writeText("${System.currentTimeMillis()} $mtime trying ${tries + 1}")
            stoppedByPlayer = false
            val frame = try { grab(ctx, item) } catch (e: Unreachable) {
                // the NAS cannot be reached now: the rest waits for the next run, no film is blamed
                android.util.Log.w("OtthonMedia", "frames: ${e.message}")
                failed.delete()
                cut = true
                break
            } catch (e: Throwable) {
                android.util.Log.w("OtthonMedia", "no frame from ${item.path}: $e")
                null
            }
            if (frame == null) {
                // a film starting stopped it: not this file's fault
                if (stoppedByPlayer) failed.delete()
                else if (!stop) failed.writeText("${System.currentTimeMillis()} $mtime failed")
                continue
            }
            try {
                save(backdrop(frame), backdropFile(ctx, t.key))
                save(poster(frame, t), posterFile(ctx, t.key))
                failed.delete()
                made++
            } finally {
                frame.recycle()
            }
        }
        if (made > 0) MediaLib.trim()
        Prefs.of(ctx).edit().putLong("media_frames_run", started).putInt("media_frames_made", made).apply()
        // all of it seen: from now on only what comes after the files there are now
        if (whole && !cut) {
            Prefs.of(ctx).edit().putLong(UPTO, last).apply()
            android.util.Log.i("OtthonMedia", "the whole library looked through for pictures from frames")
        }
        return made
    }

    private fun save(b: Bitmap, f: File) {
        val tmp = File(f.path + ".tmp")
        tmp.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 85, it) }
        tmp.renameTo(f)
        b.recycle()
    }

    // ---------- reading a frame ----------

    /** The NAS (or the folder on it) cannot be reached at all now. */
    class Unreachable(why: String) : Exception(why)

    /**
     * Once after an update that changed which films are left alone: what was kept against them
     * (could not be read) is forgotten and the library looked through again. The pictures made stay.
     * 2: films were blamed for folders taken off and for a NAS out of reach.
     */
    private const val GEN = 2

    private fun renew(ctx: Context) {
        val p = Prefs.of(ctx)
        if (p.getInt("media_frames_gen", 0) >= GEN) return
        dir(ctx).listFiles()?.forEach { if (it.name.endsWith(".none")) it.delete() }
        p.edit().remove(UPTO).putInt("media_frames_gen", GEN).apply()
    }

    /** For the TV's state in Home Assistant: how many titles have pictures, and how the work goes. */
    fun status(ctx: Context): String {
        if (!on(ctx)) return "off"
        val p = Prefs.of(ctx)
        val run = p.getLong("media_frames_run", 0L)
        val (made, _) = usage(ctx)
        val failed = dir(ctx).listFiles()?.count { it.name.endsWith(".none") } ?: 0
        val metered = try { (ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager).isActiveNetworkMetered } catch (e: Exception) { false }
        return "$made made, $failed could not be read, " + (if (lookingThrough(ctx)) "looking through the library" else "only new films") +
            (if (run > 0) ", last made " + java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.US).format(java.util.Date(run)) +
                " (${p.getInt("media_frames_made", 0)})" else ", none made yet") +
            ", job: " + (p.getString("media_frames_job", null) ?: "not started yet") + FrameJob.pending(ctx) +
            (if (metered) ", network metered (the background run waits for an unmetered one)" else "")
    }

    /** A file on the NAS read for the frame grabber: only the parts it asks for, and no more than the budget. */
    private class SmbSource(private val share: MediaLib.SmbShare, path: String) : MediaDataSource() {
        private val file = share.share.openFile(path, EnumSet.of(AccessMask.GENERIC_READ), null, SMB2ShareAccess.ALL, SMB2CreateDisposition.FILE_OPEN, null)
        private val length = file.fileInformation.standardInformation.endOfFile
        var read = 0L

        override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
            if (stop || position >= length) return -1
            if (read > FramePick.BUDGET * 2) throw java.io.IOException("read enough of it")
            val n = file.read(buffer, position, offset, minOf(size.toLong(), length - position).toInt())
            if (n > 0) read += n
            return n
        }

        override fun getSize() = length
        override fun close() {
            try { file.close() } catch (e: Exception) { }
            share.close()
        }
    }

    /** The best of a few frames of the item's file, its black bars cut off; null when it cannot be read. */
    private fun grab(ctx: Context, item: MediaLib.Item): Bitmap? {
        val src = MediaLib.sources(ctx).firstOrNull { it.id == item.source } ?: return null
        val r = MediaMetadataRetriever()
        var smb: SmbSource? = null
        try {
            if (src.kind == "usb") r.setDataSource(item.path)
            else {
                val share = try { MediaLib.openShare(ctx, src) } catch (e: Exception) { throw Unreachable("can't reach ${src.host}: $e") }
                smb = try { SmbSource(share, item.path) } catch (e: Exception) {
                    share.close()
                    // the file itself gone or locked: this film's; the connection dropped: nobody's
                    if (e.toString().contains("NOT_FOUND", true) || e.toString().contains("ACCESS_DENIED", true)) throw e
                    throw Unreachable("can't open ${item.path}: $e")
                }
                r.setDataSource(smb)
            }
            val duration = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            var best: Bitmap? = null
            var bestScore = Double.NEGATIVE_INFINITY
            var bestBars = 0 to 0
            for (at in FramePick.times(duration)) {
                if (stop || (smb != null && smb.read > FramePick.BUDGET)) break
                val f = try {
                    if (Build.VERSION.SDK_INT >= 27) r.getScaledFrameAtTime(at * 1000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 1280, 720)
                    else r.getFrameAtTime(at * 1000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)?.let { full ->
                        // Android 8 gives the frame whole (a 4K one is 33 MB): made small at once, in the launcher's memory
                        if (full.width <= 1280) full
                        else Bitmap.createScaledBitmap(full, 1280, (full.height * 1280L / full.width).toInt().coerceAtLeast(1), true)
                            .also { if (it !== full) full.recycle() }
                    }
                } catch (e: Exception) { null } ?: continue
                val small = Bitmap.createScaledBitmap(f, 64, (64 * f.height / f.width).coerceAtLeast(8), true)
                val px = IntArray(small.width * small.height)
                small.getPixels(px, 0, small.width, 0, 0, small.width, small.height)
                val bars = FramePick.bars(px, small.width, small.height)
                val s = FramePick.score(px, small.width, small.height, bars.first, bars.second)
                val scale = f.height.toFloat() / small.height
                if (small !== f) small.recycle()
                if (s > bestScore) {
                    best?.recycle()
                    best = f; bestScore = s
                    bestBars = (bars.first * scale).toInt() to (bars.second * scale).toInt()
                } else f.recycle()
            }
            val b = best ?: return null
            val h = b.height - bestBars.first - bestBars.second
            if (h < b.height / 3 || (bestBars.first == 0 && bestBars.second == 0)) return b
            return Bitmap.createBitmap(b, 0, bestBars.first, b.width, h).also { if (it !== b) b.recycle() }
        } finally {
            try { r.release() } catch (e: Exception) { }
            smb?.let { android.util.Log.i("OtthonMedia", "frame of ${item.path}: ${it.read shr 20} MB read") }
            try { smb?.close() } catch (e: Exception) { }
        }
    }

    // ---------- the pictures ----------

    /** 1280 × 720, the frame filling it. */
    private fun backdrop(f: Bitmap): Bitmap = cover(f, 1280, 720)

    private fun cover(f: Bitmap, w: Int, h: Int): Bitmap {
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val s = maxOf(w.toFloat() / f.width, h.toFloat() / f.height)
        val cw = (w / s).toInt().coerceAtMost(f.width)
        val ch = (h / s).toInt().coerceAtMost(f.height)
        val x = (f.width - cw) / 2
        val y = (f.height - ch) / 2
        Canvas(out).drawBitmap(f, Rect(x, y, x + cw, y + ch), Rect(0, 0, w, h), Paint(Paint.FILTER_BITMAP_FLAG))
        return out
    }

    /** 342 × 513 (TMDB's poster size): the middle of the frame, darkening downwards to the title and the year. */
    private fun poster(f: Bitmap, t: MediaLib.Title): Bitmap {
        val w = 342; val h = 513
        val out = cover(f, w, h)
        val c = Canvas(out)
        c.drawRect(0f, h * 0.45f, w.toFloat(), h.toFloat(), Paint().apply {
            shader = LinearGradient(0f, h * 0.45f, 0f, h.toFloat(), 0x00000000, 0xE6000000.toInt(), Shader.TileMode.CLAMP)
        })
        val pad = 22
        val year = t.year?.toString()
        val yearPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xCCFFFFFF.toInt(); textSize = 20f }
        val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFFFFFFFF.toInt(); textSize = 34f; isFakeBoldText = true
            setShadowLayer(6f, 0f, 2f, 0x99000000.toInt())
        }
        val layout = StaticLayout.Builder.obtain(t.title, 0, t.title.length, titlePaint, w - 2 * pad)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL).setMaxLines(3).setEllipsize(TextUtils.TruncateAt.END)
            .setLineSpacing(0f, 0.95f).build()
        val yearH = if (year != null) 30 else 0
        val top = h - pad - yearH - layout.height
        c.save(); c.translate(pad.toFloat(), top.toFloat()); layout.draw(c); c.restore()
        if (year != null) c.drawText(year, pad.toFloat(), (h - pad).toFloat(), yearPaint)
        return out
    }

    /** A picture made here, read for showing (at most [maxW] wide). */
    fun decode(path: String, maxW: Int): Bitmap? {
        val f = file(path) ?: return null
        if (!f.exists()) return null
        var sample = 1
        if (maxW > 0) {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(f.path, bounds)
            while (bounds.outWidth / (sample * 2) >= maxW) sample *= 2
        }
        val b = BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.RGB_565; inSampleSize = sample }) ?: return null
        return if (maxW > 0 && b.width > maxW * 1.15f) Bitmap.createScaledBitmap(b, maxW, b.height * maxW / b.width, true).also { if (it !== b) b.recycle() } else b
    }
}

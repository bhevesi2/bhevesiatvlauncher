package hu.otthon.launcher.media

import hu.otthon.launcher.base.MemoryGuard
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
 * something plays, reading only a little of each file. Kept on the Network Storage
 * ([NasStore]; without one that can be written none are made), shown in place of the missing pictures; a title found later by TMDB, TVmaze or Wikipedia gets its real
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

    /** The file name of a title's pictures (its key, made short and safe). */
    fun name(key: String): String = MessageDigest.getInstance("SHA-1").digest(key.toByteArray())
        .take(10).joinToString("") { "%02x".format(it) }

    private fun backdropName(key: String) = name(key) + ".b.jpg"
    private fun posterName(key: String) = name(key) + ".p.jpg"
    /** What this TV could not read (another TV's decoder may manage it). */
    private fun failedName(ctx: Context, key: String) = name(key) + "." + WatchShare.id(ctx) + ".none"

    /** A picture's path as the library keeps it ("frame:<file name>"); also its address for the home screen's rows. */
    fun isFrame(path: String?) = path != null && path.startsWith(PREFIX)
    fun bytes(ctx: Context, path: String): ByteArray? = NasStore.read(ctx, NasStore.FRAMES, path.removePrefix(PREFIX))

    // ---------- which there are ----------

    /**
     * The names and sizes of the pictures on the Network Storage: the library asks for each of its
     * titles at once and cannot wait for the network. A small list on the TV, written only when
     * it changed.
     */
    @Volatile private var known: Map<String, Long>? = null
    private fun indexFile(ctx: Context) = File(ctx.filesDir, "frames.txt")

    private fun index(ctx: Context): Map<String, Long> = known ?: synchronized(this.lock) {
        known ?: (try {
            indexFile(ctx).readLines().mapNotNull { l -> l.split(' ').takeIf { it.size == 2 }?.let { it[0] to (it[1].toLongOrNull() ?: 0L) } }.toMap()
        } catch (e: Exception) { emptyMap() }).also { known = it }
    }
    private val lock = Any()

    private fun index(ctx: Context, now: Map<String, Long>) = synchronized(this.lock) {
        if (now == index(ctx)) return@synchronized
        known = now
        try { indexFile(ctx).writeText(now.entries.joinToString("\n") { it.key + " " + it.value }) } catch (e: Exception) { }
    }

    /** The list read anew (another TV may have made some). True: there is something new. Background thread. */
    fun look(ctx: Context): Boolean {
        val now = (NasStore.list(ctx, NasStore.FRAMES) ?: return false).filter { it.name.endsWith(".jpg") }.associate { it.name to it.size }
        if (now == index(ctx)) return false
        index(ctx, now)
        return true
    }

    /** A title with its missing pictures filled from its frames, where they have been made. */
    fun fill(ctx: Context, t: MediaLib.Title): MediaLib.Title {
        if (t.poster != null && t.backdrop != null) return t
        if (!on(ctx)) return t
        val all = index(ctx)
        if (all.isEmpty()) return t
        val b = backdropName(t.key).takeIf { it in all }
        val p = posterName(t.key).takeIf { it in all }
        if (b == null && p == null) return t
        return t.copy(poster = t.poster ?: p?.let { PREFIX + it }, backdrop = t.backdrop ?: b?.let { PREFIX + it })
    }

    /** How many titles have pictures made, and how much room they take on the Network Storage. */
    fun usage(ctx: Context): Pair<Int, Long> = index(ctx).let { all -> all.keys.count { it.endsWith(".b.jpg") } to all.values.sum() }

    /** Every picture made (and every "could not be made"): made again in the background, if they are on. Background thread. */
    fun clear(ctx: Context) {
        val all = NasStore.list(ctx, NasStore.FRAMES) ?: return
        for (e in all) NasStore.delete(ctx, NasStore.FRAMES, e.name)
        index(ctx, emptyMap())
        Prefs.of(ctx).edit().remove(UPTO).apply()
        MediaLib.trim()
    }

    /** The titles that still need pictures of their own (no poster or no backdrop from anywhere). */
    private fun wanting(ctx: Context): List<MediaLib.Title> =
        MediaLib.titles(ctx, raw = true).filter { it.poster == null || it.backdrop == null }

    /**
     * The pictures of titles that do not need them any more: found since by a film database, or
     * gone from the library. Run after each lookup. Not before they are two months old: another TV
     * of the house may still show them.
     */
    fun sweep(ctx: Context): Int {
        val all = NasStore.list(ctx, NasStore.FRAMES) ?: return 0
        val old = System.currentTimeMillis() - 60 * 24 * 3600_000L
        val keep by lazy { wanting(ctx).map { name(it.key) }.toSet() }
        val gone = all.filter { it.at in 1 until old && it.name.substringBefore('.') !in keep }
        for (e in gone) NasStore.delete(ctx, NasStore.FRAMES, e.name)
        index(ctx, (all - gone.toSet()).filter { it.name.endsWith(".jpg") }.associate { it.name to it.size })
        if (gone.isNotEmpty()) MediaLib.trim()
        return gone.size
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
            TvState.state(ctx) == "watching" -> "an app in front" + (TvState.frontApp(ctx)?.let { " ($it)" } ?: "")
            playerOpen(ctx) -> "the player open"
            MemoryGuard.short -> "memory running short"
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
        // the film just left may be gone on with: its small pictures come first
        if (FilmPreviews.on(ctx)) FrameJob.soon(ctx, 60_000L)
    }

    /** Memory runs short: as when a player starts, what is being made is given up and made another time. */
    init { MemoryGuard.onShort { stoppedByPlayer = true; stop = true } }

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
        // nowhere to keep them: none are made
        if (!NasStore.ready(ctx)) return 0
        look(ctx)
        renew(ctx)
        val started = System.currentTimeMillis()
        val whole = !lookedThrough(ctx)
        val upto = Prefs.of(ctx).getLong(UPTO, -1L)
        val last = MediaLib.lastFileId(ctx)
        val max = if (whole) Int.MAX_VALUE else 10
        val until = System.currentTimeMillis() + if (whole) 8 * 60_000L else 4 * 60_000L
        val none = NasStore.list(ctx, NasStore.FRAMES).orEmpty().mapTo(HashSet()) { it.name }
        var made = 0
        var cut = false
        // the folders once for the run (each read is a JSON parse), not once per title
        val sources = MediaLib.sources(ctx)
        for (t in wanting(ctx)) {
            if (made >= max || stop || System.currentTimeMillis() > until || busy(ctx)) { cut = true; break }
            if (backdropName(t.key) in index(ctx)) continue
            val items = MediaLib.items(ctx, t)
            // once the library has been looked through: only the films (and episodes) come since
            if (!whole && items.none { it.id > upto }) continue
            val item = items.firstOrNull() ?: continue
            // a folder not set up on this TV (any more): not this film's fault, nothing kept against it
            if (sources.none { it.id == item.source }) continue
            val mtime = MediaLib.mtime(ctx, item.id)
            val failed = failedName(ctx, t.key)
            fun note(s: String) = NasStore.write(ctx, NasStore.FRAMES, failed, s.toByteArray())
            fun forgive() = NasStore.delete(ctx, NasStore.FRAMES, failed)
            var tries = 0
            if (failed in none) {
                val f = NasStore.read(ctx, NasStore.FRAMES, failed)?.let { String(it) }.orEmpty().split(' ')
                val at = f.getOrNull(0)?.toLongOrNull() ?: 0L
                val was = f.getOrNull(1)?.toLongOrNull() ?: 0L
                // "trying": a run that ended while at this film (the system stopped it, or the file hung)
                tries = if (f.getOrNull(2) == "trying") f.getOrNull(3)?.toIntOrNull() ?: 1 else Int.MAX_VALUE
                if (tries >= 2 && !FramePick.tryAgain(at, was, mtime, System.currentTimeMillis())) continue
                if (tries >= 2) tries = 0
            }
            // written before: a file that hangs the reader is left alone after its second try
            if (!note("${System.currentTimeMillis()} $mtime trying ${tries + 1}")) { cut = true; break }
            stoppedByPlayer = false
            val frame = try { grab(ctx, item) } catch (e: Unreachable) {
                // the NAS cannot be reached now: the rest waits for the next run, no film is blamed
                android.util.Log.w("OtthonMedia", "frames: ${e.message}")
                forgive()
                cut = true
                break
            } catch (e: Throwable) {
                android.util.Log.w("OtthonMedia", "no frame from ${item.path}: $e")
                null
            }
            if (frame == null) {
                // a film starting stopped it: not this file's fault
                if (stoppedByPlayer) forgive()
                else if (!stop) note("${System.currentTimeMillis()} $mtime failed")
                continue
            }
            try {
                val p = save(ctx, poster(frame, t), posterName(t.key))
                val b = save(ctx, backdrop(frame), backdropName(t.key))
                if (p == null || b == null) { cut = true; break }
                index(ctx, index(ctx) + (posterName(t.key) to p) + (backdropName(t.key) to b))
                forgive()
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

    /** Its size; null: it could not be kept. */
    private fun save(ctx: Context, b: Bitmap, name: String): Long? {
        val out = java.io.ByteArrayOutputStream()
        b.compress(Bitmap.CompressFormat.JPEG, 85, out)
        b.recycle()
        return if (NasStore.write(ctx, NasStore.FRAMES, name, out.toByteArray())) out.size().toLong() else null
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
        p.edit().remove(UPTO).putInt("media_frames_gen", GEN).apply()
    }

    /** For the TV's state in Home Assistant: how many titles have pictures, and how the work goes. */
    fun status(ctx: Context): String {
        if (!on(ctx)) return "off"
        val p = Prefs.of(ctx)
        val run = p.getLong("media_frames_run", 0L)
        val (made, _) = usage(ctx)
        val metered = try { (ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager).isActiveNetworkMetered } catch (e: Exception) { false }
        return "$made made, " + (if (lookingThrough(ctx)) "looking through the library" else "only new films") +
            (if (run > 0) ", last made " + java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.US).format(java.util.Date(run)) +
                " (${p.getInt("media_frames_made", 0)})" else ", none made yet") +
            ", job: " + (p.getString("media_frames_job", null) ?: "not started yet") + FrameJob.pending(ctx) +
            (if (metered) ", network metered (the background run waits for an unmetered one)" else "")
    }

    /** The best of a few frames of the item's file, its black bars cut off; null when it cannot be read. */
    private fun grab(ctx: Context, item: MediaLib.Item): Bitmap? {
        val src = MediaLib.sources(ctx).firstOrNull { it.id == item.source } ?: return null
        val r = MediaMetadataRetriever()
        var smb: SmbMediaSource? = null
        try {
            if (src.kind == "usb") r.setDataSource(item.path)
            else {
                val share = try { MediaLib.openShare(ctx, src) } catch (e: Exception) { throw Unreachable("can't reach ${src.host}: $e") }
                smb = try { SmbMediaSource(share, item.path, FramePick.BUDGET * 2) { stop } } catch (e: Exception) {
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
    fun decode(ctx: Context, path: String, maxW: Int): Bitmap? {
        val f = bytes(ctx, path) ?: return null
        var sample = 1
        if (maxW > 0) {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(f, 0, f.size, bounds)
            while (bounds.outWidth / (sample * 2) >= maxW) sample *= 2
        }
        val b = BitmapFactory.decodeByteArray(f, 0, f.size, BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.RGB_565; inSampleSize = sample }) ?: return null
        return if (maxW > 0 && b.width > maxW * 1.15f) Bitmap.createScaledBitmap(b, maxW, b.height * maxW / b.width, true).also { if (it !== b) b.recycle() } else b
    }
}

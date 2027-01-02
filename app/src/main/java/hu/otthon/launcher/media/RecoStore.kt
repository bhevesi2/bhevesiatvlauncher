package hu.otthon.launcher.media

import hu.otthon.launcher.core.Scan
import android.content.Context
import android.database.ContentObserver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.tv.TvContract
import android.net.Uri
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import hu.otthon.launcher.base.Bg
import hu.otthon.launcher.base.Config
import hu.otthon.launcher.base.CrashLog
import hu.otthon.launcher.base.LowRam
import hu.otthon.launcher.core.Immich
import hu.otthon.launcher.photos.Photos
import hu.otthon.launcher.tv.TvState

/**
 * The recommendations' pictures, made the size they are shown at and kept on the Network Storage
 * ([NasStore]), so they need not be downloaded again after a restart; the last ones also in memory
 * as they came (12 MB, 4 on the TVs with less). Nothing is written to the TV: without a Network
 * Storage they come from their server again. What nobody fetched for a month goes. Once a day a
 * picture is checked with its server (a "has it changed?" question that costs nothing when it has not).
 */
object RecoDisk {
    private const val RECHECK = 24 * 3600_000L
    private const val QUALITY = 92

    /**
     * Widths are rounded up to steps of 128 pixels: the cards of one shape share a file, and a
     * picture is never kept smaller than it is shown.
     */
    fun bucket(width: Int): Int = ((width.coerceAtLeast(64) + 127) / 128) * 128

    fun hash(uri: String): String {
        val d = MessageDigest.getInstance("SHA-1").digest(uri.toByteArray())
        return d.joinToString("") { "%02x".format(it) }
    }

    private fun name(uri: String, bucket: Int) = "${hash(uri)}_$bucket.jpg"

    private val memory = object : android.util.LruCache<String, ByteArray>((if (LowRam.on) 4 else 12) shl 20) {
        override fun sizeOf(key: String, value: ByteArray) = value.size
    }
    init { LowRam.register(alsoWhenLow = false) { memory.evictAll() } }

    /** Pictures of the launcher's own: kept elsewhere already. */
    private fun own(uri: String) = Frames.isFrame(uri) || uri.startsWith(Photos.ADDRESS)

    /** The kept picture; null when there is none or it can't be read. */
    fun read(ctx: Context, uri: String, bucket: Int): Bitmap? {
        val n = name(uri, bucket)
        val f = memory.get(n) ?: (if (own(uri)) null else NasStore.read(ctx, NasStore.RECO, n)?.also {
            memory.put(n, it)
            // fetched on another day: asked about again tomorrow, not at once for a whole screenful
            synchronized(asked) { if (uri !in asked) asked[uri] = Meta(null, null, System.currentTimeMillis()) }
        }) ?: return null
        return try {
            BitmapFactory.decodeByteArray(f, 0, f.size, BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.RGB_565 })
        } catch (e: Throwable) { null }
    }

    fun has(ctx: Context, uri: String, bucket: Int) =
        name(uri, bucket).let { memory.get(it) != null || (!own(uri) && NasStore.has(ctx, NasStore.RECO, it)) }

    /** What the server said about the picture last time: its tags and when it was asked. */
    class Meta(val etag: String?, val modified: String?, val checked: Long)

    private val asked = object : LinkedHashMap<String, Meta>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Meta>?) = size > 600
    }

    fun meta(uri: String): Meta? = synchronized(asked) { asked[uri] }

    fun dueForCheck(uri: String): Boolean =
        uri.startsWith("http") && (meta(uri)?.checked ?: 0L) < System.currentTimeMillis() - RECHECK

    fun checked(uri: String, etag: String?, modified: String?) = synchronized(asked) { asked[uri] = Meta(etag, modified, System.currentTimeMillis()) }

    /** A new picture for [uri], in this size. */
    fun write(ctx: Context, uri: String, bucket: Int, b: Bitmap) {
        val out = java.io.ByteArrayOutputStream()
        b.compress(Bitmap.CompressFormat.JPEG, QUALITY, out)
        val n = name(uri, bucket)
        memory.put(n, out.toByteArray())
        if (!own(uri)) NasStore.later(ctx, NasStore.RECO, n, out.toByteArray())
    }

    // ---------- what the apps send ----------

    private val sizes = LinkedHashMap<String, String>()

    /** Notes the size an app's pictures come in (written to the log once per app and size). */
    fun noteSize(pkg: String, w: Int, h: Int, bytes: Int) {
        val s = "${w}x$h ${bytes / 1024} kB"
        synchronized(sizes) {
            if (sizes[pkg] == s) return
            sizes[pkg] = s
        }
        android.util.Log.i("OtthonReco", "$pkg sends pictures of $s")
    }

    /** The apps and the size of their pictures, for the TV's state in Home Assistant. */
    fun sizeReport(): String = synchronized(sizes) {
        sizes.entries.joinToString("; ") { (pkg, s) -> pkg.substringAfterLast('.') + " " + s }.take(240)
    }

    // ---------- fetching ----------

    /**
     * The picture from where the app keeps it, shrunk to [bucket] pixels wide and kept. With
     * [ask] the server is asked whether it changed since the kept one (null when it has not, and
     * nothing is downloaded). Background thread only.
     */
    fun fetch(ctx: Context, uri: String, bucket: Int, pkg: String, ask: Boolean): Bitmap? {
        var etag: String? = null
        var modified: String? = null
        val bytes: ByteArray = if (uri.startsWith("http")) {
            val c = URL(uri).openConnection() as HttpURLConnection
            try {
                c.connectTimeout = 5000
                c.readTimeout = 10000
                if (ask) meta(uri)?.let { m ->
                    m.etag?.let { c.setRequestProperty("If-None-Match", it) }
                    m.modified?.let { c.setRequestProperty("If-Modified-Since", it) }
                }
                val code = c.responseCode
                if (code == HttpURLConnection.HTTP_NOT_MODIFIED) {
                    val m = meta(uri)
                    checked(uri, m?.etag, m?.modified)
                    return null
                }
                if (code != 200) return null
                etag = c.getHeaderField("ETag")
                modified = c.getHeaderField("Last-Modified")
                c.inputStream.use { Scan.read(it) }
            } finally {
                c.disconnect()
            }
        } else if (Frames.isFrame(uri)) {
            Frames.bytes(ctx, uri) ?: return null
        } else if (uri.startsWith(Photos.ADDRESS)) {
            Photos.bytes(ctx, uri.removePrefix(Photos.ADDRESS), Immich.BIG) ?: return null
        } else {
            ctx.contentResolver.openInputStream(Uri.parse(uri))?.use { it.readBytes() } ?: return null
        }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0) return null
        if (pkg.isNotEmpty()) noteSize(pkg, bounds.outWidth, bounds.outHeight, bytes.size)
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= bucket) sample *= 2
        val full = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
        // shrunk smoothly to the width it is shown at (never made larger)
        val sized = if (full.width > bucket * 1.1f) {
            Bitmap.createScaledBitmap(full, bucket, (full.height * bucket.toFloat() / full.width).toInt().coerceAtLeast(1), true)
                .also { if (it !== full) full.recycle() }
        } else full
        write(ctx, uri, bucket, sized)
        if (uri.startsWith("http")) checked(uri, etag, modified)
        // half the memory of full colour on screen; posters have no transparency to lose
        val shown = sized.copy(Bitmap.Config.RGB_565, false) ?: sized
        if (shown !== sized) sized.recycle()
        return shown
    }
}

/**
 * Listens to the TV's listings: when an app publishes new recommendations, the rows read before
 * are no longer used, so the home screen reads them again next time it shows (and not when
 * nothing changed). Changes are gathered for 30 seconds, as apps write their rows in many small
 * steps. While the TV sleeps they are only gathered; while the home screen is in front, or the
 * TV is in a menu or the screensaver, the rows are read again and their pictures fetched ahead,
 * so they are there by the time the home screen shows. Never while something is being watched.
 */
object RecoWatch {
    /** Called on the main thread once the changes settled (the home screen reloads or fetches ahead). */
    var onSettled: (() -> Unit)? = null

    @Volatile private var registered = false
    private var waiting = false

    @Synchronized
    fun start(ctx: Context) {
        if (registered || !Reco.allowed(ctx)) return
        val app = ctx.applicationContext
        val obs = object : ContentObserver(Bg.main) {
            override fun onChange(selfChange: Boolean) = changed(app)
        }
        try {
            val cr = app.contentResolver
            cr.registerContentObserver(TvContract.PreviewPrograms.CONTENT_URI, true, obs)
            cr.registerContentObserver(TvContract.WatchNextPrograms.CONTENT_URI, true, obs)
            cr.registerContentObserver(TvContract.Channels.CONTENT_URI, true, obs)
            registered = true
        } catch (e: Exception) {
            // not allowed on this TV: the rows are read each time, as before
            android.util.Log.w("OtthonReco", "can't listen to the listings: $e")
        }
    }

    val listening: Boolean get() = registered

    private fun changed(app: Context) {
        Reco.invalidate()
        if (waiting) return
        waiting = true
        Bg.main.postDelayed({
            waiting = false
            if (TvState.state(app) == "off") return@postDelayed
            try { onSettled?.invoke() } catch (e: Throwable) { CrashLog.note(e) }
        }, 30_000)
    }
}

package hu.otthon.launcher.photos

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import hu.otthon.launcher.base.Bg
import hu.otthon.launcher.base.ConfigStore
import hu.otthon.launcher.base.CrashLog
import hu.otthon.launcher.base.LowRam
import hu.otthon.launcher.base.Prefs
import hu.otthon.launcher.base.Secrets
import hu.otthon.launcher.core.Immich
import hu.otthon.launcher.core.Schema
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDate

/**
 * The photo library on the home server (Immich): the connection, the questions the screens ask
 * it, and the pictures, kept on the TV's storage and in memory. The meaning of the answers is in
 * [Immich]; everything here runs on a background thread unless it says otherwise.
 *
 * The TV signs in once with an e-mail and password; the server gives it a key of its own that
 * may only look (see [Immich.PERMISSIONS]). The key is kept sealed with the launcher's other
 * secrets, the password is not kept at all.
 */
object Photos {
    init { LowRam.register(alsoWhenLow = true) { trim() } }

    private const val SECRET = "immich_key"

    // ---------- the settings ----------

    fun url(ctx: Context): String? = Schema.photosUrl.get(ConfigStore.read(ctx))
    fun key(ctx: Context): String = Secrets.get(ctx, SECRET)
    /** Set up: an address and a key. Says nothing of whether the server answers now. */
    fun ready(ctx: Context): Boolean = !url(ctx).isNullOrBlank() && key(ctx).isNotBlank()

    /** Whose photos the screens show ([Immich.Whose]), checked against the partners known now. */
    fun whose(ctx: Context): String = Immich.validWhose(Schema.photosWhose.get(ConfigStore.read(ctx)), partners(ctx))

    fun setWhose(ctx: Context, whose: String) {
        ConfigStore.edit(ctx) { Schema.photosWhose.put(it, whose) }
    }

    /** The TV's own account, as last read from the server. */
    fun me(ctx: Context): Immich.User? = try {
        Immich.user(JSONObject(Prefs.of(ctx).getString("photos_me", "") ?: ""))
    } catch (e: Exception) { null }

    /** The partners who share their photos with the TV's account, as last read. */
    fun partners(ctx: Context): List<Immich.User> = try {
        Immich.users(JSONArray(Prefs.of(ctx).getString("photos_partners", "[]") ?: "[]"))
    } catch (e: Exception) { emptyList() }

    /** Everyone whose photos may show, by id: for the captions. */
    fun names(ctx: Context): Map<String, String> =
        (listOfNotNull(me(ctx)) + partners(ctx)).associate { it.id to it.name.substringBefore(' ').ifBlank { it.name } }

    // ---------- talking to the server ----------

    class Failed(val code: Int, message: String) : IOException(message)

    private fun open(address: String, method: String, key: String?, bearer: String?): HttpURLConnection {
        val c = URL(address).openConnection() as HttpURLConnection
        c.requestMethod = method
        c.connectTimeout = 5000
        c.readTimeout = 20000
        c.setRequestProperty("Accept", "application/json")
        key?.let { c.setRequestProperty("x-api-key", it) }
        bearer?.let { c.setRequestProperty("Authorization", "Bearer $it") }
        return c
    }

    private fun call(base: String, path: String, method: String = "GET", body: JSONObject? = null, key: String? = null, bearer: String? = null): String {
        val c = open("$base/api$path", method, key, bearer)
        try {
            if (body != null) {
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json")
                c.outputStream.use { it.write(body.toString().toByteArray()) }
            }
            val code = c.responseCode
            if (code !in 200..299) {
                val err = try { c.errorStream?.use { String(it.readBytes()) } } catch (e: Exception) { null }
                throw Failed(code, "HTTP $code ${err?.take(200) ?: ""}")
            }
            return c.inputStream.use { String(it.readBytes()) }
        } finally {
            c.disconnect()
        }
    }

    /** A question with the TV's key. Throws when the server is not set up or does not answer. */
    fun get(ctx: Context, path: String): String {
        val base = url(ctx) ?: throw IOException("not set up")
        val key = key(ctx).ifBlank { throw IOException("no key") }
        return call(base, path, key = key)
    }

    /** A question with a body, with the TV's key. */
    fun post(ctx: Context, path: String, body: JSONObject): String {
        val base = url(ctx) ?: throw IOException("not set up")
        val key = key(ctx).ifBlank { throw IOException("no key") }
        return call(base, path, "POST", body, key = key)
    }

    /** What went wrong, in the words the settings show. */
    fun explain(e: Throwable?): String = when {
        e is Failed && e.code == 401 -> "The server did not accept the e-mail or the password"
        e is Failed && e.code == 403 -> "The key may not do this: sign in again"
        e is Failed -> "The photo server answered with an error (${e.code})"
        else -> "The photo server can't be reached"
    }

    /**
     * Signs in with [email] and [password], asks the server for a key that may only look, and
     * keeps it; the session used for that is closed again. Null when it worked, else why not.
     */
    fun signIn(ctx: Context, address: String, email: String, password: String): String? {
        val base = Immich.normalize(address)
        if (base.isEmpty()) return "Write the photo server's address first"
        return try {
            val login = JSONObject(call(base, "/auth/login", "POST", JSONObject().put("email", email.trim()).put("password", password)))
            val token = login.optString("accessToken", "").ifBlank { return "The server did not accept the e-mail or the password" }
            val name = "TV · " + (Build.MODEL ?: "Android TV")
            val made = try {
                JSONObject(call(base, "/api-keys", "POST", JSONObject().put("name", name).put("permissions", JSONArray(Immich.PERMISSIONS)), bearer = token))
            } finally {
                try { call(base, "/auth/logout", "POST", bearer = token) } catch (e: Exception) { }
            }
            val secret = made.optString("secret", "").ifBlank { return "The server made no key" }
            keep(ctx, base, secret)
        } catch (e: Exception) {
            explain(e)
        }
    }

    /** A key made in Immich by hand (Account settings › API keys). Null when it works, else why not. */
    fun useKey(ctx: Context, address: String, key: String): String? {
        val base = Immich.normalize(address)
        if (base.isEmpty()) return "Write the photo server's address first"
        return try {
            call(base, "/users/me", key = key.trim())
            keep(ctx, base, key.trim())
        } catch (e: Exception) { explain(e) }
    }

    private fun keep(ctx: Context, base: String, key: String): String? {
        ConfigStore.edit(ctx) { Schema.photosUrl.put(it, base) }
        Secrets.put(ctx, SECRET, key)
        return refreshAccount(ctx)
    }

    /** Forgets the key (the server keeps it until it is deleted there, under Account settings › API keys). */
    fun signOut(ctx: Context) {
        Secrets.put(ctx, SECRET, "")
        Prefs.of(ctx).edit().remove("photos_me").remove("photos_partners").apply()
        clearCache(ctx)
    }

    /** Reads who the TV's account is and who shares with it. Null when it worked. */
    fun refreshAccount(ctx: Context): String? = try {
        val me = JSONObject(get(ctx, "/users/me"))
        val partners = try { JSONArray(get(ctx, "/partners?direction=shared-with")) } catch (e: Exception) { JSONArray() }
        Prefs.of(ctx).edit().putString("photos_me", me.toString()).putString("photos_partners", partners.toString())
            .putLong("photos_checked_at", System.currentTimeMillis()).apply()
        null
    } catch (e: Exception) { explain(e) }

    /** The account read again when it is more than an hour old (a new partner, a changed name). */
    fun refreshSoon(ctx: Context) {
        if (!ready(ctx)) return
        val at = Prefs.of(ctx).getLong("photos_checked_at", 0L)
        if (me(ctx) != null && System.currentTimeMillis() - at < 3600_000L) return
        val app = ctx.applicationContext
        Bg.slow({ refreshAccount(app) }) { }
    }

    // ---------- what the screens ask ----------

    private fun myId(ctx: Context): String = me(ctx)?.id ?: run {
        refreshAccount(ctx)
        me(ctx)?.id ?: throw IOException("no account")
    }

    fun buckets(ctx: Context, whose: String, albumId: String? = null, personId: String? = null): List<Immich.Bucket> =
        Immich.buckets(JSONArray(get(ctx, Immich.query("/timeline/buckets", Immich.timelineQuery(whose, myId(ctx), albumId, personId)))))

    fun month(ctx: Context, bucket: Immich.Bucket, whose: String, albumId: String? = null, personId: String? = null): List<Immich.Asset> {
        val q = Immich.timelineQuery(whose, myId(ctx), albumId, personId) + ("timeBucket" to bucket.key)
        return Immich.bucketAssets(JSONObject(get(ctx, Immich.query("/timeline/bucket", q))))
    }

    fun albums(ctx: Context): List<Immich.Album> = Immich.albums(JSONArray(get(ctx, "/albums")))

    fun people(ctx: Context): List<Immich.Person> = Immich.people(JSONObject(get(ctx, "/people?withHidden=false&size=200")))

    /** The photos taken on this day in earlier years, by years ago; everyone's, or [whose]'s. */
    fun onThisDay(ctx: Context, whose: String, today: LocalDate = LocalDate.now()): Map<Int, List<Immich.Asset>> {
        val all = buckets(ctx, whose)
        val out = sortedMapOf<Int, List<Immich.Asset>>()
        for (b in Immich.onThisDayBuckets(all, today).take(25)) {
            val found = Immich.onThisDay(month(ctx, b, whose), today)
            for ((ago, list) in found) out[ago] = (out[ago] ?: emptyList()) + list
        }
        return out
    }

    /**
     * A mix from the whole library for a slideshow: months picked at random (the fuller ones more
     * often), [n] photos from them. Videos only if [videos].
     */
    fun mix(ctx: Context, whose: String, n: Int, videos: Boolean, albumId: String? = null, personId: String? = null): List<Immich.Asset> {
        val all = buckets(ctx, whose, albumId, personId)
        if (all.isEmpty()) return emptyList()
        val rnd = java.util.Random()
        val picked = LinkedHashSet<Immich.Bucket>()
        val total = all.sumOf { it.count }.coerceAtLeast(1)
        var tries = 0
        while (picked.size < minOf(8, all.size) && tries++ < 60) {
            var r = rnd.nextInt(total)
            for (b in all) { r -= b.count; if (r < 0) { picked.add(b); break } }
        }
        val found = picked.flatMap { month(ctx, it, whose, albumId, personId) }.filter { videos || it.image }
        return found.shuffled(rnd).take(n)
    }

    /** The places the photos were taken in (for the filters), read once a day. */
    fun places(ctx: Context): List<String> {
        val p = Prefs.of(ctx)
        val kept = p.getString("photos_places", null)
        if (kept != null && System.currentTimeMillis() - p.getLong("photos_places_at", 0L) < 24 * 3600_000L) {
            return try { Immich.strings(JSONArray(kept)) } catch (e: Exception) { emptyList() }
        }
        val a = JSONArray(get(ctx, "/search/suggestions?type=city&includeNull=false"))
        p.edit().putString("photos_places", a.toString()).putLong("photos_places_at", System.currentTimeMillis()).apply()
        return Immich.strings(a)
    }

    /** What a search finds. */
    class Found(val assets: List<Immich.Asset>, val more: Boolean, val place: String?)

    /**
     * Searches by [query] (what is in the photo, by the server's smart search) and [filters]; words
     * that are just a place the library knows search by that place. Everyone's photos come back,
     * [whose] keeps only theirs. Up to [pages] pages of 200.
     */
    fun search(ctx: Context, query: String, filters: Immich.Filters, whose: String, albumId: String? = null, personId: String? = null, pages: Int = 2): Found {
        var q = query.trim()
        var f = filters
        var place: String? = null
        if (q.isNotEmpty() && f.city == null) {
            place = try { Immich.placeOf(q, places(ctx)) } catch (e: Exception) { null }
            if (place != null) { f = f.copy(city = place); q = "" }
        }
        val path = if (q.isNotEmpty()) "/search/smart" else "/search/metadata"
        val out = ArrayList<Immich.Asset>()
        var more = false
        for (page in 1..pages) {
            val (list, next) = Immich.searchResult(JSONObject(post(ctx, path, Immich.searchBody(q, f, albumId, personId, 200, page))))
            out.addAll(list)
            more = next
            if (!next) break
        }
        return Found(Immich.only(out, whose, me(ctx)?.id), more, place)
    }

    // ---------- the pictures ----------

    private val pictureThreads = java.util.concurrent.Executors.newFixedThreadPool(3) { r ->
        Thread {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND)
            r.run()
        }
    }

    /** Pictures in memory, by photo, size and width. The big ones are few: they are large. */
    private val small = object : LinkedHashMap<String, Bitmap>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Bitmap>?) = size > (if (LowRam.on) 60 else 160)
    }
    private val big = object : LinkedHashMap<String, Bitmap>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Bitmap>?) = size > (if (LowRam.on) 3 else 6)
    }

    private fun memKey(id: String, size: String, width: Int) = "$id/$size/$width"
    private fun mem(size: String) = if (size == Immich.SMALL) small else big

    fun trim() {
        synchronized(small) { small.clear() }
        synchronized(big) { big.clear() }
    }

    fun cached(id: String, size: String, width: Int): Bitmap? = mem(size).let { m -> synchronized(m) { m[memKey(id, size, width)] } }

    private fun dir(ctx: Context, size: String) = File(ctx.cacheDir, "photos/$size").apply { mkdirs() }

    /** A person's face (from the server's own crop), kept like the photos. */
    fun faceFile(ctx: Context, personId: String): File? = file(ctx, "face_$personId", "face", "/people/$personId/thumbnail")

    /** The photo's picture on the TV's storage: downloaded once, then read from there. */
    fun file(ctx: Context, id: String, size: String): File? = file(ctx, id, size, "/assets/$id/thumbnail?size=$size")

    private fun file(ctx: Context, name: String, size: String, path: String): File? {
        val f = File(dir(ctx, size), name)
        if (f.length() > 0) {
            if (System.currentTimeMillis() - f.lastModified() > 3600_000L) f.setLastModified(System.currentTimeMillis())
            return f
        }
        val base = url(ctx) ?: return null
        val key = key(ctx).ifBlank { return null }
        val c = open("$base/api$path", "GET", key, null)
        try {
            c.setRequestProperty("Accept", "image/*")
            if (c.responseCode != 200) return null
            // a name of its own: the same picture may be fetched by two threads at once (the
            // viewer and its look-ahead, the home row and the photos screen)
            val tmp = File(f.path + "." + Thread.currentThread().id + "." + System.nanoTime() + ".part")
            try {
                c.inputStream.use { inp -> tmp.outputStream().use { inp.copyTo(it) } }
                if (!tmp.renameTo(f) && f.length() <= 0) return null
            } finally {
                tmp.delete()
            }
        } finally {
            c.disconnect()
        }
        tidySoon(ctx)
        return f
    }

    /** The picture, made about [width] pixels wide; null when it can't be had. Background thread. */
    fun picture(ctx: Context, id: String, size: String, width: Int): Bitmap? {
        cached(id, size, width)?.let { return it }
        val f = file(ctx, id, size) ?: return null
        val b = decode(f, width, size != Immich.SMALL && !LowRam.on) ?: run { f.delete(); return null }
        mem(size).let { m -> synchronized(m) { m[memKey(id, size, width)] = b } }
        return b
    }

    fun face(ctx: Context, personId: String, width: Int): Bitmap? {
        cached("face_$personId", Immich.SMALL, width)?.let { return it }
        val f = faceFile(ctx, personId) ?: return null
        val b = decode(f, width, false) ?: return null
        synchronized(small) { small[memKey("face_$personId", Immich.SMALL, width)] = b }
        return b
    }

    private fun decode(f: File, width: Int, fullColour: Boolean): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.path, bounds)
        if (bounds.outWidth <= 0) return null
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= width) sample *= 2
        return BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = if (fullColour) Bitmap.Config.ARGB_8888 else Bitmap.Config.RGB_565
        })
    }

    /** [done] on the main thread with the picture (not called when there is none). */
    fun load(ctx: Context, id: String, size: String, width: Int, done: (Bitmap) -> Unit) {
        val app = ctx.applicationContext
        pictureThreads.execute {
            val b = try { picture(app, id, size, width) } catch (e: Exception) { null } catch (e: Throwable) { CrashLog.note(e); null }
            if (b != null) Bg.main.post { done(b) }
        }
    }

    fun loadFace(ctx: Context, personId: String, width: Int, done: (Bitmap) -> Unit) {
        val app = ctx.applicationContext
        pictureThreads.execute {
            val b = try { face(app, personId, width) } catch (e: Exception) { null } catch (e: Throwable) { CrashLog.note(e); null }
            if (b != null) Bg.main.post { done(b) }
        }
    }

    /** Fetches the next pictures onto the TV's storage ahead of time (not into memory). */
    fun prefetch(ctx: Context, ids: List<String>, size: String) {
        val app = ctx.applicationContext
        for (id in ids) pictureThreads.execute { try { file(app, id, size) } catch (e: Exception) { } }
    }

    /** A video's address on the server; [headers] go with it. */
    fun videoUrl(ctx: Context, id: String): String? = url(ctx)?.let { "$it/api/assets/$id/video/playback" }
    fun headers(ctx: Context): Map<String, String> = mapOf("x-api-key" to key(ctx))

    // ---------- the storage the pictures take ----------

    @Volatile private var tidyAt = 0L

    /** At most this much of the TV's storage: the pictures used longest ago go first. */
    private val budget get() = if (LowRam.on) 200L * 1024 * 1024 else 400L * 1024 * 1024

    private fun tidySoon(ctx: Context) {
        val now = System.currentTimeMillis()
        if (now - tidyAt < 10 * 60_000L) return
        tidyAt = now
        pictureThreads.execute { tidy(ctx) }
    }

    private fun tidy(ctx: Context) {
        val all = File(ctx.cacheDir, "photos").walkTopDown().filter { it.isFile }.toList()
        var total = all.sumOf { it.length() }
        if (total <= budget) return
        for (f in all.sortedBy { it.lastModified() }) {
            if (total <= budget * 8 / 10) break
            total -= f.length()
            f.delete()
        }
    }

    fun cacheBytes(ctx: Context): Long = File(ctx.cacheDir, "photos").walkTopDown().filter { it.isFile }.sumOf { it.length() }

    fun clearCache(ctx: Context) {
        trim()
        File(ctx.cacheDir, "photos").deleteRecursively()
    }
}

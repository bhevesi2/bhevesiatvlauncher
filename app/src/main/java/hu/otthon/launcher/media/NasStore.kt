package hu.otthon.launcher.media

import android.content.Context
import android.os.Looper
import com.hierynomus.msdtyp.AccessMask
import com.hierynomus.mssmb2.SMB2CreateDisposition
import com.hierynomus.mssmb2.SMB2ShareAccess
import java.util.EnumSet
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Where the launcher keeps what it downloads and makes: on the Network Storage, never on the TV.
 * The TV's own storage is small flash memory that wears out with writing, so only what the
 * launcher cannot start without stays there (its settings, the sign-ins, the list of the films).
 *
 * One folder for each kind of thing in the hidden .meta folder of the library's first share that
 * can be written, the same for every TV of the house: what one of them fetched the others have too.
 * Keys and passwords never go there. With no such share, or while it is away, nothing is kept:
 * things stay in memory and are fetched again when they are needed.
 *
 * Background threads only (on the main thread nothing is read). One connection for all, closed
 * after half a minute without use; after a failure nobody tries again for a minute, so that a
 * Network Storage that is switched off holds nothing up.
 */
object NasStore {
    /** Posters, backdrops, faces, drawn titles from the internet. */
    const val PICTURES = "pictures"
    /** Pictures made from the films' own frames. */
    const val FRAMES = "frames"
    /** The stories of artists and albums. */
    const val MUSIC = "music"
    /** The recommendations' pictures. */
    const val RECO = "reco"
    /** Subtitles that could not be put beside their film. */
    const val SUBTITLES = "subtitles"
    const val COVERS = "covers"
    const val LOGS = "logs"

    class Entry(val name: String, val size: Long, val at: Long)

    /** The place itself; a test puts a folder here. */
    interface Shelf {
        /** null: it is not there. */
        fun read(path: String, most: Long): ByteArray?
        /** Whole, or not at all: a reader never meets half a file. */
        fun write(path: String, bytes: ByteArray)
        fun append(path: String, bytes: ByteArray, most: Long)
        fun delete(path: String)
        fun list(dir: String): List<Entry>
    }

    @Volatile internal var shelf: ((Context) -> Shelf?)? = null

    // ---------- what the launcher asks ----------

    fun read(ctx: Context, kind: String, name: String, most: Long = 24L shl 20): ByteArray? =
        with(ctx) { it.read("$kind\\$name", most) }

    /** False: it is not kept (no Network Storage, or no right to write there). */
    fun write(ctx: Context, kind: String, name: String, bytes: ByteArray): Boolean =
        with(ctx) { it.write("$kind\\$name", bytes); added(kind, name); true } ?: false

    /** [write] on a thread of its own; a picture that is shown does not wait for it. Too many waiting: left out. */
    fun later(ctx: Context, kind: String, name: String, bytes: ByteArray) {
        val app = ctx.applicationContext
        if (waiting.get() >= 40) return
        waiting.incrementAndGet()
        writer.execute { try { write(app, kind, name, bytes) } finally { waiting.decrementAndGet() } }
    }

    fun append(ctx: Context, kind: String, name: String, bytes: ByteArray, most: Long): Boolean =
        with(ctx) { it.append("$kind\\$name", bytes, most); true } ?: false

    fun delete(ctx: Context, kind: String, name: String): Boolean =
        with(ctx) { it.delete("$kind\\$name"); synchronized(names) { names[kind]?.second?.remove(name) }; true } ?: false

    /** Everything of a [kind]; null when the Network Storage cannot be asked now. */
    fun list(ctx: Context, kind: String): List<Entry>? = with(ctx) { it.list(kind) }

    /** Whether things can be kept now. */
    fun ready(ctx: Context): Boolean = with(ctx) { true } ?: false

    /** Whether [name] is there, from a list read at most once an hour. */
    fun has(ctx: Context, kind: String, name: String): Boolean {
        val known = synchronized(names) { names[kind] }
        if (known != null && System.currentTimeMillis() - known.first in 0 until 3600_000L) return synchronized(names) { name in known.second }
        val now = list(ctx, kind)?.mapTo(HashSet()) { it.name } ?: return false
        synchronized(names) { names[kind] = System.currentTimeMillis() to now }
        return name in now
    }

    /** What nobody has fetched anew for [days] days goes. */
    fun sweep(ctx: Context, kind: String, days: Int) {
        val old = System.currentTimeMillis() - days * 24 * 3600_000L
        for (e in list(ctx, kind) ?: return) if (e.at in 1 until old) delete(ctx, kind, e.name)
    }

    /** For the settings: where things are kept, or null. Background thread. */
    fun where(ctx: Context): String? {
        if (!ready(ctx)) return null
        return synchronized(this) { open }?.src?.let { "\\\\${it.host}\\${it.share}" }
    }

    private val names = HashMap<String, Pair<Long, HashSet<String>>>()
    private fun added(kind: String, name: String) = synchronized(names) { names[kind]?.second?.add(name); Unit }

    /** For the tests, after the [shelf] was changed. */
    internal fun forget() = synchronized(names) { names.clear() }

    private val waiting = java.util.concurrent.atomic.AtomicInteger()
    private val writer = Executors.newSingleThreadExecutor { r -> Thread(r, "otthon-nas-writer").apply { isDaemon = true; priority = Thread.MIN_PRIORITY } }

    private fun <T : Any> with(ctx: Context, block: (Shelf) -> T?): T? {
        if (Looper.myLooper() == Looper.getMainLooper()) return null
        shelf?.let { s -> return try { s(ctx)?.let(block) } catch (e: Exception) { null } }
        val app = ctx.applicationContext
        // twice: a connection kept open may have gone meanwhile
        repeat(2) { n ->
            val o = take(app) ?: return null
            try { return block(o) } catch (e: Exception) {
                if (o.share.alive) {
                    android.util.Log.w("OtthonNas", "the launcher's folder on ${o.src.label}: $e")
                    return null
                }
                drop(o)
                if (n == 1) failed(e)
            } finally { release(o) }
        }
        return null
    }

    // ---------- the connection ----------

    private const val IDLE = 30_000L
    private const val PAUSE = 60_000L

    private var open: Smb? = null
    private var openFor = ""
    private var downUntil = 0L
    /** Shares found not to be writable, and when: asked again after a while, the right may have been given. */
    private val closed = HashMap<String, Long>()
    private val tested = HashSet<String>()

    private val closer = Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "otthon-nas-close").apply { isDaemon = true } }

    /** Called with the lock held for the whole of connecting: the others wait for the one connection. */
    @Synchronized
    private fun take(app: Context): Smb? {
        val sources = Nas.byShare(app).values.map { it[0] }
        val key = sources.joinToString { it.id + it.host + it.share + it.user }
        // the folders were changed in the settings: a new try at once
        if (key != openFor) { open?.share?.closeLater(); open = null; closed.clear(); tested.clear(); downUntil = 0L; openFor = key }
        open?.let { if (it.share.alive) { it.users++; return it }; open = null }
        if (System.currentTimeMillis() < downUntil) return null
        for (src in sources) {
            if (System.currentTimeMillis() - (closed[src.id] ?: 0L) < 10 * 60_000L) continue
            val s = try { MediaLib.openShare(app, src) } catch (e: Exception) { failed(e); continue }
            val o = Smb(src, s)
            // once for each share: a right to write does not come and go
            if (src.id !in tested) try {
                o.write(TRY + WatchShare.id(app), byteArrayOf(1))
                o.delete(TRY + WatchShare.id(app))
                tested.add(src.id)
            } catch (e: Exception) {
                android.util.Log.w("OtthonNas", "${src.label} cannot be written: $e")
                if (s.alive) closed[src.id] = System.currentTimeMillis() else failed(e)
                s.closeLater()
                continue
            }
            open = o
            o.users = 1
            downUntil = 0L
            return o
        }
        if (downUntil < System.currentTimeMillis()) downUntil = System.currentTimeMillis() + PAUSE
        return null
    }

    private const val TRY = "write-test-"

    @Synchronized private fun failed(e: Exception) {
        android.util.Log.w("OtthonNas", "the launcher's folder cannot be reached: $e")
        downUntil = System.currentTimeMillis() + PAUSE
    }

    @Synchronized private fun drop(o: Smb) {
        if (open === o) open = null
        o.share.closeLater()
    }

    @Synchronized private fun release(o: Smb) {
        o.users--
        o.used = System.currentTimeMillis()
        if (o.users == 0) closer.schedule({ idle(o) }, IDLE + 500, TimeUnit.MILLISECONDS)
    }

    @Synchronized private fun idle(o: Smb) {
        if (open === o && o.users == 0 && System.currentTimeMillis() - o.used >= IDLE) drop(o)
    }

    private class Smb(val src: MediaLib.Source, val share: MediaLib.SmbShare) : Shelf {
        var users = 0
        var used = 0L
        /** The folders known to be there. */
        private val made = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

        private fun full(path: String) = Nas.META + "\\" + path

        private fun folderOf(path: String) {
            val dir = full(path).substringBeforeLast('\\')
            if (dir in made) return
            synchronized(made) { Nas.folder(share, dir) }
            made.add(dir)
        }

        override fun read(path: String, most: Long) = Nas.read(share, full(path), most)

        override fun write(path: String, bytes: ByteArray) {
            folderOf(path)
            val to = full(path)
            // a name of its own: two TVs, or two threads, may write the same thing at once
            val tmp = "$to.${java.util.UUID.randomUUID().toString().take(8)}.tmp"
            share.share.openFile(tmp, EnumSet.of(AccessMask.GENERIC_WRITE, AccessMask.DELETE), null, SMB2ShareAccess.ALL, SMB2CreateDisposition.FILE_CREATE, null).use { f ->
                try {
                    f.outputStream.use { it.write(bytes) }
                    f.rename(to, true)
                } catch (e: Exception) {
                    try { f.deleteOnClose() } catch (x: Exception) { }
                    throw e
                }
            }
        }

        override fun append(path: String, bytes: ByteArray, most: Long) {
            folderOf(path)
            val to = full(path)
            share.share.openFile(to, EnumSet.of(AccessMask.GENERIC_READ, AccessMask.GENERIC_WRITE, AccessMask.DELETE), null, SMB2ShareAccess.ALL, SMB2CreateDisposition.FILE_OPEN_IF, null).use { f ->
                val end = f.fileInformation.standardInformation.endOfFile
                if (end <= most) { f.write(bytes, end); return }
                f.rename("$to.old", true)
            }
            Nas.write(share, to, bytes)
        }

        override fun delete(path: String) { if (share.share.fileExists(full(path))) share.share.rm(full(path)) }

        override fun list(dir: String): List<Entry> =
            if (!share.share.folderExists(full(dir))) emptyList()
            else share.share.list(full(dir)).filter { (it.fileAttributes and com.hierynomus.msfscc.FileAttributes.FILE_ATTRIBUTE_DIRECTORY.value) == 0L && !it.fileName.endsWith(".tmp") }
                .map { Entry(it.fileName, it.endOfFile, it.lastWriteTime.toEpochMillis()) }
    }

    /** The source things are kept on, for a file the player opens itself; null when there is none. */
    fun source(ctx: Context): MediaLib.Source? = if (shelf == null && ready(ctx)) synchronized(this) { open?.src } else null
}

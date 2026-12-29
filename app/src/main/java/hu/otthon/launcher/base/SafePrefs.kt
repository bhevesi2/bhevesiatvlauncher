package hu.otthon.launcher.base

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.RandomAccessFile

/**
 * The launcher's stored values, shared by all its processes (the home screen, the button service,
 * the player, the music player, the game), safely.
 *
 * Android's MODE_MULTI_PROCESS preferences are not safe across processes: each process writes
 * back its whole copy, and one that read the file while another was writing it (the file is
 * moved aside for the write) can take an empty or older copy for the real one and write that
 * back. The living room TV lost its Network Storage folders and half the player's settings so,
 * around a crash of the player (2026-12).
 *
 * Here a change is made under a lock all the processes share (a file lock): the file is read
 * fresh, only the keys this change touches are changed, and it is written whole into a new file
 * that then takes the old one's place, so a reader never sees half a file. A file that cannot be
 * read is never written over with what this process happens to know: its spare copy (the last
 * good one) is used, and with none the change is not made. Reads come from a copy in memory,
 * read again whenever the file is another one (each write makes a new file: its inode, time and
 * size). [Editor.apply] changes the copy in memory at once and writes on a thread of its own, in
 * order; [Editor.commit] and [flush] write before they return. The old preferences are taken
 * over once.
 */
class SafePrefs private constructor(private val app: Context) : SharedPreferences {
    private val file = File(app.filesDir, "launcher-prefs.json")
    private val spare = File(app.filesDir, "launcher-prefs.json.bak")
    private val lockFile = File(app.filesDir, "launcher-prefs.lock")
    private val listeners = java.util.concurrent.CopyOnWriteArraySet<SharedPreferences.OnSharedPreferenceChangeListener>()

    /** A change not yet on file: everything is cleared first when [clear]. */
    private class Change(val clear: Boolean, val puts: Map<String, Any?>)

    @Volatile private var cache: Map<String, Any?> = emptyMap()
    @Volatile private var cacheStamp: List<Long>? = null
    /** The changes made with apply() and not yet written, oldest first (guarded by this). */
    private val pending = ArrayList<Change>()
    /** One write at a time in this process, in the order of the changes. */
    private val writeLock = Any()
    private val writer = java.util.concurrent.Executors.newSingleThreadExecutor { r ->
        Thread(r, "prefs-writer").apply { isDaemon = true }
    }

    init {
        if (!file.exists()) restoreOrMigrate()
    }

    // ---------- reading ----------

    /** Which file is there now: a new one after every write (it takes the old one's place). */
    private fun stamp(): List<Long> = try {
        val st = android.system.Os.stat(file.path)
        // the time to the nanosecond where there is one: an inode is soon given to a new file again
        val ns = if (android.os.Build.VERSION.SDK_INT >= 27) st.st_mtim.tv_sec * 1_000_000_000L + st.st_mtim.tv_nsec else st.st_mtime
        listOf(st.st_ino, ns, st.st_ctime, st.st_size)
    } catch (e: Throwable) {
        // no file yet, or no stat (a test): the time and size
        listOf(-1L, file.lastModified(), -1L, file.length())
    }

    private fun values(): Map<String, Any?> {
        val stamp = stamp()
        if (stamp != cacheStamp) synchronized(this) {
            if (stamp != cacheStamp) {
                // a file that can't be read now is read again next time (the copy in memory stays meanwhile)
                val got = read(file)
                if (got != null) {
                    cache = overlay(got, pending)
                    cacheStamp = stamp
                } else if (cacheStamp == null) {
                    // never read yet, and the file can't be read: its spare copy meanwhile (not
                    // remembered as read: the file is tried again next time)
                    read(spare)?.let { cache = overlay(it, pending) }
                }
            }
        }
        return cache
    }

    /** The values in [f], empty when there is no such file, or null when it cannot be read. */
    private fun read(f: File): Map<String, Any?>? = try {
        if (!f.exists()) emptyMap() else decode(JSONObject(f.readText()))
    } catch (e: Exception) { null }

    /**
     * What is on file, for a change to build on: the file, or when it can't be read its spare
     * copy; null when neither can be read (then nothing may be written over it).
     */
    private fun readForWrite(): Map<String, Any?>? {
        read(file)?.let { if (file.exists() || !spare.exists()) return it }
        val back = if (spare.exists()) read(spare) else null
        if (back != null) {
            android.util.Log.w("OtthonPrefs", "the stored values can't be read: their spare copy is used")
            return back
        }
        // both damaged for good (not only unreadable for a moment): put aside, and begin again
        if (damaged(file) && (!spare.exists() || damaged(spare))) {
            CrashLog.note(IllegalStateException("the stored values and their spare copy were damaged"), "settings")
            file.renameTo(File(file.path + ".broken"))
            spare.renameTo(File(spare.path + ".broken"))
            return emptyMap()
        }
        android.util.Log.w("OtthonPrefs", "the stored values can't be read: not written over")
        return null
    }

    /** Whether [f] is there but is no longer whole (not: could not be read just now). */
    private fun damaged(f: File): Boolean = try {
        f.exists() && run { JSONObject(f.readText()); false }
    } catch (e: org.json.JSONException) { true } catch (e: Exception) { false }

    override fun getAll(): MutableMap<String, *> = HashMap(values())
    override fun getString(key: String, defValue: String?): String? = values()[key] as? String ?: defValue
    @Suppress("UNCHECKED_CAST")
    override fun getStringSet(key: String, defValues: MutableSet<String>?): MutableSet<String>? =
        (values()[key] as? Set<String>)?.toMutableSet() ?: defValues
    override fun getInt(key: String, defValue: Int): Int = (values()[key] as? Number)?.toInt() ?: defValue
    override fun getLong(key: String, defValue: Long): Long = (values()[key] as? Number)?.toLong() ?: defValue
    override fun getFloat(key: String, defValue: Float): Float = (values()[key] as? Number)?.toFloat() ?: defValue
    override fun getBoolean(key: String, defValue: Boolean): Boolean = values()[key] as? Boolean ?: defValue
    override fun contains(key: String): Boolean = values().containsKey(key)

    override fun registerOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener) { listeners.add(l) }
    override fun unregisterOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener) { listeners.remove(l) }

    // ---------- writing ----------

    override fun edit(): SharedPreferences.Editor = Editor()

    private inner class Editor : SharedPreferences.Editor {
        private val puts = LinkedHashMap<String, Any?>()
        private var clear = false

        override fun putString(key: String, value: String?): SharedPreferences.Editor { puts[key] = value; return this }
        override fun putStringSet(key: String, values: MutableSet<String>?): SharedPreferences.Editor { puts[key] = values?.toSet(); return this }
        override fun putInt(key: String, value: Int): SharedPreferences.Editor { puts[key] = value; return this }
        override fun putLong(key: String, value: Long): SharedPreferences.Editor { puts[key] = value; return this }
        override fun putFloat(key: String, value: Float): SharedPreferences.Editor { puts[key] = value; return this }
        override fun putBoolean(key: String, value: Boolean): SharedPreferences.Editor { puts[key] = value; return this }
        override fun remove(key: String): SharedPreferences.Editor { puts[key] = REMOVED; return this }
        override fun clear(): SharedPreferences.Editor { clear = true; return this }

        /** On file before it returns (with every change made before it). */
        override fun commit(): Boolean {
            val c = Change(clear, LinkedHashMap(puts))
            // with nothing new still what came before it (an apply()) is on file when it returns
            if (changes(c)) remember(c)
            return flush()
        }

        /** At once in memory, on file a moment later (the player's process calls [flush] before it ends). */
        override fun apply() {
            val c = Change(clear, LinkedHashMap(puts))
            if (!changes(c)) return
            remember(c)
            writer.execute { flush() }
        }
    }

    /** Whether [c] changes anything (the button service stores the app in front at every switch). */
    private fun changes(c: Change): Boolean {
        val now = values()
        if (c.clear) return now.isNotEmpty() || c.puts.values.any { it !== REMOVED && it != null }
        for ((k, v) in c.puts) {
            if (v === REMOVED || v == null) { if (now.containsKey(k)) return true }
            else if (now[k] != v) return true
        }
        return false
    }

    private fun remember(c: Change) {
        synchronized(this) {
            pending.add(c)
            cache = overlay(cache, listOf(c))
        }
        if (listeners.isNotEmpty()) {
            Bg.main.post { for (k in c.puts.keys) for (l in listeners) try { l.onSharedPreferenceChanged(this, k) } catch (e: Exception) { } }
        }
    }

    /**
     * Every change made in this process so far, on file: true when they are (or there were none).
     * A change that could not be written stays, and goes with the next one.
     */
    fun flush(): Boolean = synchronized(writeLock) {
        val todo = synchronized(this) { ArrayList(pending) }
        if (todo.isEmpty()) return@synchronized true
        locked {
            val base = readForWrite() ?: return@locked false
            val now = overlay(base, todo)
            if (!store(now, spareToo = todo.any { c -> c.clear || c.puts.keys.any { it !in PASSING } })) return@locked false
            synchronized(this) {
                repeat(todo.size) { pending.removeAt(0) }
                cache = overlay(now, pending)
                cacheStamp = stamp()
            }
            true
        }
    }

    /**
     * Whole into a new file, which then takes the old one's place; the last good file is kept as
     * the spare copy first (a file that can't be read is not). Not for what only says how things
     * are just now ([PASSING]): the TV's flash is not written to twice for each app that is opened.
     */
    private fun store(values: Map<String, Any?>, spareToo: Boolean = true): Boolean = try {
        val text = encode(values).put(SEQ, System.nanoTime()).toString()
        if ((spareToo || !spare.exists()) && file.exists() && read(file) != null) {
            val tmpSpare = File(spare.path + ".tmp")
            file.copyTo(tmpSpare, overwrite = true)
            if (!tmpSpare.renameTo(spare)) tmpSpare.delete()
        }
        val tmp = File(file.path + ".tmp")
        // on the disk before it takes the old one's place (a power cut leaves the old or the new, whole)
        java.io.FileOutputStream(tmp).use { out -> out.write(text.toByteArray()); out.fd.sync() }
        if (!tmp.renameTo(file)) { file.writeText(text); tmp.delete() }
        true
    } catch (e: Exception) {
        android.util.Log.w("OtthonPrefs", "can't write the stored values", e)
        false
    }

    /**
     * [block] while no other of the launcher's processes (nor thread) writes these values.
     * Never commit() or flush() inside it: they take their own lock first, then this one.
     */
    fun <T> locked(block: () -> T): T = synchronized(LOCK) {
        val raf = try { RandomAccessFile(lockFile, "rw") } catch (e: Exception) { null }
        // a lock that cannot be had (a file system without locks): the change is still made
        val held = try { raf?.channel?.lock() } catch (e: Exception) { null }
        try { block() } finally {
            try { held?.release() } catch (e: Exception) { }
            try { raf?.close() } catch (e: Exception) { }
        }
    }

    /** No file (it can't have been lost in a write, but a cleaner may take it): its spare copy, else the old preferences. */
    private fun restoreOrMigrate() {
        val back = if (spare.exists()) read(spare) else null
        if (back == null) { migrate(); return }
        locked {
            if (!file.exists() && store(back)) android.util.Log.w("OtthonPrefs", "the stored values came back from their spare copy")
        }
    }

    /** The old preferences, once: taken over whole (read under the lock, so only one process does it). */
    private fun migrate() {
        locked {
            if (!file.exists()) {
                @Suppress("DEPRECATION")
                val old = app.getSharedPreferences(OLD, Context.MODE_MULTI_PROCESS).all
                if (store(HashMap<String, Any?>(old))) android.util.Log.i("OtthonPrefs", "took over ${old.size} stored values")
            }
        }
    }

    companion object {
        private const val OLD = "launcher"
        private const val SEQ = "\u0000seq"
        private val REMOVED = Any()
        private val PASSING = setOf("front", "front_app", "kids_day", "kids_used", "update_checked", "photos_checked_at", "media_frames_job",
            "media_frames_run", "media_frames_made", "media_scanned_at", "media_scan_result", "music_info_at", "music_info_result", "games_scanned")
        private val LOCK = Any()
        @Volatile private var one: SafePrefs? = null

        fun of(ctx: Context): SafePrefs {
            val app = ctx.applicationContext ?: ctx
            one?.let { if (it.app === app) return it }
            return synchronized(LOCK) {
                one?.takeIf { it.app === app } ?: SafePrefs(app).also { one = it }
            }
        }

        // the type of each value is kept, so an Int comes back an Int and a Long a Long
        private fun overlay(base: Map<String, Any?>, changes: List<Change>): Map<String, Any?> {
            if (changes.isEmpty()) return base
            val out = HashMap<String, Any?>(base)
            for (c in changes) {
                if (c.clear) out.clear()
                for ((k, v) in c.puts) if (v === REMOVED || v == null) out.remove(k) else out[k] = v
            }
            return out
        }

        private fun encode(values: Map<String, Any?>): JSONObject {
            val o = JSONObject()
            for ((k, v) in values) {
                val e = when (v) {
                    is String -> JSONObject().put("s", v)
                    is Boolean -> JSONObject().put("b", v)
                    is Int -> JSONObject().put("i", v)
                    is Long -> JSONObject().put("l", v)
                    is Float -> JSONObject().put("f", v.toDouble())
                    is Set<*> -> JSONObject().put("ss", JSONArray(v.map { it.toString() }))
                    else -> null
                } ?: continue
                o.put(k, e)
            }
            return o
        }

        private fun decode(o: JSONObject): Map<String, Any?> {
            val out = HashMap<String, Any?>()
            for (k in o.keys()) {
                if (k == SEQ) continue
                val e = o.optJSONObject(k) ?: continue
                out[k] = when {
                    e.has("s") -> e.getString("s")
                    e.has("b") -> e.getBoolean("b")
                    e.has("i") -> e.getInt("i")
                    e.has("l") -> e.getLong("l")
                    e.has("f") -> e.getDouble("f").toFloat()
                    e.has("ss") -> e.getJSONArray("ss").let { a -> (0 until a.length()).map { a.getString(it) }.toSet() }
                    else -> continue
                }
            }
            return out
        }
    }
}

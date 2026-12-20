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
 * that then takes the old one's place, so a reader never sees half a file. Reads come from a copy
 * in memory, read again whenever the file changed (its time and size, and a counter inside it).
 * The old preferences are taken over once.
 */
class SafePrefs private constructor(private val app: Context) : SharedPreferences {
    private val file = File(app.filesDir, "launcher-prefs.json")
    private val lockFile = File(app.filesDir, "launcher-prefs.lock")
    private val listeners = java.util.concurrent.CopyOnWriteArraySet<SharedPreferences.OnSharedPreferenceChangeListener>()

    @Volatile private var cache: Map<String, Any?> = emptyMap()
    @Volatile private var cacheStamp = -1L to -1L

    init {
        if (!file.exists()) migrate()
    }

    // ---------- reading ----------

    private fun values(): Map<String, Any?> {
        val stamp = file.lastModified() to file.length()
        if (stamp != cacheStamp) synchronized(this) {
            if (stamp != cacheStamp) {
                read()?.let { cache = it }
                cacheStamp = stamp
            }
        }
        return cache
    }

    /** The file's values, or null when it cannot be read (then the copy in memory stays). */
    private fun read(): Map<String, Any?>? = try {
        if (!file.exists()) emptyMap() else decode(JSONObject(file.readText()))
    } catch (e: Exception) { null }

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

        override fun commit(): Boolean = write(clear, LinkedHashMap(puts))

        /** Written at once too (a change must be on file before the process may end, as the player's does). */
        override fun apply() { write(clear, LinkedHashMap(puts)) }
    }

    private fun write(clear: Boolean, puts: Map<String, Any?>): Boolean {
        if (!clear && puts.isEmpty()) return true
        val ok = locked {
            val now = HashMap<String, Any?>(if (clear) emptyMap<String, Any?>() else (read() ?: cache))
            for ((k, v) in puts) if (v === REMOVED || v == null) now.remove(k) else now[k] = v
            val done = store(now)
            if (done) {
                synchronized(this) {
                    cache = now
                    cacheStamp = file.lastModified() to file.length()
                }
            }
            done
        }
        if (ok && listeners.isNotEmpty()) {
            Bg.main.post { for (k in puts.keys) for (l in listeners) try { l.onSharedPreferenceChanged(this, k) } catch (e: Exception) { } }
        }
        return ok
    }

    /** Whole into a new file, which then takes the old one's place. */
    private fun store(values: Map<String, Any?>): Boolean = try {
        val text = encode(values).put(SEQ, System.nanoTime()).toString()
        val tmp = File(file.path + ".tmp")
        // on the disk before it takes the old one's place (a power cut leaves the old or the new, whole)
        java.io.FileOutputStream(tmp).use { out -> out.write(text.toByteArray()); out.fd.sync() }
        if (!tmp.renameTo(file)) { file.writeText(text); tmp.delete() }
        true
    } catch (e: Exception) {
        android.util.Log.w("OtthonPrefs", "can't write the stored values", e)
        false
    }

    private fun <T> locked(block: () -> T): T = synchronized(LOCK) {
        val raf = try { RandomAccessFile(lockFile, "rw") } catch (e: Exception) { null }
        // a lock that cannot be had (a file system without locks): the change is still made
        val held = try { raf?.channel?.lock() } catch (e: Exception) { null }
        try { block() } finally {
            try { held?.release() } catch (e: Exception) { }
            try { raf?.close() } catch (e: Exception) { }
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

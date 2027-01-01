package hu.otthon.launcher.base

import hu.otthon.launcher.core.Schema
import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** The launcher's settings live in one JSON file that both the settings screens and adb can edit. */
object ConfigStore {
    fun file(ctx: Context): File = File(ctx.getExternalFilesDir(null), "config.json")

    /**
     * Which settings are on file now, this process's or the other's: changes with every write (a
     * new file takes the old one's place). Null when it cannot be told.
     */
    internal fun stamp(ctx: Context): List<Long>? = try {
        listOf(file(ctx), Secrets.file(ctx)).flatMap { f ->
            if (!f.exists()) listOf(-1L) else {
                val st = android.system.Os.stat(f.path)
                val ns = if (android.os.Build.VERSION.SDK_INT >= 27) st.st_mtim.tv_sec * 1_000_000_000L + st.st_mtim.tv_nsec else st.st_mtime
                // a file system (or a test) that does not number its files: the ordinary time
                if (st.st_ino == 0L) listOf(f.lastModified(), f.length()) else listOf(st.st_ino, ns, st.st_ctime, st.st_size)
            }
        }
    } catch (e: Throwable) { null }

    /** The last good settings, kept beside the file: used when the file itself cannot be read. */
    private fun spare(ctx: Context) = File(file(ctx).path + ".bak")

    /**
     * The settings. A file that cannot be read (cut short by a power cut, say) does not count as
     * empty settings, which the next change would then write back: the spare copy is used.
     */
    fun read(ctx: Context): JSONObject {
        val j = readFile(ctx)
        // a token or password written into the file (over ADB, or by an older version) moves to
        // the app's own storage, out of the shared one; the file is written again without it
        if (Secrets.hasAny(j)) {
            synchronized(this) {
                val again = readFile(ctx)
                if (Secrets.hasAny(again)) write(ctx, again)
            }
        }
        val out = readFile(ctx)
        Secrets.merge(ctx, out)
        return out
    }

    private fun readFile(ctx: Context): JSONObject {
        val f = file(ctx)
        try {
            if (f.exists()) return JSONObject(text(f))
        } catch (e: Exception) { }
        try {
            val b = spare(ctx)
            if (b.exists()) return JSONObject(b.readText())
        } catch (e: Exception) { }
        return JSONObject()
    }

    /**
     * The file's text, read each time: the button service's process may have written it, and a
     * time stamp that only counts seconds would not tell.
     */
    private fun text(f: File): String = f.readText()

    /**
     * Writes the settings whole or not at all: into a new file first, which then takes the old
     * one's place, so a power cut never leaves half a file. The old one, when it was good, stays
     * as the spare.
     */
    fun write(ctx: Context, json: JSONObject): Boolean = try {
        val f = file(ctx)
        f.parentFile?.mkdirs()
        // the secrets go to the app's own storage, never into the shared file
        val text = Secrets.extract(ctx, JSONObject(json.toString())).toString(1)
        try {
            if (f.exists() && f.length() > 2) {
                val old = JSONObject(f.readText())
                // a spare keeps no secret either
                spare(ctx).writeText(Secrets.strip(old).toString(1))
            }
        } catch (e: Exception) { }
        val tmp = File(f.path + ".tmp")
        tmp.writeText(text)
        if (!tmp.renameTo(f)) {
            f.writeText(text)
            tmp.delete()
        }
        true
    } catch (e: Exception) {
        CrashLog.note(e)
        false
    }

    private val editing = Any()
    private val editDepth = ThreadLocal<Int>()

    /**
     * Reads, changes and writes the settings as one step, under a lock the button service's
     * process shares: a change made meanwhile elsewhere is never written over.
     */
    fun edit(ctx: Context, block: (JSONObject) -> Unit): Boolean = synchronized(editing) {
        val depth = editDepth.get() ?: 0
        if (depth > 0) return@synchronized change(ctx, block)
        val lock = java.io.RandomAccessFile(File(ctx.filesDir, "config.lock"), "rw")
        editDepth.set(1)
        // a lock that cannot be had (a file system without locks): the change is still made
        val held = try { lock.channel.lock() } catch (e: Exception) { CrashLog.note(e); null }
        try {
            change(ctx, block)
        } finally {
            editDepth.set(0)
            try { held?.release() } catch (e: Exception) { }
            try { lock.close() } catch (e: Exception) { }
        }
    }

    private fun change(ctx: Context, block: (JSONObject) -> Unit): Boolean {
        val j = read(ctx)
        return try {
            block(j)
            write(ctx, j)
        } catch (e: Exception) {
            false
        }
    }

    fun array(o: JSONObject, key: String): JSONArray {
        var a = o.optJSONArray(key)
        if (a == null) {
            a = JSONArray()
            o.put(key, a)
        }
        return a
    }

    fun obj(o: JSONObject, key: String): JSONObject {
        var c = o.optJSONObject(key)
        if (c == null) {
            c = JSONObject()
            o.put(key, c)
        }
        return c
    }

    fun swap(a: JSONArray, i: Int, j: Int) {
        if (i < 0 || j < 0 || i >= a.length() || j >= a.length()) return
        val t = a.get(i)
        a.put(i, a.get(j))
        a.put(j, t)
    }

    /** Older builds kept background and darkening in preferences; move them into the file once. */
    fun migrate(ctx: Context) {
        // settings carried across a reinstall come first ([Carry])
        try { Carry.importIfAny(ctx) } catch (e: Exception) { }
        val p = Prefs.of(ctx)
        // the round, opening buttons became the way of the home screen: once for every TV, after
        // that the choice in the settings holds
        if (!p.getBoolean("round_buttons", false)) {
            if (read(ctx).has(Schema.buttonExpand.key)) edit(ctx) { it.remove(Schema.buttonExpand.key) }
            p.edit().putBoolean("round_buttons", true).apply()
        }
        if (!p.contains("background") && !p.contains("dim")) return
        edit(ctx) { j ->
            p.getString("background", null)?.let { j.put("background", it) }
            if (p.contains("dim")) j.put("dim", p.getFloat("dim", 0.7f).toDouble())
        }
        p.edit().remove("background").remove("dim").apply()
    }
}

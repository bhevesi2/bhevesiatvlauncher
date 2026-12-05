package hu.otthon.launcher.games

import android.content.Context
import java.io.File
import java.util.zip.ZipFile
import hu.otthon.launcher.base.Prefs

/**
 * Prehistorik 2's own engine (libpre2.so, app/src/main/cpp): the game rewritten for today's
 * machines (and for screens wider than the original), not DOS emulated. It runs on a thread of its own in [hu.otthon.launcher.Pre2Activity]'s
 * process; the screen takes its frames, feeds it the keys and plays its sound.
 */
object Pre2Native {
    // the keys, as pre2_android.h numbers them
    const val LEFT = 1
    const val RIGHT = 2
    const val UP = 3
    const val DOWN = 4
    const val SPACE = 5
    const val JUMP = 6
    const val DIGIT1 = 7
    const val DIGIT2 = 8
    const val DIGIT3 = 9
    /** A hex digit for the code screen: HEX + '0'…'9', 'a'…'f'. */
    const val HEX = 256

    /** The engine's cheats (game.h): lives that never run out. */
    const val UNLIMITED_LIVES = 1 shl 1

    @Volatile private var loaded: Boolean? = null

    /** Whether the engine is in this build of the app (and loads on this TV). */
    fun load(): Boolean = loaded ?: (try {
        System.loadLibrary("pre2")
        true
    } catch (e: Throwable) {
        android.util.Log.w("OtthonPre2", "the engine would not load: $e")
        false
    }).also { loaded = it }

    /** Starts the game reading the data files in [path], with a [w]×[h] screen; 0 when it started. */
    @JvmStatic external fun start(path: String, w: Int, h: Int, cheats: Int): Int
    /** The screen as the engine took it (whole 16-pixel tiles). */
    @JvmStatic external fun width(): Int
    @JvmStatic external fun height(): Int
    /** The newest frame into [buf] (width × height RGBA): 1 a new one, 0 none yet, -1 the game ended. */
    @JvmStatic external fun takeFrame(buf: java.nio.ByteBuffer, waitMs: Int): Int
    @JvmStatic external fun key(key: Int, down: Boolean)
    @JvmStatic external fun pause(paused: Boolean)
    @JvmStatic external fun quit()
    /** Why the game stopped, when it was an error ("Unable to open 'MAP.SQZ'"); empty otherwise. */
    @JvmStatic external fun error(): String
    /** The next [len] bytes of sound into [buf]: 16-bit mono, 22050 Hz. */
    @JvmStatic external fun audio(buf: java.nio.ByteBuffer, len: Int)

    const val RATE = 22050

    // ---------- the game's settings ----------

    /** Wide (16:9, more of the level on the screen) or the original 4:3 picture. */
    fun wide(ctx: Context) = Prefs.of(ctx).getBoolean("pre2_wide", true)
    fun setWide(ctx: Context, on: Boolean) = Prefs.of(ctx).edit().putBoolean("pre2_wide", on).apply()

    fun unlimitedLives(ctx: Context) = Prefs.of(ctx).getBoolean("pre2_lives", false)
    fun setUnlimitedLives(ctx: Context, on: Boolean) = Prefs.of(ctx).edit().putBoolean("pre2_lives", on).apply()

    /**
     * The screen the engine is asked for: 200 lines as the original, as wide as a 16:9 TV shows
     * them (a DOS pixel is 1.2 times taller than wide: 200 × 1.2 × 16 / 9 ≈ 427, in whole tiles 432).
     */
    fun size(wide: Boolean) = if (wide) Pair(432, 200) else Pair(320, 200)

    // ---------- the data files ----------

    /** Whether the zip has Prehistorik 2's DOS data files in it (MOTIF.SQZ marks them). */
    fun hasData(zip: File): Boolean = try {
        ZipFile(zip).use { z -> z.entries().asSequence().any { !it.isDirectory && baseName(it.name).equals("MOTIF.SQZ", true) } }
    } catch (e: Exception) { false }

    private fun baseName(n: String) = n.replace('\\', '/').substringAfterLast('/')

    /** Where the game's data files are taken out to, beside its other copies on the TV. */
    fun dataDir(ctx: Context, g: Games.Game) = File(Games.gameDir(ctx, g), "pre2")

    /**
     * The game's data files out of its zip (the folder MOTIF.SQZ is in), once for each copy of the
     * zip: the folder, or null when the zip has no Prehistorik 2 in it. Background thread.
     */
    fun extract(ctx: Context, g: Games.Game, zip: File): File? {
        val dir = dataDir(ctx, g)
        val stamp = File(dir, ".stamp")
        val want = "${zip.length()}|${zip.lastModified()}"
        if ((try { stamp.readText() } catch (e: Exception) { "" }) == want) return dir
        ZipFile(zip).use { z ->
            val files = z.entries().asSequence().filter { !it.isDirectory }.toList()
            val motif = files.firstOrNull { baseName(it.name).equals("MOTIF.SQZ", true) } ?: return null
            val folder = motif.name.replace('\\', '/').substringBeforeLast('/', "")
            dir.deleteRecursively()
            if (!dir.mkdirs()) throw IllegalStateException("The game could not be unpacked on the TV")
            for (e in files) {
                val n = e.name.replace('\\', '/')
                if (n.substringBeforeLast('/', "") != folder) continue
                val name = n.substringAfterLast('/')
                if (name.isEmpty() || name.startsWith(".") || name.contains("..")) continue
                z.getInputStream(e).use { inp -> File(dir, name).outputStream().use { out -> inp.copyTo(out, 64 * 1024) } }
            }
        }
        stamp.writeText(want)
        return dir
    }
}

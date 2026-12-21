package hu.otthon.launcher.games

import android.content.Context
import java.io.File
import java.util.zip.ZipFile
import hu.otthon.launcher.base.Prefs

/**
 * The games' own engines (app/src/main/cpp): Prehistorik 2 and the two Blues Brothers games
 * rewritten for today's machines (and for screens wider than the original), not DOS emulated.
 * Each game has its library ([Kind]), all with these functions; one runs on a thread of its own
 * in [hu.otthon.launcher.Pre2Activity]'s process, which loads only that one. The screen takes its
 * frames, feeds it the keys and plays its sound.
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

    /**
     * A game with its own engine: [id] as [hu.otthon.launcher.core.GameEngine.ownEngine] names it,
     * its library, the file that marks its DOS data files, the engine's cheats for the easy mode
     * (Hold OK and the game's menu: [easy] names it), and its controls for the start screen.
     */
    enum class Kind(val id: String, val lib: String, val marker: String, val easyCheats: Int, val easy: String, val controls: String) {
        PRE2("pre2", "pre2", "MOTIF.SQZ", 1 shl 1, "Unlimited lives", "A or up: jump   ·   B: club   ·   LT/RT: look ahead   ·   Start: start"),
        BLUES("blues", "blues", "SPRITE.SQV", 1 shl 1, "Unlimited lives", "A or up: jump   ·   B: pick up, throw   ·   Start: start"),
        JUKEBOX("ja", "bbja", "FOND.EAT", (1 shl 0) or (1 shl 2), "No damage", "A or up: jump   ·   B: throw a record   ·   Start: start");

        companion object {
            fun of(id: String?): Kind? = values().firstOrNull { it.id == id }
        }
    }

    @Volatile private var loaded: String? = null

    /** Loads the game's engine; false when it is not in this build (or does not load on this TV). */
    fun load(kind: Kind): Boolean {
        if (loaded == kind.lib) return true
        return try {
            System.loadLibrary(kind.lib)
            loaded = kind.lib
            true
        } catch (e: Throwable) {
            android.util.Log.w("OtthonPre2", "the engine ${kind.lib} would not load: $e")
            false
        }
    }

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
    fun wide(ctx: Context, kind: Kind) = Prefs.of(ctx).getBoolean("${kind.id}_wide", true)
    fun setWide(ctx: Context, kind: Kind, on: Boolean) = Prefs.of(ctx).edit().putBoolean("${kind.id}_wide", on).apply()

    /** The easy mode ([Kind.easy]): unlimited lives, or no damage. */
    fun easy(ctx: Context, kind: Kind) = Prefs.of(ctx).getBoolean("${kind.id}_lives", false)
    fun setEasy(ctx: Context, kind: Kind, on: Boolean) = Prefs.of(ctx).edit().putBoolean("${kind.id}_lives", on).apply()

    /**
     * The screen the engine is asked for: 200 lines as the original, as wide as a 16:9 TV shows
     * them (a DOS pixel is 1.2 times taller than wide: 200 × 1.2 × 16 / 9 ≈ 427, in whole tiles 432).
     */
    fun size(wide: Boolean) = if (wide) Pair(432, 200) else Pair(320, 200)

    // ---------- the data files ----------

    /** Whether the zip has the game's DOS data files in it (its [Kind.marker] file marks them). */
    fun hasData(zip: File, kind: Kind): Boolean = try {
        ZipFile(zip).use { z -> z.entries().asSequence().any { !it.isDirectory && baseName(it.name).equals(kind.marker, true) } }
    } catch (e: Exception) { false }

    private fun baseName(n: String) = n.replace('\\', '/').substringAfterLast('/')

    /** Where the game's data files are taken out to, beside its other copies on the TV. */
    fun dataDir(ctx: Context, g: Games.Game, kind: Kind) = File(Games.gameDir(ctx, g), kind.id)

    /** All the folders the engines may have taken the game out to. */
    fun dataDirs(ctx: Context, g: Games.Game) = Kind.values().map { dataDir(ctx, g, it) }

    /**
     * The game's data files out of its zip (the folder its [Kind.marker] file is in), once for each
     * copy of the zip: the folder, or null when the zip does not have that game in it. Background thread.
     */
    fun extract(ctx: Context, g: Games.Game, zip: File, kind: Kind): File? {
        val dir = dataDir(ctx, g, kind)
        val stamp = File(dir, ".stamp")
        val want = "${zip.length()}|${zip.lastModified()}"
        if ((try { stamp.readText() } catch (e: Exception) { "" }) == want) return dir
        ZipFile(zip).use { z ->
            val files = z.entries().asSequence().filter { !it.isDirectory }.toList()
            val marker = files.firstOrNull { baseName(it.name).equals(kind.marker, true) } ?: return null
            val folder = marker.name.replace('\\', '/').substringBeforeLast('/', "")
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

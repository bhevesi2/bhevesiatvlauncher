package hu.otthon.launcher.games

import android.content.Context
import android.content.Intent
import android.os.Environment
import java.io.File
import hu.otthon.launcher.base.Prefs

/**
 * The fast way for heavy DOS games: RetroArch with its DOSBox Pure core, which turns DOS code into
 * the TV's own (a dynamic recompiler, which WebAssembly cannot have) and emulates 3dfx Voodoo
 * cards. The launcher hands it the game, so RetroArch's own menus are not needed; only its core
 * must be downloaded once (RetroArch › Online Updater › Core Downloader › DOS (DOSBox-Pure)).
 */
object RetroArch {
    private val PACKAGES = listOf("com.retroarch.aarch64", "com.retroarch", "com.retroarch.ra32")
    private const val CORE = "dosbox_pure_libretro_android.so"

    fun pkg(ctx: Context): String? = PACKAGES.firstOrNull { p ->
        try { ctx.packageManager.getPackageInfo(p, 0); true } catch (e: Exception) { false }
    }

    fun installed(ctx: Context) = pkg(ctx) != null

    /** Whether the user said the core is there (the launcher cannot look into RetroArch's own files). */
    fun coreReady(ctx: Context) = Prefs.of(ctx).getBoolean("retroarch_core_ok", false)
    fun setCoreReady(ctx: Context, ok: Boolean) = Prefs.of(ctx).edit().putBoolean("retroarch_core_ok", ok).apply()

    /** Where RetroArch can read the games: its own media folder (it asks for no storage access of its own). */
    private fun folder(p: String) = File(Environment.getExternalStorageDirectory(), "Android/media/$p/RetroArch/games")

    /** Copies the game where RetroArch reads it (once, again when it changed). Background thread. */
    fun stage(ctx: Context, g: Games.Game, zip: File): File {
        val p = pkg(ctx) ?: throw IllegalStateException("RetroArch is not installed")
        val dir = folder(p)
        if (!dir.exists() && !dir.mkdirs()) throw IllegalStateException("The launcher may not write the TV's storage")
        val safe = g.title.replace(Regex("[\\\\/:*?\"<>|]"), " ").trim().ifBlank { g.id }
        val out = File(dir, "$safe.zip")
        if (out.exists() && out.length() == zip.length() && out.lastModified() >= zip.lastModified()) return out
        val tmp = File(dir, "$safe.zip.part")
        zip.inputStream().use { i -> tmp.outputStream().use { o -> i.copyTo(o, 256 * 1024) } }
        out.delete()
        if (!tmp.renameTo(out)) throw IllegalStateException("The game could not be copied for RetroArch")
        return out
    }

    /** Starts the game in RetroArch with DOSBox Pure; false when RetroArch would not start. */
    fun launch(ctx: Context, rom: File): Boolean {
        val p = pkg(ctx) ?: return false
        val i = Intent().setClassName(p, "com.retroarch.browser.retroactivity.RetroActivityFuture")
            .putExtra("ROM", rom.absolutePath)
            .putExtra("LIBRETRO", "/data/data/$p/cores/$CORE")
            .putExtra("CONFIGFILE", File(Environment.getExternalStorageDirectory(), "Android/data/$p/files/retroarch.cfg").absolutePath)
            .putExtra("QUITFOCUS", "")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        return try { ctx.startActivity(i); true } catch (e: Exception) {
            android.util.Log.w("OtthonGames", "RetroArch: $e")
            false
        }
    }

    /** RetroArch itself, to download the core. */
    fun openApp(ctx: Context): Boolean {
        val p = pkg(ctx) ?: return false
        val i = ctx.packageManager.getLeanbackLaunchIntentForPackage(p) ?: ctx.packageManager.getLaunchIntentForPackage(p) ?: return false
        return try { ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); true } catch (e: Exception) { false }
    }

    // ---------- which way a game runs ----------

    private val HEAVY = Regex("gta|grand\\s*theft|quake|duke nukem 3d|carmageddon|tomb raider|need for speed|nfs|blood|shadow warrior|redneck|" +
        "descent|screamer|fifa|nba live|nhl 9|3dfx|voodoo|glide|tie fighter|x-wing|diablo|fallout|syndicate wars|magic carpet|" +
        "destruction derby|interstate|mechwarrior|terminal velocity|hexen|heretic|rise of the triad|dark forces|outlaws|" +
        "settlers ii|warcraft ii|command & conquer|command and conquer|red alert|theme hospital|dungeon keeper|sim city 2000|simcity 2000",
        RegexOption.IGNORE_CASE)

    /** "builtin" or "retroarch": chosen by hand for the game, or RetroArch for the games known to be heavy. */
    fun engine(ctx: Context, g: Games.Game): String {
        Prefs.of(ctx).getString("game_engine_" + g.id, null)?.let { return it }
        if (!installed(ctx)) return "builtin"
        return if (heavy(g)) "retroarch" else "builtin"
    }

    /** Known to need more than the built-in DOS gives: by name, or by size. */
    fun heavy(g: Games.Game): Boolean {
        val name = g.title.replace(Regex("[._-]+"), " ") + " " + g.path.substringAfterLast('\\').replace(Regex("[._-]+"), " ")
        return HEAVY.containsMatchIn(name) || g.size > 60L * 1024 * 1024
    }

    fun setEngine(ctx: Context, g: Games.Game, engine: String) {
        Prefs.of(ctx).edit().putString("game_engine_" + g.id, engine).apply()
    }
}

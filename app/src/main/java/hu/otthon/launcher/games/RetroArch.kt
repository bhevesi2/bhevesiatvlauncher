package hu.otthon.launcher.games

import android.content.Context
import android.content.Intent
import android.os.Environment
import java.io.File
import hu.otthon.launcher.base.ConfigStore
import hu.otthon.launcher.core.GameEngine
import hu.otthon.launcher.base.Prefs
import hu.otthon.launcher.core.Schema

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

    private fun fileName(g: Games.Game) = g.title.replace(Regex("[\\\\/:*?\"<>|]"), " ").trim().ifBlank { g.id } + ".zip"

    private fun stamp(ctx: Context, g: Games.Game) = File(Games.gameDir(ctx, g), "retroarch.stamp")

    /**
     * The game where RetroArch reads it, copied once (again when it changed on the NAS): straight
     * from the NAS, or from the built-in DOS's copy when that one is current. No second copy is
     * kept in the launcher. Background thread.
     */
    fun prepare(ctx: Context, g: Games.Game, progress: (String) -> Unit): File {
        val p = pkg(ctx) ?: throw IllegalStateException("RetroArch is not installed")
        val dir = folder(p)
        if (!dir.exists() && !dir.mkdirs()) throw IllegalStateException("The launcher may not write the TV's storage")
        return Games.prepareInto(ctx, g, File(dir, fileName(g)), stamp(ctx, g), progress)
    }

    /** The game's copies in RetroArch's folders (of every RetroArch installed), whether or not they are there. */
    fun copies(ctx: Context, g: Games.Game): List<File> =
        PACKAGES.flatMap { p -> listOf(File(folder(p), fileName(g)), File(folder(p), fileName(g) + ".part")) }

    /** The copy is gone (or should be made again): copied anew next time. */
    fun forgetCopy(ctx: Context, g: Games.Game) {
        stamp(ctx, g).delete()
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

    // ---------- which way a game runs ([GameEngine]) ----------

    /** The game's own choice: "builtin", "retroarch", "native", or null when it follows the one for every game. */
    fun ownEngine(ctx: Context, g: Games.Game): String? = Prefs.of(ctx).getString("game_engine_" + g.id, null)

    /** The one for every game, from the settings: automatic, RetroArch or built in. */
    fun allEngine(ctx: Context): String = try { Schema.gamesEngine.get(ConfigStore.read(ctx)) } catch (e: Exception) { GameEngine.AUTO }

    /** "builtin", "retroarch" or "native": how this game runs now. [all] can be given when asked for many games at once. */
    fun engine(ctx: Context, g: Games.Game, all: String = allEngine(ctx)): String =
        GameEngine.pick(ownEngine(ctx, g), all, installed(ctx), heavy(g), native(g))

    fun heavy(g: Games.Game): Boolean = GameEngine.heavy(g.title, g.path, g.size)

    /** Whether the launcher has an engine of its own for the game ([Pre2Native]). */
    fun native(g: Games.Game): Boolean = GameEngine.hasOwnEngine(g.title, g.path)

    /** Which of the own engines the game has, or null. */
    fun nativeKind(g: Games.Game): Pre2Native.Kind? = Pre2Native.Kind.of(GameEngine.ownEngine(g.title, g.path))

    /** The game's own choice; null: it follows the one for every game again. */
    fun setEngine(ctx: Context, g: Games.Game, engine: String?) {
        Prefs.of(ctx).edit().apply { if (engine == null) remove("game_engine_" + g.id) else putString("game_engine_" + g.id, engine) }.apply()
    }
}

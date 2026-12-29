package hu.otthon.launcher.media

import android.content.Context
import java.io.File

/**
 * What earlier versions kept on the TV's own storage, taken off it. What was made or found with
 * work (pictures, stories, downloaded subtitles) goes to the Network Storage first ([NasStore]) and
 * leaves the TV only once it is there; copies of what is on a server anyway are just deleted. While
 * the Network Storage is away the rest waits for the next time. Also what an update left behind.
 */
object OldFiles {
    private val running = java.util.concurrent.atomic.AtomicBoolean(false)

    /** A little after the home screen started, once in a process; from [FrameJob] too. */
    fun soon(ctx: Context) {
        if (!started.compareAndSet(false, true)) return
        val app = ctx.applicationContext
        Thread({
            try { Thread.sleep(45_000); clear(app) } catch (e: Throwable) { android.util.Log.w("OtthonMedia", "old files: $e") }
        }, "otthon-old-files").apply { isDaemon = true; priority = Thread.MIN_PRIORITY }.start()
    }
    private val started = java.util.concurrent.atomic.AtomicBoolean(false)

    /** Background thread. */
    fun clear(ctx: Context) {
        if (!running.compareAndSet(false, true)) return
        try {
            for (d in listOf(File(ctx.cacheDir, "photos"), File(ctx.cacheDir, "reco"), File(ctx.noBackupFilesDir, "previews"))) d.deleteRecursively()
            ctx.getExternalFilesDir(null)?.let { ext ->
                File(ext, "nas").deleteRecursively()
                File(ext, "player.log").delete()
                File(ext, "player.old.log").delete()
                // an update that is installed (or was given up): not the one being downloaded now
                for (n in listOf("update.apk", "update.apk.part")) File(ext, n).let { if (System.currentTimeMillis() - it.lastModified() > 30 * 60_000L) it.delete() }
            }
            File(ctx.filesDir, "games").listFiles()?.forEach { File(it, "cover.img").delete(); File(it, "cover.none").delete() }
            val here = listOf(
                Triple(File(ctx.filesDir, "musicinfo"), NasStore.MUSIC, ".json"),
                Triple(File(ctx.noBackupFilesDir, "frames"), NasStore.FRAMES, ".jpg"),
                Triple(File(ctx.cacheDir, "media"), NasStore.PICTURES, ""))
            for ((dir, kind, end) in here) if (!move(ctx, dir, kind, end)) return
            for (d in File(ctx.filesDir, "subtitles").listFiles().orEmpty()) if (!move(ctx, d, NasStore.SUBTITLES + "\\" + d.name, "")) return
            File(ctx.filesDir, "subtitles").delete()
            if (Frames.look(ctx)) MediaLib.trim()
        } finally {
            running.set(false)
        }
    }

    /** False: it could not go on (the Network Storage is away, or a film starts). */
    private fun move(ctx: Context, dir: File, kind: String, end: String): Boolean {
        val files = dir.listFiles() ?: return true
        for (f in files) {
            if (Frames.busy(ctx)) return false
            val wanted = f.isFile && f.length() > 0 && f.name.endsWith(end) && !f.name.endsWith(".tmp")
            if (wanted && !NasStore.has(ctx, kind, f.name) && !NasStore.write(ctx, kind, f.name, f.readBytes())) return false
            f.delete()
        }
        dir.delete()
        return true
    }

    /** What the launcher's data takes on the TV, and how much of it is copies of games. Background thread. */
    fun onTv(ctx: Context): Pair<Long, Long> {
        fun size(d: File?) = d?.walkTopDown()?.filter { it.isFile }?.sumOf { it.length() } ?: 0L
        val games = size(File(ctx.filesDir, "games"))
        // the code Android made of the app when it was installed is not the launcher's data
        val data = ctx.dataDir.listFiles().orEmpty().filter { it.name != "code_cache" && it.name != "lib" }.sumOf { size(it) }
        return data + size(ctx.getExternalFilesDir(null)) to games
    }
}

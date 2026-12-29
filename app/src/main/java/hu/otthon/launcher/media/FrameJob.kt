package hu.otthon.launcher.media

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import hu.otthon.launcher.base.CrashLog
import hu.otthon.launcher.base.Prefs

/**
 * The library's work in the background, every six hours or so and only on the home network
 * (not on a metered one): the folders looked through again when it has been a while (new films,
 * and the titles not found before asked again), then pictures made from the frames of a few of
 * the films still without any. Nothing while something plays; stopped when the system asks.
 * The first time the whole library is looked through: while it is not finished, the next run
 * comes a quarter of an hour later, not six hours.
 */
class FrameJob : JobService() {
    @Volatile private var worker: Thread? = null

    /** This job's run is the one making pictures (another job, or the settings, may be at it). */
    @Volatile private var mine = false

    override fun onStartJob(params: JobParameters): Boolean {
        val app = applicationContext
        // the six-hourly and the quarter-hourly run can come together: one is enough
        if (Frames.running || MediaLib.scanning) {
            if (Frames.lookingThrough(app)) soon(app)
            return false
        }
        val began = System.currentTimeMillis()
        worker = Thread({
            var waited = false
            try {
                val waits = if (MediaLib.sources(app).isEmpty()) "no folders" else Frames.busyWhy(app)
                waited = waits != null && waits != "no folders"
                if (waits != null) Frames.noteRun(app, "waited: $waits")
                else {
                    // the film just watched, or begun, before everything else: it may be opened again tonight
                    mine = true
                    FilmPreviews.make(app, 3 * 60_000L, first = true)
                    mine = false
                    OldFiles.clear(app)
                    NasStore.sweep(app, NasStore.RECO, 30)
                    NasStore.sweep(app, NasStore.COVERS, 180)
                    val last = Prefs.of(app).getLong("media_scanned_at", 0L)
                    if (!MediaLib.scanning && System.currentTimeMillis() - last > 6 * 3600_000L) MediaLib.scan(app)
                    else Frames.sweep(app)
                    if (!Frames.busy(app)) {
                        mine = true
                        val made = Frames.make(app)
                        mine = false
                        Frames.noteRun(app, "made $made")
                        if (made > 0) android.util.Log.i("OtthonMedia", "pictures made from the frames of $made titles")
                    }
                    // then the films' levels for the volume levelling, in what is left of the run (the system allows ten minutes)
                    val left = 9 * 60_000L - (System.currentTimeMillis() - began)
                    if (Levelling.on(app) && left > 30_000 && !Frames.busy(app)) {
                        mine = true
                        // half of it while films wait for their small pictures: a big library takes days to measure
                        val measured = Levelling.measureSome(app, if (FilmPreviews.pending) left / 2 else left)
                        mine = false
                        if (measured > 0) android.util.Log.i("OtthonMedia", "levels measured: $measured")
                    }
                    // and the small pictures for skipping, in what is left after that
                    val rest = 9 * 60_000L - (System.currentTimeMillis() - began)
                    if (rest > 45_000 && !Frames.busy(app)) {
                        mine = true
                        val films = FilmPreviews.make(app, rest)
                        mine = false
                        if (films > 0) android.util.Log.i("OtthonMedia", "previews made: $films")
                    }
                }
            } catch (e: Throwable) {
                if (e is OutOfMemoryError) MediaLib.trim()
                CrashLog.note(e, "FrameJob")
            } finally {
                if ((waited || Frames.lookingThrough(app) || Levelling.pending || FilmPreviews.pending) && MediaLib.sources(app).isNotEmpty()) soon(app)
                jobFinished(params, false)
            }
        }, "frames").apply { priority = Thread.MIN_PRIORITY; start() }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        if (mine) Frames.stop = true
        return false
    }

    companion object {
        private const val ID = 4207
        private const val SOON = 4208

        /** For the TV's state: which runs are asked for. */
        fun pending(ctx: Context): String = try {
            val js = ctx.getSystemService(Context.JOB_SCHEDULER_SERVICE) as JobScheduler
            " [" + listOfNotNull(if (js.getPendingJob(ID) != null) "6h" else null, if (js.getPendingJob(SOON) != null) "soon" else null)
                .ifEmpty { listOf("none") }.joinToString("+") + "]"
        } catch (e: Exception) { "" }

        /** Once more in a quarter of an hour (the first look through the library goes on). */
        fun soon(ctx: Context, ms: Long = 15 * 60_000L) {
            try {
                val js = ctx.getSystemService(Context.JOB_SCHEDULER_SERVICE) as JobScheduler
                js.schedule(JobInfo.Builder(SOON, ComponentName(ctx, FrameJob::class.java))
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_UNMETERED)
                    .setMinimumLatency(ms)
                    .build())
            } catch (e: Exception) {
                CrashLog.note(e, "FrameJob.soon")
            }
        }

        @Volatile private var began = false

        /** Asked for once (again after an update or a restart of the TV, when the home screen starts). */
        fun schedule(ctx: Context) {
            try {
                val js = ctx.getSystemService(Context.JOB_SCHEDULER_SERVICE) as JobScheduler
                // the launcher started (after an update too): what waits to be made does not wait for the six hours
                if (!began) {
                    began = true
                    if (FilmPreviews.on(ctx) && js.getPendingJob(SOON) == null) soon(ctx, 3 * 60_000L)
                }
                if (js.getPendingJob(ID) != null) {
                    if (Frames.lookingThrough(ctx) && js.getPendingJob(SOON) == null) soon(ctx)
                    return
                }
                js.schedule(JobInfo.Builder(ID, ComponentName(ctx, FrameJob::class.java))
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_UNMETERED)
                    .setPeriodic(6 * 3600_000L, 3600_000L)
                    .build())
                // new here (or the TV restarted): the first look through the library need not wait six hours
                if (Frames.lookingThrough(ctx)) soon(ctx)
            } catch (e: Exception) {
                CrashLog.note(e, "FrameJob.schedule")
            }
        }
    }
}

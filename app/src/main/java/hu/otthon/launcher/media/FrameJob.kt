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
 */
class FrameJob : JobService() {
    @Volatile private var worker: Thread? = null

    override fun onStartJob(params: JobParameters): Boolean {
        val app = applicationContext
        worker = Thread({
            try {
                if (MediaLib.sources(app).isNotEmpty() && !Frames.busy(app)) {
                    val last = Prefs.of(app).getLong("media_scanned_at", 0L)
                    if (!MediaLib.scanning && System.currentTimeMillis() - last > 6 * 3600_000L) MediaLib.scan(app)
                    else Frames.sweep(app)
                    if (!Frames.busy(app)) {
                        val made = Frames.make(app)
                        if (made > 0) android.util.Log.i("OtthonMedia", "pictures made from the frames of $made titles")
                    }
                }
            } catch (e: Throwable) {
                if (e is OutOfMemoryError) MediaLib.trim()
                CrashLog.note(e, "FrameJob")
            } finally {
                jobFinished(params, false)
            }
        }, "frames").apply { priority = Thread.MIN_PRIORITY; start() }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        Frames.stop = true
        return false
    }

    companion object {
        private const val ID = 4207

        /** Asked for once (again after an update or a restart of the TV, when the home screen starts). */
        fun schedule(ctx: Context) {
            try {
                val js = ctx.getSystemService(Context.JOB_SCHEDULER_SERVICE) as JobScheduler
                if (js.getPendingJob(ID) != null) return
                js.schedule(JobInfo.Builder(ID, ComponentName(ctx, FrameJob::class.java))
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_UNMETERED)
                    .setPeriodic(6 * 3600_000L, 3600_000L)
                    .build())
            } catch (e: Exception) {
                CrashLog.note(e, "FrameJob.schedule")
            }
        }
    }
}

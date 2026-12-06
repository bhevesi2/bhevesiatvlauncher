package hu.otthon.launcher

import android.service.dreams.DreamService
import hu.otthon.launcher.base.Bg
import hu.otthon.launcher.base.ConfigStore
import hu.otthon.launcher.base.CrashLog
import hu.otthon.launcher.base.LowRam
import hu.otthon.launcher.core.Immich
import hu.otthon.launcher.core.Lang
import hu.otthon.launcher.core.Schema
import hu.otthon.launcher.photos.Photos
import hu.otthon.launcher.photos.SlideshowView

/**
 * The TV's screensaver from the home server's photos: everyone's, the ones taken on this day,
 * or an album (Settings › Media › Photos › Screensaver). Videos play silently. When the photos
 * run out, the next batch is fetched; when the server is away, it says so quietly and tries again.
 *
 * Android TV keeps the screensaver in a setting of its own; the launcher sets it there over ADB
 * (the same settings page).
 */
class PhotoDream : DreamService() {
    private var show: SlideshowView? = null
    private var source = "all"
    private var whose = Immich.Whose.ALL
    private var videos = true
    private var order = Immich.Order.SHUFFLE
    private var loading = false
    private val retry = Runnable { fetch(first = true) }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        try {
            isInteractive = false
            isFullscreen = true
            isScreenBright = true
            LowRam.init(this)
            Lang.set(ConfigStore.read(this).optString("language", "en"))
            val json = ConfigStore.read(this)
            source = Schema.photosSaver.get(json)
            whose = Photos.whose(this)
            videos = Schema.photosVideos.get(json)
            order = Schema.photosOrder.get(json)
            val v = SlideshowView(this, silent = true).apply {
                seconds = Schema.photosSeconds.get(json)
                kenBurns = Schema.photosEffect.get(json) == "kenburns"
                showCaption = Schema.photosCaption.get(json)
                names = Photos.names(this@PhotoDream)
                onEnd = { fetch(first = false) }
            }
            show = v
            setContentView(v)
            fetch(first = true)
        } catch (e: Throwable) {
            CrashLog.note(e)
            finish()
        }
    }

    private fun fetch(first: Boolean) {
        val v = show ?: return
        if (loading) return
        if (!Photos.ready(this)) { v.message(Lang.tr("Photos are not set up yet")); return }
        loading = true
        val app = applicationContext
        val src = source
        val w = whose
        val vid = videos
        val ord = order
        Bg.slow({
            val list = when {
                src == "today" -> Photos.onThisDay(app, w).values.flatten().ifEmpty { Photos.mix(app, w, 200, vid) }
                src.startsWith("album:") -> Photos.mix(app, w, 300, vid, albumId = src.removePrefix("album:"))
                else -> Photos.mix(app, w, 200, vid)
            }
            Immich.slideshow(list, ord, vid, System.nanoTime())
        }) { list ->
            loading = false
            val s = show ?: return@slow
            if (list.isNullOrEmpty()) {
                s.message(Lang.tr("The photo server can't be reached"))
                s.removeCallbacks(retry)
                s.postDelayed(retry, 5 * 60_000L)
                return@slow
            }
            s.message(null)
            // a day's photos are few: they go round again, without asking the server each time
            if (src == "today") s.onEnd = null
            if (first || s.list.isEmpty()) s.start(list, 0, autoPlay = true) else s.append(list)
        }
    }

    override fun onDreamingStopped() {
        show?.pause()
        super.onDreamingStopped()
    }

    override fun onDetachedFromWindow() {
        show?.removeCallbacks(retry)
        show?.release()
        show = null
        Photos.trim()
        super.onDetachedFromWindow()
    }

    companion object {
        const val COMPONENT = "hu.otthon.launcher/.PhotoDream"
    }
}

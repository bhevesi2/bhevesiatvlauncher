package hu.otthon.launcher

import android.view.View
import hu.otthon.launcher.ui.Glass
import hu.otthon.launcher.ui.HasPicture
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.KeyEvent
import android.view.WindowManager
import hu.otthon.launcher.base.ConfigStore
import hu.otthon.launcher.base.CrashLog
import hu.otthon.launcher.base.LowRam
import hu.otthon.launcher.core.Immich
import hu.otthon.launcher.core.Lang
import hu.otthon.launcher.core.Schema
import hu.otthon.launcher.photos.Photos
import hu.otthon.launcher.photos.SlideshowView
import hu.otthon.launcher.ui.Popup

/**
 * A photo full screen, or a slideshow of them. ◀ ▶ the previous and the next one, OK pauses and
 * goes on (on a video: stops and plays it), ▲ shows the date, the place and whose it is, ▼ the
 * slideshow's menu. While a slideshow runs the TV's own screensaver does not come.
 */
class PhotoViewerActivity : Activity(), HasPicture {
    override val picture: View? get() = show?.takeIf { !Glass.moving(it) }
    private var show: SlideshowView? = null
    /** Opened as a slideshow (or one started from the menu): OK pauses and goes on. Else OK shows the details. */
    private var slideshowMode = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        CrashLog.install(this)
        LowRam.init(this)
        // from the home screen's "On this day" row: that day's photos, from where the row keeps them
        val today = intent.getStringExtra("today")
        val items = if (today != null) hu.otthon.launcher.photos.PhotoReco.assets(this) else pending
        if (items.isEmpty() || !Photos.ready(this)) { finish(); return }
        val json = ConfigStore.read(this)
        val v = SlideshowView(this).apply {
            seconds = Schema.photosSeconds.get(json)
            kenBurns = Schema.photosEffect.get(json) == "kenburns"
            showCaption = Schema.photosCaption.get(json)
            names = Photos.names(this@PhotoViewerActivity)
        }
        show = v
        setContentView(v)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val slideshow = intent.getBooleanExtra("slideshow", false)
        slideshowMode = slideshow
        val at = if (today != null) items.indexOfFirst { it.id == today }.coerceAtLeast(0) else intent.getIntExtra("index", 0)
        v.start(items, at, slideshow)
        if (!slideshow) v.peek()
    }

    override fun onResume() {
        super.onResume()
        CrashLog.entered(this)
        show?.resume()
    }

    override fun onPause() {
        super.onPause()
        CrashLog.left(this)
        show?.pause()
    }

    override fun onDestroy() {
        show?.release()
        show = null
        super.onDestroy()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= TRIM_MEMORY_UI_HIDDEN) Photos.trim()
    }

    private fun menu() {
        val v = show ?: return
        val acts = ArrayList<Pair<String, () -> Unit>>()
        acts.add((if (v.auto) "Stop the slideshow" else "Slideshow from here") to { slideshowMode = !v.auto; v.setPlaying(!v.auto) })
        acts.add("Show the details" to { v.peek() })
        Popup.menu(this, Lang.tr("Photos"), acts.map { Lang.tr(it.first) }) { k -> acts[k].second() }
    }

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        val v = show ?: return super.dispatchKeyEvent(e)
        val down = e.action == KeyEvent.ACTION_DOWN
        when (e.keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_MEDIA_PREVIOUS, KeyEvent.KEYCODE_MEDIA_REWIND -> { if (down) v.prev(); return true }
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_MEDIA_NEXT, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> { if (down) v.next(); return true }
            KeyEvent.KEYCODE_DPAD_UP -> { if (down) v.peek(); return true }
            KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_MENU -> { if (down && e.repeatCount == 0) menu(); return true }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                if (down && e.repeatCount == 0) {
                    when {
                        slideshowMode -> v.setPlaying(!v.auto)
                        v.showingVideo -> v.togglePlayVideo()
                        else -> v.peek()
                    }
                }
                return true
            }
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE -> {
                if (down && e.repeatCount == 0) { slideshowMode = true; v.setPlaying(!v.auto) }
                return true
            }
        }
        return super.dispatchKeyEvent(e)
    }

    companion object {
        /** The photos handed to the viewer (a month can hold hundreds: too many for an Intent). */
        @Volatile private var pending: List<Immich.Asset> = emptyList()

        fun open(ctx: Context, items: List<Immich.Asset>, index: Int, slideshow: Boolean) {
            if (items.isEmpty()) return
            pending = items
            ctx.startActivity(Intent(ctx, PhotoViewerActivity::class.java).putExtra("index", index).putExtra("slideshow", slideshow)
                .apply { if (ctx !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) })
        }
    }
}

package hu.otthon.launcher.photos

import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.PlayerView
import hu.otthon.launcher.base.CrashLog
import hu.otthon.launcher.base.LowRam
import hu.otthon.launcher.core.Immich
import hu.otthon.launcher.core.Lang
import hu.otthon.launcher.ui.C
import hu.otthon.launcher.ui.dp
import hu.otthon.launcher.ui.label

/**
 * Photos one after the other, full screen: the photo viewer and the screensaver both show them
 * with this. A photo comes in over the last one; with [kenBurns] it drifts slowly into the
 * picture while it is shown. A video plays (silent in the screensaver) and the next photo comes
 * when it ends. With [auto] off nothing moves on by itself: ◀ ▶ do it.
 */
class SlideshowView(ctx: Context, private val silent: Boolean = false) : FrameLayout(ctx) {
    var seconds = 8
    var kenBurns = true
    var showCaption = true
    /** Owner id → first name, for the caption; with one person only, no names. */
    var names: Map<String, String> = emptyMap()
    /** The last photo was shown and the list ran out: the screensaver fetches more. Null: start again. */
    var onEnd: (() -> Unit)? = null
    /** Something changed on the screen the host may want to know of (the index). */
    var onShown: ((Int) -> Unit)? = null

    var list: List<Immich.Asset> = emptyList()
        private set
    var index = 0
        private set
    var auto = false
        private set

    private var front = image()
    private var back = image()
    private val videoView = PlayerView(ctx).apply {
        useController = false
        setShutterBackgroundColor(0xFF000000.toInt())
        setBackgroundColor(0xFF000000.toInt())
        visibility = View.GONE
    }
    private var player: ExoPlayer? = null
    private val caption: TextView = ctx.label("", 13f, C.TEXT).apply { setShadowLayer(8f, 0f, 1f, 0xCC000000.toInt()) }
    private val state: TextView = ctx.label("", 16f, C.TEXT, bold = true).apply {
        gravity = Gravity.CENTER
        setPadding(ctx.dp(18f), ctx.dp(10f), ctx.dp(18f), ctx.dp(10f))
        background = hu.otthon.launcher.ui.rounded(0x99000000.toInt(), ctx.dp(22f).toFloat())
        alpha = 0f
    }
    private val pictureWidth: Int get() = resources.displayMetrics.widthPixels.coerceAtMost(if (LowRam.on) 1280 else 1920).coerceAtLeast(640)
    private var released = false

    init {
        setBackgroundColor(0xFF000000.toInt())
        addView(videoView, LayoutParams(-1, -1))
        addView(back, LayoutParams(-1, -1))
        addView(front, LayoutParams(-1, -1))
        // the caption over a soft dark band at the bottom
        addView(View(ctx).apply {
            background = GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP, intArrayOf(0x99000000.toInt(), 0x00000000))
            tag = "band"
        }, LayoutParams(-1, ctx.dp(110f), Gravity.BOTTOM))
        addView(caption, LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.START).apply { leftMargin = ctx.dp(40f); bottomMargin = ctx.dp(28f) })
        addView(state, LayoutParams(-2, -2, Gravity.CENTER))
    }

    private fun image() = ImageView(context).apply { scaleType = ImageView.ScaleType.FIT_CENTER; alpha = 0f }

    fun start(items: List<Immich.Asset>, at: Int, autoPlay: Boolean) {
        list = items
        auto = autoPlay
        index = at.coerceIn(0, (items.size - 1).coerceAtLeast(0))
        if (items.isEmpty()) return
        show(index)
    }

    /** More photos at the end (the screensaver's next batch), going on from where it is. */
    fun append(items: List<Immich.Asset>) {
        if (items.isEmpty()) return
        val wasAtEnd = index >= list.size - 1
        list = list + items
        if (wasAtEnd && auto) next()
    }

    fun next() {
        if (list.isEmpty()) return
        if (index >= list.size - 1) {
            val end = onEnd
            if (end != null) { end(); return }
            index = -1
        }
        show(index + 1)
    }

    fun prev() {
        if (list.isEmpty()) return
        show(if (index <= 0) list.size - 1 else index - 1)
    }

    fun setPlaying(on: Boolean) {
        auto = on
        removeCallbacks(advance)
        flash(if (on) "▶" else "❚❚")
        if (on && list.getOrNull(index)?.image == true) postDelayed(advance, seconds * 1000L)
        if (!on) { player?.pause(); return }
        // a video that already ended (or could not play) is not waited for: on to the next one
        val p = player
        if (showingVideo && p != null && (p.playbackState == Player.STATE_ENDED || p.playerError != null)) next() else p?.play()
    }

    /** The caption for a while (OK / ▲ in the viewer). */
    fun peek() {
        if (caption.text.isNullOrBlank()) return
        caption.animate().cancel()
        caption.alpha = 1f
        findViewWithTag<View>("band")?.alpha = 1f
        removeCallbacks(hideCaption)
        postDelayed(hideCaption, 5000)
    }

    private val advance = Runnable { if (auto) next() }
    private val hideCaption = Runnable {
        caption.animate().alpha(0f).setDuration(600).start()
        findViewWithTag<View>("band")?.animate()?.alpha(0f)?.setDuration(600)?.start()
    }
    /** A photo that does not come (the server went away): the slideshow does not stop on it. */
    private val stuck = Runnable { if (auto) next() else flash(Lang.tr("This photo can't be loaded")) }

    private fun show(i: Int) {
        if (released) return
        index = i
        removeCallbacks(advance)
        removeCallbacks(stuck)
        val a = list.getOrNull(i) ?: return
        onShown?.invoke(i)
        val owner = if (names.size > 1) names[a.owner] else null
        caption.text = if (showCaption) Immich.caption(a, owner) else ""
        if (a.video) { playVideo(a); return }
        stopVideo()
        val asked = a.id
        postDelayed(stuck, 15_000)
        Photos.load(context, a.id, Immich.BIG, pictureWidth) { b -> if (!released && list.getOrNull(index)?.id == asked) reveal(b) }
        // the next two ahead, onto the TV's storage
        Photos.prefetch(context, (1..2).mapNotNull { list.getOrNull(i + it)?.takeIf { x -> x.image }?.id }, Immich.BIG)
    }

    private fun reveal(b: Bitmap) {
        removeCallbacks(stuck)
        // the new photo comes in on the back view, which then becomes the front one
        val incoming = back
        val old = front
        back = old
        front = incoming
        bringChildToFront(front)
        caption.bringToFront(); state.bringToFront()
        findViewWithTag<View>("band")?.let { it.bringToFront(); caption.bringToFront(); state.bringToFront() }
        front.animate().cancel()
        front.setImageBitmap(b)
        front.scaleX = 1f; front.scaleY = 1f; front.translationX = 0f; front.translationY = 0f
        front.alpha = 0f
        val fade = if (LowRam.lite) 500L else 900L
        front.animate().alpha(1f).setDuration(fade).setInterpolator(DecelerateInterpolator()).withEndAction {
            // stepped on meanwhile: that view is the photo coming in by now, and this one still shows beneath it
            if (back === old) {
                old.setImageDrawable(null)
                old.alpha = 0f
            }
        }.start()
        if (kenBurns && !LowRam.lite) drift(front)
        if (showCaption && caption.text.isNotBlank()) { caption.alpha = 1f; findViewWithTag<View>("band")?.alpha = 1f; removeCallbacks(hideCaption); postDelayed(hideCaption, 5000) }
        if (auto) postDelayed(advance, seconds * 1000L)
    }

    /** A slow move into the picture, a different way each time. */
    private fun drift(v: ImageView) {
        val dir = if (index % 2 == 0) 1f else -1f
        val d = context.dp(18f).toFloat()
        v.animate().scaleX(1.08f).scaleY(1.08f).translationX(dir * d).translationY(-dir * d / 2)
            .setDuration((seconds + 2) * 1000L).setInterpolator(LinearInterpolator()).start()
    }

    private fun playVideo(a: Immich.Asset) {
        val url = Photos.videoUrl(context, a.id) ?: run { post(advance); return }
        front.animate().cancel()
        front.animate().alpha(0f).setDuration(300).start()
        back.alpha = 0f
        videoView.visibility = View.VISIBLE
        val p = player ?: try {
            val http = DefaultHttpDataSource.Factory().setDefaultRequestProperties(Photos.headers(context)).setConnectTimeoutMs(5000).setReadTimeoutMs(20000)
            ExoPlayer.Builder(context).setMediaSourceFactory(DefaultMediaSourceFactory(http)).build().also { pl ->
                pl.addListener(object : Player.Listener {
                    override fun onPlaybackStateChanged(s: Int) {
                        if (s == Player.STATE_ENDED) { if (auto) next() }
                    }
                    override fun onPlayerError(error: PlaybackException) {
                        android.util.Log.w("OtthonPhotos", "video: ${error.errorCodeName}")
                        if (auto) postDelayed(advance, 1500) else flash(Lang.tr("This video can't be played"))
                    }
                })
                videoView.player = pl
                player = pl
            }
        } catch (e: Throwable) {
            CrashLog.note(e)
            post(advance)
            return
        }
        p.volume = if (silent) 0f else 1f
        p.setMediaItem(MediaItem.fromUri(url))
        p.prepare()
        p.playWhenReady = auto || !silent
    }

    private fun stopVideo() {
        player?.let { it.stop(); it.clearMediaItems() }
        videoView.visibility = View.GONE
    }

    fun togglePlayVideo(): Boolean {
        val p = player ?: return false
        if (videoView.visibility != View.VISIBLE) return false
        if (p.isPlaying) { p.pause(); flash("❚❚") } else { p.play(); flash("▶") }
        return true
    }

    val showingVideo: Boolean get() = videoView.visibility == View.VISIBLE

    /** A short sign in the middle: paused, playing, or why something did not come. */
    fun flash(text: String) {
        state.text = text
        state.animate().cancel()
        state.alpha = 1f
        state.animate().alpha(0f).setStartDelay(1200).setDuration(500).start()
    }

    /** A lasting message in the middle (nothing to show, the server away). */
    fun message(text: String?) {
        state.animate().cancel()
        state.text = text ?: ""
        state.alpha = if (text.isNullOrBlank()) 0f else 1f
    }

    fun pause() {
        removeCallbacks(advance)
        player?.pause()
    }

    fun resume() {
        if (auto && list.getOrNull(index)?.image == true) { removeCallbacks(advance); postDelayed(advance, seconds * 1000L) }
        if (auto && showingVideo) player?.play()
    }

    fun release() {
        released = true
        removeCallbacks(advance)
        removeCallbacks(stuck)
        removeCallbacks(hideCaption)
        try { player?.release() } catch (e: Throwable) { }
        player = null
        front.setImageDrawable(null)
        back.setImageDrawable(null)
    }
}

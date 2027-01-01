package hu.otthon.launcher.scenery

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import hu.otthon.launcher.base.Bg
import hu.otthon.launcher.base.Config
import hu.otthon.launcher.ui.FocusGlide
import hu.otthon.launcher.HomeActivity
import hu.otthon.launcher.base.LowRam
import hu.otthon.launcher.storage.NasWallpapers
import hu.otthon.launcher.core.Phase

/**
 * Full-screen background shared by every launcher screen: the vector landscape or a photo
 * for the current time of day, cross-faded, with a darkening layer on top.
 */
class Backdrop(ctx: Context) : FrameLayout(ctx) {
    private val landscape = LandscapeView(ctx).apply {
        // only the home screen keeps the landscape's layer on a weak TV (see LandscapeView.useLayer)
        useLayer = ctx is HomeActivity || !LowRam.lite
    }
    private val snow = SnowView(ctx)
    private val live = LiveRecoView(ctx).apply { visibility = GONE }
    private val photoA = ImageView(ctx).apply { scaleType = ImageView.ScaleType.CENTER_CROP; alpha = 0f }
    private val photoB = ImageView(ctx).apply { scaleType = ImageView.ScaleType.CENTER_CROP; alpha = 0f }
    private val dimView = View(ctx)
    private var front: ImageView? = null
    private var key: String? = null
    private var gen = 0

    /**
     * Behind the settings and the other panels of a weak TV: only a dark gradient. Every
     * full-screen picture there sits in the graphics memory next to the home screen's, and the
     * Philips (2 GB) ran out of it (EGL_BAD_ALLOC, and Android stops the launcher).
     */
    private val lite = ctx !is HomeActivity && LowRam.lite

    init {
        // no black underneath: the landscape or the photo always covers the whole screen, and
        // every full-screen layer is painted again in every frame of a cursor move
        addView(landscape, LayoutParams(-1, -1))
        addView(live, LayoutParams(-1, -1))
        addView(photoA, LayoutParams(-1, -1))
        addView(photoB, LayoutParams(-1, -1))
        addView(snow, LayoutParams(-1, -1))
        addView(dimView, LayoutParams(-1, -1))
    }

    /** [flat] darkens evenly (for panels); otherwise only the top and bottom are darkened. */
    fun setDim(dim: Float, flat: Boolean = false) {
        val d = dim.coerceIn(0f, 1f)
        if (d != dimmed) { dimmed = d; changing(0L) }
        dimView.background = if (flat) {
            ColorDrawable(Color.argb((d * 255).toInt(), 6, 7, 10))
        } else {
            val bottom = (d * 255).toInt()
            val top = (d * 0.7f * 255).toInt()
            GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.argb(top, 6, 7, 10), Color.argb(0, 6, 7, 10), Color.argb(bottom / 4, 6, 7, 10), Color.argb(bottom, 6, 7, 10))
            )
        }
    }

    private var nasLooking = false

    /** Which picture is shown, for a copy of it that is kept; null: it changes by itself, or is still changing. */
    val shown: String? get() = key?.takeIf { settled && live.visibility != VISIBLE }?.let { "$it/$dimmed" }

    /** Told when a new picture stands still. */
    var onSettled: (() -> Unit)? = null
    private var settled = false
    private var dimmed = 0f
    private var stillAt = 0L
    /** A new picture was asked for ([key]) and is not here yet: what is on the screen is still the old one, or nothing. */
    private var awaited = false
    private val settle = Runnable { if (!awaited) { settled = true; onSettled?.invoke() } }

    private fun changing(ms: Long) {
        settled = false
        if (onSettled == null) { settled = ms == 0L && !awaited; return }
        // a short change during a long one does not end it early
        val now = android.os.SystemClock.uptimeMillis()
        stillAt = maxOf(stillAt, now + ms + 100L)
        removeCallbacks(settle)
        postDelayed(settle, stillAt - now)
    }

    /**
     * The "Live recommendations" background, on the home screen while it is the one chosen: the
     * home screen tells it which app has the focus. Null otherwise.
     */
    fun live(): LiveRecoView? = live.takeIf { visibility == VISIBLE && it.visibility == VISIBLE && context is HomeActivity }

    /** The home screen, while another screen is in front on a weak TV: its photos let go. */
    fun release() {
        live.clear()
        gen++
        key = null
        awaited = false
        settled = false
        removeCallbacks(settle)
        photoA.setImageDrawable(null)
        photoB.setImageDrawable(null)
        photoA.alpha = 0f
        photoB.alpha = 0f
        front = null
    }

    fun show(chosen: String, phase: Phase, animate: Boolean) {
        if (lite) {
            landscape.visibility = GONE
            photoA.visibility = GONE
            photoB.visibility = GONE
            snow.visibility = GONE
            if (background == null) background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR, intArrayOf(0xFF1B2633.toInt(), 0xFF0B0F14.toInt())
            )
            return
        }
        if (chosen == Backgrounds.LIVE) {
            showLive()
            return
        }
        if (live.visibility != GONE) {
            live.clear()
            live.visibility = GONE
        }
        // Christmas mode brings its own landscapes, a different one every hour
        // the NAS set: when its folder is due for another look, look first, then show
        if (chosen == NasWallpapers.KEY && !nasLooking && NasWallpapers.stale(context)) {
            nasLooking = true
            val app = context.applicationContext
            Bg.slow({ NasWallpapers.refreshIfStale(app, Config.load(app)) }) {
                nasLooking = false
                key = null
                show(chosen, phase, animate)
            }
            if (key != null) return
        }
        // ... unless the NAS set has Christmas pictures of its own: then those
        val ownXmas = chosen == NasWallpapers.KEY && NasWallpapers.hasXmas(context)
        val xmas = if (FocusGlide.festive && !ownXmas) Winter.current(context) else null
        val bg = if (xmas != null) "xmas:$xmas" else chosen
        val turn = if (Backgrounds.isPhoto(bg)) Backgrounds.variant(context, bg, phase) ?: "" else ""
        val k = bg + "/" + phase.key + "/" + turn
        if (k == key) return
        val anim = animate && key != null
        val wasXmas = key?.startsWith("xmas:") == true
        key = k
        // a copy made now would be kept as one of the new picture
        awaited = true
        settled = false
        val g = ++gen
        if (xmas != null) {
            val app = context.applicationContext
            Bg.run({ Winter.scene(app, xmas) }) { scene ->
                if (g != gen) return@run
                if (scene == null) {
                    showLandscape("alpine", phase, anim)
                    return@run
                }
                landscape.setWinter(scene)
                showLandscape("xmas", phase, false)
                // fade in when Christmas mode is switched on; the hourly change is just a swap
                if (anim && !wasXmas) {
                    landscape.alpha = 0f
                    landscape.animate().alpha(1f).setDuration(1500).start()
                }
                snow.active = true
            }
            return
        }
        snow.active = false
        landscape.setWinter(null)
        if (Backgrounds.isPhoto(bg)) {
            val app = context.applicationContext
            Bg.run({ Backgrounds.photo(app, bg, phase, maxOf(1920, app.resources.displayMetrics.widthPixels), maxOf(1080, app.resources.displayMetrics.heightPixels)) }) { bmp ->
                if (g == gen) {
                    if (bmp != null) showPhoto(bmp, anim) else showLandscape("alpine", phase, anim)
                }
            }
        } else {
            showLandscape(bg, phase, anim)
        }
    }

    /**
     * Google TV's background in place of the landscape or the photos. Christmas mode keeps its
     * cursor and critters but not its landscapes here: this background was chosen on purpose.
     */
    private fun showLive() {
        if (key == Backgrounds.LIVE) return
        key = Backgrounds.LIVE
        awaited = false
        gen++
        snow.active = false
        landscape.setWinter(null)
        landscape.visibility = View.GONE
        for (ph in listOf(photoA, photoB)) {
            ph.animate().cancel()
            ph.alpha = 0f
            ph.setImageDrawable(null)
            ph.visibility = View.GONE
        }
        front = null
        live.visibility = View.VISIBLE
        live.onStill = { changing(0L) }
        changing(0L)
        live.bringToFront()
        dimView.bringToFront()
    }

    private fun showLandscape(style: String, p: Phase, animate: Boolean) {
        awaited = false
        landscape.style = if (style == "hills") "domb" else "alpesi"
        landscape.setPhase(p, animate)
        landscape.visibility = View.VISIBLE
        val ms = if (animate) 2500L else 0L
        // the landscape's own light changes more slowly than the photo over it
        changing(if (animate) LandscapeView.TURN_MS else if (style == "xmas") 1500L else 0L)
        for (ph in listOf(photoA, photoB)) {
            if (ph.visibility != View.VISIBLE) continue
            ph.animate().alpha(0f).setDuration(ms).withEndAction {
                // out of sight, out of the frame: a hidden photo is not painted at all
                if (front == null) {
                    ph.visibility = View.GONE
                    ph.setImageDrawable(null)
                }
            }.start()
        }
        front = null
    }

    private fun showPhoto(bmp: Bitmap, animate: Boolean) {
        awaited = false
        val next = if (front === photoA) photoB else photoA
        val prev = front
        next.animate().cancel()
        next.setImageBitmap(bmp)
        next.bringToFront()
        dimView.bringToFront()
        next.alpha = 0f
        next.visibility = View.VISIBLE
        next.animate().alpha(1f).setDuration(if (animate) 2500L else 0L).withEndAction {
            if (front === next) {
                // the photo covers everything: what is under it need not be painted any more
                if (prev != null) {
                    prev.alpha = 0f
                    prev.setImageDrawable(null)
                    prev.visibility = View.GONE
                }
                if (landscape.winterScene == null) landscape.visibility = View.INVISIBLE
            }
        }.start()
        front = next
        changing(if (animate) 2500L else 0L)
    }
}

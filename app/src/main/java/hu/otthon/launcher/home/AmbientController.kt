package hu.otthon.launcher.home

import android.view.View
import hu.otthon.launcher.core.Ambient
import hu.otthon.launcher.apps.AppColors
import hu.otthon.launcher.apps.AppEntry
import hu.otthon.launcher.apps.AppTile
import hu.otthon.launcher.base.Bg
import hu.otthon.launcher.HomeActivity
import hu.otthon.launcher.kids.KidTile
import hu.otthon.launcher.base.LowRam
import hu.otthon.launcher.base.Motion
import hu.otthon.launcher.media.Reco

/**
 * The "Live recommendations" background's part of the home screen: it follows the focus. On a
 * favourite app the background glows in the app's colour, and if the app has recommendations,
 * their pictures take turns at the top right ([Ambient.CYCLE_MS]). On the recommendation rows
 * the last colour stays, without a picture (the rows have pictures enough). Anywhere else the
 * colour stays a while, then fades back to the dark. In the kids profile: the colours only.
 * Does nothing while another background is chosen.
 */
class AmbientController(h: HomeActivity) : HomePart(h) {
    private var gen = 0
    private var app: AppEntry? = null
    /** The app the focus went to last (it may still be settling), so the same app is not started twice. */
    private var target: String? = null
    private var shown = -1
    private var color = 0
    private var installed = false
    private var pending: Runnable? = null

    /** Starts following the focus on the home screen. */
    fun install(root: View) {
        if (installed) return
        installed = true
        root.viewTreeObserver.addOnGlobalFocusChangeListener { _, now -> guard { onFocus(now) } }
    }

    fun resume() = guard { resumeUnguarded() }

    /** Back in front: the background follows where the focus is now. */
    private fun resumeUnguarded() {
        onFocus(h.window?.decorView?.findFocus())
    }

    fun rowsChanged() = guard { rowsChangedUnguarded() }

    /** New recommendations: an app on the screen without pictures until now gets them. */
    private fun rowsChangedUnguarded() {
        val a = app ?: return
        if (shown < 0 && pending == null && h.backdrop.live() != null && pictures(a).isNotEmpty()) next(gen)
    }

    fun pause() = guard { pauseUnguarded() }

    /** Another screen in front: nothing takes turns behind it. */
    private fun pauseUnguarded() {
        stop()
        // on the way back the app's pictures start again from the first
        target = null
        app = null
        shown = -1
    }

    private fun stop() {
        gen++
        // a picture of the app left, still being made, does not come up after all
        h.backdrop.live()?.cancelPending()
        pending?.let { Bg.main.removeCallbacks(it) }
        pending = null
    }

    private fun later(ms: Long, run: () -> Unit) {
        pending?.let { Bg.main.removeCallbacks(it) }
        val r = Runnable { pending = null; run() }
        pending = r
        Bg.main.postDelayed(r, ms)
    }

    private fun onFocus(v: View?) {
        val live = h.backdrop.live() ?: return
        val a = appOf(v)
        when {
            a != null -> {
                // the same app again (back from its menu, say): what it shows goes on
                if (a.pkg == target) return
                target = a.pkg
                stop()
                val g = gen
                later(Ambient.SETTLE_MS) { if (g == gen) showApp(a) }
            }
            v != null && (h.isInside(v, h.recoBox) || h.isInside(v, h.kidsHome)) -> {
                // the recommendation rows: the last colour stays, the picture goes
                target = null
                stop()
                app = null
                shown = -1
                live.picture(null)
                if (color != 0) live.glow(color, 1f)
            }
            else -> {
                target = null
                stop()
                app = null
                shown = -1
                live.picture(null)
                if (color != 0) live.glow(color, 0f, Ambient.BACK_MS, Ambient.HOLD_MS)
            }
        }
    }

    /** The app of a favourite tile (or of the kids' tile) the focus is on or in. */
    private fun appOf(v: View?): AppEntry? {
        var p: View? = v
        var depth = 0
        while (p != null && depth < 4) {
            when (p) {
                is AppTile -> return p.app
                is LiveTile -> return p.app
                is MetroTile -> return p.app
                is KidTile -> return p.app
            }
            p = p.parent as? View
            depth++
        }
        return null
    }

    private fun showApp(a: AppEntry) {
        val live = h.backdrop.live() ?: return
        app = a
        shown = -1
        color = AppColors.of(a)
        live.glow(color, 1f)
        if (pictures(a).isEmpty()) live.picture(null) else next(gen)
    }

    /** The app's recommendations with a picture; none in the kids profile or with the animations off. */
    private fun pictures(a: AppEntry): List<Reco.Program> {
        if (h.kidsCtl.kidsOn || Motion.level == Motion.OFF) return emptyList()
        val rows = h.recos.lastRows ?: return emptyList()
        return rows.flatMap { r -> r.programs.filter { it.pkg == a.pkg || (r.pkg == a.pkg && it.pkg.isBlank()) } }
            .filter { !it.image.isNullOrBlank() }
            .distinctBy { it.image }
            .take(Ambient.MAX_PICTURES)
    }

    /** About as wide as the picture is drawn; smaller below the high memory tier. */
    private fun width(aspect: Float): Int {
        val m = h.resources.displayMetrics
        val w = if (aspect in 0.01f..0.999f) (m.heightPixels * aspect).toInt() else (m.widthPixels * 0.72f).toInt()
        return when {
            LowRam.lite -> w * 3 / 5
            LowRam.on -> w * 3 / 4
            else -> w
        }
    }

    /** The next picture in turn; the one after it is fetched meanwhile, to be ready. */
    private fun next(g: Int) {
        val a = app ?: return
        val list = pictures(a)
        if (g != gen || list.isEmpty()) return
        shown = Ambient.next(shown, list.size)
        val p = list[shown]
        val uri = p.image ?: return
        // the turn comes even when a picture cannot be had (counted again from when it is on screen)
        if (list.size > 1) later(Ambient.CYCLE_MS) { next(g) }
        // not kept in the rows' memory: these are big, and would push the cards' pictures out
        Reco.loadPicture(h, uri, width(p.aspect), p.pkg, keep = false) { b ->
            if (g != gen) return@loadPicture
            h.backdrop.live()?.picture(b) { c ->
                if (g != gen) return@picture
                // each picture is on screen its full time, however long it took to fetch
                if (list.size > 1) later(Ambient.CYCLE_MS) { next(g) }
                // the glow takes the picture's own colour, as Google TV's does
                if (c != null) {
                    color = c
                    h.backdrop.live()?.glow(c, 1f)
                }
            }
            if (list.size > 1) {
                val n = list[Ambient.next(shown, list.size)]
                n.image?.let { Reco.loadPicture(h, it, width(n.aspect), n.pkg, keep = false) { } }
            }
        }
    }
}

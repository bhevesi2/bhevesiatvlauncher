package hu.otthon.launcher.home

import android.content.Context
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import hu.otthon.launcher.apps.AppColors
import hu.otthon.launcher.apps.Apps
import hu.otthon.launcher.base.Bg
import hu.otthon.launcher.ui.C
import hu.otthon.launcher.ui.ColScroller
import hu.otthon.launcher.base.Config
import hu.otthon.launcher.base.ConfigStore
import hu.otthon.launcher.apps.FavStore
import hu.otthon.launcher.ui.FocusGlide
import hu.otthon.launcher.base.Follow
import hu.otthon.launcher.base.Guard
import hu.otthon.launcher.HomeActivity
import hu.otthon.launcher.media.MediaLib
import hu.otthon.launcher.base.Motion
import hu.otthon.launcher.ui.Popup
import hu.otthon.launcher.R
import hu.otthon.launcher.media.Reco
import hu.otthon.launcher.media.RecoCard
import hu.otthon.launcher.media.RecoPanel
import hu.otthon.launcher.core.Schema
import hu.otthon.launcher.tv.TvState
import hu.otthon.launcher.ui.dp
import hu.otthon.launcher.ui.label
import hu.otthon.launcher.ui.rounded

/** The recommendations below the home screen: loading the rows (the kids' own in the kids profile), sliding them up and down, moving a row, the Live design's tiles. */
class RecoController(h: HomeActivity) : HomePart(h) {
    internal var expanded = false

    /** Where the sliding page ends up: 0 on the home screen, negative while the rows are up. */
    internal var pageTarget = 0f

    /** Where the slide to the recommendations is, 0 (home screen) to the full shift; one spring drives it all. */
    internal var slideShift = 1f

    internal val slide = Follow(11f) { y -> applySlide(y) }

    internal var recoLoading = false

    fun buildReco() {
        if (!Guard.run(part) { buildRecoUnguarded() }) standIns()
    }

    /**
     * The rows could not be built: empty stand-ins in their place, out of sight, so the rest of
     * the home screen finds what it expects and works on without recommendations.
     */
    private fun standIns() {
        with(h) {
            recoBox = LinearLayout(this).apply { visibility = View.GONE }
            recoScroll = ColScroller(this)
            reco = RecoPanel(this)
            moreHint = LinearLayout(this).apply { visibility = View.GONE }
        }
    }

    /**
     * The recommendations live just below the bottom row, outside the screen. Down on the bottom
     * row slides the page up so the bottom row sits at the top and the rows fill the rest.
     */
    private fun buildRecoUnguarded() {
        with(h) {
            recoBox = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                clipChildren = false
                descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
                // hidden until the page slides up, so nothing of it peeks in at the bottom edge
                alpha = 0f
            }
            recoScroll = ColScroller(this).apply {
                clipToPadding = false
                clipChildren = false
                // room above the first and below the last row for the enlarged card and its glow
                setPadding(0, dp(12f), 0, dp(44f))
            }
            reco = RecoPanel(this)
            recoScroll.addView(reco, FrameLayout.LayoutParams(-1, -2))
            // the focused row always comes to the top of the list, so each step moves by one row
            recoScroll.anchor = { v -> reco.scrollFor(v) }
            recoBox.addView(recoScroll, LinearLayout.LayoutParams(-1, 0, 1f))
            page.addView(recoBox, FrameLayout.LayoutParams(-1, 0))
            FocusGlide.install(recoBox)

            // a small mark at the bottom edge: there is more below
            moreHint = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(10f), dp(3f), dp(12f), dp(4f))
                // a dark pill, so it reads on a bright photo too
                background = rounded(0x99000000.toInt(), dp(12f).toFloat())
                alpha = 0f
                visibility = View.GONE
            }
            moreHint.addView(ImageView(this).apply {
                setImageResource(R.drawable.ic_chevron)
                setColorFilter(C.TEXT)
            }, LinearLayout.LayoutParams(dp(15f), dp(15f)))
            moreHint.addView(label("Recommendations", 11f, C.TEXT, bold = true).apply { setPadding(dp(5f), 0, 0, 0) })
            page.addView(moreHint, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = dp(4f) })

            reco.onAllow = {
                if (android.os.Build.VERSION.SDK_INT >= 23) requestPermissions(arrayOf(Reco.PERMISSION), 11)
            }
            reco.onHold = { card -> moveRowMenu(card) }
            // keep the rows right under the bottom row, as tall as the screen minus the bottom row
            page.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> placeReco() }
            window.decorView.viewTreeObserver.addOnGlobalFocusChangeListener { _, now ->
                if (now == null) return@addOnGlobalFocusChangeListener
                // an open folder closes when the focus leaves its row (Down to the favourites, Up)
                if (h.favs.folderOpen != null && !isInside(now, folderBox)) h.favs.closeFolder(false)
                if (expanded && isInside(now, content)) collapse(false)
                if (!expanded && isInside(now, h.lowest)) lastBottomFocus = now
                if (!expanded) showMoreHint()
                critters?.onFocus(now)
            }
    }
    }

    /** Hold OK on a recommendation: move its row. The new order is kept in the settings. */
    fun moveRowMenu(card: RecoCard) {
        with(h) {
            val keys = reco.rows.map { it.key }
            val i = keys.indexOf(card.row.key)
            if (i < 0) return
            val options = ArrayList<Pair<String, Int>>()
            if (i > 0) {
                options.add("Move row up" to i - 1)
                if (i > 1) options.add("Move row to the top" to 0)
            }
            if (i < keys.size - 1) {
                options.add("Move row down" to i + 1)
                if (i < keys.size - 2) options.add("Move row to the bottom" to keys.size - 1)
            }
            if (options.isEmpty()) return
            Popup.menu(this, card.row.title, options.map { it.first }) { which ->
                val to = options[which].second
                val order = keys.toMutableList()
                order.removeAt(i)
                order.add(to, card.row.key)
                ConfigStore.edit(this) { r -> Schema.recoOrder.put(r, order.toList()) }
                cfg = Config.load(this)
                loadReco()
            }
    }
    }

    /** The top of what stays on the screen over the rows: the bottom row; nothing of the Metro wall. */
    private fun stays(): Int = with(h) { if (metro.on) (metro.box?.bottom ?: 0) + dp(22f) else bottom.top }

    fun placeReco() {
        with(h) {
            val last = metro.box?.takeIf { metro.on } ?: bottom
            if (last.height == 0) return
            val top = last.bottom + content.top + dp(24f)
            val height = page.height - (last.bottom - stays() + dp(46f))
            val lp = recoBox.layoutParams as FrameLayout.LayoutParams
            if (lp.topMargin != top || lp.height != height) {
                lp.topMargin = top
                lp.height = height
                recoBox.layoutParams = lp
            }
    }
    }

    /** Shows the mark when there is something below; brighter while the cursor is on the bottom row. */
    fun showMoreHint() {
        with(h) {
            val there = cfg.recommendations && cfg.recoMarker && reco.firstFocusable != null && !expanded && !h.kidsCtl.kidsOn
            val onBottom = currentFocus?.let { isInside(it, h.lowest) } == true
            val target = if (!there) 0f else if (onBottom) 1f else 0.75f
            if (there) moreHint.visibility = View.VISIBLE
            moreHint.animate().alpha(target).setDuration(220).withEndAction { if (!there) moreHint.visibility = View.GONE }.start()
    }
    }

    fun expand() = guard { expandUnguarded() }

    private fun expandUnguarded() {
        with(h) {
            if (expanded || reco.firstFocusable == null) return
            expanded = true
            moreHint.animate().alpha(0f).setDuration(120).start()
            recoBox.descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
            val shift = -(stays() + content.top - dp(22f)).toFloat()
            pageTarget = shift
            slideShift = shift
            critters?.paused = true
            recoScroll.reset()
            reco.firstFocusable?.let { f ->
                f.requestFocus()
                reco.emphasize(f)
            }
            startSlide()
            slide.onRest = {
                endSlide()
                // fresh rows only once the page has settled, never in the middle of the motion
                if (expanded) loadReco()
            }
            slide.to(shift)
    }
    }

    fun collapse(moveFocus: Boolean) = guard { collapseUnguarded(moveFocus) }

    private fun collapseUnguarded(moveFocus: Boolean) {
        with(h) {
            if (!expanded) return
            expanded = false
            pageTarget = 0f
            critters?.paused = false
            if (moveFocus) (lastBottomFocus?.takeIf { it.isAttachedToWindow && isInside(it, h.lowest) } ?: if (metro.on) metro.first() else bottom.getChildAt(0))?.requestFocus()
            recoBox.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
            startSlide()
            slide.onRest = {
                endSlide()
                if (!expanded) {
                    recoScroll.reset()
                    reco.emphasize(null)
                }
            }
            slide.to(0f)
            showMoreHint()
    }
    }

    /**
     * One frame of the slide: the page moves up, the rows rise and fade in a little behind it,
     * the screen darkens, and the photo behind drifts and zooms slightly, for depth.
     */
    fun applySlide(y: Float) {
        with(h) {
            page.translationY = y
            val k = if (slideShift == 0f) 0f else (y / slideShift).coerceIn(0f, 1f)
            recoDim.alpha = k
            recoBox.alpha = k * k
            reco.translationY = (1f - k) * dp(40f)
            if (Motion.level == Motion.FULL) {
                backdrop.pivotY = 0f
                backdrop.pivotX = backdrop.width / 2f
                backdrop.scaleX = 1f + 0.06f * k
                backdrop.scaleY = 1f + 0.06f * k
                backdrop.translationY = slideShift * 0.05f * k
            }
    }
    }

    /**
     * The photo is drawn once into a ready-made layer while it drifts, so moving and zooming it
     * costs next to nothing. (The page itself changes during the slide, the cursor moves on it,
     * so a layer would have to be redrawn every frame and would only cost.)
     */
    fun startSlide() {
        with(h) {
            if (slide.running) return
            backdrop.setLayerType(View.LAYER_TYPE_HARDWARE, null)
    }
    }

    fun endSlide() {
        with(h) {
            backdrop.setLayerType(View.LAYER_TYPE_NONE, null)
            pane.settle()
    }
    }

    internal val liveTiles = ArrayList<LiveTile>()

    internal var lastRows: List<Reco.Row>? = null

    fun feedLive(rows: List<Reco.Row>) = guard { feedLiveUnguarded(rows) }

    /** Gives each live tile the pictures its app recommends now. */
    private fun feedLiveUnguarded(rows: List<Reco.Row>) {
        with(h) {
            lastRows = rows
            metro.recommended(rows)
            ambient.rowsChanged()
            for (t in liveTiles) {
                t.setPrograms(rows.flatMap { r -> r.programs.filter { it.pkg == t.app.pkg || (r.pkg == t.app.pkg && it.pkg.isBlank()) } })
            }
    }
    }

    /**
     * An app published new recommendations: in front, the rows are read again; behind a menu or
     * the screensaver, they are read and their pictures fetched ahead (never while watching).
     */
    internal val onRecoChanged: () -> Unit = { guard {
        if (h.resumed) {
            // not while someone is looking through the rows (they would be built again under them):
            // the next time the rows are opened they are read again anyway
            if (!expanded) loadReco()
        } else if (h.cfg.recommendations && !h.kidsCtl.kidsOn && Reco.allowed(h) && TvState.state(h) != "watching") {
            val app = h.applicationContext
            val order = FavStore.apps(h, h.cfg)
            val hidden = h.cfg.recoHidden
            val watchNext = h.cfg.recoWatchNext
            val custom = h.cfg.recoOrder
            Bg.run({ Reco.prefetch(app, Reco.load(app, order, hidden, watchNext, custom)) }) { }
        }
    } }

    fun loadReco() = guard { loadRecoUnguarded() }

    /** Reads the apps' rows in the background; the first rows are the favorites' apps. */
    private fun loadRecoUnguarded() {
        with(h) {
            if (h.kidsCtl.kidsOn) {
                loadKidsReco()
                return
            }
            if (!cfg.recommendations) {
                recoBox.visibility = View.GONE
                showMoreHint()
                // the live tiles still want their pictures, without the rows below
                if ((liveTiles.isNotEmpty() || metro.on) && Reco.allowed(this) && !recoLoading) {
                    recoLoading = true
                    val app = applicationContext
                    val order = FavStore.apps(this, cfg)
                    Bg.run({ Reco.load(app, order, cfg.recoHidden, true, emptyList()) }) { rows ->
                        recoLoading = false
                        if (!rows.isNullOrEmpty()) feedLive(rows)
                    }
                }
                return
            }
            recoBox.visibility = View.VISIBLE
            if (!Reco.allowed(this)) {
                reco.showAsk()
                showMoreHint()
                return
            }
            if (recoLoading) return
            recoLoading = true
            val app = applicationContext
            val order = FavStore.apps(this, cfg)
            val hidden = cfg.recoHidden
            val watchNext = cfg.recoWatchNext
            val custom = cfg.recoOrder
            val library = cfg.recoLibrary && packageName !in hidden
            Bg.run({ withLibrary(app, Reco.load(app, order, hidden, watchNext, custom), library, custom) }) { rows ->
                recoLoading = false
                // the kids profile came up meanwhile: these rows are not for its screen, it loads its own
                if (h.kidsCtl.kidsOn) {
                    loadKidsReco()
                    return@run
                }
                if (!rows.isNullOrEmpty()) feedLive(rows)
                if (rows.isNullOrEmpty()) reco.showEmpty()
                else reco.show(rows, ::glowOf)
                showMoreHint()
                if (expanded && currentFocus?.let { isInside(it, recoBox) } != true) reco.firstFocusable?.requestFocus()
            }
    }
    }

    /**
     * The recommendations with the "New in the library" row: after "Continue watching", or where
     * it was moved to on the home screen. Background thread.
     */
    fun withLibrary(ctx: Context, rows: List<Reco.Row>, on: Boolean, custom: List<String>): List<Reco.Row> {
        with(h) {
            val out = rows.toMutableList()
            var at = if (out.firstOrNull()?.key == "watchnext") 1 else 0
            if (on) (try { MediaLib.newRow(ctx) } catch (e: Exception) { null })?.let { out.add(at, it); at++ }
            // the photos taken on this day in earlier years (it has its own switch, in Media › Photos)
            (try { hu.otthon.launcher.photos.PhotoReco.row(ctx) } catch (e: Exception) { null })?.let { out.add(at, it) }
            if (out.size == rows.size) return rows
            if (custom.isEmpty()) return out
            return out.withIndex().sortedWith(compareBy({ custom.indexOf(it.value.key).let { i -> if (i < 0) Int.MAX_VALUE else i } }, { it.index })).map { it.value }
    }
    }

    /** What the allowed apps recommend, at most two rows. */
    fun loadKidsReco() {
        with(h) {
            if (!cfg.recommendations || !Reco.allowed(this) || recoLoading) {
                if (!cfg.recommendations) kidsHome.reco.visibility = View.GONE
                return
            }
            recoLoading = true
            val app = applicationContext
            val allowed = cfg.kids.apps.toSet()
            val hidden = cfg.recoHidden
            Bg.run({
                Reco.load(app, cfg.kids.apps, hidden, true, emptyList()).mapNotNull { row ->
                    when {
                        row.pkg.isEmpty() -> row.copy(programs = row.programs.filter { it.pkg in allowed }).takeIf { it.programs.isNotEmpty() }
                        row.pkg in allowed -> row
                        else -> null
                    }
                }.take(2)
            }) { rows ->
                recoLoading = false
                if (!h.kidsCtl.kidsOn) return@run
                kidsHome.reco.visibility = if (rows.isNullOrEmpty()) View.GONE else View.VISIBLE
                if (!rows.isNullOrEmpty()) kidsHome.reco.show(rows, ::glowOf)
            }
    }
    }

    /** The colour of the app a card belongs to; null when the app is not here. */
    private fun glowOf(pkg: String): Int? = AppColors.known(pkg) ?: Apps.one(h, pkg)?.let { AppColors.of(it) }
}

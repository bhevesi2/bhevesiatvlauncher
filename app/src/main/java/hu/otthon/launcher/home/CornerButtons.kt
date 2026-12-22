package hu.otthon.launcher.home

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.content.Intent
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import hu.otthon.launcher.base.Motion
import hu.otthon.launcher.ha.Actions
import hu.otthon.launcher.base.Bg
import hu.otthon.launcher.ui.C
import hu.otthon.launcher.base.ConfigStore
import hu.otthon.launcher.ui.Glow
import hu.otthon.launcher.base.HaItem
import hu.otthon.launcher.HomeActivity
import hu.otthon.launcher.core.HomeSlots
import hu.otthon.launcher.core.Lang
import hu.otthon.launcher.ui.Look
import hu.otthon.launcher.ui.Popup
import hu.otthon.launcher.R
import hu.otthon.launcher.core.Schema
import hu.otthon.launcher.SettingsActivity
import hu.otthon.launcher.ui.dp
import hu.otthon.launcher.ui.label

/** The launcher's buttons in the corners and the quick actions: building them, their hints, moving one, their menus and settings. */
class CornerButtons(h: HomeActivity) : HomePart(h) {
    internal var hintFor: View? = null

    fun iconButton(icon: Int, name: String, above: Boolean, onClick: () -> Unit): ImageView =
        guarded({ ImageView(h).apply { visibility = View.GONE } }) { iconButtonUnguarded(icon, name, above, onClick) }

    /** Round icon-only button; no name label (the icons speak for themselves). */
    private fun iconButtonUnguarded(icon: Int, name: String, above: Boolean, onClick: () -> Unit): ImageView {
        with(h) {
            val v = ImageView(this)
            v.setImageResource(icon)
            v.setPadding(dp(10f), dp(10f), dp(10f), dp(10f))
            v.isFocusable = true
            v.isClickable = true
            v.contentDescription = name
            val normal = Look.surface(this, dp(Look.R_TILE).toFloat())
            v.background = normal
            v.setColorFilter(C.TEXT)
            Glow.on(v, dp(Look.R_TILE).toFloat())
            v.setOnFocusChangeListener { _, f ->
                v.background = if (f) Glow.lit(v, dp(Look.R_TILE).toFloat()) else normal
                v.setColorFilter(if (f && !Glow.glows(v)) C.DARK else C.TEXT)
                Glow.move(v, f)
            }
            v.setOnClickListener { onClick() }
            return v
    }
    }

    /** A corner button that opens like Google TV's: its icon, and its name beside it while open. */
    class ExpandPill(ctx: Context) : LinearLayout(ctx) {
        lateinit var icon: ImageView
        lateinit var name: TextView
        var anim: ValueAnimator? = null
    }

    fun expandButton(icon: Int, name: String, onClick: () -> Unit): View =
        guarded({ View(h).apply { visibility = View.GONE } }) { expandButtonUnguarded(icon, name, onClick) }

    /**
     * Round while the cursor is elsewhere; under the cursor it opens into an oval with its name
     * beside the icon, and closes again when the cursor moves on.
     */
    private fun expandButtonUnguarded(icon: Int, name: String, onClick: () -> Unit): View {
        with(h) {
            val r = dp(20f).toFloat()
            val pill = ExpandPill(this)
            pill.orientation = LinearLayout.HORIZONTAL
            pill.gravity = Gravity.CENTER_VERTICAL
            pill.minimumHeight = dp(40f)
            pill.minimumWidth = dp(40f)
            pill.setPadding(dp(10f), 0, dp(10f), 0)
            pill.isFocusable = true
            pill.isClickable = true
            pill.contentDescription = Lang.tr(name)
            pill.icon = ImageView(this).apply { setImageResource(icon); setColorFilter(C.TEXT) }
            pill.addView(pill.icon, LinearLayout.LayoutParams(dp(20f), dp(20f)))
            // one line that is cut, not wrapped, while the oval is still opening
            pill.name = label(name, 13f, C.TEXT).apply { isSingleLine = true; ellipsize = null; visibility = View.GONE }
            // the room after the name is its margin, not the oval's padding: the padding stays the
            // same while the oval opens, so the icon always has its full width (no half icon flashing)
            pill.addView(pill.name, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(8f); rightMargin = dp(6f) })
            val normal = Look.surface(this, r)
            pill.background = normal
            Glow.on(pill, r)
            pill.setOnFocusChangeListener { _, f ->
                pill.background = if (f) Glow.lit(pill, r) else normal
                val dark = f && !Glow.glows(pill)
                pill.icon.setColorFilter(if (dark) C.DARK else C.TEXT)
                pill.name.setTextColor(if (dark) C.DARK else C.TEXT)
                // only the button under the cursor opens; it grows by itself, so its neighbours
                // are not pushed aside as well (that moved them twice and threw the cursor off)
                Look.grow(pill, f, Look.GROW)
                openPill(pill, f)
            }
            pill.setOnClickListener { onClick() }
            return pill
    }
    }

    /**
     * Opens or closes an expanding button. With full animations its width runs smoothly from the
     * circle to the oval (or back), and the row lays itself out on every step, so the neighbours
     * slide aside and back with it; otherwise it changes at once.
     */
    private fun openPill(p: ExpandPill, open: Boolean) = guard {
        p.anim?.cancel()
        p.anim = null
        val lp = p.layoutParams ?: return@guard
        val round = h.dp(40f)
        val from = if (p.width > 0) p.width else round
        if (open) p.name.visibility = View.VISIBLE
        if (Motion.level != Motion.FULL || !p.isLaidOut) {
            if (!open) p.name.visibility = View.GONE
            lp.width = LinearLayout.LayoutParams.WRAP_CONTENT
            p.layoutParams = lp
            return@guard
        }
        val to = if (open) {
            p.measure(View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
                View.MeasureSpec.makeMeasureSpec(round, View.MeasureSpec.EXACTLY))
            p.measuredWidth
        } else round
        lp.width = from
        p.layoutParams = lp
        p.anim = ValueAnimator.ofInt(from, to).apply {
            duration = 220
            interpolator = Motion.EASE
            addUpdateListener { a ->
                lp.width = a.animatedValue as Int
                p.layoutParams = lp
            }
            addListener(object : AnimatorListenerAdapter() {
                private var cancelled = false
                override fun onAnimationCancel(animation: Animator) { cancelled = true }
                override fun onAnimationEnd(animation: Animator) {
                    if (cancelled) return
                    if (!open) p.name.visibility = View.GONE
                    // back to its own width, so a changed name still fits
                    lp.width = LinearLayout.LayoutParams.WRAP_CONTENT
                    p.layoutParams = lp
                    p.anim = null
                }
            })
            start()
        }
    }

    fun addIcon(row: LinearLayout, v: View) = guard { addIconUnguarded(row, v) }

    private fun addIconUnguarded(row: LinearLayout, v: View) {
        with(h) {
            val lp = if (v is ImageView) LinearLayout.LayoutParams(dp(40f), dp(40f)) else LinearLayout.LayoutParams(-2, -2)
            if (row.childCount > 0) lp.leftMargin = dp(8f)
            row.addView(v, lp)
    }
    }

    fun showHint(v: View, text: String, above: Boolean) {
        with(h) {
            hintFor = v
            hint.animate().cancel()
            hint.text = text
            hint.alpha = 0f
            hint.visibility = View.VISIBLE
            hint.post {
                if (hintFor !== v) return@post
                hint.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
                val w = hint.measuredWidth
                val h = hint.measuredHeight
                val loc = IntArray(2)
                v.getLocationInWindow(loc)
                // the page may still be sliding back: place the label where the button will rest
                if (isInside(v, page)) loc[1] += (recos.pageTarget - page.translationY).toInt()
                val maxX = maxOf(dp(8f), rootView.width - w - dp(8f))
                val x = (loc[0] + v.width / 2 - w / 2).coerceIn(dp(8f), maxX)
                val y = if (above) loc[1] - h - dp(5f) else loc[1] + v.height + dp(5f)
                hint.translationX = x.toFloat()
                hint.translationY = y.toFloat()
                hint.animate().alpha(1f).setDuration(120).start()
            }
    }
    }

    fun hideHint(v: View) {
        with(h) {
            if (hintFor === v) {
                hintFor = null
                hint.animate().cancel()
                hint.visibility = View.INVISIBLE
            }
    }
    }

    /** A corner button ("slot:id") or quick action ("scene:i") being carried with ◀ ▶. */
    internal var homeMoving: String? = null

    fun carryHint(v: View) {
        with(h) {
            homeMoving ?: return
            showHint(v, "◀ ▶  ·  OK", isInside(v, bottom))
    }
    }

    fun homeShift(m: String, by: Int) {
        with(h) {
            if (m.startsWith("slot:")) {
                val id = m.removePrefix("slot:")
                val l = HomeSlots.shift(cfg.slots, id, by)
                if (l.bottom == cfg.slots.bottom && l.top == cfg.slots.top) return
                ConfigStore.edit(this) { l.write(it) }
                h.focusMem.focusTag = m
                reload()
                h.focusMem.focusTag = null
                rootView.findViewWithTag<View>(m)?.let { it.requestFocus(); it.post { carryHint(it) } }
            } else {
                val i = m.removePrefix("scene:").toIntOrNull() ?: return
                val j = i + by
                if (j < 0 || j >= minOf(6, cfg.scenes.size)) return
                ConfigStore.edit(this) { r -> ConfigStore.swap(ConfigStore.array(r, Schema.SCENES), i, j) }
                homeMoving = "scene:$j"
                h.focusMem.focusTag = "scene:$j"
                reload()
                h.focusMem.focusTag = null
                rootView.findViewWithTag<View>("scene:$j")?.let { it.requestFocus(); it.post { carryHint(it) } }
            }
    }
    }

    /** The settings page that belongs to a corner button, if it has one. */
    fun settingsOf(id: String): Pair<String?, String?>? = with(h) {
        when (id) {
            HomeSlots.STATUS -> null to "status"
            HomeSlots.CAMERAS -> null to "cameras"
            HomeSlots.DASHBOARD -> null to "dashboard"
            HomeSlots.TODAY -> null to "today"
            HomeSlots.QUICK -> null to "qlights"
            HomeSlots.PHOTOS -> "photos" to null
            HomeSlots.LIBRARY -> "media" to null
            HomeSlots.GAMES -> "games" to null
            HomeSlots.MUSIC -> "music" to null
            HomeSlots.APPS -> null to "favorites"
            else -> null
        }
    }

    fun openSettings(page: String?, sub: String?) {
        with(h) {
            val i = Intent(this, SettingsActivity::class.java)
            page?.let { i.putExtra("page", it) }
            sub?.let { i.putExtra("sub", it) }
            startActivity(i)
    }
    }

    fun saveSlots(l: HomeSlots.Layout?, focus: String?) {
        with(h) {
            if (l == null) {
                toast("That corner is full: move or remove a button first")
                return
            }
            ConfigStore.edit(this) { l.write(it) }
            h.focusMem.focusTag = focus?.let { "slot:$it" }
            reload()
            h.focusMem.focusTag = null
            focus?.let { rootView.findViewWithTag<View>("slot:$it")?.requestFocus() }
    }
    }

    /** Hold OK on a corner button (or the status bar): what can be done with it, here. */
    fun slotMenu(id: String, v: View, settingsId: String) {
        with(h) {
            val l = cfg.slots
            val top = id in l.top
            val corner = if (top) l.top else l.bottom
            val acts = ArrayList<Pair<String, () -> Unit>>()
            if (corner.size > 1) acts.add("Move" to {
                homeMoving = "slot:$id"
                v.requestFocus()
                carryHint(v)
            })
            if (top && id !in HomeSlots.TOP_ONLY && l.bottom.size < HomeSlots.BOTTOM_MAX) acts.add("Move to the bottom left" to { saveSlots(HomeSlots.add(l, id, false), id) })
            if (!top && l.top.size < HomeSlots.TOP_MAX) acts.add("Move to the top right" to { saveSlots(HomeSlots.add(l, id, true), id) })
            if (id !in HomeSlots.ALWAYS) acts.add("Remove from the home screen" to { saveSlots(HomeSlots.remove(l, id), null) })
            val room = if (top) l.top.size < HomeSlots.TOP_MAX else l.bottom.size < HomeSlots.BOTTOM_MAX
            val rest = l.unplaced().filter { room && (top || it !in HomeSlots.TOP_ONLY) }
            if (rest.isNotEmpty()) acts.add("Add a button here" to {
                Popup.menu(this, Lang.tr("Add a button here"), rest.map { Lang.tr(HomeSlots.name(it)) }) { k -> saveSlots(HomeSlots.add(l, rest[k], top), rest[k]) }
            })
            settingsOf(settingsId)?.let { (page, sub) -> acts.add("Settings for this" to { openSettings(page, sub) }) }
            acts.add("Arrange the buttons" to { openSettings(null, "buttons") })
            Popup.menu(this, Lang.tr(HomeSlots.name(id)), acts.map { Lang.tr(it.first) }) { k -> acts[k].second() }
    }
    }

    fun sceneButton(i: Int, sc: HaItem): View =
        guarded({ View(h).apply { visibility = View.GONE } }) { sceneButtonUnguarded(i, sc) }

    /**
     * Quick action [i] as a corner button in the chosen style. Several can share an icon, so its
     * name is always there to read: in the open oval, under the button, or over it under the cursor.
     */
    private fun sceneButtonUnguarded(i: Int, sc: HaItem): View {
        with(h) {
            val name = if (sc.title.length > 28) sc.title.take(27).trimEnd() + "…" else sc.title
            val run = { runScene(sc) }
            val v = if (cfg.buttonExpand) expandButton(sceneIcon(sc), name, run) else iconButton(sceneIcon(sc), name, true, run)
            v.tag = "scene:$i"
            v.setOnLongClickListener { sceneMenu(i, v); true }
            if (cfg.buttonExpand) return v
            // narrower names than the left corner's: six of them fit beside its five buttons
            if (cfg.buttonLabels) return topBar.named(v, name, 60f)
            val before = v.onFocusChangeListener
            v.setOnFocusChangeListener { a, f ->
                before?.onFocusChange(a, f)
                if (f) showHint(v, name, true) else hideHint(v)
            }
            return v
    }
    }

    /** Hold OK on a quick action: move it, take it off, or the quick actions' settings. */
    fun sceneMenu(i: Int, v: View) {
        with(h) {
            val sc = cfg.scenes.getOrNull(i) ?: return
            val acts = ArrayList<Pair<String, () -> Unit>>()
            if (minOf(6, cfg.scenes.size) > 1) acts.add("Move" to {
                homeMoving = "scene:$i"
                v.requestFocus()
                carryHint(v)
            })
            acts.add("Remove from the home screen" to {
                ConfigStore.edit(this) { r -> ConfigStore.array(r, Schema.SCENES).remove(i) }
                reload()
            })
            acts.add("Settings for this" to { openSettings(null, "scenes") })
            Popup.menu(this, sc.title, acts.map { Lang.tr(it.first) }) { k -> acts[k].second() }
    }
    }

    fun sceneIcon(item: HaItem): Int = guarded({ 0 }) { sceneIconUnguarded(item) }

    private fun sceneIconUnguarded(item: HaItem): Int {
        with(h) {
            val e = item.entity + " " + item.label.lowercase()
            return when {
                item.icon == "film" || e.contains("movie") || e.contains("cinema") || e.contains("mozi") -> R.drawable.ic_film
                item.icon == "music" || e.contains("music") || e.contains("hifi") -> R.drawable.ic_music
                item.icon == "lock" || e.contains("lock") || e.contains("security") -> R.drawable.ic_lock
                item.icon == "bulb" || item.domain == "light" -> R.drawable.ic_bulb
                item.domain == "fan" -> R.drawable.ic_wind
                e.contains("night") || e.contains("sleep") || e.contains("éjszak") || e.contains("alvás") -> R.drawable.ic_moon
                e.contains("morning") || e.contains("reggel") -> R.drawable.ic_sun
                e.contains("garage") || e.contains("garázs") || e.contains("gate") || e.contains("kapu") -> R.drawable.ic_garage
                item.domain == "scene" || e.contains("light") || e.contains("lamp") || e.contains("lámp") || e.contains("világít") -> R.drawable.ic_bulb
                else -> R.drawable.ic_bolt
            }
    }
    }

    fun runScene(s: HaItem) {
        with(h) {
            val client = ha ?: return
            Bg.run({ Actions.fire(client, s); true }) { ok ->
                toast(if (ok == true) "${s.title} ✓" else "Couldn't run ${s.title}")
            }
    }
    }
}

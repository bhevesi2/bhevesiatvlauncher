package hu.otthon.launcher.home

import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import java.time.ZonedDateTime
import hu.otthon.launcher.apps.Apps
import hu.otthon.launcher.scenery.Backgrounds
import hu.otthon.launcher.base.Bg
import hu.otthon.launcher.ui.C
import hu.otthon.launcher.DashboardActivity
import hu.otthon.launcher.base.Fmt
import hu.otthon.launcher.apps.Folders
import hu.otthon.launcher.ui.Glow
import hu.otthon.launcher.base.HaItem
import hu.otthon.launcher.HomeActivity
import hu.otthon.launcher.ui.Look
import hu.otthon.launcher.ui.Pane
import hu.otthon.launcher.lovelace.Lovelace
import hu.otthon.launcher.LovelaceActivity
import hu.otthon.launcher.R
import hu.otthon.launcher.ui.Tone
import hu.otthon.launcher.ui.chip
import hu.otthon.launcher.ui.dp
import hu.otthon.launcher.ui.label
import hu.otthon.launcher.ui.rounded
import hu.otthon.launcher.ui.weatherIcon

/** The top of the home screen: the clock and date, the status chips with their live values, fitting them beside the clock, the names under the buttons. */
class TopBar(h: HomeActivity) : HomePart(h) {
    internal val chipViews = mutableListOf<Pair<HaItem, TextView>>()

    fun fillChips(): Boolean = guarded({ false }) { fillChipsUnguarded() }

    /** The statuses, together in one glass capsule, with thin lines between them. True when it has any. */
    private fun fillChipsUnguarded(): Boolean {
        with(h) {
            chipsRow.removeAllViews()
            chipViews.clear()
            weatherChipView = null
            fun divider() {
                if (chipsRow.childCount == 0) return
                chipsRow.addView(View(this).apply { setBackgroundColor(Look.DIVIDER) }, LinearLayout.LayoutParams(dp(1f), dp(14f)).apply {
                    leftMargin = dp(11f)
                    rightMargin = dp(11f)
                })
            }
            if (cfg.haEnabled) {
                if (cfg.weatherChip && cfg.weather != null && !cfg.weatherByClock) {
                    val w = chip(R.drawable.ic_cloud, "–")
                    weatherChipView = w
                    chipsRow.addView(w, LinearLayout.LayoutParams(-2, -2))
                }
                cfg.status.take(4).forEach { s ->
                    divider()
                    val v = chip(statusIcon(s), chipText(s))
                    chipsRow.addView(v, LinearLayout.LayoutParams(-2, -2))
                    chipViews.add(s to v)
                }
            }
            if (chipsRow.childCount > 0) {
                chipsRow.setPadding(dp(15f), 0, dp(15f), 0)
                chipsRow.minimumHeight = dp(40f)
                chipsRow.visibility = View.VISIBLE
                // OK on the status capsule opens Home Assistant's dashboard
                chipsRow.isFocusable = cfg.haEnabled
                chipsRow.isClickable = cfg.haEnabled
                chipsRow.contentDescription = "Home Assistant dashboard"
                Glow.on(chipsRow, Look.pillRadius(this))
                paintChips(chipsRow.isFocused)
                chipsRow.setOnFocusChangeListener { v, f ->
                    paintChips(f)
                    // only grows: its neighbours are the clock and the corner buttons, which stay put
                    Look.grow(v, f, 1.05f)
                }
                chipsRow.setOnClickListener { openDashboard() }
            } else {
                chipsRow.visibility = View.GONE
            }
            return chipsRow.childCount > 0
    }
    }

    /** Statuses with icons and values only: chosen in the settings, or when the full ones do not fit. */
    internal var chipsCompact = false
    /** Numbers without their name (their icon tells), words with it. */
    internal var chipsShort = false

    internal val chipStates = HashMap<String, org.json.JSONObject>()

    internal var fitting = false

    fun chipText(item: HaItem): String {
        with(h) {
            val s = chipStates[item.entity]
            return when {
                s == null -> if (chipsCompact || chipsShort || item.label.isBlank()) "–" else "${item.label} –"
                chipsCompact || (chipsShort && s.optString("state").toDoubleOrNull() != null) -> Fmt.value(item.entity, s)
                else -> Fmt.chip(item, s)
            }
    }
    }

    fun fitTop() = guard { fitTopUnguarded() }

    /**
     * Keeps the top right corner clear of the clock: when its statuses and buttons need more room
     * than there is beside the clock, the statuses show only icons and values, and if that is not
     * enough the last ones step aside (until the screen is built again).
     */
    private fun fitTopUnguarded() {
        with(h) {
            if (fitting || h.kidsCtl.kidsOn || topRow.width == 0) return
            fitting = true
            try {
                // the Metro look has the date beside the time
                val time = if (metro.on) clockCol else timeRow
                time.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
                val clockW = time.measuredWidth
                val w = topRow.width
                val room = if (cfg.clockCenter) w / 2 - clockW / 2 - dp(20f) else w - clockW - dp(20f)
                fun need(): Int {
                    topButtons.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
                    return topButtons.measuredWidth
                }
                if (need() <= room) return
                if (!chipsCompact) {
                    chipsCompact = true
                    for ((item, v) in chipViews) v.text = chipText(item)
                }
                var k = chipsRow.childCount - 1
                while (k > 0 && need() > room) {
                    val v = chipsRow.getChildAt(k)
                    if (v is TextView && v.visibility == View.VISIBLE) {
                        v.visibility = View.GONE
                        chipsRow.getChildAt(k - 1)?.takeIf { it !is TextView }?.visibility = View.GONE
                    }
                    k--
                }
            } finally {
                fitting = false
            }
    }
    }

    fun placeClock() = guard { placeClockUnguarded() }

    /** The clock on the left in the top row, or over it in the middle; the date and the weather beside it as chosen. */
    private fun placeClockUnguarded() {
        with(h) {
            (clockCol.parent as? ViewGroup)?.removeView(clockCol)
            if (cfg.clockCenter) {
                clockCol.gravity = Gravity.CENTER_HORIZONTAL
                topFrame.addView(clockCol, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL))
            } else {
                clockCol.gravity = Gravity.START
                topRow.addView(clockCol, 0)
            }
            date.visibility = if (cfg.clockDate) View.VISIBLE else View.GONE
            clockWeather.visibility = if (cfg.haEnabled && cfg.weatherChip && cfg.weatherByClock && cfg.weather != null) View.VISIBLE else View.GONE
            clock.text = ZonedDateTime.now().format(timeFmt)
            metro.dressClock()
    }
    }

    fun named(v: View, name: String, widest: Float = 84f): View = guarded({ v }) { namedUnguarded(v, name, widest) }

    /** A corner button with its name under it; the name brightens with the button. */
    private fun namedUnguarded(v: View, name: String, widest: Float): View {
        with(h) {
            val col = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                clipChildren = false
            }
            col.addView(v, LinearLayout.LayoutParams(dp(40f), dp(40f)))
            val t = label(name, 10f, C.TEXT2).apply {
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                maxWidth = dp(widest)
                gravity = Gravity.CENTER
            }
            col.addView(t, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(5f) })
            val before = v.onFocusChangeListener
            v.setOnFocusChangeListener { a, f ->
                before?.onFocusChange(a, f)
                t.setTextColor(if (f) C.TEXT else C.TEXT2)
            }
            return col
    }
    }

    fun syncNames() = guard { syncNamesUnguarded() }

    /** The favourites' names, each under its tile (Settings › Home screen › Favorites row). */
    private fun syncNamesUnguarded() {
        with(h) {
            favNames.removeAllViews()
            if (!cfg.appNames || !cfg.favoritesRow || favRow.childCount == 0 || favRow.getChildAt(0).tag !is String) {
                favNames.visibility = View.GONE
                return
            }
            favNames.visibility = View.VISIBLE
            for (k in 0 until favRow.childCount) {
                val t = favRow.getChildAt(k)
                val token = t.tag as? String ?: continue
                val name = if (Folders.isToken(token)) Folders.get(this, Folders.idOf(token))?.name ?: "" else Apps.one(this, token)?.label ?: ""
                favNames.addView(label(name, 11f, C.TEXT2).apply {
                    maxLines = 1
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    gravity = Gravity.CENTER
                }, LinearLayout.LayoutParams(t.layoutParams.width, -2).apply { if (k > 0) leftMargin = dp(12f) })
            }
    }
    }

    /** The dashboard this TV shows: one of Home Assistant's own, drawn natively, or the built-in one. */
    fun openDashboard() {
        with(h) {
            if (Lovelace.chosen(this) != Lovelace.BUILT_IN) open(LovelaceActivity::class.java) else open(DashboardActivity::class.java)
    }
    }

    /** The status capsule lit by the cursor: dark text and icons on the light fill. */
    fun paintChips(f: Boolean) {
        with(h) {
            val r = Look.pillRadius(this)
            chipsRow.background = if (f) Glow.lit(r) else Pane.of(chipsRow, r)
            val dark = f
            for (i in 0 until chipsRow.childCount) {
                val c = chipsRow.getChildAt(i)
                if (c is TextView) {
                    c.setTextColor(if (dark) C.DARK else C.TEXT2)
                    c.compoundDrawables.forEach { it?.setTint(if (dark) C.DARK else C.TEXT2) }
                } else if (c !is ViewGroup) {
                    c.setBackgroundColor(if (dark) 0x40141413 else Look.DIVIDER)
                }
            }
    }
    }

    fun statusIcon(item: HaItem): Int {
        with(h) {
            val e = item.entity
            return when {
                item.icon == "cloud" || item.domain == "weather" || e.contains("outdoor") || e.contains("garden") || e.contains("outside") -> R.drawable.ic_cloud
                item.icon == "lock" || item.domain == "lock" || e.contains("door") || e.contains("gate") || e.contains("security") -> R.drawable.ic_lock
                item.icon == "bolt" || e.contains("power") || e.contains("energy") || e.contains("electric") -> R.drawable.ic_bolt
                item.icon == "music" || item.domain == "media_player" -> R.drawable.ic_music
                else -> R.drawable.ic_home
            }
    }
    }

    fun onMinute() = guard { onMinuteUnguarded() }

    private fun onMinuteUnguarded() {
        with(h) {
            val now = ZonedDateTime.now()
            clock.text = now.format(timeFmt)
            analog.set(now)
            date.text = now.format(dateFmt)
            if (h.kidsCtl.kidsOn) {
                kidsHome.clock.text = now.format(timeFmt)
                h.kidsCtl.updateKids(force = false)
            }
            showBackdrop()
            if (Tone.follow(this, cfg)) hint.background = rounded(C.FOCUS_FILL, dp(6f).toFloat())
            // OLED: shift static content by a few pixels every minute (an LCD needs none of it)
            val shifts = arrayOf(0 to 0, 2 to 1, -1 to 2, -2 to -1, 1 to -2, 2 to -1, -1 to -1)
            shiftIndex = if (cfg.pixelShift) (shiftIndex + 1) % shifts.size else 0
            val (sx, sy) = shifts[shiftIndex]
            if (!cfg.pixelShift && content.translationX == 0f && content.translationY == 0f) return
            content.animate().translationX(dp(sx.toFloat()).toFloat()).translationY(dp(sy.toFloat()).toFloat()).setDuration(1500).start()
    }
    }

    fun refreshStatus() = guard { refreshStatusUnguarded() }

    private fun refreshStatusUnguarded() {
        with(h) {
            val client = ha ?: return
            metro.refresh()
            for ((item, view) in chipViews.toList()) {
                Bg.run({ look(client, item.entity) }) { s ->
                    if (s != null && resumed) {
                        chipStates[item.entity] = s
                        view.text = chipText(item)
                        topButtons.post { fitTop() }
                    }
                }
            }
            val entity = cfg.weather
            if (entity != null && cfg.weatherChip && cfg.weatherByClock && clockWeather.visibility == View.VISIBLE) {
                Bg.run({ look(client, entity) }) { s ->
                    if (s == null || !resumed) return@run
                    val t = s.optJSONObject("attributes")?.optDouble("temperature", Double.NaN) ?: Double.NaN
                    clockWeatherTemp.text = if (t.isNaN()) "–" else Fmt.num(Math.round(t).toDouble(), "°")
                    clockWeatherIcon.setImageResource(weatherIcon(s.optString("state")))
                    clockWeather.contentDescription = Fmt.value(entity, s)
                }
            }
            val w = weatherChipView
            if (w != null && entity != null) {
                Bg.run({ look(client, entity) }) { s ->
                    if (s == null || !resumed || weatherChipView !== w) return@run
                    val t = s.optJSONObject("attributes")?.optDouble("temperature", Double.NaN) ?: Double.NaN
                    w.text = if (t.isNaN()) "–" else Fmt.num(Math.round(t).toDouble(), "°")
                    val d = getDrawable(weatherIcon(s.optString("state")))!!.mutate()
                    d.setBounds(0, 0, dp(13f), dp(13f))
                    d.setTint(C.TEXT2)
                    w.setCompoundDrawables(d, null, null, null)
                }
            }
    }
    }
}

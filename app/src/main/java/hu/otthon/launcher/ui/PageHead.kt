package hu.otthon.launcher.ui

import android.app.Activity
import android.graphics.Canvas
import android.graphics.Paint
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import hu.otthon.launcher.R
import hu.otthon.launcher.base.Config
import hu.otthon.launcher.core.Lang

/**
 * The one header of every page: the page's name and its tabs on the left; on the right, always in
 * this order, what belongs to the page, search, filter, the three dots (what is seldom needed) and
 * the clock ([time] false: none). A page shows only those it has, always at the same place.
 */
class PageHead(private val act: Activity, title: String, time: Boolean = true) : LinearLayout(act) {
    companion object {
        /** The page's side margin, the header's distance from the top and its height, in dp. */
        const val SIDE = 48f
        const val TOP = 24f
        const val HEIGHT = 36f
    }

    val titleView: TextView = act.label(title, 19f, C.TEXT, bold = true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END; maxWidth = act.dp(420f) }
    /** A word about what the page is doing, or a hint; small, beside the buttons. */
    val status: TextView = act.label("", 12f, C.TEXT2).apply { maxLines = 1 }
    private val left = LinearLayout(act).apply { gravity = Gravity.CENTER_VERTICAL; clipChildren = false }
    private val own = LinearLayout(act).apply { gravity = Gravity.CENTER_VERTICAL; clipChildren = false }
    private val tools = LinearLayout(act).apply { gravity = Gravity.CENTER_VERTICAL; clipChildren = false }
    private val clock = act.label("", 16f, C.TEXT, light = true)
    private val cfg = Config.load(act)
    private var clockFormat = Lang.dtf(if (cfg.clock24) "HH:mm" else "h:mm")
    /** The clock follows a setting changed on the page itself. */
    fun clock24(on: Boolean) { clockFormat = Lang.dtf(if (on) "HH:mm" else "h:mm"); tick() }
    private val tabs = ArrayList<Tab>()
    private var open = -1
    private val slots = arrayOfNulls<View>(3)

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        clipChildren = false
        addView(titleView, LayoutParams(-2, -2).apply { rightMargin = act.dp(14f) })
        addView(left)
        addView(View(act), LayoutParams(0, 1, 1f))
        addView(status, LayoutParams(-2, -2).apply { rightMargin = act.dp(12f) })
        addView(own)
        addView(tools)
        if (time) addView(clock, LayoutParams(-2, -2).apply { leftMargin = act.dp(10f) })
        tick()
    }

    /** Where the header goes in a page that is a column. */
    fun place(side: Float = SIDE, top: Float = TOP) = LayoutParams(-1, act.dp(HEIGHT)).apply {
        leftMargin = act.dp(side); rightMargin = act.dp(side); topMargin = act.dp(top)
    }

    // ---------- the clock ----------

    private val beat = Runnable { tick() }

    /** Every minute: the clock, and the cursor's white by the time of day. */
    fun tick() {
        Tone.follow(act, cfg)
        clock.text = java.time.ZonedDateTime.now().format(clockFormat)
        removeCallbacks(beat)
        if (isAttachedToWindow) postDelayed(beat, 60_000L - System.currentTimeMillis() % 60_000L)
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); tick() }
    override fun onDetachedFromWindow() { super.onDetachedFromWindow(); removeCallbacks(beat) }

    // ---------- the tabs ----------

    /** A tab: a word, underlined in the cursor's light when it is the open one. */
    private inner class Tab(text: String) : LText(act) {
        var on = false
            set(v) { field = v; paint() }
        private val line = Paint(Paint.ANTI_ALIAS_FLAG)

        init {
            this.text = text
            textSize = 14f
            typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
            includeFontPadding = false
            maxLines = 1
            gravity = Gravity.CENTER
            isFocusable = true
            isClickable = true
            setPadding(act.dp(9f), 0, act.dp(9f), 0)
            FocusGlide.shape(this, act.dp(Look.R_TILE).toFloat())
            setOnFocusChangeListener { _, _ -> paint() }
            paint()
        }

        private fun paint() {
            background = if (isFocused) FocusGlide.fill(this, act.dp(Look.R_TILE).toFloat()) else null
            setTextColor(if (isFocused) C.DARK else if (on) C.TEXT else C.TEXT3)
            invalidate()
        }

        override fun onDraw(c: Canvas) {
            super.onDraw(c)
            if (!on || isFocused) return
            val h = act.dp(2f).toFloat()
            line.color = C.LIGHT
            c.drawRoundRect(paddingLeft.toFloat(), height - 3 * h, (width - paddingRight).toFloat(), height - 2 * h, h, h, line)
        }
    }

    /** Adds a tab; [act] runs on OK. The page marks the open one with [mark]. */
    fun tab(text: String, onClick: () -> Unit): TextView {
        val t = Tab(text)
        t.setOnClickListener { onClick() }
        tabs.add(t)
        left.addView(t, LayoutParams(-2, act.dp(32f)).apply { if (tabs.size > 1) leftMargin = act.dp(2f) })
        return t
    }

    fun mark(i: Int) {
        open = i
        tabs.forEachIndexed { k, t -> t.on = k == i }
    }

    val openTab: TextView? get() = tabs.getOrNull(open)

    // ---------- the right side ----------

    /** Something of the page's own, before the common buttons. */
    fun <V : View> add(v: V, width: Int = -2, height: Int = act.dp(HEIGHT)): V {
        own.addView(v, LayoutParams(width, height).apply { rightMargin = act.dp(6f) })
        return v
    }

    fun search(onClick: () -> Unit) = tool(0, R.drawable.ic_search, "Search", onClick)
    fun filter(onClick: () -> Unit) = tool(1, R.drawable.ic_filter, "Filter", onClick)

    /** The three dots: [items] is asked for when they are opened, so the lines can say how things stand. */
    fun more(items: () -> List<Pair<String, () -> Unit>>) = tool(2, R.drawable.ic_more, "More") { Popup.more(act, items()) }

    private fun tool(slot: Int, icon: Int, name: String, onClick: () -> Unit): HeadButton {
        val b = HeadButton(act, icon, name)
        b.setOnClickListener { onClick() }
        slots[slot]?.let { tools.removeView(it) }
        slots[slot] = b
        tools.addView(b, (0 until slot).count { slots[it] != null }, LayoutParams(act.dp(HEIGHT), act.dp(HEIGHT)).apply { leftMargin = act.dp(6f) })
        return b
    }
}

/** An icon button of the header; [on]: a dot says that it is at work (a filter is set). */
class HeadButton(private val act: Activity, icon: Int, name: String) : ImageView(act) {
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = C.LIGHT }
    var on = false
        set(v) { field = v; invalidate() }

    init {
        setImageResource(icon)
        val p = act.dp(8.5f)
        setPadding(p, p, p, p)
        isFocusable = true
        isClickable = true
        contentDescription = Lang.tr(name)
        FocusGlide.shape(this, act.dp(Look.R_TILE).toFloat())
        paint(false)
        setOnFocusChangeListener { _, f -> paint(f) }
    }

    private fun paint(f: Boolean) {
        val r = act.dp(Look.R_TILE).toFloat()
        background = if (f) FocusGlide.fill(this, r) else Look.surface(act, r)
        setColorFilter(if (f) C.DARK else C.TEXT)
    }

    override fun onDraw(c: Canvas) {
        super.onDraw(c)
        if (!on) return
        dot.color = if (isFocused) C.DARK else C.LIGHT
        val r = act.dp(3f).toFloat()
        c.drawCircle(width - r * 2.6f, r * 2.6f, r, dot)
    }
}

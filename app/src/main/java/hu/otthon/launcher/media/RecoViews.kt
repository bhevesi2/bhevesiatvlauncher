package hu.otthon.launcher.media

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.database.Cursor
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.media.tv.TvContract
import android.net.Uri
import android.os.Build
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import hu.otthon.launcher.ui.C
import hu.otthon.launcher.ui.FocusGlide
import hu.otthon.launcher.base.Lang
import hu.otthon.launcher.ui.Look
import hu.otthon.launcher.base.Motion
import hu.otthon.launcher.ui.Neighbors
import hu.otthon.launcher.ui.RowScroller
import hu.otthon.launcher.ui.dp
import hu.otthon.launcher.ui.label
import hu.otthon.launcher.ui.pill
import hu.otthon.launcher.ui.rounded

/** One recommendation: its picture, a progress line for things already started, glowing when focused. */
class RecoCard(ctx: Context, val program: Reco.Program, val row: Reco.Row, glow: Int) : FrameLayout(ctx) {
    val image = ImageView(ctx).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
    private val glass = rounded(0x33FFFFFF, ctx.dp(Look.R_TILE).toFloat())
    private val progress = program.progress
    private val bar = Paint(Paint.ANTI_ALIAS_FLAG)

    init {
        isFocusable = true
        isClickable = true
        clipToOutline = true
        outlineProvider = android.view.ViewOutlineProvider.BACKGROUND
        background = glass
        setWillNotDraw(false)
        addView(image, LayoutParams(-1, -1))
        // the title stands in until the picture arrives
        val name = ctx.label(program.title, 11f, C.TEXT, bold = true).apply {
            gravity = Gravity.CENTER
            maxLines = 3
            ellipsize = TextUtils.TruncateAt.END
            setPadding(ctx.dp(8f), ctx.dp(6f), ctx.dp(8f), ctx.dp(6f))
        }
        addView(name, LayoutParams(-1, -1))
        contentDescription = program.title
        FocusGlide.shape(this, ctx.dp(Look.R_TILE).toFloat(), 0f)
        FocusGlide.glow(this, glow)
        setOnFocusChangeListener { v, f ->
            Look.grow(v, f, Look.IMAGE_GROW)
            Neighbors.push(v, f)
        }
    }

    /** Shows the picture; one that arrives while the card is on screen fades in. */
    fun setPicture(b: Bitmap, fade: Boolean = false) {
        image.setImageBitmap(b)
        val name = getChildAt(1)
        if (fade && Motion.level != Motion.OFF) {
            image.alpha = 0f
            image.animate().alpha(1f).setDuration(220).withEndAction { name?.visibility = View.GONE }.start()
        } else {
            name?.visibility = View.GONE
        }
    }

    override fun dispatchDraw(canvas: Canvas) {
        super.dispatchDraw(canvas)
        if (progress > 0.01f) {
            val h = context.dp(3f).toFloat()
            bar.color = 0x66000000
            canvas.drawRect(0f, height - h, width.toFloat(), height.toFloat(), bar)
            bar.color = 0xFFE5484D.toInt()
            canvas.drawRect(0f, height - h, width * progress, height.toFloat(), bar)
        }
    }
}

/** The rows of recommendations that the home screen slides up to. */
class RecoPanel(private val act: android.app.Activity) : LinearLayout(act) {
    /** Called with the focused card, or null when focus leaves the cards. */
    var onCard: ((RecoCard?) -> Unit)? = null
    var onAllow: (() -> Unit)? = null
    var onHold: ((RecoCard) -> Unit)? = null
    private var signature = ""

    /** The rows as shown, top to bottom. */
    var rows: List<Reco.Row> = emptyList()
        private set
    val firstFocusable: View? get() = findFirst(this)

    init {
        orientation = VERTICAL
        clipChildren = false
    }

    private fun findFirst(v: View): View? {
        if (v.isFocusable && v !is LinearLayout) return v
        if (v is android.view.ViewGroup) for (i in 0 until v.childCount) findFirst(v.getChildAt(i))?.let { return it }
        return null
    }

    /** Asks for the permission instead of showing rows. */
    fun showAsk() {
        if (signature == "ask") return
        signature = "ask"
        build++
        rows = emptyList()
        removeAllViews()
        addView(act.label("Recommendations", 13f, C.TEXT, bold = true), LayoutParams(-2, -2).apply { leftMargin = act.dp(48f) })
        addView(act.label("The launcher may show the rows your streaming apps publish, like the Google TV home does.", 11f, C.TEXT2),
            LayoutParams(-2, -2).apply { leftMargin = act.dp(48f); topMargin = act.dp(4f) })
        val b = act.pill("Allow", null) { onAllow?.invoke() }
        addView(b, LayoutParams(-2, -2).apply { leftMargin = act.dp(48f); topMargin = act.dp(12f) })
    }

    fun showEmpty() {
        if (signature == "empty") return
        signature = "empty"
        build++
        rows = emptyList()
        removeAllViews()
        addView(act.label("Your apps have not published any recommendations yet.", 12f, C.TEXT2),
            LayoutParams(-2, -2).apply { leftMargin = act.dp(48f) })
    }

    /** Lets go of the cards and their pictures while nobody sees them; the next [show] builds them again. */
    fun release() {
        if (signature.isEmpty()) return
        build++
        signature = ""
        rows = emptyList()
        removeAllViews()
    }

    /** Counts the builds: a build still adding rows stops when a newer one (or [release]) starts. */
    private var build = 0

    /**
     * Shows [rows]. The first row is made at once; the others follow two per frame, so a long
     * list of rows never holds up the frame the home screen is waiting to draw.
     */
    fun show(rows: List<Reco.Row>, glowOf: (String) -> Int) {
        val sig = rows.joinToString("|") { r -> r.key + ":" + r.programs.joinToString(",") { it.id.toString() } }
        if (sig == signature) return
        signature = sig
        this.rows = rows
        val focusedKey = (act.currentFocus as? RecoCard)?.let { it.row.key + "/" + it.program.id }
        val token = ++build
        removeAllViews()
        var next = 0
        fun some(n: Int) {
            val end = minOf(rows.size, next + n)
            while (next < end) addRow(rows[next++], glowOf)
            if (focusedKey != null && act.currentFocus !is RecoCard) {
                allCards().firstOrNull { it.row.key + "/" + it.program.id == focusedKey }?.requestFocus()
            }
        }
        // at once: the first row, and every row up to the one that had the focus (so it can keep it)
        val focusedRow = focusedKey?.let { k -> rows.indexOfFirst { r -> k.startsWith(r.key + "/") } } ?: -1
        some(maxOf(1, focusedRow + 1))
        val more = object : Runnable {
            override fun run() {
                if (token != build) return
                some(2)
                if (next < rows.size) postOnAnimation(this)
            }
        }
        if (next < rows.size) postOnAnimation(more)
    }

    private fun addRow(row: Reco.Row, glowOf: (String) -> Int) {
        val side = act.dp(48f)
        val cardH = act.dp(112f)
        // one block per row, heading and cards together, so the row moves and dims as one
        val block = LinearLayout(act).apply { orientation = VERTICAL; clipChildren = false; clipToPadding = false }
        val head = LinearLayout(act).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        if (row.pkg.isNotEmpty()) {
            try {
                val icon = act.packageManager.getApplicationIcon(row.pkg)
                head.addView(ImageView(act).apply { setImageDrawable(icon) }, LayoutParams(act.dp(16f), act.dp(16f)).apply { rightMargin = act.dp(7f) })
            } catch (e: Exception) { }
        }
        head.addView(act.label(row.title, 12f, C.TEXT, bold = true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
        block.addView(head, LayoutParams(-1, -2).apply {
            leftMargin = side
            rightMargin = side
        })
        val scroller = RowScroller(act)
        scroller.setPadding(side, act.dp(12f), side, act.dp(12f))
        val line = LinearLayout(act).apply { orientation = HORIZONTAL; clipChildren = false }
        scroller.addView(line, FrameLayout.LayoutParams(-2, cardH))
        for (p in row.programs) {
            val glow = if (p.pkg.isNotEmpty()) glowOf(p.pkg) else 0xFFE9E7E2.toInt()
            val card = RecoCard(act, p, row, glow)
            card.setOnClickListener { if (!Reco.open(act, p, row)) android.widget.Toast.makeText(act, Lang.tr("Can't open this"), android.widget.Toast.LENGTH_SHORT).show() }
            card.setOnLongClickListener { onHold?.invoke(card); true }
            card.onFocusChangeListener.let { old ->
                card.setOnFocusChangeListener { v, f ->
                    old?.onFocusChange(v, f)
                    if (f) {
                        emphasize(card)
                        onCard?.invoke(card)
                    }
                }
            }
            val w = Reco.cardWidth(act, p.aspect)
            line.addView(card, LayoutParams(w, cardH).apply { if (line.childCount > 0) leftMargin = act.dp(12f) })
            p.image?.let { uri ->
                val pw = Reco.pictureWidth(act, p.aspect)
                val cached = Reco.cached(uri, pw)
                if (cached != null) {
                    card.setPicture(cached)
                } else {
                    Reco.loadPicture(act, uri, pw, p.pkg) { b -> if (card.isAttachedToWindow || card.parent != null) card.setPicture(b, fade = true) }
                }
            }
        }
        block.addView(scroller, LayoutParams(-1, -2))
        addView(block, LayoutParams(-1, -2).apply { topMargin = if (childCount > 0) act.dp(24f) else 0 })
    }

    /** The row (heading and cards) that [v] is in, as a direct child of this panel. */
    private fun blockOf(v: View): View? {
        var c: View? = v
        while (c != null) {
            val p = c.parent
            if (p === this) return c
            c = p as? View
        }
        return null
    }

    /**
     * Where the list scrolls to for a focused card: its row's heading at the top, so moving
     * between rows always moves the whole list by one row, the same way each time.
     */
    fun scrollFor(v: View): Int? = blockOf(v)?.top

    /** Brings the focused row forward and lets the others recede a little. */
    fun emphasize(focused: View?) {
        val block = focused?.let { blockOf(it) }
        for (i in 0 until childCount) {
            val c = getChildAt(i)
            val a = if (block == null || c === block) 1f else 0.5f
            if (c.alpha == a) continue
            // a half-transparent row of pictures would be painted off-screen in every frame;
            // in a layer it is painted once and only faded
            if (a < 1f) c.setLayerType(View.LAYER_TYPE_HARDWARE, null)
            c.animate().alpha(a).setDuration(260).setInterpolator(Motion.EASE).withEndAction {
                if (c.alpha >= 1f) c.setLayerType(View.LAYER_TYPE_NONE, null)
            }.start()
        }
    }

    fun allCards(): List<RecoCard> {
        val out = ArrayList<RecoCard>()
        fun walk(v: View) {
            if (v is RecoCard) out.add(v)
            else if (v is android.view.ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
        }
        walk(this)
        return out
    }
}

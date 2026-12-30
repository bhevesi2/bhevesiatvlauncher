package hu.otthon.launcher.home

import android.content.Intent
import android.text.TextUtils
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import hu.otthon.launcher.HomeActivity
import hu.otthon.launcher.MediaActivity
import hu.otthon.launcher.R
import hu.otthon.launcher.base.Bg
import hu.otthon.launcher.core.Lang
import hu.otthon.launcher.media.MediaLib
import hu.otthon.launcher.ui.C
import hu.otthon.launcher.ui.Glow
import hu.otthon.launcher.ui.Look
import hu.otthon.launcher.ui.dp
import hu.otthon.launcher.ui.label
import hu.otthon.launcher.ui.rounded

/**
 * The film or series of the library that was begun last, beside the Now playing card: OK plays it
 * on, holding OK opens its page. Closed it is the film's picture ([OpeningCard]). With nothing begun there is no card.
 */
class ContinueCard(h: HomeActivity) : HomePart(h) {
    /** Null: it could not be built; the home screen works on without it. */
    internal var card: OpeningCard? = null
    private lateinit var picture: ImageView
    private lateinit var name: TextView
    private lateinit var title: TextView
    private lateinit var rest: TextView
    private var shown: MediaLib.Title? = null
    private var shownPicture: String? = null

    fun addTo(row: LinearLayout, place: LinearLayout.LayoutParams) = guard {
        val r = h.dp(Look.R_TILE).toFloat()
        name = h.label("Continue", 12f, C.TEXT3)
        title = h.label("", 14f, C.TEXT, bold = true).apply { maxLines = 2; ellipsize = TextUtils.TruncateAt.END; setPadding(0, h.dp(2f), 0, 0) }
        rest = h.label("", 12f, C.TEXT2).apply { maxLines = 1; setPadding(0, h.dp(1f), 0, 0) }
        picture = ImageView(h).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = rounded(0xFF2A2D38.toInt(), h.dp(5f).toFloat())
            clipToOutline = true
            outlineProvider = ViewOutlineProvider.BACKGROUND
        }
        val words = LinearLayout(h).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(h.dp(11f), 0, 0, 0)
            addView(name); addView(title); addView(rest)
        }
        val c = OpeningCard(h).apply {
            visibility = View.GONE
            isFocusable = true
            isClickable = true
            tag = "continue"
            fill(picture, 95f, 54f, words)
            Glow.on(this, r)
            setOnFocusChangeListener { v, f -> paint(f); Look.grow(v, f, 1.04f); open(f) }
            setOnClickListener { shown?.let { MediaActivity.playOn(h, it) } }
            setOnLongClickListener {
                shown?.let { h.startActivity(Intent(h, MediaActivity::class.java).putExtra("title", it.key)); h.awayOnOwnScreen = true }
                true
            }
        }
        row.addView(c, place)
        card = c
        paint(false)
    }

    private fun paint(f: Boolean) {
        val r = h.dp(Look.R_TILE).toFloat()
        card?.background = if (f) Glow.lit(r) else Look.surface(h, r)
        name.setTextColor(if (f) C.DARK2 else C.TEXT3)
        title.setTextColor(if (f) C.DARK else C.TEXT)
        rest.setTextColor(if (f) C.DARK2 else C.TEXT2)
    }

    /** Looks again what was begun last: when the home screen comes to the front. */
    fun refresh() = guard {
        val app = h.applicationContext
        if (h.kidsCtl.kidsOn || !h.cfg.continueCard || MediaLib.sources(app).isEmpty()) { show(null); return@guard }
        Bg.run({ MediaLib.titles(app).filter { it.going }.maxByOrNull { it.played } }) { t -> if (!h.isFinishing) guard { show(t) } }
    }

    private fun show(t: MediaLib.Title?) {
        val c = card ?: return
        shown = t
        if (t == null) {
            if (c.hasFocus()) h.focusMem.focusHome()
            c.visibility = View.GONE
            return
        }
        title.text = t.title
        rest.text = if (t.left > 0) Lang.tr("${t.left} min left") else ""
        rest.visibility = if (t.left > 0) View.VISIBLE else View.GONE
        c.contentDescription = Lang.tr("Continue") + ": " + t.title
        c.visibility = View.VISIBLE
        val p = t.backdrop ?: t.poster
        if (p == shownPicture && picture.drawable != null) return
        shownPicture = p
        // a film without a picture, or until it is here: a film strip, so the closed card says what it is
        sign(true)
        if (p != null) MediaLib.load(h, p, "w300", h.dp(95f)) { b ->
            if (b != null && shownPicture == p && !h.isFinishing) { sign(false); picture.setImageBitmap(b) }
        }
    }

    private fun sign(on: Boolean) {
        val pad = if (on) h.dp(15f) else 0
        picture.setPadding(pad, pad, pad, pad)
        picture.scaleType = if (on) ImageView.ScaleType.FIT_CENTER else ImageView.ScaleType.CENTER_CROP
        if (on) picture.setImageResource(R.drawable.ic_film)
    }
}

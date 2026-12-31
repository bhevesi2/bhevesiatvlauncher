package hu.otthon.launcher.home

import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Paint
import android.text.TextUtils
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import hu.otthon.launcher.HomeActivity
import hu.otthon.launcher.MaActivity
import hu.otthon.launcher.R
import hu.otthon.launcher.base.Bg
import hu.otthon.launcher.core.Lang
import hu.otthon.launcher.kids.MagnusPeople
import hu.otthon.launcher.music.Elsewhere
import hu.otthon.launcher.music.MagnusServer
import hu.otthon.launcher.music.MagnusSource
import hu.otthon.launcher.music.MusicSystem
import hu.otthon.launcher.music.Signs
import hu.otthon.launcher.ui.C
import hu.otthon.launcher.ui.Glow
import hu.otthon.launcher.ui.Look
import hu.otthon.launcher.ui.dp
import hu.otthon.launcher.ui.label
import hu.otthon.launcher.ui.rounded

/**
 * What the listener heard on the phone, beside the other two cards: OK brings it over to the TV's
 * player, from the same second; holding OK opens the music. With nothing left there is no card.
 */
class PhoneCard(h: HomeActivity) : HomePart(h) {
    /** Null: it could not be built; the home screen works on without it. */
    internal var card: OpeningCard? = null
    private lateinit var picture: BadgedCover
    private lateinit var name: TextView
    private lateinit var title: TextView
    private lateinit var by: TextView
    internal var shown: Elsewhere? = null
    private var shownPicture: String? = null
    /** On its way over: a second OK does nothing. */
    private var moving = false
    private var asking = false

    private class BadgedCover(ctx: Context) : ImageView(ctx) {
        var sign = R.drawable.place_phone
        override fun onDraw(c: Canvas) { super.onDraw(c); Signs.badge(c, this, sign, paint) }
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    }

    fun addTo(row: LinearLayout, place: LinearLayout.LayoutParams) = guard {
        val r = h.dp(Look.R_TILE).toFloat()
        name = h.label("", 12f, C.TEXT3).apply { maxLines = 1 }
        title = h.label("", 14f, C.TEXT, bold = true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END; setPadding(0, h.dp(2f), 0, 0) }
        by = h.label("", 12f, C.TEXT2).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END; setPadding(0, h.dp(1f), 0, 0) }
        picture = BadgedCover(h).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = rounded(0xFF2A2D38.toInt(), h.dp(5f).toFloat())
            clipToOutline = true
            outlineProvider = ViewOutlineProvider.BACKGROUND
        }
        val words = LinearLayout(h).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(h.dp(11f), 0, 0, 0)
            addView(name); addView(title); addView(by)
        }
        val c = OpeningCard(h).apply {
            visibility = View.GONE
            isFocusable = true
            isClickable = true
            tag = "phone"
            fill(picture, 54f, 54f, words)
            Glow.on(this, r)
            setOnFocusChangeListener { v, f -> paint(f); Look.grow(v, f, 1.04f); open(f) }
            setOnClickListener { bring() }
            setOnLongClickListener {
                h.startActivity(Intent(h, MaActivity::class.java).putExtra("system", MusicSystem.MAGNUS.key))
                h.awayOnOwnScreen = true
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
        by.setTextColor(if (f) C.DARK2 else C.TEXT2)
    }

    private fun source(): MagnusSource? =
        if (MusicSystem.current(h, h.cfg) == MusicSystem.MAGNUS) MusicSystem.MAGNUS.source(h, h.cfg) as? MagnusSource else null

    /** Looks again what waits on the phone: when the home screen comes to the front, and once a minute there. */
    fun refresh() = guard {
        val magnus = source()
        if (h.kidsCtl.kidsOn || !h.cfg.phoneCard || magnus == null) { show(null, null); return@guard }
        if (moving || asking) return@guard
        asking = true
        val app = h.applicationContext
        val zone = MagnusServer.zone(h)
        Bg.run({ try { Result.success(magnus.elsewhere(zone, MagnusPeople.known(app).current?.id)) } catch (e: Exception) { Result.failure(e) } }) { r ->
            asking = false
            // one lost answer changes nothing
            if (r != null && r.isSuccess && !moving && !h.isFinishing) guard { show(r.getOrNull(), magnus) }
        }
    }

    private fun bring() {
        val what = shown ?: return
        val magnus = source() ?: return
        if (moving) return
        moving = true
        val zone = MagnusServer.zone(h)
        Bg.slow({ try { magnus.bring(what, zone); "" } catch (e: Exception) { magnus.sorry(e) } }) { why ->
            moving = false
            if (h.isFinishing) return@slow
            if (why != "") h.toast(why ?: "This did not work.") else {
                // the Now playing card takes its place, and the cursor
                val had = card?.hasFocus() == true
                show(null, null)
                h.np.refreshNowPlaying()
                if (had) Bg.main.postDelayed({ if (!h.isFinishing && h.npCard.visibility == View.VISIBLE) h.npCard.requestFocus() }, 700)
            }
            refresh()
        }
    }

    private fun show(e: Elsewhere?, from: MagnusSource?) {
        val c = card ?: return
        shown = e
        if (e == null || from == null) {
            if (c.hasFocus()) h.focusMem.focusHome()
            c.visibility = View.GONE
            return
        }
        name.text = e.said()
        title.text = e.title
        by.text = e.artist
        by.visibility = if (e.artist.isBlank()) View.GONE else View.VISIBLE
        c.contentDescription = Lang.tr(e.said()) + ": " + e.title
        c.visibility = View.VISIBLE
        if (picture.sign != e.sign) { picture.sign = e.sign; picture.invalidate() }
        val p = e.picture
        if (p == shownPicture && picture.drawable != null) return
        shownPicture = p
        disc(true)
        if (p != null) Bg.run({ from.bitmap(p, h.dp(96f)) }) { b ->
            if (shownPicture != p || h.isFinishing) return@run
            if (b != null) { disc(false); picture.setImageBitmap(b) } else shownPicture = null
        }
    }

    private fun disc(on: Boolean) {
        val pad = if (on) h.dp(12f) else 0
        picture.setPadding(pad, pad, pad, pad)
        if (on) picture.setImageResource(R.drawable.ic_disc)
    }
}

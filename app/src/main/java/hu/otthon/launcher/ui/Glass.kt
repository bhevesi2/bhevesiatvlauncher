package hu.otthon.launcher.ui

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.SurfaceView
import android.view.TextureView
import android.view.View
import android.view.ViewGroup
import hu.otthon.launcher.base.Bg
import hu.otthon.launcher.base.LowRam
import hu.otthon.launcher.scenery.Backdrop

/**
 * The glass of the Magnus apps for a panel of the launcher, as much of it as the TV can take
 * ([LowRam.tier]):
 *
 *  - high: what is really on the screen behind the panel, blurred;
 *  - medium: only the picture in the background, blurred, and kept for the next time;
 *  - low: no picture, a solid panel with the same edge and light.
 *
 * The blur is made once, on a copy an eighth the size of the screen, never while something moves.
 */
object Glass {
    private const val W = 240
    private const val H = 135

    private var keptOf: Any? = null
    private var kept: Bitmap? = null

    init {
        LowRam.register(alsoWhenLow = true) { keptOf = null; kept = null }
    }

    /** The corners of every glass panel, in dp. */
    const val RADIUS = 18f
    /** The depth ([GlassDrawable.depth]) of a large panel: long lists of words, or a chart, stand on it. */
    const val DEEP = 0xCA

    /**
     * Makes [panel], one that floats over the screen of [act], of glass: every menu, chooser and
     * form. It is solid where there is nothing that stands still behind it (a film, a game).
     */
    fun under(panel: View, act: Activity) {
        val glass = GlassDrawable(panel, act.dp(RADIUS).toFloat())
        panel.background = glass
        if (LowRam.tier == LowRam.HIGH) panel.elevation = act.dp(RADIUS).toFloat()
        val picture = pictureOf(act) ?: return
        behind(glass, act, picture, (picture as? Backdrop)?.shown)
    }

    /** The background of [act]'s screen; null: none, or one that moves. */
    private fun pictureOf(act: Activity): View? =
        if (act is HasPicture) act.picture else act.window?.peekDecorView()?.let(::backdropIn)

    private fun backdropIn(v: View): Backdrop? {
        if (v is Backdrop) return v
        if (v is ViewGroup) for (i in 0 until v.childCount) backdropIn(v.getChildAt(i))?.let { return it }
        return null
    }

    /** True while a video is shown in [v]: a still copy of it would be wrong a moment later. */
    fun moving(v: View): Boolean = v.visibility == View.VISIBLE &&
        (v is SurfaceView || v is TextureView || v is ViewGroup && (0 until v.childCount).any { moving(v.getChildAt(it)) })

    /**
     * Glass that is part of a page itself: [glass] shows the blurred [backdrop] alone, without the
     * page that stands on it, and follows it when it changes.
     */
    fun follow(backdrop: Backdrop, glass: List<GlassDrawable>) {
        if (LowRam.tier == LowRam.LOW) return
        var gen = 0
        backdrop.onSettled = {
            val g = ++gen
            copy(backdrop, backdrop.shown) { b -> if (g == gen) glass.forEach { it.picture = b } }
        }
    }

    /**
     * Gives [glass] what is behind it in the window of [act]. [picture]: the background alone, for
     * a TV of the medium tier; [key] says which picture that is (the same key: the copy made
     * before serves again).
     */
    fun behind(glass: GlassDrawable, act: Activity, picture: View?, key: Any?) {
        when (LowRam.tier) {
            LowRam.HIGH -> screen(act) { b -> if (b != null) glass.picture = b else background(glass, picture, key) }
            LowRam.MEDIUM -> background(glass, picture, key)
        }
    }

    private fun screen(act: Activity, done: (Bitmap?) -> Unit) {
        val b = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
        try {
            PixelCopy.request(act.window, null, b, { r -> done(if (r == PixelCopy.SUCCESS) b.also(::blur) else null) }, Handler(Looper.getMainLooper()))
        } catch (e: Exception) {
            // the window has nothing to copy (not drawn yet, or going)
            done(null)
        }
    }

    private fun background(glass: GlassDrawable, picture: View?, key: Any?) {
        if (picture?.visibility != View.VISIBLE) return
        copy(picture ?: return, key) { glass.picture = it }
    }

    /** A blurred copy of [picture], a view; [done] on the main thread, at once when it is the kept one. */
    fun copy(picture: View, key: Any?, done: (Bitmap) -> Unit) {
        val old = kept
        if (key != null && key == keptOf && old != null) { done(old); return }
        if (picture.width == 0 || picture.height == 0) {
            // not laid out yet (a slow start): as soon as it is, or there would be no glass until the next change
            picture.addOnLayoutChangeListener(object : View.OnLayoutChangeListener {
                override fun onLayoutChange(v: View, l: Int, t: Int, r: Int, b: Int, ol: Int, ot: Int, or: Int, ob: Int) {
                    if (r <= l || b <= t) return
                    v.removeOnLayoutChangeListener(this)
                    // its own parts are laid out, and it is drawn, by then
                    v.post { copy(v, key, done) }
                }
            })
            return
        }
        val b = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
        try {
            val c = Canvas(b)
            c.scale(W / picture.width.toFloat(), H / picture.height.toFloat())
            picture.draw(c)
        } catch (e: Exception) {
            android.util.Log.w("Otthon", "no glass: the background could not be copied", e)
            return
        }
        Bg.run({ blur(b); true }) {
            if (it != true) return@run
            if (key != null) { keptOf = key; kept = b }
            done(b)
        }
    }

    /** Three soft passes each way: near enough to a real blur, and quick at this size. */
    internal fun blur(b: Bitmap) {
        val w = b.width
        val h = b.height
        var from = IntArray(w * h)
        var to = IntArray(w * h)
        b.getPixels(from, 0, w, 0, 0, w, h)
        repeat(3) {
            pass(from, to, w, h)
            pass(to, from, h, w)
        }
        b.setPixels(from, 0, w, 0, 0, w, h)
    }

    /** The mean of [R] pixels each side, along the rows of [a]; the result lies on its side in [out]. */
    private fun pass(a: IntArray, out: IntArray, w: Int, h: Int) {
        val n = 2 * R + 1
        for (y in 0 until h) {
            val row = y * w
            var r = 0; var g = 0; var bl = 0
            for (i in -R..R) {
                val p = a[row + i.coerceIn(0, w - 1)]
                r += p shr 16 and 255; g += p shr 8 and 255; bl += p and 255
            }
            for (x in 0 until w) {
                out[x * h + y] = (0xFF shl 24) or (r / n shl 16) or (g / n shl 8) or (bl / n)
                val on = a[row + minOf(x + R + 1, w - 1)]
                val off = a[row + maxOf(x - R, 0)]
                r += (on shr 16 and 255) - (off shr 16 and 255)
                g += (on shr 8 and 255) - (off shr 8 and 255)
                bl += (on and 255) - (off and 255)
            }
        }
    }

    private const val R = 5
}

/** A screen whose background is not a [Backdrop]: the [picture] its glass panels stand on, null for a solid panel. */
interface HasPicture { val picture: View? }

/**
 * The panel itself, behind the contents of [host]: the blurred picture, the theme's colour over it,
 * a soft light from above and a fine edge. [plain]: a control right on the
 * picture ([Pane]): clearer, without the edge, and see-through instead of solid until there is a picture.
 */
class GlassDrawable(private val host: View, private val radius: Float, private val plain: Boolean = false) : Drawable() {
    var picture: Bitmap? = null
        set(v) {
            field = v
            still.shader = v?.let { BitmapShader(it, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP) }
            spot[0] = Int.MIN_VALUE
            // the cursor of the panel is drawn with its background, so the whole view
            host.invalidate()
            onChange?.invoke()
        }

    /** How much of the theme's colour lies on the picture, 0 to 255; null: as much as the tier asks for. */
    var depth: Int? = null
    /** Another outline than the rounded rectangle. */
    var shape: Path? = null
    /** Drawn by another view than [host]: told when it has to be drawn again. */
    var onChange: (() -> Unit)? = null

    private val still = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
        // livelier, as glass is, and darker, for the words
        colorFilter = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(1.45f); postConcat(ColorMatrix().apply { setScale(0.8f, 0.8f, 0.8f, 1f) }) })
    }
    private val tint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val light = Paint(Paint.ANTI_ALIAS_FLAG)
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = host.context.dp(1f).toFloat(); color = 0x24FFFFFF }
    private val box = RectF()
    private val rim = RectF()
    private val at = IntArray(2)
    private val spot = intArrayOf(Int.MIN_VALUE, 0)
    private val move = Matrix()

    override fun onBoundsChange(b: Rect) {
        box.set(b)
        rim.set(b)
        rim.inset(edge.strokeWidth / 2, edge.strokeWidth / 2)
        // a control has no edge: more light from above makes it a pane, on a dark picture too
        val control = plain && depth == null
        light.shader = LinearGradient(0f, box.top, 0f, box.bottom, if (control) 0x38FFFFFF else 0x17FFFFFF, if (control) 0x0CFFFFFF else 0x05FFFFFF, Shader.TileMode.CLAMP)
    }

    /** Drawn again where the control is now. */
    fun again() {
        spot[0] = Int.MIN_VALUE
        host.invalidate()
        onChange?.invoke()
    }

    /** Before a frame: again, if the control has moved sideways since it was drawn. */
    fun moved() {
        if (picture == null || spot[0] == Int.MIN_VALUE || host.background !== this) return
        host.getLocationOnScreen(at)
        if (at[0] != spot[0]) host.invalidate()
    }

    /** The picture stands still behind the panel, wherever that is. */
    private fun place(p: Bitmap) {
        host.getLocationOnScreen(at)
        if (at[0] == spot[0] && at[1] == spot[1]) return
        at.copyInto(spot)
        val screen = host.resources.displayMetrics
        move.setScale(screen.widthPixels / p.width.toFloat(), screen.heightPixels / p.height.toFloat())
        move.postTranslate(-at[0].toFloat(), -at[1].toFloat())
        still.shader.setLocalMatrix(move)
    }

    override fun draw(c: Canvas) {
        val p = picture
        val solid = Skin.now.panel
        if (p != null) {
            place(p)
            fill(c, still)
        }
        val part = when {
            plain -> if (p == null) Pane.DARK else if (depth != null) depth!! else if (LowRam.tier == LowRam.HIGH) 0x55 else 0x78
            p == null -> 0xFF
            depth != null -> depth!!
            else -> if (LowRam.tier == LowRam.HIGH) 0x80 else 0xB3
        }
        tint.color = solid and 0xFFFFFF or (part shl 24)
        fill(c, tint)
        fill(c, light)
        if (!plain) c.drawRoundRect(rim, radius, radius, edge)
    }

    private fun fill(c: Canvas, p: Paint) {
        val s = shape
        if (s != null) c.drawPath(s, p) else c.drawRoundRect(box, radius, radius, p)
    }

    override fun getOutline(o: Outline) = o.setRoundRect(bounds, radius)
    override fun setAlpha(a: Int) {}
    override fun setColorFilter(f: ColorFilter?) {}
    @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.TRANSLUCENT
}

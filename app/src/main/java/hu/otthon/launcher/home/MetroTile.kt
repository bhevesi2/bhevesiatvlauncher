package hu.otthon.launcher.home

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.animation.AccelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import hu.otthon.launcher.apps.AppEntry
import hu.otthon.launcher.base.LowRam
import hu.otthon.launcher.base.Motion
import hu.otthon.launcher.core.Metro
import hu.otthon.launcher.ui.C
import hu.otthon.launcher.ui.Look
import hu.otthon.launcher.ui.dp
import hu.otthon.launcher.ui.label

/** One side of a tile: what it shows until it turns. */
class Face(
    /** What the tile is: in its bottom corner, on every side. */
    val name: String,
    val icon: Int = 0,
    /** A number or a short word, large. */
    val big: String = "",
    val title: String = "",
    val sub: String = "",
    /** 0 to 1; below 0: no line. */
    val progress: Float = -1f,
    /** An app's own banner, over the whole tile when that is wide and low. */
    val banner: Drawable? = null,
    /** A folder's apps. */
    val icons: List<Drawable> = emptyList(),
    /** A square picture beside the words (a cover), not behind them; on wide tiles. */
    val beside: Boolean = false,
    /** Which picture it is: the same one is not fetched again. */
    val key: String = "",
    /** Fetches the picture, so many pixels wide; null when there is none. */
    val load: ((width: Int, done: (Bitmap?) -> Unit) -> Unit)? = null,
)

/**
 * A tile of the Metro wall: square corners, white words on its colour. It may have several sides
 * ([faces]) and turns to the next one when it is told to ([turn]): over, as a card, or on a weaker
 * TV by a plain change. Under the cursor it has a white frame.
 */
class MetroTile(ctx: Context, val id: String, var size: Metro.Size, private val colour: Int, private val seeThrough: Boolean) : FrameLayout(ctx) {
    /** The app it opens, for the background that follows the cursor. */
    var app: AppEntry? = null
    private var front = Side(ctx)
    private var back = Side(ctx).apply { visibility = INVISIBLE }
    private val frame = Frame()
    private var faces: List<Face> = emptyList()
    private var at = 0
    private var turning = false

    init {
        isFocusable = true
        isClickable = true
        isLongClickable = true
        defaultFocusHighlightEnabled = false
        addView(back, LayoutParams(-1, -1))
        addView(front, LayoutParams(-1, -1))
        foreground = frame
        setOnFocusChangeListener { _, _ -> mark() }
    }

    /** It is being moved: a yellow frame. */
    var carried = false
        set(v) { field = v; mark() }

    private fun mark() {
        frame.colour = if (carried) CARRIED else if (isFocused) C.LIGHT else 0
        // over its neighbours while it is larger
        translationZ = if (isFocused || carried) 1f else 0f
        Look.grow(this, isFocused || carried, GROW)
        invalidate()
    }

    fun show(list: List<Face>) {
        val same = list.size == faces.size && list.indices.all { list[it].key == faces[it].key }
        faces = list
        if (list.isEmpty()) return
        if (!same) at = 0
        at = at.coerceAtMost(list.size - 1)
        contentDescription = list[0].run { listOf(name, title, big).filter { it.isNotBlank() }.joinToString(": ") }
        if (!turning) front.fill(list[at])
    }

    /** The same side again, its picture fetched anew (a camera), or made for another size. */
    fun again(fresh: Boolean = true) {
        if (fresh) front.picture = null
        faces.getOrNull(at)?.let { front.fill(it) }
    }

    val turns: Boolean get() = faces.size > 1 && size != Metro.Size.SMALL

    /** On to the next side, once its picture is here. */
    fun turn() {
        if (!turns || turning) return
        at = (at + 1) % faces.size
        val to = faces[at]
        turning = true
        var waiting = true
        fun go() {
            if (!waiting) return
            waiting = false
            if (!isAttachedToWindow) { swap(); return }
            flip()
        }
        back.fill(to) { go() }
        // a picture that does not come: nothing turns, and the next side has its turn later
        postDelayed({ if (waiting) { waiting = false; turning = false } }, WAIT)
    }

    private fun flip() {
        if (Motion.level != Motion.FULL || LowRam.tier == LowRam.LOW) { swap(); return }
        val far = resources.displayMetrics.density * 8000
        front.cameraDistance = far
        back.cameraDistance = far
        val old = front
        old.animate().rotationX(90f).setDuration(HALF).setInterpolator(AccelerateInterpolator()).withEndAction {
            swap()
            front.rotationX = -90f
            front.animate().rotationX(0f).setDuration(HALF).setInterpolator(DecelerateInterpolator()).start()
        }.start()
    }

    private fun swap() {
        val old = front
        front = back
        back = old
        front.visibility = VISIBLE
        old.visibility = INVISIBLE
        old.rotationX = 0f
        // the side away from us keeps no picture in the memory
        old.clear()
        turning = false
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        for (s in listOf(front, back)) { s.animate().cancel(); s.rotationX = 0f }
        turning = false
    }

    override fun hasOverlappingRendering() = false

    private inner class Side(ctx: Context) : FrameLayout(ctx) {
        private val image = ImageView(ctx).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        private val shade = View(ctx).apply {
            background = GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP, intArrayOf(0xE6000000.toInt(), 0x8C000000.toInt(), 0))
        }
        private val middle = LinearLayout(ctx).apply { gravity = Gravity.CENTER }
        private val big = words(28f, light = true)
        private val name = words(12f)
        private val title = words(14f, bold = true)
        private val sub = words(12f)
        private val column = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        private val line = Line()
        /** The picture that is on it ([Face.key]). */
        var picture: String? = null
        private var asked = 0

        private fun words(sp: Float, bold: Boolean = false, light: Boolean = false): TextView =
            context.label("", sp, WHITE, bold, light).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }

        init {
            background = ColorDrawable(if (seeThrough) colour and 0xFFFFFF or (0xAD shl 24) else colour)
            addView(image, LayoutParams(-1, -1))
            addView(shade, LayoutParams(-1, -1, Gravity.BOTTOM))
            addView(middle, LayoutParams(-1, -1))
            addView(big, LayoutParams(-2, -2))
            for (t in listOf(title, sub, name)) column.addView(t, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ctx.dp(2f) })
            addView(column, LayoutParams(-1, -2, Gravity.BOTTOM))
            addView(View(ctx).apply { background = line }, LayoutParams(-1, ctx.dp(3f), Gravity.BOTTOM))
        }

        fun clear() {
            asked++
            picture = null
            image.setImageDrawable(null)
        }

        /** [ready]: everything is on it, its picture too. */
        fun fill(f: Face, ready: () -> Unit = {}) {
            val small = size == Metro.Size.SMALL
            val low = size.h == 1
            val wide = size == Metro.Size.WIDE
            val pad = context.dp(if (small) 7f else 10f)
            val photo = f.load != null && !small
            val beside = photo && f.beside && wide
            val covered = f.banner != null && low && !small
            name.text = f.name
            title.text = f.title
            sub.text = f.sub
            big.text = f.big
            title.textSize = if (wide) 18f else 14f
            title.maxLines = if (low) 1 else 2
            // a small or a low tile has room for one line: what it is, or what it says
            title.visibility = show(f.title.isNotBlank() && !small)
            sub.visibility = show(f.sub.isNotBlank() && !small && (!low || f.title.isBlank()))
            name.visibility = show(!covered && (!low || small || f.title.isBlank()))
            big.visibility = show(f.big.isNotBlank())
            big.setTextSize(TypedValue.COMPLEX_UNIT_SP, if (small) fit(f.big) else if (low) 26f else 44f)
            (big.layoutParams as LayoutParams).apply { leftMargin = pad; topMargin = if (small) context.dp(12f) else pad; rightMargin = pad }
            val left = if (beside) context.dp(Metro.Size.WIDE.h * MetroHome.UNIT + MetroHome.GAP) else 0
            (column.layoutParams as LayoutParams).leftMargin = left
            column.setPadding(pad, 0, pad, context.dp(if (small) 6f else 8f) + if (f.progress >= 0f) context.dp(4f) else 0)
            line.part = f.progress
            line.from = left
            line.invalidateSelf()
            (image.layoutParams as LayoutParams).width = if (beside) left else -1
            image.visibility = show(photo)

            middle.removeAllViews()
            if (f.banner != null) middle.addView(ImageView(context).apply {
                setImageDrawable(f.banner.constantState?.newDrawable() ?: f.banner)
                scaleType = if (covered) ImageView.ScaleType.CENTER_CROP else ImageView.ScaleType.FIT_CENTER
            }, LinearLayout.LayoutParams(-1, -1))
            val some = f.icons.take(if (small) 1 else if (low) 3 else 4)
            val one = context.dp(if (some.size == 1) ICON.getValue(size) else if (low) 28f else 30f)
            for (d in some) middle.addView(ImageView(context).apply { setImageDrawable(d) },
                LinearLayout.LayoutParams(one, one).apply { val g = context.dp(3f); setMargins(g, g, g, g) })
            // where a number stands, the sign goes to the other corner
            val corner = f.big.isNotBlank()
            if (f.icon != 0 && !(small && corner)) {
                val s = context.dp(if (corner) ICON.getValue(size) * 0.7f else ICON.getValue(size))
                middle.addView(ImageView(context).apply { setImageResource(f.icon); setColorFilter(WHITE) }, LinearLayout.LayoutParams(s, s))
            }
            middle.gravity = if (corner) Gravity.TOP or Gravity.END else Gravity.CENTER
            val under = if (covered) 0 else if (corner) pad else context.dp(if (f.title.isNotBlank() && !small) 44f else 18f)
            val around = if (corner) pad else if (f.banner != null && !covered) context.dp(if (small) 6f else 14f) else 0
            middle.setPadding(around, if (corner) pad else around, around, under)
            requestLayout()

            val load = f.load
            val key = f.key
            val a = ++asked
            if (load == null || small) {
                picture = null
                image.setImageDrawable(null)
                over(false)
                ready()
                return
            }
            if (picture == key && image.drawable != null) { over(!beside); ready(); return }
            if (picture != null && picture != key) { image.setImageDrawable(null); over(false) }
            val px = context.dp(if (beside) 176f else size.w * (MetroHome.UNIT + MetroHome.GAP))
            load(px) { b ->
                if (a != asked) return@load
                if (b != null) { picture = key; image.setImageBitmap(b) }
                over(image.drawable != null && !beside)
                ready()
            }
        }

        /** There is a picture behind the words: the dark under them, and no sign over it. */
        private fun over(on: Boolean) {
            shade.visibility = show(on)
            middle.visibility = show(!on && !(image.drawable != null))
        }

        private fun show(yes: Boolean) = if (yes) VISIBLE else GONE

        /** So large that it fits beside the edges of a small tile. */
        private fun fit(s: String): Float {
            val room = context.dp(MetroHome.UNIT - 14f).toFloat()
            var sp = 24f
            while (sp > 12f) {
                big.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
                if (big.paint.measureText(s) <= room) break
                sp -= 1f
            }
            return sp
        }
    }

    /** How far a film or a song is. */
    private class Line : Drawable() {
        var part = -1f
        var from = 0
        private val paint = Paint()
        override fun draw(c: Canvas) {
            if (part < 0f) return
            val b = bounds
            paint.color = 0x4DFFFFFF
            c.drawRect(b.left + from.toFloat(), b.top.toFloat(), b.right.toFloat(), b.bottom.toFloat(), paint)
            paint.color = WHITE
            c.drawRect(b.left + from.toFloat(), b.top.toFloat(), b.left + from + (b.width() - from) * part.coerceIn(0f, 1f), b.bottom.toFloat(), paint)
        }
        override fun setAlpha(a: Int) {}
        override fun setColorFilter(f: ColorFilter?) {}
        @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.TRANSLUCENT
    }

    private inner class Frame : Drawable() {
        var colour = 0
        private val w = context.dp(3f).toFloat()
        private val paint = Paint().apply { style = Paint.Style.STROKE; strokeWidth = w }
        override fun draw(c: Canvas) {
            if (colour == 0) return
            paint.color = colour
            val b = bounds
            c.drawRect(b.left + w / 2, b.top + w / 2, b.right - w / 2, b.bottom - w / 2, paint)
        }
        override fun setAlpha(a: Int) {}
        override fun setColorFilter(f: ColorFilter?) {}
        @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.TRANSLUCENT
    }

    companion object {
        const val GROW = 1.045f
        const val WHITE = 0xFFFFFFFF.toInt()
        private const val CARRIED = 0xFFFFD21F.toInt()
        private const val HALF = 230L
        private const val WAIT = 8000L
        private val ICON = mapOf(Metro.Size.SMALL to 28f, Metro.Size.BANNER to 32f, Metro.Size.MEDIUM to 52f, Metro.Size.WIDE to 56f)
    }
}

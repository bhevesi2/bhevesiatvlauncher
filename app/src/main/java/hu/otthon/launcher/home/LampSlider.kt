package hu.otthon.launcher.home

import android.content.Context
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.os.SystemClock
import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.widget.ImageView
import android.widget.LinearLayout
import hu.otthon.launcher.R
import hu.otthon.launcher.core.RoomLights
import hu.otthon.launcher.ui.C
import hu.otthon.launcher.ui.FocusGlide
import hu.otthon.launcher.ui.dp
import hu.otthon.launcher.ui.label

/**
 * A lamp as a slider: filled with warm light as far as it is bright. ◀ ▶ set the brightness where
 * it stands, OK switches it. What is shown changes at once; [onSet] is told when the presses have
 * stopped for a moment, so a held button does not flood Home Assistant.
 */
class LampSlider(ctx: Context, name: String, private val dims: Boolean) : LinearLayout(ctx) {
    /** The new brightness and by how much it changed. */
    var onSet: (pct: Int, by: Int) -> Unit = { _, _ -> }
    var pct = 0
        private set

    private val value = ctx.label("", 13f, C.TEXT).apply { maxLines = 1 }
    private val fill = Fill()
    private val radius = ctx.dp(QuickLook.RADIUS).toFloat()
    private var words: (Int) -> String = { if (it == 0) "Off" else if (dims) "$it%" else "On" }
    private var told = 0
    private var changedAt = 0L
    private val send = Runnable { flush() }

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        isFocusable = true
        isClickable = true
        setPadding(ctx.dp(12f), 0, ctx.dp(14f), 0)
        addView(ImageView(ctx).apply { setImageResource(R.drawable.ic_bulb); setColorFilter(C.TEXT) }, LayoutParams(ctx.dp(18f), ctx.dp(18f)))
        addView(ctx.label(name, 13f, C.TEXT).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END },
            LayoutParams(0, -2, 1f).apply { leftMargin = ctx.dp(9f); rightMargin = ctx.dp(8f) })
        addView(value)
        background = fill
        FocusGlide.shape(this, radius)
        FocusGlide.glow(this, lights = false)
    }

    /**
     * What Home Assistant says, asked at [askedAt]; an answer from before the last press (or while
     * the lamp is still getting there) is not taken, or the slider would jump back.
     */
    fun show(now: Int, askedAt: Long = SystemClock.elapsedRealtime(), text: ((Int) -> String)? = null) {
        if (changedAt != 0L && askedAt < changedAt + SETTLE) return
        text?.let { words = it }
        pct = now
        told = now
        paint()
    }

    /** Shown before the answer comes: the lamp was just switched. */
    fun expect(now: Int) {
        removeCallbacks(send)
        pct = now
        told = now
        changedAt = SystemClock.elapsedRealtime()
        paint()
    }

    private fun paint() {
        value.text = words(pct)
        fill.share = pct / 100f
        fill.invalidateSelf()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode != KeyEvent.KEYCODE_DPAD_LEFT && keyCode != KeyEvent.KEYCODE_DPAD_RIGHT) return super.onKeyDown(keyCode, event)
        val next = RoomLights.step(pct, keyCode == KeyEvent.KEYCODE_DPAD_RIGHT, dims, event.repeatCount > 5)
        if (next != pct) {
            pct = next
            changedAt = SystemClock.elapsedRealtime()
            paint()
            removeCallbacks(send)
            postDelayed(send, PAUSE)
        }
        return true
    }

    private fun flush() {
        removeCallbacks(send)
        if (pct == told) return
        val by = pct - told
        told = pct
        changedAt = SystemClock.elapsedRealtime()
        onSet(pct, by)
    }

    /** The panel closed right after a press: the brightness still goes out. */
    override fun onDetachedFromWindow() {
        flush()
        super.onDetachedFromWindow()
    }

    private inner class Fill : Drawable() {
        var share = 0f
        private val base = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = QuickLook.PART }
        private val light = Paint(Paint.ANTI_ALIAS_FLAG)
        private val all = RectF()
        private val clip = Path()

        override fun onBoundsChange(b: android.graphics.Rect) {
            all.set(b)
            clip.rewind()
            clip.addRoundRect(all, radius, radius, Path.Direction.CW)
            light.shader = LinearGradient(all.left, 0f, all.right.coerceAtLeast(all.left + 1f), 0f, QuickLook.LAMP_DEEP, QuickLook.LAMP, Shader.TileMode.CLAMP)
        }

        override fun draw(c: Canvas) {
            c.drawRoundRect(all, radius, radius, base)
            if (share <= 0f) return
            c.save()
            c.clipPath(clip)
            c.drawRect(all.left, all.top, all.left + all.width() * share, all.bottom, light)
            c.restore()
        }

        override fun setAlpha(alpha: Int) {}
        override fun setColorFilter(f: ColorFilter?) {}
        @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.TRANSLUCENT
    }

    private companion object {
        const val PAUSE = 250L
        /** A lamp fades to its new brightness; what it says meanwhile is on the way there. */
        const val SETTLE = 1500L
    }
}

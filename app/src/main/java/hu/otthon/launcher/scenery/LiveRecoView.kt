package hu.otthon.launcher.scenery

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.Shader
import android.view.View
import hu.otthon.launcher.core.Ambient
import hu.otthon.launcher.base.Bg
import hu.otthon.launcher.base.Config
import hu.otthon.launcher.base.Guard
import hu.otthon.launcher.base.LowRam
import hu.otthon.launcher.base.Motion
import hu.otthon.launcher.core.Vivid

/**
 * The "Live recommendations" background ([Ambient]): the dark gradient, the glow in a colour, and
 * a picture at the top right fading into the dark. A picture is made once, faded edges and all,
 * when it arrives (in the background), so every frame only puts two bitmaps and two gradients on
 * the screen. Away from the home screen it is the dark gradient alone.
 */
class LiveRecoView(ctx: Context) : View(ctx) {
    private val basePaint = Paint()
    private val glowPaint = Paint()
    private val picPaint = Paint(Paint.FILTER_BITMAP_FLAG)

    /** The glow's colour, and how strong it is (0..1), each fading from what it was. */
    private var glowFrom = 0
    private var glowTo = 0
    private var glowMix = 1f
    private var strengthFrom = 0f
    private var strengthTo = 0f
    private var glowAnim: ValueAnimator? = null

    private class Pic(val bmp: Bitmap, val left: Float, val top: Float, val scale: Float, val color: Int?)

    private var front: Pic? = null
    private var back: Pic? = null
    private var frontAlpha = 0f
    /** How visible the picture fading out was when the new one started (it fades from there). */
    private var backStart = 1f
    private var picAnim: ValueAnimator? = null
    private var gen = 0

    private val lite = LowRam.lite

    /** Told when a new picture or glow stands still. */
    var onStill: (() -> Unit)? = null

    /** The colour of the picture on screen now, when it has one; else the colour asked for. */
    val shownColor: Int get() = front?.color ?: glowTo

    init {
        // a background takes no focus and no touch
        isFocusable = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    private fun ms(full: Long) = when (Motion.level) {
        Motion.FULL -> full
        else -> 0L
    }

    /** The glow turns to [color] at [strength] (0: none), over [fade] ms, starting after [delay] ms. */
    fun glow(color: Int, strength: Float, fade: Long = Ambient.FADE_MS, delay: Long = 0L) {
        glowAnim?.cancel()
        val now = currentGlow()
        val nowStrength = currentStrength()
        glowFrom = if (nowStrength <= 0.01f) color else now
        strengthFrom = nowStrength
        glowTo = color
        strengthTo = strength.coerceIn(0f, 1f)
        val d = ms(fade)
        if (d <= 0L && delay <= 0L) {
            glowMix = 1f
            invalidate()
            onStill?.invoke()
            return
        }
        glowMix = 0f
        glowAnim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = d
            startDelay = delay
            addUpdateListener { glowMix = it.animatedValue as Float; invalidate(); if (glowMix == 1f) onStill?.invoke() }
            start()
        }
    }

    private fun currentGlow() = Vivid.mix(glowFrom, glowTo, glowMix)
    private fun currentStrength() = strengthFrom + (strengthTo - strengthFrom) * glowMix

    /**
     * Shows [src] (placed by its own shape) instead of the picture on screen, fading; null
     * fades the picture out. [done] hears the new picture's own colour once it is on screen.
     */
    fun picture(src: Bitmap?, done: ((Int?) -> Unit)? = null) {
        val g = ++gen
        if (src == null || width == 0 || height == 0) {
            swapTo(null)
            return
        }
        val w = width
        val h = height
        // on the slower threads: Home Assistant's calls do not wait for a picture
        Bg.slow({ compose(src, w, h) }) { pic ->
            if (g != gen || pic == null) return@slow
            swapTo(pic)
            done?.invoke(pic.color)
        }
    }

    private fun swapTo(pic: Pic?) {
        // a fade cut short ends here, not in its own listener (which would drop what is still on screen)
        val old = picAnim
        picAnim = null
        old?.cancel()
        if (pic == null && front == null && back == null) return
        // what is most visible now fades out, from where it is, as the new one fades in
        val frontSeen = if (front != null) frontAlpha else 0f
        val backSeen = if (back != null) backStart * (1f - frontAlpha) else 0f
        if (frontSeen >= backSeen) {
            back = front
            backStart = frontSeen
        } else {
            backStart = backSeen
        }
        if (backStart <= 0.01f) back = null
        front = pic
        frontAlpha = 0f
        val d = ms(Ambient.FADE_MS)
        if (d == 0L) {
            frontAlpha = 1f
            back = null
            if (pic == null) front = null
            invalidate()
            onStill?.invoke()
            return
        }
        picAnim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = d
            addUpdateListener { frontAlpha = it.animatedValue as Float; invalidate() }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    if (picAnim !== animation) return
                    picAnim = null
                    // what faded out is no longer drawn, and its memory goes
                    back = null
                    if (pic == null) front = null
                    invalidate()
                    onStill?.invoke()
                }
            })
            start()
        }
    }

    /** A picture still being made will not come up: the focus has moved on. What is on screen stays. */
    fun cancelPending() {
        gen++
    }

    /** Lets go of the pictures (the home screen behind another, or memory short); the glow stays. */
    fun clear() {
        gen++
        val old = picAnim
        picAnim = null
        old?.cancel()
        front = null
        back = null
        frontAlpha = 0f
        invalidate()
    }

    /**
     * The picture cut to its place, its left and bottom fading out, at full size (three quarters on
     * a weak TV, drawn back up), with its colour. Background thread.
     */
    private fun compose(src: Bitmap, w: Int, h: Int): Pic? = try {
        // the picture's own shape: an app may say 16:9 and send a poster
        val aspect = src.width.toFloat() / src.height.coerceAtLeast(1)
        val r = Ambient.place(w, h, aspect)
        val scale = if (lite) 0.75f else 1f
        val cw = ((r[6] - r[4]) * scale).toInt().coerceAtLeast(1)
        val ch = ((r[7] - r[5]) * scale).toInt().coerceAtLeast(1)
        val out = Bitmap.createBitmap(cw, ch, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        c.scale(scale, scale)
        c.translate(-r[4].toFloat(), -r[5].toFloat())
        c.drawBitmap(src, null, Rect(r[0], r[1], r[2], r[3]), Paint(Paint.FILTER_BITMAP_FLAG))
        c.setMatrix(null)
        val (left, bottom) = Ambient.fades(aspect)
        val mask = Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN) }
        mask.shader = LinearGradient(0f, 0f, cw * left, 0f, 0x00000000, 0xFF000000.toInt(), Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, cw.toFloat(), ch.toFloat(), mask)
        mask.shader = LinearGradient(0f, ch * (1f - bottom), 0f, ch.toFloat(), 0xFF000000.toInt(), 0x00000000, Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, cw.toFloat(), ch.toFloat(), mask)
        val small = Bitmap.createScaledBitmap(src, 24, 14, true)
        val px = IntArray(24 * 14)
        small.getPixels(px, 0, 24, 0, 0, 24, 14)
        if (small !== src) small.recycle()
        Pic(out, r[4].toFloat(), r[5].toFloat(), 1f / scale, Vivid.of(px))
    } catch (e: OutOfMemoryError) {
        LowRam.trim(android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW)
        null
    } catch (e: Exception) {
        null
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        basePaint.shader = LinearGradient(0f, 0f, w * 0.3f, h.toFloat(), Ambient.BASE_TOP, Ambient.BASE_BOTTOM, Shader.TileMode.CLAMP)
        glowKey = 0L
    }

    private var glowKey = 0L

    // a background or a clock that cannot be drawn steps aside; the screen goes on without it
    override fun onDraw(canvas: Canvas) {
        if (!Guard.draw("LiveRecoView", canvas) { drawUnguarded(canvas) }) post { visibility = GONE }
    }

    private fun drawUnguarded(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        canvas.drawRect(0f, 0f, w, h, basePaint)
        val strength = currentStrength()
        if (strength > 0.01f) {
            val color = currentGlow()
            // a new gradient only when the colour or its strength changed
            val key = (color.toLong() shl 8) or (strength * 255).toLong()
            if (key != glowKey) {
                glowKey = key
                val core = Vivid.alpha(Vivid.dim(color, 0.62f), 0.78f * strength)
                val mid = Vivid.alpha(Vivid.dim(color, 0.42f), 0.38f * strength)
                glowPaint.shader = RadialGradient(w * 0.8f, h * 0.12f, w * 0.85f, intArrayOf(core, mid, 0), floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP)
            }
            canvas.drawRect(0f, 0f, w, h, glowPaint)
        }
        back?.let { draw(canvas, it, backStart * (1f - frontAlpha)) }
        front?.let { draw(canvas, it, frontAlpha) }
    }

    private fun draw(canvas: Canvas, p: Pic, alpha: Float) {
        if (alpha <= 0f) return
        picPaint.alpha = (alpha * 255).toInt()
        canvas.save()
        canvas.translate(p.left, p.top)
        if (p.scale != 1f) canvas.scale(p.scale, p.scale)
        canvas.drawBitmap(p.bmp, 0f, 0f, picPaint)
        canvas.restore()
    }
}

package hu.otthon.launcher.home

import hu.otthon.launcher.ui.C

/** The dot in the corner of a round button. */
internal class UpdateDot(private val r: Float, private val inset: Float) : android.graphics.drawable.Drawable() {
    private val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = C.ACCENT }

    override fun draw(c: android.graphics.Canvas) {
        val b = bounds
        c.drawCircle(b.right - inset - r, b.top + inset + r, r, p)
    }

    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(colorFilter: android.graphics.ColorFilter?) {}
    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = android.graphics.PixelFormat.TRANSLUCENT
}

package hu.otthon.launcher.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.Rect
import android.graphics.drawable.Drawable
import hu.otthon.launcher.R

/** The launcher's mark as an icon: the house takes the icons' colour like any other, its door stays lit. */
class BrandMark(ctx: Context) : Drawable() {
    private val house = ctx.getDrawable(R.drawable.ic_atrium)!!.mutate()
    private val door = ctx.getDrawable(R.drawable.ic_atrium_door)!!.mutate().apply { setTint(AMBER) }
    private val size = ctx.dp(24f)

    override fun onBoundsChange(b: Rect) { house.bounds = b; door.bounds = b }
    override fun draw(c: Canvas) { house.draw(c); door.draw(c) }

    override fun setColorFilter(f: ColorFilter?) {
        house.colorFilter = f
        // a deeper amber on the cursor's light, where the icons turn dark
        door.setTint(if (f == ON_LIGHT) AMBER_ON_LIGHT else AMBER)
        invalidateSelf()
    }

    override fun setAlpha(a: Int) { house.alpha = a; door.alpha = a }
    override fun getIntrinsicWidth() = size
    override fun getIntrinsicHeight() = size
    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT

    companion object {
        const val AMBER = 0xFFE9A94B.toInt()
        private const val AMBER_ON_LIGHT = 0xFFC06F0C.toInt()
        /** What ImageView.setColorFilter(C.DARK) hands over. */
        private val ON_LIGHT = PorterDuffColorFilter(C.DARK, PorterDuff.Mode.SRC_ATOP)
    }
}

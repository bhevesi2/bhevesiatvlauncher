package hu.otthon.launcher.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.view.animation.PathInterpolator
import hu.otthon.launcher.base.Motion
import hu.otthon.launcher.ui.Reveal
import kotlin.math.PI
import kotlin.math.pow
import kotlin.math.sin

/**
 * The film library's curtain: red velvet with a gold hem, parting in the middle as the library is
 * entered. The cloth is painted once, small; each half is drawn as a mesh, so its folds gather and
 * its hem trails behind the rail, at the cost of two pictures a frame.
 */
class Curtain(ctx: Context) : Reveal(ctx, 350L, 1900L, PathInterpolator(0.42f, 0f, 0.3f, 1f)) {
    private val cloth = weave()
    private val mesh = FloatArray((COLS + 1) * (ROWS + 1) * 2)
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)

    init { isReady = false }

    override fun paint(c: Canvas) {
        half(c, left = true)
        half(c, left = false)
    }

    private fun half(c: Canvas, left: Boolean) {
        val w = width.toFloat()
        // a little over the middle, so no light comes through while it is closed
        val full = w / 2 + 2
        var i = 0
        for (r in 0..ROWS) {
            val v = r / ROWS.toFloat()
            // the rail pulls the top, the hem comes after it
            val p = (gone * (1 + LAG) - LAG * v.pow(1.6f)).coerceIn(0f, 1f)
            for (k in 0..COLS) {
                val u = k / COLS.toFloat()
                // half of the way the folds gather, half of it the cloth slides out
                val x = full * (u * (1 - p / 2) - p / 2)
                mesh[i++] = if (left) x else w - x
                mesh[i++] = v * height
            }
        }
        c.drawBitmapMesh(cloth, COLS, ROWS, mesh, 0, null, 0, paint)
    }

    companion object {
        private const val COLS = 8
        private const val ROWS = 10
        private const val LAG = 0.22f
        private const val W = 640
        private const val H = 270

        fun ifMoving(ctx: Context): Curtain? = if (Motion.level == Motion.OFF) null else Curtain(ctx)

        /** Half a curtain: uneven folds, darker towards the rail, a gold band above the hem. */
        private fun weave(): Bitmap {
            val px = IntArray(W * H)
            val fold = FloatArray(W) { x ->
                val u = x / W.toFloat()
                val s = 0.5f + 0.5f * sin(2 * PI * (9 * u + 0.16 * sin(2 * PI * 2.3 * u))).toFloat()
                // broad lit backs, narrow dark valleys
                0.2f + 0.8f * s.pow(0.8f)
            }
            for (y in 0 until H) {
                val v = y / H.toFloat()
                val gold = v in 0.935f..0.965f
                val depth = 0.62f + 0.38f * (v / 0.4f).coerceAtMost(1f)
                for (x in 0 until W) {
                    val l = fold[x] * depth
                    val r = if (gold) 226 * l else 158 * l
                    val g = if (gold) 160 * l else 18 * l
                    val b = if (gold) 66 * l else 30 * l
                    px[y * W + x] = (0xFF shl 24) or (r.toInt() shl 16) or (g.toInt() shl 8) or b.toInt()
                }
            }
            return Bitmap.createBitmap(px, W, H, Bitmap.Config.ARGB_8888)
        }
    }
}

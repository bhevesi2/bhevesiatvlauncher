package hu.otthon.launcher.lovelace

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.text.TextPaint
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import hu.otthon.launcher.ui.dp

/** Sizes of the native dashboard: one grid row of Home Assistant's sections, and the gap between cards. */
object LoveSize {
    const val ROW = 46f
    const val GAP = 7f
    const val RADIUS = 10f
    const val GLASS = 0x17FFFFFF
}

/**
 * The grid of a section, as in Home Assistant: [columns] narrow columns (12 per section width),
 * rows of a fixed height; each card takes columns × rows cells, placed in the first free spot
 * from the top (dense). A card of automatic height takes as many rows as it needs.
 */
class GridFlow(ctx: Context, private val columns: Int) : ViewGroup(ctx) {
    class LP(val span: Int, val rows: Int) : ViewGroup.LayoutParams(-1, -2) {
        var cx = 0
        var cy = 0
        var cr = 1
    }

    private val row = ctx.dp(LoveSize.ROW)
    private val gap = ctx.dp(LoveSize.GAP)

    fun add(v: View, span: Int, rows: Int) = addView(v, LP(span.coerceIn(1, columns), rows))

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec) - paddingLeft - paddingRight
        val unit = (w - (columns - 1) * gap) / columns.toFloat()
        val taken = ArrayList<BooleanArray>()
        fun free(y: Int, x: Int, span: Int, rows: Int): Boolean {
            for (r in y until y + rows) {
                val line = taken.getOrNull(r) ?: continue
                for (c in x until x + span) if (line[c]) return false
            }
            return true
        }
        var bottom = 0
        for (i in 0 until childCount) {
            val v = getChildAt(i)
            if (v.visibility == View.GONE) continue
            val lp = v.layoutParams as LP
            val span = lp.span.coerceIn(1, columns)
            val cw = Math.round(span * unit + (span - 1) * gap)
            var rows = lp.rows
            if (rows <= 0) {
                v.measure(MeasureSpec.makeMeasureSpec(cw, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
                rows = Math.max(1, Math.ceil((v.measuredHeight + gap).toDouble() / (row + gap)).toInt())
            }
            val ch = rows * row + (rows - 1) * gap
            v.measure(MeasureSpec.makeMeasureSpec(cw, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(ch, MeasureSpec.EXACTLY))
            var y = 0
            var placed = false
            while (!placed) {
                for (x in 0..columns - span) {
                    if (free(y, x, span, rows)) {
                        lp.cx = x
                        lp.cy = y
                        lp.cr = rows
                        placed = true
                        break
                    }
                }
                if (!placed) y++
            }
            while (taken.size < lp.cy + rows) taken.add(BooleanArray(columns))
            for (r in lp.cy until lp.cy + rows) for (c in lp.cx until lp.cx + span) taken[r][c] = true
            bottom = Math.max(bottom, lp.cy + rows)
        }
        val h = if (bottom == 0) 0 else bottom * (row + gap) - gap
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), h + paddingTop + paddingBottom)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val w = r - l - paddingLeft - paddingRight
        val unit = (w - (columns - 1) * gap) / columns.toFloat()
        for (i in 0 until childCount) {
            val v = getChildAt(i)
            if (v.visibility == View.GONE) continue
            val lp = v.layoutParams as LP
            val x = paddingLeft + Math.round(lp.cx * (unit + gap))
            val y = paddingTop + lp.cy * (row + gap)
            v.layout(x, y, x + v.measuredWidth, y + v.measuredHeight)
        }
    }

    override fun checkLayoutParams(p: ViewGroup.LayoutParams?) = p is LP
    override fun generateDefaultLayoutParams(): ViewGroup.LayoutParams = LP(columns, 0)
}

/**
 * Columns of blocks of any height (the sections of a view, the cards of a masonry view): each
 * block goes where the columns it spans are shortest, so the page fills evenly.
 */
class SkyLayout(ctx: Context, private val columns: Int, private val gapH: Int, private val gapV: Int) : ViewGroup(ctx) {
    class LP(val span: Int) : ViewGroup.LayoutParams(-1, -2) {
        var px = 0
        var py = 0
    }

    fun add(v: View, span: Int) = addView(v, LP(span.coerceIn(1, columns)))

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec) - paddingLeft - paddingRight
        val colW = (w - (columns - 1) * gapH) / columns.toFloat()
        val heights = IntArray(columns)
        for (i in 0 until childCount) {
            val v = getChildAt(i)
            if (v.visibility == View.GONE) continue
            val lp = v.layoutParams as LP
            val span = lp.span.coerceIn(1, columns)
            val cw = Math.round(span * colW + (span - 1) * gapH)
            v.measure(MeasureSpec.makeMeasureSpec(cw, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
            var best = 0
            var bestTop = Int.MAX_VALUE
            for (x in 0..columns - span) {
                var top = 0
                for (c in x until x + span) top = Math.max(top, heights[c])
                if (top < bestTop) {
                    bestTop = top
                    best = x
                }
            }
            lp.px = paddingLeft + Math.round(best * (colW + gapH))
            lp.py = paddingTop + bestTop
            for (c in best until best + span) heights[c] = bestTop + v.measuredHeight + gapV
        }
        val h = (heights.maxOrNull() ?: 0).let { if (it > 0) it - gapV else 0 }
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), h + paddingTop + paddingBottom)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        for (i in 0 until childCount) {
            val v = getChildAt(i)
            if (v.visibility == View.GONE) continue
            val lp = v.layoutParams as LP
            v.layout(lp.px, lp.py, lp.px + v.measuredWidth, lp.py + v.measuredHeight)
        }
    }

    override fun checkLayoutParams(p: ViewGroup.LayoutParams?) = p is LP
    override fun generateDefaultLayoutParams(): ViewGroup.LayoutParams = LP(1)
}

/** The classic grid card: [columns] equal cells, square ones when [square]. */
class EvenGrid(ctx: Context, private val columns: Int, private val square: Boolean) : ViewGroup(ctx) {
    private val gap = ctx.dp(LoveSize.GAP)

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val cw = (w - (columns - 1) * gap) / columns
        var y = 0
        var rowH = 0
        var col = 0
        for (i in 0 until childCount) {
            val v = getChildAt(i)
            if (v.visibility == View.GONE) continue
            if (square) v.measure(MeasureSpec.makeMeasureSpec(cw, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(cw, MeasureSpec.EXACTLY))
            else v.measure(MeasureSpec.makeMeasureSpec(cw, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
            rowH = Math.max(rowH, v.measuredHeight)
            col++
            if (col == columns) {
                y += rowH + gap
                rowH = 0
                col = 0
            }
        }
        if (col > 0) y += rowH else if (y > 0) y -= gap
        setMeasuredDimension(w, y)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val w = r - l
        val cw = (w - (columns - 1) * gap) / columns
        var y = 0
        var rowH = 0
        var col = 0
        for (i in 0 until childCount) {
            val v = getChildAt(i)
            if (v.visibility == View.GONE) continue
            val x = col * (cw + gap)
            v.layout(x, y, x + v.measuredWidth, y + v.measuredHeight)
            rowH = Math.max(rowH, v.measuredHeight)
            col++
            if (col == columns) {
                y += rowH + gap
                rowH = 0
                col = 0
            }
        }
    }
}

/** Chips and badges: a line of small things that wraps, centred or from the left. */
class FlowRow(ctx: Context, private val center: Boolean) : ViewGroup(ctx) {
    private val gap = ctx.dp(6f)

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        var x = 0
        var y = 0
        var rowH = 0
        for (i in 0 until childCount) {
            val v = getChildAt(i)
            if (v.visibility == View.GONE) continue
            v.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.AT_MOST), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
            if (x > 0 && x + v.measuredWidth > w) {
                x = 0
                y += rowH + gap
                rowH = 0
            }
            x += v.measuredWidth + gap
            rowH = Math.max(rowH, v.measuredHeight)
        }
        setMeasuredDimension(w, if (rowH == 0) 0 else y + rowH)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val w = r - l
        val lines = ArrayList<ArrayList<View>>()
        var line = ArrayList<View>()
        var x = 0
        for (i in 0 until childCount) {
            val v = getChildAt(i)
            if (v.visibility == View.GONE) continue
            if (x > 0 && x + v.measuredWidth > w) {
                lines.add(line)
                line = ArrayList()
                x = 0
            }
            line.add(v)
            x += v.measuredWidth + gap
        }
        if (line.isNotEmpty()) lines.add(line)
        var y = 0
        for (ln in lines) {
            val total = ln.sumOf { it.measuredWidth } + gap * (ln.size - 1)
            var cx = if (center) (w - total) / 2 else 0
            val h = ln.maxOf { it.measuredHeight }
            for (v in ln) {
                val top = y + (h - v.measuredHeight) / 2
                v.layout(cx, top, cx + v.measuredWidth, top + v.measuredHeight)
                cx += v.measuredWidth + gap
            }
            y += h + gap
        }
    }
}

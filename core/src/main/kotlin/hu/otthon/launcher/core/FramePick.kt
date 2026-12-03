package hu.otthon.launcher.core

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * A picture from a film's own frames, for the films no film database knows: where in the film to
 * look (past the opening, before the credits), which of the frames found shows most (not dark,
 * not flat: light, colour and detail), and how much of a frame is the black bars of a wide film.
 * Pixels are 0xAARRGGBB, as Android gives them; a small copy of the frame is enough.
 */
object FramePick {
    /** How many bytes of one film may be read for its picture, at most (the rest of the film is left alone). */
    const val BUDGET = 48L shl 20

    /** Where to look, in milliseconds: a few points between a sixth and two thirds of the film. */
    fun times(durationMs: Long): List<Long> =
        if (durationMs <= 0) listOf(60_000L, 300_000L)   // length unknown: a minute in, five minutes in
        else listOf(0.18, 0.3, 0.42, 0.55, 0.66).map { (durationMs * it).toLong() }

    private fun luma(p: Int) = (0.299 * ((p shr 16) and 0xFF) + 0.587 * ((p shr 8) and 0xFF) + 0.114 * (p and 0xFF)) / 255.0

    private fun saturation(p: Int): Double {
        val r = (p shr 16) and 0xFF; val g = (p shr 8) and 0xFF; val b = p and 0xFF
        val hi = max(r, max(g, b)); val lo = min(r, min(g, b))
        return if (hi == 0) 0.0 else (hi - lo).toDouble() / hi
    }

    private fun blackRow(px: IntArray, w: Int, y: Int): Boolean {
        var sum = 0.0
        for (x in 0 until w) {
            val l = luma(px[y * w + x])
            if (l > 0.12) return false
            sum += l
        }
        return sum / w < 0.06
    }

    /**
     * The black rows at the top and at the bottom (a wide film in a 16:9 frame): how many to cut
     * off each. A frame black all over (a fade) has no bars: it is simply a dark frame.
     */
    fun bars(px: IntArray, w: Int, h: Int): Pair<Int, Int> {
        if (w <= 0 || h <= 0) return 0 to 0
        val most = (h * 0.3).toInt()
        var top = 0
        while (top < most && blackRow(px, w, top)) top++
        var bottom = 0
        while (bottom < most && blackRow(px, w, h - 1 - bottom)) bottom++
        if (top == most && bottom == most && (most until h - most).all { blackRow(px, w, it) }) return 0 to 0
        return top to bottom
    }

    /**
     * How much a frame shows, the higher the better: contrast, detail and colour, kept from the
     * frames too dark or too bright to say anything (a fade, a night, a white title card).
     * [top] and [bottom] rows (the bars) are left out.
     */
    fun score(px: IntArray, w: Int, h: Int, top: Int = 0, bottom: Int = 0): Double {
        val y0 = top; val y1 = h - bottom
        if (w < 2 || y1 - y0 < 2) return 0.0
        var n = 0; var sum = 0.0; var sq = 0.0; var sat = 0.0; var detail = 0.0
        for (y in y0 until y1) for (x in 0 until w) {
            val p = px[y * w + x]
            val l = luma(p)
            sum += l; sq += l * l; sat += saturation(p); n++
            if (x + 1 < w) detail += abs(l - luma(px[y * w + x + 1]))
            if (y + 1 < y1) detail += abs(l - luma(px[(y + 1) * w + x]))
        }
        val mean = sum / n
        val spread = sqrt(max(0.0, sq / n - mean * mean))
        val colour = sat / n
        val fine = detail / (2.0 * n)
        val s = spread * 2.0 + colour * 0.6 + fine * 3.0 - abs(mean - 0.45) * 0.8
        // too dark or too bright: kept only when nothing better is found
        return if (mean < 0.1 || mean > 0.9) s * 0.1 - 1.0 else s
    }

    /** The best of the frames' scores: its index, or -1 when there are none. */
    fun best(scores: List<Double>): Int = if (scores.isEmpty()) -1 else scores.indices.maxByOrNull { scores[it] } ?: -1

    /** A film not made into a picture (it could not be read): tried again after this long, or when its file changes. */
    const val RETRY_MS = 30L * 24 * 3600_000L

    fun tryAgain(failedAt: Long, failedMtime: Long, mtimeNow: Long, now: Long): Boolean =
        mtimeNow != failedMtime || now - failedAt >= RETRY_MS
}

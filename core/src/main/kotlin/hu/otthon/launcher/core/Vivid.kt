package hu.otthon.launcher.core

/**
 * Colours worked out from a picture's pixels (ARGB ints), without Android: the most vivid colour
 * of an app's banner or of a programme's picture, and the darker shades of it a background glows in.
 */
object Vivid {
    /**
     * The most vivid colour of [px], made fully bright: the hues weighted by how saturated and
     * bright each pixel is, averaged round the colour wheel. Null for a grey picture.
     */
    fun of(px: IntArray): Int? {
        val hsv = FloatArray(3)
        var x = 0.0
        var y = 0.0
        var sat = 0.0
        var weight = 0.0
        for (c in px) {
            if ((c ushr 24) < 160) continue
            toHsv(c, hsv)
            if (hsv[2] < 0.2f || hsv[1] < 0.18f) continue
            val wgt = (hsv[1] * hsv[1] * hsv[2]).toDouble()
            val rad = Math.toRadians(hsv[0].toDouble())
            x += Math.cos(rad) * wgt
            y += Math.sin(rad) * wgt
            sat += hsv[1] * wgt
            weight += wgt
        }
        if (weight < px.size * 0.012) return null
        var hue = Math.toDegrees(Math.atan2(y, x)).toFloat()
        if (hue < 0) hue += 360f
        val s = (sat / weight * 1.1).toFloat().coerceIn(0.5f, 0.92f)
        return fromHsv(hue, s, 1f)
    }

    /** The colour at [value] brightness (0..1) and a little less saturated: what glows behind the screen. */
    fun dim(c: Int, value: Float): Int {
        val hsv = FloatArray(3)
        toHsv(c, hsv)
        return fromHsv(hsv[0], hsv[1] * 0.85f, value.coerceIn(0f, 1f))
    }

    /** [a] turning into [b]: [t] 0 is [a], 1 is [b], every channel alpha included. */
    fun mix(a: Int, b: Int, t: Float): Int {
        val u = t.coerceIn(0f, 1f)
        fun ch(shift: Int) = (((a ushr shift) and 0xFF) + (((b ushr shift) and 0xFF) - ((a ushr shift) and 0xFF)) * u + 0.5f).toInt() and 0xFF
        return (ch(24) shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }

    /** [c] with its alpha set to [alpha] (0..1). */
    fun alpha(c: Int, alpha: Float): Int = ((alpha.coerceIn(0f, 1f) * 255 + 0.5f).toInt() shl 24) or (c and 0xFFFFFF)

    /** Hue (0..360), saturation and value (0..1) of an ARGB colour, as Android's Color.colorToHSV gives them. */
    fun toHsv(c: Int, out: FloatArray) {
        val r = ((c shr 16) and 0xFF) / 255f
        val g = ((c shr 8) and 0xFF) / 255f
        val b = (c and 0xFF) / 255f
        val max = maxOf(r, g, b)
        val min = minOf(r, g, b)
        val d = max - min
        var h = when {
            d == 0f -> 0f
            max == r -> 60f * (((g - b) / d) % 6f)
            max == g -> 60f * ((b - r) / d + 2f)
            else -> 60f * ((r - g) / d + 4f)
        }
        if (h < 0) h += 360f
        out[0] = h
        out[1] = if (max == 0f) 0f else d / max
        out[2] = max
    }

    /** An opaque colour from hue (0..360), saturation and value (0..1). */
    fun fromHsv(h: Float, s: Float, v: Float): Int {
        val hh = ((h % 360f) + 360f) % 360f / 60f
        val i = hh.toInt()
        val f = hh - i
        val p = v * (1 - s)
        val q = v * (1 - s * f)
        val t = v * (1 - s * (1 - f))
        val (r, g, b) = when (i) {
            0 -> Triple(v, t, p)
            1 -> Triple(q, v, p)
            2 -> Triple(p, v, t)
            3 -> Triple(p, q, v)
            4 -> Triple(t, p, v)
            else -> Triple(v, p, q)
        }
        fun c(x: Float) = (x * 255 + 0.5f).toInt().coerceIn(0, 255)
        return (0xFF shl 24) or (c(r) shl 16) or (c(g) shl 8) or c(b)
    }
}

package hu.otthon.launcher.core

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * How loud both sides of a track are along its time, for the two level meters of Now playing (the
 * same as in the Magnus apps). The server measured it long before, while no music played; it comes
 * here once for a track, and the TV moves the needles by its own clock. 1 is 0 VU: the level that
 * the track goes over for a twentieth of its time only, as one would have turned the level knob of
 * a tape deck, so a quiet recording moves the needles as well as a loud one.
 */
class Levels private constructor(private val left: FloatArray, private val right: FloatArray, /** Seconds from one value to the next. */ private val step: Double) {
    /** [side] 0: left. */
    fun at(second: Double, side: Int): Float {
        val v = if (side == 0) left else right
        // an average as it is: the needle's own weight joins them; a line from one to the next
        // would smooth the music a second time
        if (step <= FINE) return v.getOrElse(floor(second / step).toInt()) { 0f }
        // the coarse ones would be a staircase: each stands at its middle
        val x = second / step - 0.5
        val i = floor(x).toInt()
        if (i < -1 || i >= v.size) return 0f
        val a = if (i >= 0) v[i] else 0f
        val b = if (i + 1 < v.size) v[i + 1] else 0f
        return a + (b - a) * (x - i).toFloat()
    }

    companion object {
        private const val FINE = 0.15
        /** -50 dB: hiss alone does not become music. */
        private const val FLOOR = 0.003f

        private fun course(left: FloatArray, right: FloatArray, step: Double): Levels? {
            if (left.isEmpty() || step <= 0) return null
            val all = (left + right).apply { sort() }
            val full = max(FLOOR, all[(all.size * 0.95f).toInt().coerceAtMost(all.lastIndex)])
            for (side in listOf(left, right)) for (i in side.indices) side[i] /= full
            return Levels(left, right, step)
        }

        /** As the server tells it: ten times a second a byte for each side, in half decibels, 200 is full scale. */
        fun of(levels: String): Levels? {
            val n = levels.length / 4
            fun side(at: Int) = FloatArray(n) {
                val v = levels.substring(it * 4 + at, it * 4 + at + 2).toIntOrNull(16) ?: 0
                if (v == 0) 0f else 10f.pow((v - 200) / 40f)
            }
            return course(side(0), side(2), 0.1)
        }

        /** Until that is known: from the track's peaks, which are coarser and the same for both sides. */
        fun of(wave: FloatArray, length: Double): Levels? {
            val v = FloatArray(wave.size) { wave[it] * wave[it] }
            return course(v, v.copyOf(), length / wave.size.coerceAtLeast(1))
        }

        /** Where on the scale a level stands, 0 to 1: the needle's way goes by the voltage, so 0 VU is at seven tenths. */
        fun deflection(level: Float) = level * 0.7079f
        fun deflectionOfVu(vu: Float) = deflection(10f.pow(vu / 20f))
    }
}

/** The moving part of a level meter: at a steady tone it is there in 0.3 s and goes over it by a little more than a hundredth, as the standard asks. */
class Needle {
    var at = 0f
        private set
    private var speed = 0f
    val rests get() = at < 0.002f && abs(speed) < 0.01f

    fun move(to: Float, seconds: Float) {
        var left = seconds.coerceIn(0f, 0.1f)
        while (left > 0) {
            val dt = min(left, 0.004f)
            left -= dt
            speed += (W * W * (to - at) - 2 * CALM * W * speed) * dt
            at += speed * dt
            if (at > END) {
                at = END
                speed = min(speed, 0f)
            } else if (at < 0f) {
                at = 0f
                speed = max(speed, 0f)
            }
        }
    }

    companion object {
        private const val W = 15f
        private const val CALM = 0.81f
        /** The pin at the right, a little beyond +3. */
        const val END = 1.05f
    }
}

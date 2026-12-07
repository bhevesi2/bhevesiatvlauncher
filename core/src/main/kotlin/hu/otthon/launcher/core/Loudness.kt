package hu.otthon.launcher.core

import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.tan

/**
 * Volume levelling between films: how loud a film is, measured as broadcasting does it
 * (ITU-R BS.1770 / EBU R128: K-weighted, 400 ms blocks, gated, in LUFS), and the gain that brings
 * it to the same level as the others. The player measures what it plays; the background
 * measures a few samples of each film before.
 */
object Loudness {
    /** The levelling: off, between films, or between films with the loud parts of a film tamed too. */
    const val OFF = "off"
    const val FILMS = "films"
    const val NIGHT = "night"
    val MODES = listOf(OFF, FILMS, NIGHT)

    /** The level every film is brought to (as television broadcasting). */
    const val TARGET = -23.0
    /** At most this much louder or quieter. */
    const val MAX_GAIN_DB = 10.0

    /** The gain (dB) that brings a film of [lufs] to the target. */
    fun gainDb(lufs: Double): Double = (TARGET - lufs).coerceIn(-MAX_GAIN_DB, MAX_GAIN_DB)

    fun linear(db: Double): Double = 10.0.pow(db / 20.0)

    /** Where to listen in a film of [durationMs] for its level before it is played: past the opening, before the credits. */
    fun sampleTimes(durationMs: Long): List<Long> =
        if (durationMs <= 0) listOf(120_000L, 600_000L)
        else listOf(0.12, 0.27, 0.42, 0.57, 0.72).map { (durationMs * it).toLong() }

    /** How long each sample is, in ms. */
    const val SAMPLE_MS = 8_000L

    /** The weight of each channel (5.1: the surrounds count more, the LFE not at all). */
    fun weights(channels: Int): DoubleArray = when (channels) {
        6 -> doubleArrayOf(1.0, 1.0, 1.0, 0.0, 1.41, 1.41)
        8 -> doubleArrayOf(1.0, 1.0, 1.0, 0.0, 1.41, 1.41, 1.41, 1.41)
        else -> DoubleArray(channels) { 1.0 }
    }

    /**
     * A meter: fed the samples (interleaved, -1…1), it keeps the 400 ms blocks' loudness (every
     * 100 ms) in a histogram, so a whole film takes no more memory than a minute.
     */
    class Meter(val rate: Int, val channels: Int) {
        private val w = weights(channels)
        // the two K-weighting filters' coefficients for this sample rate
        private val shelf = shelf(rate.toDouble())
        private val b = shelf.first
        private val a = shelf.second
        private val hb = doubleArrayOf(1.0, -2.0, 1.0)
        private val ha = highPass(rate.toDouble())
        // each channel's filter state
        private val s1 = Array(channels) { DoubleArray(4) }
        private val s2 = Array(channels) { DoubleArray(4) }
        // the last 4 quarters (100 ms each) of weighted energy
        private val quarter = (rate / 10).coerceAtLeast(1)
        private val quarters = DoubleArray(4)
        private var filled = 0
        private var inQuarter = 0
        private var sum = 0.0
        // the blocks: count and energy per 0.1 LU from -70 to +5
        private val counts = IntArray(BINS)
        private val energy = DoubleArray(BINS)
        var blocks = 0
            private set

        private fun biquad(x: Double, bb: DoubleArray, aa: DoubleArray, st: DoubleArray): Double {
            // direct form I: st = x1, x2, y1, y2
            val y = bb[0] * x + bb[1] * st[0] + bb[2] * st[1] - aa[1] * st[2] - aa[2] * st[3]
            st[1] = st[0]; st[0] = x; st[3] = st[2]; st[2] = y
            return y
        }

        /** [frames] frames of interleaved samples. */
        fun feed(samples: FloatArray, frames: Int) {
            var i = 0
            for (f in 0 until frames) {
                var e = 0.0
                for (c in 0 until channels) {
                    val x = samples[i++].toDouble()
                    if (w[c] == 0.0) continue
                    val y = biquad(biquad(x, b, a, s1[c]), hb, ha, s2[c])
                    e += w[c] * y * y
                }
                sum += e
                if (++inQuarter == quarter) {
                    quarters[filled % 4] = sum / quarter
                    filled++
                    sum = 0.0; inQuarter = 0
                    if (filled >= 4) block(quarters.average())
                }
            }
        }

        private fun block(z: Double) {
            if (z <= 0.0) return
            val l = -0.691 + 10.0 * log10(z)
            if (l < -70.0) return
            val bin = ((l + 70.0) * 10.0).toInt().coerceIn(0, BINS - 1)
            counts[bin]++
            energy[bin] += z
            blocks++
        }

        /** A jump (another part of the film): the filters and the block under way start again. */
        fun gap() {
            for (c in 0 until channels) { s1[c].fill(0.0); s2[c].fill(0.0) }
            filled = 0; inQuarter = 0; sum = 0.0
        }

        /** The integrated loudness (LUFS) of all that was fed, gated; null with too little (under 3 s). */
        fun integrated(): Double? {
            if (blocks < 30) return null
            var n = 0; var e = 0.0
            for (i in 0 until BINS) { n += counts[i]; e += energy[i] }
            if (n == 0) return null
            val relative = -0.691 + 10.0 * log10(e / n) - 10.0
            n = 0; e = 0.0
            for (i in 0 until BINS) {
                val l = i / 10.0 - 70.0
                if (l + 0.05 >= relative) { n += counts[i]; e += energy[i] }
            }
            if (n == 0) return null
            return -0.691 + 10.0 * log10(e / n)
        }

        /** Seconds of sound measured (blocks come every 100 ms). */
        val seconds: Double get() = blocks / 10.0
    }

    private const val BINS = 750

    /** The first K-weighting stage (a high shelf, the head's effect): b and a. */
    private fun shelf(fs: Double): Pair<DoubleArray, DoubleArray> {
        val f0 = 1681.974450955533; val g = 3.999843853973347; val q = 0.7071752369554196
        val k = tan(Math.PI * f0 / fs)
        val vh = 10.0.pow(g / 20.0); val vb = vh.pow(0.4996667741545416)
        val a0 = 1.0 + k / q + k * k
        return doubleArrayOf((vh + vb * k / q + k * k) / a0, 2.0 * (k * k - vh) / a0, (vh - vb * k / q + k * k) / a0) to
            doubleArrayOf(1.0, 2.0 * (k * k - 1.0) / a0, (1.0 - k / q + k * k) / a0)
    }

    /** The second stage (a high pass, the lowest bass left out): a (b is 1, -2, 1). */
    private fun highPass(fs: Double): DoubleArray {
        val f0 = 38.13547087602444; val q = 0.5003270373238773
        val k = tan(Math.PI * f0 / fs)
        val d = 1.0 + k / q + k * k
        return doubleArrayOf(1.0, 2.0 * (k * k - 1.0) / d, (1.0 - k / q + k * k) / d)
    }

    /**
     * The quick levelling of a film not measured yet, while it plays: the gain follows the level
     * heard so far, at most [stepDb] at a time, from the first half minute.
     */
    fun follow(currentDb: Double, measured: Double?, seconds: Double, stepDb: Double = 0.5): Double {
        if (measured == null || seconds < 30.0) return currentDb
        val want = gainDb(measured)
        return currentDb + (want - currentDb).coerceIn(-stepDb, stepDb)
    }

    /**
     * Night mode: the loud parts of a film brought down (above [thresholdDb] by [ratio]), so the
     * talk can be turned up. The gain (dB) for a level of [levelDb].
     */
    fun compress(levelDb: Double, thresholdDb: Double = -26.0, ratio: Double = 3.0): Double =
        if (levelDb <= thresholdDb) 0.0 else -(levelDb - thresholdDb) * (1.0 - 1.0 / ratio)

    /** -1…1 kept inside by a gentle curve above [knee] (no hard clipping). */
    fun soft(x: Float, knee: Float = 0.89f): Float {
        val ax = kotlin.math.abs(x)
        if (ax <= knee) return x
        val over = ax - knee
        val room = 1f - knee
        val y = knee + room * (over / (over + room))
        return if (x < 0) -min(y, 1f) else min(y, 1f)
    }
}

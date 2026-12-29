package hu.otthon.launcher.core

/**
 * A film's surround sound (5.1, 7.1) folded into two channels for a pair of loudspeakers, here
 * instead of by the TV: the talk is in the centre channel, and how loud it stands beside the
 * music and the noise is decided by how much of it goes into the mix.
 */
object Downmix {
    /** As films are mixed down normally; the talk in front of the rest; more so; or left to the TV. */
    const val NATURAL = "natural"
    const val CLEAR = "clear"
    const val CLEARER = "clearer"
    const val TV = "tv"
    val MODES = listOf(NATURAL, CLEAR, CLEARER, TV)

    /** How much of each kind of channel goes to a side: the front one of that side, the centre, the surrounds of that side, the bass channel. */
    private class Mix(val front: Double, val centre: Double, val surround: Double, val bass: Double)

    // the levels are such that a film's talk comes out about as loud as from a stereo film; the peaks
    // that go over are bent by the soft limit, not cut
    private fun mix(mode: String) = when (mode) {
        CLEAR -> Mix(0.55, 0.80, 0.33, 0.30)
        CLEARER -> Mix(0.40, 0.95, 0.22, 0.22)
        else -> Mix(0.70, 0.50, 0.50, 0.35)
    }

    /** Can sound of so many channels be folded here? (Android's order: FL FR C LFE, then the surrounds in pairs.) */
    fun folds(channels: Int) = channels in 3..8

    /** The part of every input channel in the left ([0]) and the right ([1]) one. */
    fun matrix(channels: Int, mode: String): Array<FloatArray> {
        val m = mix(mode)
        val left = FloatArray(channels)
        val right = FloatArray(channels)
        fun both(i: Int, g: Double) { left[i] = g.toFloat(); right[i] = g.toFloat() }
        left[0] = m.front.toFloat()
        right[1] = m.front.toFloat()
        when (channels) {
            3 -> both(2, m.centre)
            // quad: two in front, two behind
            4 -> { left[2] = m.surround.toFloat(); right[3] = m.surround.toFloat() }
            5 -> { both(2, m.centre); left[3] = m.surround.toFloat(); right[4] = m.surround.toFloat() }
            6 -> { both(2, m.centre); both(3, m.bass); left[4] = m.surround.toFloat(); right[5] = m.surround.toFloat() }
            // 6.1: one behind in the middle, then the sides
            7 -> { both(2, m.centre); both(3, m.bass); both(4, m.surround * 0.7); left[5] = m.surround.toFloat(); right[6] = m.surround.toFloat() }
            8 -> {
                both(2, m.centre); both(3, m.bass)
                val s = (m.surround * 0.8).toFloat()
                left[4] = s; right[5] = s; left[6] = s; right[7] = s
            }
        }
        return arrayOf(left, right)
    }

    /** [frames] frames of [input] (interleaved, -1…1) into [out], left and right. */
    fun fold(input: FloatArray, frames: Int, channels: Int, matrix: Array<FloatArray>, out: FloatArray) {
        val l = matrix[0]
        val r = matrix[1]
        var i = 0
        for (f in 0 until frames) {
            var a = 0f
            var b = 0f
            for (c in 0 until channels) {
                val x = input[i++]
                a += x * l[c]
                b += x * r[c]
            }
            out[2 * f] = Loudness.soft(a)
            out[2 * f + 1] = Loudness.soft(b)
        }
    }

    /** The sound delay's steps and ends, in ms (earlier is negative). */
    const val DELAY_STEP = 25
    const val DELAY_MOST = 500
    fun delay(ms: Int) = ms.coerceIn(-DELAY_MOST, DELAY_MOST)
}

package hu.otthon.launcher.core

/**
 * A film file's fingerprint as the subtitle sites reckon it: its length plus the sum of its first
 * and last 64 kB, taken as 64-bit little-endian numbers. The same file gives the same sixteen signs anywhere.
 */
object FilmHash {
    private const val PART = 65_536

    /** Null: the file is too short to have one, or could not be read whole. */
    fun of(file: Reads, size: Long): String? {
        if (size < 2 * PART) return null
        var h = size
        for (at in longArrayOf(0, size - PART)) {
            val b = file.at(at, PART)
            if (b.size < PART) return null
            for (i in 0 until PART step 8) {
                var v = 0L
                for (k in 7 downTo 0) v = (v shl 8) or (b[i + k].toLong() and 0xFF)
                h += v
            }
        }
        return "%016x".format(h)
    }
}

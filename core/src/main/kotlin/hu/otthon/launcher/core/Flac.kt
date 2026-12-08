package hu.otthon.launcher.core

import java.io.EOFException
import java.io.IOException
import java.io.InputStream

/**
 * A FLAC decoder in plain Kotlin, for the built-in music player. The samples come out exactly as
 * they were stored, as whole numbers (nothing rounded, nothing scaled), which is what bit-perfect
 * playback needs. Reads a stream as it arrives: no seeking, no MD5 check.
 */
class Flac(input: InputStream) {
    /** What the stream says about itself (STREAMINFO). */
    class Info(val rate: Int, val channels: Int, val bits: Int, val totalSamples: Long, val maxBlock: Int, val md5: ByteArray)

    /** One frame: [count] samples in each channel, at [rate] and [bits]. */
    class Frame(val samples: Array<IntArray>, val count: Int, val rate: Int, val bits: Int) {
        val channels get() = samples.size
    }

    private val r = Bits(input)
    var info: Info? = null
        private set

    /** Reads the "fLaC" mark and the metadata blocks; the frames follow. */
    fun header(): Info {
        if (r.bits(32) != 0x664C6143) throw IOException("Not a FLAC stream")
        var found: Info? = null
        while (true) {
            val last = r.bits(1) == 1
            val type = r.bits(7)
            val length = r.bits(24)
            if (type == 0 && length >= 34) {
                r.bits(16) // smallest block
                val maxBlock = r.bits(16)
                r.bits(24); r.bits(24) // frame sizes
                val rate = r.bits(20)
                val channels = r.bits(3) + 1
                val bits = r.bits(5) + 1
                val total = (r.bits(4).toLong() shl 32) or (r.bits(32).toLong() and 0xFFFFFFFFL)
                val md5 = ByteArray(16) { r.bits(8).toByte() }
                r.skip(length - 34)
                found = Info(rate, channels, bits, total, maxBlock, md5)
            } else {
                r.skip(length)
            }
            if (last) break
        }
        info = found ?: throw IOException("FLAC without STREAMINFO")
        return info!!
    }

    /** The next frame, or null at the end of the stream. */
    fun frame(): Frame? {
        if (!r.sync()) return null
        val strategy = r.bits(1)
        val sizeCode = r.bits(4)
        val rateCode = r.bits(4)
        val assignment = r.bits(4)
        val bitsCode = r.bits(3)
        r.bits(1)
        // the frame or sample number, UTF-8 style; only skipped
        val first = r.bits(8)
        var more = when {
            first and 0x80 == 0 -> 0
            first and 0xE0 == 0xC0 -> 1
            first and 0xF0 == 0xE0 -> 2
            first and 0xF8 == 0xF0 -> 3
            first and 0xFC == 0xF8 -> 4
            first and 0xFE == 0xFC -> 5
            first == 0xFE -> 6
            else -> throw IOException("Bad frame number")
        }
        if (strategy == 0 && more > 5) throw IOException("Bad frame number")
        while (more-- > 0) r.bits(8)
        val block = when (sizeCode) {
            1 -> 192
            in 2..5 -> 576 shl (sizeCode - 2)
            6 -> r.bits(8) + 1
            7 -> r.bits(16) + 1
            in 8..15 -> 256 shl (sizeCode - 8)
            else -> throw IOException("Bad block size")
        }
        val rate = when (rateCode) {
            0 -> info?.rate ?: throw IOException("No sample rate")
            1 -> 88200; 2 -> 176400; 3 -> 192000; 4 -> 8000; 5 -> 16000; 6 -> 22050; 7 -> 24000
            8 -> 32000; 9 -> 44100; 10 -> 48000; 11 -> 96000
            12 -> r.bits(8) * 1000
            13 -> r.bits(16)
            14 -> r.bits(16) * 10
            else -> throw IOException("Bad sample rate")
        }
        val bits = when (bitsCode) {
            0 -> info?.bits ?: throw IOException("No sample size")
            1 -> 8; 2 -> 12; 4 -> 16; 5 -> 20; 6 -> 24; 7 -> 32
            else -> throw IOException("Bad sample size")
        }
        r.bits(8) // CRC-8 of the header
        val channels = if (assignment < 8) assignment + 1 else if (assignment <= 10) 2 else throw IOException("Bad channels")
        val out = Array(channels) { IntArray(block) }
        for (c in 0 until channels) {
            val side = (assignment == 8 && c == 1) || (assignment == 9 && c == 0) || (assignment == 10 && c == 1)
            subframe(out[c], block, if (side) bits + 1 else bits)
        }
        val a = out[0]
        when (assignment) {
            8 -> { val b = out[1]; for (i in 0 until block) b[i] = a[i] - b[i] }
            9 -> { val b = out[1]; for (i in 0 until block) a[i] += b[i] }
            10 -> {
                val b = out[1]
                for (i in 0 until block) {
                    val side = b[i]
                    val mid = (a[i] shl 1) or (side and 1)
                    a[i] = (mid + side) shr 1
                    b[i] = (mid - side) shr 1
                }
            }
        }
        r.align()
        r.bits(16) // CRC-16 of the frame
        return Frame(out, block, rate, bits)
    }

    private fun subframe(s: IntArray, block: Int, bitsIn: Int) {
        if (r.bits(1) != 0) throw IOException("Bad subframe")
        val type = r.bits(6)
        var wasted = 0
        if (r.bits(1) == 1) wasted = r.unary() + 1
        val bits = bitsIn - wasted
        when {
            type == 0 -> { val v = r.signed(bits); java.util.Arrays.fill(s, 0, block, v) }
            type == 1 -> for (i in 0 until block) s[i] = r.signed(bits)
            type in 8..12 -> {
                val order = type - 8
                for (i in 0 until order) s[i] = r.signed(bits)
                residual(s, block, order)
                when (order) {
                    1 -> for (i in 1 until block) s[i] += s[i - 1]
                    2 -> for (i in 2 until block) s[i] += 2 * s[i - 1] - s[i - 2]
                    3 -> for (i in 3 until block) s[i] += 3 * s[i - 1] - 3 * s[i - 2] + s[i - 3]
                    4 -> for (i in 4 until block) s[i] += 4 * s[i - 1] - 6 * s[i - 2] + 4 * s[i - 3] - s[i - 4]
                }
            }
            type >= 32 -> {
                val order = type - 31
                for (i in 0 until order) s[i] = r.signed(bits)
                val precision = r.bits(4) + 1
                if (precision == 16) throw IOException("Bad LPC precision")
                val shift = r.signed(5).coerceAtLeast(0)
                val coef = IntArray(order) { r.signed(precision) }
                residual(s, block, order)
                for (i in order until block) {
                    var sum = 0L
                    var j = 0
                    while (j < order) { sum += coef[j].toLong() * s[i - 1 - j]; j++ }
                    s[i] += (sum shr shift).toInt()
                }
            }
            else -> throw IOException("Bad subframe type $type")
        }
        if (wasted > 0) for (i in 0 until block) s[i] = s[i] shl wasted
    }

    /** The prediction residual, Rice coded, into s[order until block]. */
    private fun residual(s: IntArray, block: Int, order: Int) {
        val method = r.bits(2)
        if (method > 1) throw IOException("Bad residual coding")
        val paramBits = if (method == 0) 4 else 5
        val escape = if (method == 0) 15 else 31
        val partitionOrder = r.bits(4)
        val partitions = 1 shl partitionOrder
        val per = block shr partitionOrder
        var i = order
        for (p in 0 until partitions) {
            val n = if (p == 0) per - order else per
            val param = r.bits(paramBits)
            if (param == escape) {
                val raw = r.bits(5)
                for (k in 0 until n) s[i++] = if (raw == 0) 0 else r.signed(raw)
            } else {
                for (k in 0 until n) {
                    val q = r.unary()
                    val v = (q shl param) or r.bits(param)
                    s[i++] = (v ushr 1) xor -(v and 1)
                }
            }
        }
    }

    /** Bits read from the front, most significant first. */
    private class Bits(private val input: InputStream) {
        private val buf = ByteArray(65536)
        private var pos = 0
        private var len = 0
        private var cache = 0L
        private var have = 0
        private var ended = false

        private fun byte(): Int {
            if (pos >= len) {
                if (ended) return -1
                len = input.read(buf)
                pos = 0
                if (len <= 0) { len = 0; ended = true; return -1 }
            }
            return buf[pos++].toInt() and 0xFF
        }

        private fun fill() {
            while (have <= 56) {
                val b = byte()
                if (b < 0) return
                cache = (cache shl 8) or b.toLong()
                have += 8
            }
        }

        fun bits(n: Int): Int {
            if (n == 0) return 0
            if (have < n) { fill(); if (have < n) throw EOFException() }
            have -= n
            return ((cache ushr have) and ((1L shl n) - 1)).toInt()
        }

        fun signed(n: Int): Int {
            if (n == 0) return 0
            val v = bits(n)
            return if (n >= 32) v else (v shl (32 - n)) shr (32 - n)
        }

        fun unary(): Int {
            var count = 0
            while (true) {
                if (have == 0) { fill(); if (have == 0) throw EOFException() }
                val window = cache shl (64 - have)
                if (window == 0L) { count += have; have = 0; continue }
                val z = java.lang.Long.numberOfLeadingZeros(window)
                have -= z + 1
                return count + z
            }
        }

        fun align() { have -= have % 8 }

        fun skip(bytes: Int) {
            align()
            var left = bytes
            while (left > 0 && have >= 8) { have -= 8; left-- }
            while (left > 0) { if (byte() < 0) throw EOFException(); left-- }
        }

        /** Finds the next frame's sync code (0xFFF8 or 0xFFF9); false at the end of the stream. */
        fun sync(): Boolean {
            align()
            var prev = -1
            while (true) {
                if (have < 8) { fill(); if (have < 8) return false }
                val b = bits(8)
                // the blocking strategy is the last bit of this byte: give that bit back
                if (prev == 0xFF && (b and 0xFE) == 0xF8) { have += 1; return true }
                prev = b
            }
        }
    }
}

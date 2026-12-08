package hu.otthon.launcher.core

/**
 * Samples to bytes for the sound output, and raw PCM bytes to samples. Bit-perfect means the
 * numbers reach the DAC unchanged: a narrower sample only gets zero bits below it (16 → 24 or 32
 * bits), never rounded, scaled or dithered. Floats hold up to 24 bits exactly.
 */
object Pcm {
    /** The output sample layouts, little-endian, interleaved. */
    enum class Out(val bytes: Int, val bits: Int) { I16(2, 16), I24(3, 24), I32(4, 32), F32(4, 24) }

    /** Whether [out] carries [bits]-bit samples unchanged. */
    fun exact(out: Out, bits: Int) = bits <= out.bits

    /**
     * The layout for [bits]-bit samples among [offered]: the same width if there is one, else the
     * narrowest wider one, else (not bit-perfect) the widest.
     */
    fun choose(bits: Int, offered: Collection<Out>): Out? {
        if (offered.isEmpty()) return null
        val ints = offered.filter { it != Out.F32 }.sortedBy { it.bits }
        ints.firstOrNull { it.bits == bits }?.let { return it }
        ints.firstOrNull { it.bits > bits }?.let { return it }
        if (Out.F32 in offered && bits <= 24) return Out.F32
        return offered.maxByOrNull { it.bits }
    }

    /** Interleaves [count] samples of each channel ([bits] wide) into [into], which must be large enough; returns the byte count. */
    fun pack(ch: Array<IntArray>, count: Int, bits: Int, out: Out, into: ByteArray): Int {
        val n = ch.size
        val size = count * n * out.bytes
        require(into.size >= size)
        var p = 0
        when (out) {
            Out.F32 -> {
                val scale = 1f / (1 shl (bits - 1)).toFloat()
                for (i in 0 until count) for (c in 0 until n) {
                    val v = java.lang.Float.floatToRawIntBits(ch[c][i] * scale)
                    into[p++] = v.toByte(); into[p++] = (v shr 8).toByte(); into[p++] = (v shr 16).toByte(); into[p++] = (v shr 24).toByte()
                }
            }
            else -> {
                val shift = out.bits - bits
                for (i in 0 until count) for (c in 0 until n) {
                    val v = if (shift >= 0) ch[c][i] shl shift else ch[c][i] shr -shift
                    into[p++] = v.toByte(); into[p++] = (v shr 8).toByte()
                    if (out.bytes >= 3) into[p++] = (v shr 16).toByte()
                    if (out.bytes == 4) into[p++] = (v shr 24).toByte()
                }
            }
        }
        return size
    }

    /** The layout of a WAV stream: bits, rate, channels. */
    class Wav(val bits: Int, val rate: Int, val channels: Int)

    /**
     * Reads a WAV header from [input] and stops where the samples start; null when it is not one
     * of plain PCM.
     */
    fun wav(input: java.io.InputStream): Wav? {
        fun bytes(n: Int): ByteArray {
            val b = ByteArray(n)
            var got = 0
            while (got < n) { val k = input.read(b, got, n - got); if (k < 0) throw java.io.EOFException(); got += k }
            return b
        }
        fun le(b: ByteArray, at: Int, n: Int): Int { var v = 0; for (k in n - 1 downTo 0) v = (v shl 8) or (b[at + k].toInt() and 0xFF); return v }
        val riff = bytes(12)
        if (String(riff, 0, 4, Charsets.US_ASCII) != "RIFF" || String(riff, 8, 4, Charsets.US_ASCII) != "WAVE") return null
        var fmt: Wav? = null
        while (true) {
            val h = bytes(8)
            val id = String(h, 0, 4, Charsets.US_ASCII)
            val size = le(h, 4, 4)
            if (id == "data") return fmt
            if (id == "fmt " && size >= 16) {
                val f = bytes(size + (size and 1))
                val tag = le(f, 0, 2)
                val bits = le(f, 14, 2)
                // 1 = PCM; 0xFFFE = extensible, PCM when its sub-format says so
                if (tag != 1 && tag != 0xFFFE) return null
                fmt = Wav(bits, le(f, 4, 4), le(f, 2, 2))
            } else {
                var skip = size.toLong() + (size and 1)
                while (skip > 0) { val k = input.skip(skip); if (k <= 0) { if (input.read() < 0) throw java.io.EOFException(); skip-- } else skip -= k }
            }
        }
    }

    /**
     * Raw PCM bytes ([bits] 8/16/24/32, [channels], big- or little-endian) to samples; [len] should
     * be whole sample frames. 8-bit PCM is unsigned, the rest signed.
     */
    fun unpack(data: ByteArray, len: Int, bits: Int, channels: Int, bigEndian: Boolean): Array<IntArray> {
        val bytes = bits / 8
        val count = len / (bytes * channels)
        val out = Array(channels) { IntArray(count) }
        var p = 0
        for (i in 0 until count) for (c in 0 until channels) {
            var v = 0
            if (bigEndian) for (k in 0 until bytes) v = (v shl 8) or (data[p + k].toInt() and 0xFF)
            else for (k in bytes - 1 downTo 0) v = (v shl 8) or (data[p + k].toInt() and 0xFF)
            p += bytes
            out[c][i] = if (bits == 8) v - 128 else (v shl (32 - bits)) shr (32 - bits)
        }
        return out
    }
}

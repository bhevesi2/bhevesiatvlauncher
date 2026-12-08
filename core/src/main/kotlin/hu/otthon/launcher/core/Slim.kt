package hu.otthon.launcher.core

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets

/**
 * The Squeezebox player protocol (SlimProto), which Music Assistant speaks to its Squeezelite
 * players: this TV introduces itself as one, and Music Assistant sends it what to play. Only the
 * messages are here; the connection and the playing are the app's.
 *
 * Player → server: 4-letter opcode, 4-byte big-endian length, payload.
 * Server → player: 2-byte big-endian length, then the 4-letter command and its data.
 */
object Slim {
    const val PORT = 3483

    /** What the player tells the server it can play: lossless only, up to [maxRate]. */
    fun capabilities(maxRate: Int) =
        "Model=squeezelite,AccuracyIP=1,ModelName=SqueezeLite,Firmware=otthon-1,MaxSampleRate=$maxRate,flc,pcm"

    fun packet(op: String, payload: ByteArray): ByteArray {
        val b = ByteBuffer.allocate(8 + payload.size)
        b.put(op.toByteArray(StandardCharsets.US_ASCII), 0, 4)
        b.putInt(payload.size)
        b.put(payload)
        return b.array()
    }

    /** The greeting: device 12 (Squeezelite), the MAC that identifies this player, and what it can play. */
    fun helo(mac: ByteArray, bytesReceived: Long, caps: String): ByteArray {
        val c = caps.toByteArray(StandardCharsets.US_ASCII)
        val b = ByteBuffer.allocate(36 + c.size)
        b.put(12.toByte()) // device id: squeezelite
        b.put(0.toByte())  // revision
        b.put(mac, 0, 6)
        b.put(ByteArray(16)) // uuid
        b.putShort(0)        // wlan channels
        b.putLong(bytesReceived)
        b.put("en".toByteArray(StandardCharsets.US_ASCII))
        b.put(c)
        return packet("HELO", b.array())
    }

    /** A status report (STMt, STMs, STMd…), with the playing position. */
    class Stat(
        val event: String,
        val streamSize: Int = 0,
        val streamFull: Int = 0,
        val bytesReceived: Long = 0,
        val jiffies: Int = 0,
        val outputSize: Int = 0,
        val outputFull: Int = 0,
        val elapsedMs: Long = 0,
        val serverTimestamp: Int = 0,
        val error: Int = 0,
    )

    fun stat(s: Stat): ByteArray {
        val b = ByteBuffer.allocate(53)
        b.put(s.event.toByteArray(StandardCharsets.US_ASCII), 0, 4)
        b.put(0); b.put(0); b.put(0) // crlf count, mas init, mas mode
        b.putInt(s.streamSize)
        b.putInt(s.streamFull)
        b.putLong(s.bytesReceived)
        b.putShort(0xFFFF.toShort()) // signal strength: wired
        b.putInt(s.jiffies)
        b.putInt(s.outputSize)
        b.putInt(s.outputFull)
        b.putInt((s.elapsedMs / 1000).toInt())
        b.putShort(0) // voltage
        b.putInt(s.elapsedMs.toInt())
        b.putInt(s.serverTimestamp)
        b.putShort(s.error.toShort())
        return packet("STAT", b.array())
    }

    /** The player's name, when the server asks for it (setd 0). */
    fun setdName(name: String): ByteArray =
        packet("SETD", byteArrayOf(0) + name.toByteArray(StandardCharsets.UTF_8) + byteArrayOf(0))

    fun resp(headers: String): ByteArray = packet("RESP", headers.toByteArray(StandardCharsets.ISO_8859_1))

    /** The data stream ended: 0 = normally. */
    fun dsco(reason: Int): ByteArray = packet("DSCO", byteArrayOf(reason.toByte()))

    fun bye(): ByteArray = packet("BYE!", byteArrayOf(0))

    /** One message from the server: [op] and what follows it. */
    class Message(val op: String, val data: ByteArray)

    /** Reads the next message from the server; null when the connection closed. */
    fun read(input: InputStream): Message? {
        val hi = input.read()
        val lo = input.read()
        if (hi < 0 || lo < 0) return null
        val len = (hi shl 8) or lo
        if (len < 4) throw IOException("Short message")
        val all = ByteArray(len)
        var got = 0
        while (got < len) {
            val n = input.read(all, got, len - got)
            if (n < 0) return null
            got += n
        }
        return Message(String(all, 0, 4, StandardCharsets.US_ASCII), all.copyOfRange(4, len))
    }

    /** strm: start, pause, unpause, stop, status, flush, skip. */
    class Strm(
        val command: Char,
        val autostart: Char,
        val format: Char,
        val pcmBits: Int,
        val pcmRate: Int,
        val pcmChannels: Int,
        val pcmBigEndian: Boolean,
        val threshold: Int,
        val flags: Int,
        val outputThreshold: Int,
        /** 16.16 replay gain, or for p/u/t the interval / time / server timestamp. */
        val value: Long,
        val port: Int,
        /** Four bytes; all zero means the server's own address. */
        val ip: ByteArray,
        val request: String,
    ) {
        val ipZero get() = ip.all { it.toInt() == 0 }
        val ipText get() = ip.joinToString(".") { (it.toInt() and 0xFF).toString() }
    }

    private val RATES = intArrayOf(11025, 22050, 32000, 44100, 48000, 8000, 12000, 16000, 24000, 96000, 88200, 176400, 192000, 352800, 384000, 705600, 768000)

    fun strm(d: ByteArray): Strm {
        if (d.size < 24) throw IOException("Short strm")
        fun ch(i: Int) = (d[i].toInt() and 0xFF).toChar()
        fun digit(i: Int) = ch(i) - '0'
        val b = ByteBuffer.wrap(d)
        val bits = when (ch(3)) { '0' -> 8; '1' -> 16; '2' -> 24; '3' -> 32; else -> 0 }
        val rate = digit(4).let { if (it in RATES.indices) RATES[it] else 0 }
        val channels = when (ch(5)) { '1' -> 1; '2' -> 2; else -> 0 }
        return Strm(
            command = ch(0), autostart = ch(1), format = ch(2),
            pcmBits = bits, pcmRate = rate, pcmChannels = channels, pcmBigEndian = ch(6) == '0',
            threshold = d[7].toInt() and 0xFF, flags = d[11].toInt() and 0xFF, outputThreshold = d[12].toInt() and 0xFF,
            value = b.getInt(14).toLong() and 0xFFFFFFFFL,
            port = b.getShort(18).toInt() and 0xFFFF,
            ip = d.copyOfRange(20, 24),
            request = String(d, 24, d.size - 24, StandardCharsets.ISO_8859_1),
        )
    }

    /** audg: the volume asked for, as linear gains (1.0 = unchanged). */
    fun gain(d: ByteArray): Pair<Double, Double>? {
        if (d.size < 18) return null
        val b = ByteBuffer.wrap(d)
        val l = (b.getInt(10).toLong() and 0xFFFFFFFFL) / 65536.0
        val r = (b.getInt(14).toLong() and 0xFFFFFFFFL) / 65536.0
        return l to r
    }

    /** serv: the server to move to. */
    fun servIp(d: ByteArray): String? =
        if (d.size >= 4) d.copyOfRange(0, 4).joinToString(".") { (it.toInt() and 0xFF).toString() } else null

    /** Reads an HTTP response's head (status line and headers, up to the empty line). */
    fun head(input: InputStream): String {
        val out = ByteArrayOutputStream()
        var last4 = 0
        while (true) {
            val c = input.read()
            if (c < 0) throw IOException("Stream closed in the headers")
            out.write(c)
            last4 = (last4 shl 8) or c
            if (last4 == 0x0D0A0D0A || (last4 and 0xFFFF) == 0x0A0A) break
            if (out.size() > 65536) throw IOException("Headers too long")
        }
        return String(out.toByteArray(), StandardCharsets.ISO_8859_1)
    }

    fun status(head: String): Int = head.lineSequence().firstOrNull()?.split(' ')?.getOrNull(1)?.toIntOrNull() ?: 0

    fun header(head: String, name: String): String? = head.lineSequence().drop(1)
        .firstOrNull { it.substringBefore(':').trim().equals(name, true) }?.substringAfter(':')?.trim()

    /** The body of a chunked HTTP response, as a plain stream. */
    class Chunked(private val input: InputStream) : InputStream() {
        private var left = 0
        private var done = false

        private fun line(): String {
            val sb = StringBuilder()
            while (true) {
                val c = input.read()
                if (c < 0) { done = true; return sb.toString() }
                if (c == '\n'.code) return sb.toString().trimEnd('\r')
                sb.append(c.toChar())
            }
        }

        private fun next(): Boolean {
            if (done) return false
            if (left == 0) {
                var l = line()
                if (l.isEmpty() && !done) l = line() // the CRLF after the previous chunk
                left = l.substringBefore(';').trim().toIntOrNull(16) ?: 0
                if (left == 0) { done = true; return false }
            }
            return true
        }

        override fun read(): Int {
            if (!next()) return -1
            val c = input.read()
            if (c < 0) { done = true; return -1 }
            left--
            return c
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            if (!next()) return -1
            val n = input.read(b, off, minOf(len, left))
            if (n < 0) { done = true; return -1 }
            left -= n
            return n
        }
    }

    /** The audio of a stream with Shoutcast (ICY) titles every [every] bytes, the titles left out. */
    class Icy(private val input: InputStream, private val every: Int) : InputStream() {
        private var left = every

        private fun skipMeta(): Boolean {
            val n = input.read()
            if (n < 0) return false
            var skip = n * 16
            while (skip > 0) { if (input.read() < 0) return false; skip-- }
            left = every
            return true
        }

        override fun read(): Int {
            if (left == 0 && !skipMeta()) return -1
            val c = input.read()
            if (c >= 0) left--
            return c
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            if (left == 0 && !skipMeta()) return -1
            val n = input.read(b, off, minOf(len, left))
            if (n > 0) left -= n
            return n
        }
    }
}

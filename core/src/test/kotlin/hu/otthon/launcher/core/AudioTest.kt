package hu.otthon.launcher.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.nio.ByteBuffer
import java.security.MessageDigest

/** The built-in music player's pure parts: FLAC decoding (checked bit for bit), sample packing, the Squeezebox protocol. */
class AudioTest {
    private fun flac(name: String) = javaClass.getResourceAsStream("/flac/$name")!!.readBytes()

    /** Decodes a whole file; the MD5 of the samples must match the one the encoder stored. */
    private fun decodesExactly(name: String, rate: Int, channels: Int, bits: Int) {
        val f = Flac(ByteArrayInputStream(flac(name)))
        val info = f.header()
        assertEquals(rate, info.rate)
        assertEquals(channels, info.channels)
        assertEquals(bits, info.bits)
        val md5 = MessageDigest.getInstance("MD5")
        val bytes = (bits + 7) / 8
        var total = 0L
        while (true) {
            val fr = f.frame() ?: break
            assertEquals(channels, fr.channels)
            val buf = ByteArray(fr.count * channels * bytes)
            var p = 0
            for (i in 0 until fr.count) for (c in 0 until channels) {
                val v = fr.samples[c][i]
                for (k in 0 until bytes) buf[p++] = (v shr (8 * k)).toByte()
            }
            md5.update(buf)
            total += fr.count
        }
        assertEquals(info.totalSamples, total)
        assertArrayEquals("$name: samples differ from what was encoded", info.md5, md5.digest())
    }

    @Test fun flacStereo16() = decodesExactly("s16.flac", 44100, 2, 16)
    @Test fun flacStereo24At96k() = decodesExactly("s24.flac", 96000, 2, 24)
    @Test fun flacMonoFixed() = decodesExactly("mono.flac", 48000, 1, 16)
    @Test fun flacMono24Lpc() = decodesExactly("mono24.flac", 48000, 1, 24)
    @Test fun flacWastedBits() = decodesExactly("wasted.flac", 48000, 1, 24)

    @Test
    fun flacStreamCutShort() {
        // a stream that stops in the middle of a frame (a skipped track) ends without a hang
        val all = flac("s16.flac")
        val f = Flac(ByteArrayInputStream(all.copyOf(all.size / 2)))
        f.header()
        var frames = 0
        try { while (f.frame() != null) frames++ } catch (e: java.io.EOFException) { }
        assertTrue(frames > 0)
    }

    @Test
    fun packingKeepsEverySample() {
        val ch = arrayOf(intArrayOf(32767, -32768, 1, -1), intArrayOf(0, 12345, -12345, 7))
        val out = ByteArray(64)
        // 16 bits into 24: the same number with eight zero bits below it
        val n = Pcm.pack(ch, 4, 16, Pcm.Out.I24, out)
        assertEquals(24, n)
        val back = Pcm.unpack(out, n, 24, 2, false)
        for (c in 0..1) for (i in 0..3) assertEquals(ch[c][i] shl 8, back[c][i])
        // 24 bits into 32, and back
        val wide = arrayOf(intArrayOf(8388607, -8388608, 3), intArrayOf(-1, 0, 4194304))
        val m = Pcm.pack(wide, 3, 24, Pcm.Out.I32, out)
        val back32 = Pcm.unpack(out, m, 32, 2, false)
        for (c in 0..1) for (i in 0..2) assertEquals(wide[c][i], back32[c][i] shr 8)
        // floats hold 24 bits exactly
        val f = Pcm.pack(wide, 3, 24, Pcm.Out.F32, out)
        val fb = ByteBuffer.wrap(out, 0, f).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        for (i in 0..2) for (c in 0..1) assertEquals(wide[c][i], Math.round(fb.float * 8388608.0).toInt())
        // a WAV header: 24 bits, 96 kHz, stereo; reading stops where the samples start
        val wavHead = ByteBuffer.allocate(44 + 6).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        wavHead.put("RIFF".toByteArray()).putInt(0).put("WAVE".toByteArray())
        wavHead.put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(2).putInt(96000).putInt(96000 * 6).putShort(6).putShort(24)
        wavHead.put("data".toByteArray()).putInt(6).put(byteArrayOf(1, 2, 3, 4, 5, 6))
        val wis = ByteArrayInputStream(wavHead.array())
        val w = Pcm.wav(wis)!!
        assertEquals(24, w.bits); assertEquals(96000, w.rate); assertEquals(2, w.channels)
        assertEquals(1, wis.read())
        // big-endian 16-bit PCM from the server
        val be = byteArrayOf(0x7F, 0xFF.toByte(), 0x80.toByte(), 0x00)
        val s = Pcm.unpack(be, 4, 16, 2, true)
        assertEquals(32767, s[0][0]); assertEquals(-32768, s[1][0])
    }

    @Test
    fun outputLayoutChoice() {
        val all = listOf(Pcm.Out.I16, Pcm.Out.I24, Pcm.Out.I32, Pcm.Out.F32)
        assertEquals(Pcm.Out.I16, Pcm.choose(16, all))
        assertEquals(Pcm.Out.I24, Pcm.choose(24, all))
        assertEquals(Pcm.Out.I32, Pcm.choose(24, listOf(Pcm.Out.I16, Pcm.Out.I32)))
        assertEquals(Pcm.Out.F32, Pcm.choose(24, listOf(Pcm.Out.I16, Pcm.Out.F32)))
        assertTrue(Pcm.exact(Pcm.Out.I32, 16))
        assertNull(Pcm.choose(16, emptyList()))
    }

    @Test
    fun squeezeboxMessages() {
        val mac = byteArrayOf(2, 0, 0, 0x11, 0x22, 0x33)
        val helo = Slim.helo(mac, 0, Slim.capabilities(192000))
        assertEquals("HELO", String(helo, 0, 4))
        val b = ByteBuffer.wrap(helo)
        assertEquals(helo.size - 8, b.getInt(4))
        assertEquals(12, helo[8].toInt())
        assertTrue(String(helo, 44, helo.size - 44).contains("MaxSampleRate=192000"))

        val stat = Slim.stat(Slim.Stat("STMt", elapsedMs = 61500, serverTimestamp = 4242))
        assertEquals(8 + 53, stat.size)
        assertEquals("STMt", String(stat, 8, 4))
        val sb = ByteBuffer.wrap(stat)
        assertEquals(61, sb.getInt(8 + 37))
        assertEquals(61500, sb.getInt(8 + 43))
        assertEquals(4242, sb.getInt(8 + 47))

        // a start command as Music Assistant sends it: FLAC, from port 8097, the server's own address
        val req = "GET /single/x.flac HTTP/1.0\r\nHost: ma\r\n\r\n"
        val d = ByteBuffer.allocate(24 + req.length)
        d.put("s1f?????".toByteArray()); d.put(byteArrayOf(0, 0, 0, 0, 0, 0)); d.putInt(0x10000)
        d.putShort(8097.toShort()); d.put(byteArrayOf(0, 0, 0, 0)); d.put(req.toByteArray())
        val msg = ByteBuffer.allocate(2 + 4 + d.capacity())
        msg.putShort((4 + d.capacity()).toShort()); msg.put("strm".toByteArray()); msg.put(d.array())
        val m = Slim.read(ByteArrayInputStream(msg.array()))!!
        assertEquals("strm", m.op)
        val s = Slim.strm(m.data)
        assertEquals('s', s.command); assertEquals('1', s.autostart); assertEquals('f', s.format)
        assertEquals(8097, s.port); assertTrue(s.ipZero); assertEquals(req, s.request)
        assertEquals(0x10000L, s.value)

        // raw PCM: 24 bits, 96 kHz, stereo, little-endian
        val p = Slim.strm("s1p2921".toByteArray() + ByteArray(17))
        assertEquals(24, p.pcmBits); assertEquals(96000, p.pcmRate); assertEquals(2, p.pcmChannels)
        assertEquals(false, p.pcmBigEndian)

        val audg = ByteBuffer.allocate(18).putInt(0).putInt(0).put(1).put(255.toByte()).putInt(0x8000).putInt(0x10000).array()
        assertEquals(0.5 to 1.0, Slim.gain(audg))
    }

    @Test
    fun httpBodies() {
        val head = "HTTP/1.1 200 OK\r\nContent-Type: audio/flac\r\nTransfer-Encoding: chunked\r\n\r\n"
        val body = "4\r\nabcd\r\n3;x=y\r\nefg\r\n0\r\n\r\n"
        val input = ByteArrayInputStream((head + body).toByteArray())
        val h = Slim.head(input)
        assertEquals(200, Slim.status(h))
        assertEquals("chunked", Slim.header(h, "transfer-encoding"))
        assertEquals("abcdefg", String(Slim.Chunked(input).readBytes()))

        // ICY titles every 4 bytes are left out of the audio
        val icy = byteArrayOf(1, 2, 3, 4, 1) + ByteArray(16) { 'x'.code.toByte() } + byteArrayOf(5, 6, 7, 8, 0, 9)
        assertArrayEquals(byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8, 9), Slim.Icy(ByteArrayInputStream(icy), 4).readBytes())
    }
}

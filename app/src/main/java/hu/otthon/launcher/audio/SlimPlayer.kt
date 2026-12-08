package hu.otthon.launcher.audio

import android.content.Context
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import hu.otthon.launcher.core.Flac
import hu.otthon.launcher.core.Pcm
import hu.otthon.launcher.core.Slim
import org.json.JSONObject
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket

/**
 * The built-in player's engine: a Squeezelite player as Music Assistant knows it. One thread
 * keeps the connection to Music Assistant and follows its commands; one fetches and decodes the
 * song it sends (FLAC or raw PCM) into the [Output]; a ticker reports where the playing is.
 * Songs follow each other without a gap when their format is the same.
 */
class SlimPlayer(
    private val ctx: Context,
    private val name: String,
    private val server: String,
    private val mac: ByteArray,
    bitPerfect: Boolean,
) {
    private val output = Output(ctx, bitPerfect)
    private val started = SystemClock.elapsedRealtime()
    private val lock = Any()

    @Volatile private var running = false
    @Volatile private var socket: Socket? = null
    private var out: OutputStream? = null
    private var control: Thread? = null
    private var ticker: Thread? = null

    /** The song being fetched and decoded. */
    private inner class Stream(val cmd: Slim.Strm, val host: InetAddress) : Thread("slim-stream") {
        @Volatile var cancelled = false
        @Volatile var done = false
        @Volatile var sock: Socket? = null
        @Volatile var received = 0L
        var first = true
        var loadedSent = false

        fun cancel() {
            cancelled = true
            try { sock?.close() } catch (e: Exception) { }
            interrupt()
        }

        override fun run() {
            var audio = false
            try {
                val s = Socket()
                sock = s
                s.connect(InetSocketAddress(host, cmd.port), 8000)
                s.soTimeout = 30_000
                send(stat("STMc"))
                s.getOutputStream().apply { write(cmd.request.toByteArray(Charsets.ISO_8859_1)); flush() }
                val raw = object : FilterInputStream(s.getInputStream().buffered(65536)) {
                    override fun read(): Int = super.read().also { if (it >= 0) received++ }
                    override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also { if (it > 0) received += it }
                }
                val head = Slim.head(raw)
                send(Slim.resp(head))
                val code = Slim.status(head)
                if (code !in 200..299) throw IOException("HTTP $code")
                var body: InputStream = raw
                if (Slim.header(head, "Transfer-Encoding")?.contains("chunked", true) == true) body = Slim.Chunked(body)
                Slim.header(head, "icy-metaint")?.toIntOrNull()?.takeIf { it > 0 }?.let { body = Slim.Icy(body, it) }
                when (cmd.format) {
                    'f' -> {
                        val flac = Flac(body)
                        flac.header()
                        while (!cancelled) {
                            val fr = flac.frame() ?: break
                            if (!deliver(this, fr.samples, fr.count, fr.rate, fr.bits)) break
                            audio = true
                        }
                    }
                    'p' -> {
                        var bits = cmd.pcmBits; var rate = cmd.pcmRate; var channels = cmd.pcmChannels
                        var big = cmd.pcmBigEndian
                        if (bits == 0 || rate == 0 || channels == 0) {
                            val w = Pcm.wav(body) ?: throw IOException("Unknown PCM")
                            bits = w.bits; rate = w.rate; channels = w.channels; big = false
                        }
                        val frameBytes = bits / 8 * channels
                        val chunk = ByteArray(frameBytes * 4096)
                        while (!cancelled) {
                            var got = 0
                            while (got < chunk.size) {
                                val n = body.read(chunk, got, chunk.size - got)
                                if (n < 0) break
                                got += n
                            }
                            val whole = got - got % frameBytes
                            if (whole > 0) {
                                val ch = Pcm.unpack(chunk, whole, bits, channels, big)
                                if (!deliver(this, ch, ch[0].size, rate, bits)) break
                                audio = true
                            }
                            if (got < chunk.size) break
                        }
                    }
                    else -> { send(stat("STMn")); return }
                }
            } catch (e: Exception) {
                if (cancelled) return
                Log.w(TAG, "stream: $e")
                if (!audio) { send(stat("STMn")); return }
            } finally {
                try { sock?.close() } catch (e: Exception) { }
            }
            if (cancelled) return
            done = true
            if (!loadedSent && (cmd.autostart == '0' || cmd.autostart == '2')) { loadedSent = true; send(stat("STMl")) }
            send(Slim.dsco(0))
            send(stat("STMd"))
        }
    }

    /** Where a song starts in the output, in sample frames, and at what rate. */
    private class Track(val start: Long, val rate: Int)

    @Volatile private var stream: Stream? = null
    @Volatile private var current: Track? = null
    @Volatile private var next: Track? = null
    @Volatile private var startPending = false
    @Volatile private var endSent = true
    @Volatile private var paused = false
    @Volatile private var error = ""
    @Volatile private var connected = false

    /** A block of decoded samples from [st]: the first of a song readies the output and marks the song's start. */
    private fun deliver(st: Stream, ch: Array<IntArray>, count: Int, rate: Int, bits: Int): Boolean {
        if (st.cancelled) return false
        val f = Output.Format(rate, ch.size, bits)
        if (st.first) {
            st.first = false
            if (output.open && output.format != f) {
                // a different format: the song before plays to its end first
                output.drain { st.cancelled }
                if (st.cancelled) return false
                output.close()
            }
            if (!output.prepare(f)) { error = "The sound output could not be opened"; send(stat("STMn")); return false }
            val t = Track(output.written, rate)
            synchronized(lock) {
                val idle = current == null || endSent || output.head() >= output.written
                if (idle) { current = t; next = null; startPending = true } else next = t
                endSent = false
            }
            if ((st.cmd.autostart == '1' || st.cmd.autostart == '3') && !paused) output.play()
        }
        return output.write(ch, count, bits, { st.cancelled }) {
            if (!st.loadedSent && (st.cmd.autostart == '0' || st.cmd.autostart == '2')) {
                st.loadedSent = true
                send(stat("STMl"))
            }
        }
    }

    fun start() {
        if (running) return
        running = true
        control = Thread({ controlLoop() }, "slim-control").apply { start() }
        ticker = Thread({ tickLoop() }, "slim-ticker").apply { start() }
    }

    fun stop() {
        running = false
        stopStream()
        try { out?.let { synchronized(it) { it.write(Slim.bye()) } } } catch (e: Exception) { }
        try { socket?.close() } catch (e: Exception) { }
        control?.interrupt()
        ticker?.interrupt()
        output.close()
        wake(false)
    }

    private fun stopStream() {
        stream?.let { it.cancel(); try { it.join(2000) } catch (e: InterruptedException) { } }
        stream = null
    }

    private fun jiffies() = (SystemClock.elapsedRealtime() - started).toInt()

    private fun elapsedMs(): Long {
        val t = current ?: return 0L
        val played = (output.head() - t.start).coerceAtLeast(0L)
        return played * 1000L / t.rate.coerceAtLeast(1)
    }

    private fun stat(event: String, serverTs: Int = 0): ByteArray = Slim.stat(Slim.Stat(
        event = event,
        streamSize = 0x200000,
        streamFull = 0,
        bytesReceived = stream?.received ?: 0L,
        jiffies = jiffies(),
        outputSize = 0x100000,
        outputFull = if (output.open) 0x80000 else 0,
        elapsedMs = elapsedMs(),
        serverTimestamp = serverTs,
    ))

    private fun send(b: ByteArray) {
        val o = out ?: return
        try { synchronized(o) { o.write(b); o.flush() } } catch (e: Exception) { }
    }

    // ---------- the connection to Music Assistant ----------

    private fun controlLoop() {
        var host = server
        var wait = 2000L
        while (running) {
            try {
                val s = Socket()
                s.connect(InetSocketAddress(host, Slim.PORT), 6000)
                s.keepAlive = true
                s.tcpNoDelay = true
                socket = s
                out = s.getOutputStream()
                send(Slim.helo(mac, 0L, Slim.capabilities(output.maxRate())))
                connected = true
                error = ""
                wait = 2000L
                report()
                val input = s.getInputStream().buffered()
                while (running) {
                    val m = Slim.read(input) ?: break
                    val moveTo = try { handle(m) } catch (e: IOException) { Log.w(TAG, "command ${m.op}: $e"); null }
                    if (moveTo != null) { host = moveTo; break }
                }
            } catch (e: Exception) {
                if (!running) break
                error = "Music Assistant not reachable"
                Log.w(TAG, "control: $e")
            } finally {
                connected = false
                try { socket?.close() } catch (e: Exception) { }
                socket = null
                out = null
            }
            if (!running) break
            report()
            try { Thread.sleep(wait) } catch (e: InterruptedException) { break }
            wait = (wait * 2).coerceAtMost(30_000L)
        }
    }

    /** Follows one command; returns a server to move to, if asked. */
    private fun handle(m: Slim.Message): String? {
        when (m.op) {
            "strm" -> strm(Slim.strm(m.data))
            "audg" -> Slim.gain(m.data)?.let { (l, r) -> output.setGain(((l + r) / 2).toFloat()) }
            "setd" -> if (m.data.isNotEmpty() && m.data[0].toInt() == 0) send(Slim.setdName(name))
            "serv" -> return Slim.servIp(m.data)
        }
        return null
    }

    private fun strm(c: Slim.Strm) {
        when (c.command) {
            's' -> {
                val old = stream
                if (old != null && !old.done) {
                    // a new song before the last one was fetched to its end: a jump, not the next song
                    stopStream()
                    output.close()
                    synchronized(lock) { current = null; next = null; endSent = true }
                }
                paused = false
                val host = if (c.ipZero) socket?.inetAddress ?: return else InetAddress.getByName(c.ipText)
                stream = Stream(c, host).also { it.start() }
                wake(true)
            }
            'p' -> {
                output.pause()
                if (c.value == 0L) { paused = true; send(stat("STMp")) }
                else Thread { try { Thread.sleep(c.value); if (!paused) output.play() } catch (e: InterruptedException) { } }.start()
            }
            'u' -> {
                paused = false
                val at = c.value.toInt()
                val delay = if (c.value > 0) (at - jiffies()).toLong() else 0L
                if (delay in 1..5000) try { Thread.sleep(delay) } catch (e: InterruptedException) { }
                output.play()
                send(stat("STMr"))
            }
            'q', 'f' -> {
                stopStream()
                output.close()
                synchronized(lock) { current = null; next = null; endSent = true; startPending = false }
                paused = false
                send(stat("STMf"))
                wake(false)
            }
            't' -> send(stat("STMt", c.value.toInt()))
        }
        report()
    }

    // ---------- where the playing is ----------

    private fun tickLoop() {
        var lastStat = 0L
        var lastReport = 0L
        while (running) {
            try { Thread.sleep(100) } catch (e: InterruptedException) { break }
            if (!output.open) continue
            val head = output.head()
            var event: String? = null
            synchronized(lock) {
                val n = next
                if (n != null && head >= n.start) { current = n; next = null; event = "STMs" }
                else if (startPending && output.playing && head > (current?.start ?: 0L)) { startPending = false; event = "STMs" }
                val st = stream
                if (!endSent && next == null && st != null && st.done && head >= output.written && output.written > 0) {
                    endSent = true
                    event = "STMu"
                }
            }
            event?.let {
                send(stat(it))
                if (it == "STMu") { output.pause(); wake(false) }
                report()
            }
            val now = SystemClock.elapsedRealtime()
            if (output.playing && now - lastStat >= 1000) { lastStat = now; send(stat("STMt")) }
            if (now - lastReport >= 5000) { lastReport = now; report() }
        }
    }

    // ---------- for the settings page ----------

    private fun report() {
        val f = output.format
        BuiltIn.status(ctx, JSONObject()
            .put("state", when {
                !connected -> "connecting"
                output.playing -> "playing"
                paused -> "paused"
                else -> "idle"
            })
            .put("server", server)
            .put("connected", connected)
            .put("error", error)
            .put("format", if (f == null) "" else "${f.bits} bit / " + (if (f.rate % 1000 == 0) "${f.rate / 1000}" else "%.1f".format(f.rate / 1000.0)) + " kHz")
            .put("path", if (output.open) output.path else "")
            .put("bitperfect", output.bitPerfect)
            .put("dac", output.dacName() ?: "")
            .put("dac_formats", output.dacFormats() ?: ""))
    }

    private var wakeLock: PowerManager.WakeLock? = null

    /** Keeps the TV's processor awake while music plays, even with the screen off. */
    private fun wake(on: Boolean) {
        try {
            if (on) {
                if (wakeLock == null) wakeLock = ctx.getSystemService(PowerManager::class.java)
                    .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "otthon:music").apply { setReferenceCounted(false) }
                wakeLock?.acquire(6 * 3600_000L)
            } else {
                wakeLock?.let { if (it.isHeld) it.release() }
            }
        } catch (e: Exception) { }
    }

    companion object {
        private const val TAG = "OtthonMusic"
    }
}

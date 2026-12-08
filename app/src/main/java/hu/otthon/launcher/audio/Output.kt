package hu.otthon.launcher.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Build
import hu.otthon.launcher.core.Pcm
import java.nio.ByteBuffer

/**
 * The sound output of the built-in player: one AudioTrack at the music's own rate. With
 * [wantBitPerfect] and a USB DAC on Android 14 the mixer passes the samples through untouched;
 * otherwise Android's mixer plays them (resampled to its own rate, with the TV's volume).
 */
class Output(ctx: Context, private val wantBitPerfect: Boolean) {
    /** The music's format: rate, channels, bits per sample. */
    data class Format(val rate: Int, val channels: Int, val bits: Int)

    private val am = ctx.getSystemService(AudioManager::class.java)
    private var track: AudioTrack? = null
    private var dac: AudioDeviceInfo? = null
    private var layout = Pcm.Out.I16
    private var outChannels = 2
    private var buf = ByteArray(0)
    private var lastRaw = 0L
    private var headBase = 0L

    @Volatile var format: Format? = null
        private set
    /** Sample frames written to the current track since it was opened. */
    @Volatile var written = 0L
        private set
    @Volatile var bitPerfect = false
        private set
    /** How the sound goes out, for the settings page. */
    @Volatile var path = ""
        private set
    @Volatile private var gain = 1f

    val open get() = track != null
    val playing get() = track?.playState == AudioTrack.PLAYSTATE_PLAYING

    /** The USB DAC's name, if one is plugged in. */
    fun dacName(): String? = UsbOut.device(am)?.productName?.toString()?.ifBlank { null }

    /** What the DAC takes bit-perfect, or null. */
    fun dacFormats(): String? = UsbOut.device(am)?.let { UsbOut.describe(am, it) }

    /** The highest rate the DAC takes bit-perfect (what the player tells Music Assistant), else 192 kHz. */
    fun maxRate(): Int {
        if (!wantBitPerfect || Build.VERSION.SDK_INT < 34) return 192000
        val d = UsbOut.device(am) ?: return 192000
        return try {
            am.getSupportedMixerAttributes(d).maxOfOrNull { it.format.sampleRate }?.takeIf { it > 0 } ?: 192000
        } catch (e: Exception) { 192000 }
    }

    /** Readies the track for [f]; false when no sound output could be opened. */
    @Synchronized
    fun prepare(f: Format): Boolean {
        if (track != null && f == format) return true
        close()
        var af: AudioFormat? = null
        if (wantBitPerfect && Build.VERSION.SDK_INT >= 34) {
            val d = UsbOut.device(am)
            if (d != null) {
                af = try { UsbOut.open(am, d, f.rate, f.channels, f.bits) } catch (e: Exception) { null }
                if (af != null) dac = d
            }
        }
        bitPerfect = af != null
        if (af == null) {
            val enc = if (f.bits <= 16) AudioFormat.ENCODING_PCM_16BIT else AudioFormat.ENCODING_PCM_FLOAT
            af = AudioFormat.Builder()
                .setSampleRate(f.rate)
                .setEncoding(enc)
                .setChannelMask(if (f.channels == 1) AudioFormat.CHANNEL_OUT_MONO else AudioFormat.CHANNEL_OUT_STEREO)
                .build()
        }
        layout = UsbOut.layout(af!!.encoding) ?: Pcm.Out.I16
        outChannels = af.channelCount
        val frameBytes = layout.bytes * outChannels
        val min = try { AudioTrack.getMinBufferSize(af.sampleRate, af.channelMask, af.encoding) } catch (e: Exception) { 0 }
        val size = maxOf(min * 4, f.rate * frameBytes / 2) // half a second
        val t = try {
            AudioTrack.Builder()
                .setAudioAttributes(UsbOut.MUSIC)
                .setAudioFormat(af)
                .setBufferSizeInBytes(size)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
        } catch (e: Exception) { null }
        if (t == null || t.state != AudioTrack.STATE_INITIALIZED) {
            t?.release()
            UsbOut.close(am, dac); dac = null
            bitPerfect = false
            path = "The sound output could not be opened"
            return false
        }
        if (bitPerfect) dac?.let { t.setPreferredDevice(it) } else t.setVolume(gain)
        track = t
        format = f
        written = 0L
        lastRaw = 0L
        headBase = 0L
        val name = dacName()
        path = if (bitPerfect) "Bit-perfect · " + (name ?: "USB DAC")
            else (if (name != null) "$name · " else "") + "through Android's mixer (resampled)"
        return true
    }

    /**
     * Writes one block of samples; waits while the track is full (paused, or ahead of the
     * playing). False when [cancelled] or the track failed. [onFull] is told once the track is full.
     */
    fun write(ch: Array<IntArray>, count: Int, bits: Int, cancelled: () -> Boolean, onFull: () -> Unit): Boolean {
        val t = track ?: return false
        val src = if (outChannels == 2 && ch.size == 1) arrayOf(ch[0], ch[0]) else ch
        val size = count * outChannels * layout.bytes
        if (buf.size < size) buf = ByteArray(size)
        Pcm.pack(src, count, bits, layout, buf)
        val bb = ByteBuffer.wrap(buf, 0, size)
        while (bb.hasRemaining()) {
            if (cancelled()) return false
            val n = try { t.write(bb, bb.remaining(), AudioTrack.WRITE_NON_BLOCKING) } catch (e: Exception) { -1 }
            if (n < 0) return false
            if (n == 0) {
                onFull()
                try { Thread.sleep(10) } catch (e: InterruptedException) { return false }
            }
        }
        written += count
        return true
    }

    /** Sample frames played from the current track (the 32-bit counter's wrapping undone). */
    @Synchronized
    fun head(): Long {
        val t = track ?: return 0L
        val raw = t.playbackHeadPosition.toLong() and 0xFFFFFFFFL
        if (raw < lastRaw) headBase += 1L shl 32
        lastRaw = raw
        return headBase + raw
    }

    /** Waits until everything written has been played (or [cancelled]). */
    fun drain(cancelled: () -> Boolean) {
        val t = track ?: return
        if (t.playState != AudioTrack.PLAYSTATE_PLAYING) t.play()
        val until = System.currentTimeMillis() + 15_000
        while (head() < written && !cancelled() && System.currentTimeMillis() < until) {
            try { Thread.sleep(20) } catch (e: InterruptedException) { return }
        }
    }

    fun play() { try { track?.play() } catch (e: Exception) { } }
    fun pause() { try { track?.pause() } catch (e: Exception) { } }

    /** The volume Music Assistant asks for; only without bit-perfect (there the DAC or the amplifier sets it). */
    fun setGain(g: Float) {
        gain = g.coerceIn(0f, 1f)
        if (!bitPerfect) try { track?.setVolume(gain) } catch (e: Exception) { }
    }

    @Synchronized
    fun close() {
        track?.let { t ->
            try { t.pause(); t.flush() } catch (e: Exception) { }
            t.release()
        }
        track = null
        format = null
        written = 0L
        UsbOut.close(am, dac)
        dac = null
        bitPerfect = false
    }
}

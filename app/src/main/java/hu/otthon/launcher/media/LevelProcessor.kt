package hu.otthon.launcher.media

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.log10
import hu.otthon.launcher.core.Loudness

/**
 * The built-in player's levelling, in its sound path (the decoded sound, before the TV's
 * speakers or the amplifier): the gain that brings the film to the common level ([known] when
 * the film was measured, else following what is heard), night mode's taming of the loud parts,
 * and a soft limit so nothing clips. Measures what it hears meanwhile ([meter]), kept for the
 * next time. Runs on the player's sound thread; the settings come from the screen's thread.
 */
class LevelProcessor : BaseAudioProcessor() {
    /** Night mode on (between films always, when this processor is in the path). */
    @Volatile var night = false
    /** A new film: its known gain (dB) or null, taken in at the next sound. */
    @Volatile private var next: Array<Double?>? = null

    @Volatile var meter: Loudness.Meter? = null
        private set
    private var known: Double? = null
    private var targetDb = 0.0
    private var gain = 1.0          // the linear gain now, moving slowly to the target
    private var env = 0.0           // night mode: the level heard (mean square, smoothed)
    private var lastCheck = 0
    private var channels = 2
    private var rate = 48000
    private var floatPcm = false
    private var buf = FloatArray(0)

    /** The film changes (or starts): [gainDb] when its level is known. */
    fun film(gainDb: Double?) { next = arrayOf(gainDb) }

    override fun onConfigure(input: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        // another kind of sound (24/32-bit): passed on untouched, the film still plays
        if (input.encoding != C.ENCODING_PCM_16BIT && input.encoding != C.ENCODING_PCM_FLOAT) return AudioProcessor.AudioFormat.NOT_SET
        channels = input.channelCount
        rate = input.sampleRate
        floatPcm = input.encoding == C.ENCODING_PCM_FLOAT
        if (meter?.rate != rate || meter?.channels != channels) meter = Loudness.Meter(rate, channels)
        return input
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        next?.let { n ->
            next = null
            val g = n[0]
            known = g
            meter = Loudness.Meter(rate, channels)
            targetDb = g ?: 0.0
            lastCheck = 0
        }
        val bytes = inputBuffer.remaining()
        if (bytes == 0) return
        val count = if (floatPcm) bytes / 4 else bytes / 2
        if (buf.size < count) buf = FloatArray(count)
        val src = inputBuffer.order(ByteOrder.nativeOrder())
        if (floatPcm) src.asFloatBuffer().get(buf, 0, count)
        else { val sb = src.asShortBuffer(); for (i in 0 until count) buf[i] = sb.get(i) / 32768f }
        inputBuffer.position(inputBuffer.limit())
        val frames = count / channels
        val m = meter
        m?.feed(buf, frames)
        // a film not measured yet: the gain follows what was heard, every two seconds
        if (known == null && m != null) {
            lastCheck += frames
            if (lastCheck >= rate * 2) {
                lastCheck = 0
                targetDb = Loudness.follow(targetDb, m.integrated(), m.seconds, stepDb = 1.0)
            }
        }
        val want = Loudness.linear(targetDb)
        // about a second to reach a new gain; night mode's level over ~0.3 s, quicker up than down
        val glide = 1.0 / rate
        val up = 1.0 - Math.exp(-1.0 / (0.01 * rate))
        val down = 1.0 - Math.exp(-1.0 / (0.3 * rate))
        var i = 0
        var squash = 1.0
        for (f in 0 until frames) {
            gain += (want - gain) * glide
            if (night) {
                var e = 0.0
                for (c in 0 until channels) { val x = buf[i + c] * gain; e += x * x }
                e /= channels
                env += (e - env) * (if (e > env) up else down)
                // the compressor's gain worked out every 32 frames (under a millisecond): its log and power are not per sample
                if (f and 31 == 0) squash = Loudness.linear(Loudness.compress(if (env > 1e-12) 10.0 * log10(env) else -120.0))
            }
            val g = if (night) gain * squash else gain
            for (c in 0 until channels) {
                buf[i] = Loudness.soft((buf[i] * g).toFloat())
                i++
            }
        }
        val out = replaceOutputBuffer(bytes).order(ByteOrder.nativeOrder())
        if (floatPcm) out.asFloatBuffer().put(buf, 0, count)
        else { val sb = out.asShortBuffer(); for (k in 0 until count) sb.put(k, (buf[k] * 32767f).toInt().coerceIn(-32768, 32767).toShort()) }
        out.position(0)
        out.limit(bytes)
    }

    /** What it heard of this film: its loudness (LUFS) and for how long. */
    fun heard(): Pair<Double?, Double> = meter.let { m -> (m?.integrated()) to (m?.seconds ?: 0.0) }
}

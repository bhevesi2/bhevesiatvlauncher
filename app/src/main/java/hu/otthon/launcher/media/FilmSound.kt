package hu.otthon.launcher.media

import android.content.Context
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import java.nio.ByteBuffer
import java.nio.ByteOrder
import hu.otthon.launcher.base.Prefs
import hu.otthon.launcher.core.Downmix

/** How films sound on this TV, beside the levelling: the stereo mix and the sound's delay (Settings › Films, ▲ in the player). */
object FilmSound {
    val NAMES = listOf(
        Downmix.NATURAL to "Natural",
        Downmix.CLEAR to "Clearer dialogue",
        Downmix.CLEARER to "Even clearer dialogue",
        Downmix.TV to "Left to the TV",
    )

    fun name(mode: String) = NAMES.firstOrNull { it.first == mode }?.second ?: "Natural"
    fun mode(ctx: Context): String = Prefs.of(ctx).getString("film_mix", Downmix.NATURAL)?.takeIf { it in Downmix.MODES } ?: Downmix.NATURAL
    fun setMode(ctx: Context, mode: String) = Prefs.of(ctx).edit().putString("film_mix", mode).commit()

    /** How much later the sound comes than the picture (ms); earlier when negative. */
    fun delay(ctx: Context): Int = Downmix.delay(Prefs.of(ctx).getInt("film_sound_delay", 0))
    fun setDelay(ctx: Context, ms: Int) = Prefs.of(ctx).edit().putInt("film_sound_delay", Downmix.delay(ms)).commit()

    /** "+50 ms", "−25 ms", "0 ms". */
    fun ms(v: Int) = (if (v > 0) "+" else if (v < 0) "−" else "") + Math.abs(v) + " ms"
}

/** Surround sound folded into two channels in the player's sound path ([Downmix]). Stereo passes untouched. */
class DownmixProcessor(mode: String) : BaseAudioProcessor() {
    /** Changed from the screen's thread while it plays. */
    @Volatile var mode: String = mode
    private var made = ""
    private var matrix: Array<FloatArray> = emptyArray()
    private var channels = 2
    private var floatPcm = false
    private var input = FloatArray(0)
    private var output = FloatArray(0)

    override fun onConfigure(format: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (!Downmix.folds(format.channelCount)) return AudioProcessor.AudioFormat.NOT_SET
        if (format.encoding != C.ENCODING_PCM_16BIT && format.encoding != C.ENCODING_PCM_FLOAT) return AudioProcessor.AudioFormat.NOT_SET
        return AudioProcessor.AudioFormat(format.sampleRate, 2, format.encoding)
    }

    // the format configured counts from here on: what was queued before belonged to the one before
    override fun onFlush() {
        channels = inputAudioFormat.channelCount
        floatPcm = inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT
        made = ""
    }

    override fun queueInput(buffer: ByteBuffer) {
        val wanted = mode
        if (made != wanted) { matrix = Downmix.matrix(channels, wanted); made = wanted }
        val each = if (floatPcm) 4 else 2
        val frames = buffer.remaining() / (each * channels)
        if (frames == 0) return
        val count = frames * channels
        if (input.size < count) input = FloatArray(count)
        if (output.size < frames * 2) output = FloatArray(frames * 2)
        val src = buffer.order(ByteOrder.nativeOrder())
        if (floatPcm) src.asFloatBuffer().get(input, 0, count)
        else { val s = src.asShortBuffer(); for (i in 0 until count) input[i] = s.get(i) / 32768f }
        buffer.position(buffer.position() + count * each)
        Downmix.fold(input, frames, channels, matrix, output)
        val bytes = frames * 2 * each
        val out = replaceOutputBuffer(bytes).order(ByteOrder.nativeOrder())
        if (floatPcm) out.asFloatBuffer().put(output, 0, frames * 2)
        else { val s = out.asShortBuffer(); for (i in 0 until frames * 2) s.put(i, (output[i] * 32767f).toInt().coerceIn(-32768, 32767).toShort()) }
        out.position(0)
        out.limit(bytes)
    }
}

/**
 * The sound moved against the picture: later by silence put before it, earlier by leaving out as
 * much of its beginning. The player's clock goes by the sound's length, so what is put in or left
 * out once, after each jump in the film, holds until the next. A change is heard after a jump.
 */
class DelayProcessor(ms: Int) : BaseAudioProcessor() {
    @Volatile var ms: Int = ms
    /** Bytes of silence still to give, or of sound still to leave out. */
    private var silence = 0
    private var skip = 0

    override fun onConfigure(format: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat =
        if (format.encoding == C.ENCODING_PCM_16BIT || format.encoding == C.ENCODING_PCM_FLOAT) format else AudioProcessor.AudioFormat.NOT_SET

    override fun onFlush() {
        val f = inputAudioFormat
        if (f == AudioProcessor.AudioFormat.NOT_SET) return
        val frames = Math.abs(ms).toLong() * f.sampleRate / 1000
        val bytes = (frames * f.bytesPerFrame).toInt()
        silence = if (ms > 0) bytes else 0
        skip = if (ms < 0) bytes else 0
    }

    override fun queueInput(buffer: ByteBuffer) {
        if (skip > 0) {
            val n = minOf(skip, buffer.remaining())
            buffer.position(buffer.position() + n)
            skip -= n
        }
        val n = buffer.remaining()
        if (n == 0) return
        val out = replaceOutputBuffer(silence + n)
        repeat(silence) { out.put(0) }
        silence = 0
        out.put(buffer)
        out.flip()
    }

    override fun onReset() { silence = 0; skip = 0 }
}
